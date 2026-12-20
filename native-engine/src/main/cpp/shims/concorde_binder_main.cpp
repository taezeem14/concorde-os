#include "concorde_binder.hpp"

#include <algorithm>
#include <cerrno>
#include <chrono>
#include <csignal>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <unordered_map>
#include <vector>

#include <fcntl.h>
#include <poll.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/un.h>
#include <unistd.h>

#if defined(__ANDROID__)
#include <android/log.h>
#define BINDER_LOGI(fmt, ...) __android_log_print(ANDROID_LOG_INFO, "ConcordeBinder", fmt __VA_OPT__(,) __VA_ARGS__)
#define BINDER_LOGW(fmt, ...) __android_log_print(ANDROID_LOG_WARN, "ConcordeBinder", fmt __VA_OPT__(,) __VA_ARGS__)
#else
#define BINDER_LOGI(fmt, ...) do { if (false) { std::fprintf(stderr, fmt __VA_OPT__(,) __VA_ARGS__); } } while (false)
#define BINDER_LOGW(fmt, ...) do { if (false) { std::fprintf(stderr, fmt __VA_OPT__(,) __VA_ARGS__); } } while (false)
#endif

namespace {

using namespace concorde::binder;

volatile std::sig_atomic_t gStopRequested = 0;

constexpr size_t kMaxClients = 128u;
constexpr size_t kMaxTxQueueBytes = 2u * 1024u * 1024u;
constexpr size_t kMaxServices = 256u;

void handleStopSignal(int /*signo*/) noexcept {
    gStopRequested = 1;
}

std::string escapeJson(std::string_view input) {
    std::string out;
    out.reserve(input.size() + 8u);
    for (const unsigned char ch : input) {
        switch (ch) {
            case '"':  out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\n': out += "\\n";  break;
            case '\r': out += "\\r";  break;
            case '\t': out += "\\t";  break;
            default:
                if (ch >= 0x20u) {
                    out.push_back(static_cast<char>(ch));
                }
                break;
        }
    }
    return out;
}

struct BinderClient {
    int                  fd{-1};
    uint32_t             clientId{0};
    pid_t                peerPid{0};
    uid_t                peerUid{0};
    std::string          label;
    std::vector<uint8_t> rxBuf;
    size_t               rxOff{0};
    std::vector<uint8_t> txBuf;
    size_t               txOff{0};
};

struct BinderServiceEntry {
    uint32_t    handle{0};
    std::string name;
    std::string interfaceDescriptor;
    int         ownerFd{-1};
    uint32_t    ownerClientId{0};
    pid_t       ownerPid{0};
    uid_t       ownerUid{0};
    uint64_t    txCount{0};
};

struct PendingTransaction {
    int      callerFd{-1};
    uint32_t callerSeq{0};
    int      ownerFd{-1};
    uint32_t handle{0};
};

class BinderBroker {
public:
    bool startListen(const std::string& socketPath) {
        sockaddr_un addr{};
        if (socketPath.empty() || socketPath.size() >= sizeof(addr.sun_path)) {
            std::fprintf(stderr, "concorde-binderd: invalid socket path length: %s\n", socketPath.c_str());
            return false;
        }
        socketPath_ = socketPath;
        ::unlink(socketPath_.c_str());

        listenFd_ = ::socket(AF_UNIX, SOCK_STREAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
        if (listenFd_ < 0) {
            return false;
        }

        addr.sun_family = AF_UNIX;
        std::memcpy(addr.sun_path, socketPath_.c_str(), socketPath_.size() + 1u);
        if (::bind(listenFd_, reinterpret_cast<const sockaddr*>(&addr), sizeof(addr)) != 0) {
            ::close(listenFd_);
            listenFd_ = -1;
            return false;
        }
        ::chmod(socketPath_.c_str(), 0600);

        if (::listen(listenFd_, 32) != 0) {
            ::close(listenFd_);
            ::unlink(socketPath_.c_str());
            listenFd_ = -1;
            return false;
        }

        startTime_ = std::chrono::steady_clock::now();
        BINDER_LOGI("concorde-binderd listening on %s", socketPath_.c_str());
        return true;
    }

    int run() {
        while (gStopRequested == 0) {
            std::vector<pollfd> pfds;
            pfds.reserve(clients_.size() + 1u);

            pollfd lfd{};
            lfd.fd = listenFd_;
            lfd.events = POLLIN;
            pfds.push_back(lfd);

            for (const auto& [fd, client] : clients_) {
                pollfd pfd{};
                pfd.fd = fd;
                pfd.events = POLLIN;
                if (client.txOff < client.txBuf.size()) {
                    pfd.events |= POLLOUT;
                }
                pfds.push_back(pfd);
            }

            const int pr = ::poll(pfds.data(), static_cast<nfds_t>(pfds.size()), 500);
            if (pr < 0) {
                if (errno == EINTR) {
                    continue;
                }
                break;
            }
            if (pr == 0) {
                continue;
            }

            if ((pfds[0].revents & POLLIN) != 0) {
                acceptPending();
            }

            std::vector<int> deadFds;
            for (size_t i = 1u; i < pfds.size(); ++i) {
                const int fd = pfds[i].fd;
                const short rev = pfds[i].revents;
                if ((rev & (POLLERR | POLLHUP | POLLNVAL)) != 0 && (rev & POLLIN) == 0) {
                    deadFds.push_back(fd);
                    continue;
                }
                if ((rev & POLLIN) != 0 && !handleReadable(fd)) {
                    deadFds.push_back(fd);
                    continue;
                }
                if ((rev & POLLOUT) != 0 && !handleWritable(fd)) {
                    deadFds.push_back(fd);
                }
            }
            for (const int fd : deadFds) {
                closeClient(fd);
            }
        }

        shutdown();
        return 0;
    }

    void shutdown() noexcept {
        for (const auto& [fd, _] : clients_) {
            ::close(fd);
        }
        clients_.clear();
        servicesByName_.clear();
        nameByHandle_.clear();
        pendingTx_.clear();
        if (listenFd_ >= 0) {
            ::close(listenFd_);
            listenFd_ = -1;
        }
        if (!socketPath_.empty()) {
            ::unlink(socketPath_.c_str());
        }
    }

private:
    void acceptPending() {
        while (true) {
            const int fd = ::accept(listenFd_, nullptr, nullptr);
            if (fd < 0) {
                break;
            }
            if (clients_.size() >= kMaxClients) {
                ::close(fd);
                continue;
            }
            const int flags = ::fcntl(fd, F_GETFL, 0);
            if (flags >= 0) {
                (void)::fcntl(fd, F_SETFL, flags | O_NONBLOCK);
            }
            (void)::fcntl(fd, F_SETFD, FD_CLOEXEC);

            BinderClient c{};
            c.fd = fd;
            c.clientId = nextClientId_++;
#if defined(SO_PEERCRED)
            ucred cred{};
            socklen_t len = sizeof(cred);
            if (::getsockopt(fd, SOL_SOCKET, SO_PEERCRED, &cred, &len) == 0) {
                c.peerPid = cred.pid;
                c.peerUid = cred.uid;
            }
#endif
            c.label = "pid-" + std::to_string(static_cast<int>(c.peerPid));
            clients_.emplace(fd, std::move(c));
        }
    }

    bool queueFrame(int fd, BinderOp op, uint32_t seq, const std::vector<uint8_t>& body) {
        auto it = clients_.find(fd);
        if (it == clients_.end()) {
            return false;
        }
        BinderClient& c = it->second;
        const std::vector<uint8_t> frame = encodeBinderFrame(op, seq, body);
        const size_t pending = (c.txBuf.size() >= c.txOff) ? (c.txBuf.size() - c.txOff) : 0u;
        if (pending + frame.size() > kMaxTxQueueBytes) {
            return false;
        }
        c.txBuf.insert(c.txBuf.end(), frame.begin(), frame.end());
        totalBytesRouted_ += frame.size();
        // Opportunistic inline flush to minimize round-trip latency
        return handleWritable(fd);
    }

    void sendResponse(int fd, uint32_t seq, uint32_t status, const std::vector<uint8_t>& extra = {}) {
        std::vector<uint8_t> body;
        body.reserve(4u + extra.size());
        appendU32(body, status);
        body.insert(body.end(), extra.begin(), extra.end());
        (void)queueFrame(fd, BinderOp::Response, seq, body);
    }

    bool handleReadable(int fd) {
        auto it = clients_.find(fd);
        if (it == clients_.end()) {
            return false;
        }
        uint8_t chunk[16384];
        while (true) {
            const ssize_t n = ::recv(fd, chunk, sizeof(chunk), 0);
            if (n > 0) {
                BinderClient& c = it->second;
                if (c.rxBuf.size() - c.rxOff + static_cast<size_t>(n) > kMaxBinderFrameSize + 16u) {
                    return false;
                }
                c.rxBuf.insert(c.rxBuf.end(), chunk, chunk + n);
            } else if (n == 0) {
                return false;
            } else if (errno == EINTR) {
                continue;
            } else if (errno == EAGAIN || errno == EWOULDBLOCK) {
                break;
            } else {
                return false;
            }
        }

        // Process complete frames
        while (true) {
            it = clients_.find(fd);
            if (it == clients_.end()) {
                return false;
            }
            BinderClient& c = it->second;
            const size_t avail = c.rxBuf.size() - c.rxOff;
            if (avail < 4u) {
                break;
            }
            size_t lenOff = c.rxOff;
            uint32_t payloadLen = 0u;
            if (!readU32(c.rxBuf.data(), c.rxBuf.size(), lenOff, payloadLen) ||
                payloadLen < kBinderHeaderSize ||
                payloadLen > kMaxBinderFrameSize) {
                return false;
            }
            if (avail < 4u + payloadLen) {
                break;
            }
            BinderMessage msg{};
            if (!decodeBinderPayload(c.rxBuf.data() + c.rxOff + 4u, payloadLen, msg)) {
                return false;
            }
            c.rxOff += 4u + payloadLen;
            if (c.rxOff == c.rxBuf.size()) {
                c.rxBuf.clear();
                c.rxOff = 0u;
            } else if (c.rxOff > 65536u) {
                c.rxBuf.erase(c.rxBuf.begin(), c.rxBuf.begin() + static_cast<ptrdiff_t>(c.rxOff));
                c.rxOff = 0u;
            }
            dispatchMessage(fd, msg);
        }
        return true;
    }

    bool handleWritable(int fd) {
        auto it = clients_.find(fd);
        if (it == clients_.end()) {
            return false;
        }
        BinderClient& c = it->second;
        while (c.txOff < c.txBuf.size()) {
            const ssize_t n = ::send(
                fd,
                c.txBuf.data() + c.txOff,
                c.txBuf.size() - c.txOff,
                MSG_NOSIGNAL
            );
            if (n > 0) {
                c.txOff += static_cast<size_t>(n);
            } else if (n < 0 && errno == EINTR) {
                continue;
            } else if (n < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
                break;
            } else {
                return false;
            }
        }
        if (c.txOff == c.txBuf.size()) {
            c.txBuf.clear();
            c.txOff = 0u;
        } else if (c.txOff > 65536u) {
            c.txBuf.erase(c.txBuf.begin(), c.txBuf.begin() + static_cast<ptrdiff_t>(c.txOff));
            c.txOff = 0u;
        }
        return true;
    }

    void dispatchMessage(int fd, const BinderMessage& msg) {
        auto clientIt = clients_.find(fd);
        if (clientIt == clients_.end()) {
            return;
        }
        const uint8_t* data = msg.body.data();
        const size_t size = msg.body.size();
        size_t off = 0u;

        switch (msg.op) {
            case BinderOp::Ping: {
                std::vector<uint8_t> extra;
                appendString(extra, "pong");
                sendResponse(fd, msg.seq, kBinderStatusOk, extra);
                break;
            }

            case BinderOp::RegisterClient: {
                std::string label;
                if (readString(data, size, off, label) && !label.empty()) {
                    clientIt->second.label = label.substr(0u, 64u);
                }
                std::vector<uint8_t> extra;
                appendU32(extra, clientIt->second.clientId);
                appendU32(extra, static_cast<uint32_t>(clientIt->second.peerPid));
                appendU32(extra, static_cast<uint32_t>(clientIt->second.peerUid));
                sendResponse(fd, msg.seq, kBinderStatusOk, extra);
                break;
            }

            case BinderOp::AddService: {
                std::string name;
                std::string iface;
                if (!readString(data, size, off, name) || name.empty() || name.size() > 96u) {
                    sendResponse(fd, msg.seq, kBinderStatusErr);
                    return;
                }
                if (off < size) {
                    (void)readString(data, size, off, iface);
                }
                if (servicesByName_.size() >= kMaxServices && servicesByName_.find(name) == servicesByName_.end()) {
                    sendResponse(fd, msg.seq, kBinderStatusErr);
                    return;
                }
                auto existing = servicesByName_.find(name);
                uint32_t handle = 0u;
                if (existing != servicesByName_.end()) {
                    handle = existing->second.handle;
                    existing->second.ownerFd = fd;
                    existing->second.ownerClientId = clientIt->second.clientId;
                    existing->second.ownerPid = clientIt->second.peerPid;
                    existing->second.ownerUid = clientIt->second.peerUid;
                    existing->second.interfaceDescriptor = iface;
                } else {
                    handle = nextHandle_++;
                    BinderServiceEntry entry{};
                    entry.handle = handle;
                    entry.name = name;
                    entry.interfaceDescriptor = iface;
                    entry.ownerFd = fd;
                    entry.ownerClientId = clientIt->second.clientId;
                    entry.ownerPid = clientIt->second.peerPid;
                    entry.ownerUid = clientIt->second.peerUid;
                    servicesByName_.emplace(name, std::move(entry));
                    nameByHandle_.emplace(handle, name);
                }
                BINDER_LOGI("Registered binder service '%s' handle=%u ownerPid=%d",
                    name.c_str(), handle, static_cast<int>(clientIt->second.peerPid));
                std::vector<uint8_t> extra;
                appendU32(extra, handle);
                sendResponse(fd, msg.seq, kBinderStatusOk, extra);
                break;
            }

            case BinderOp::GetService: {
                std::string name;
                if (!readString(data, size, off, name)) {
                    sendResponse(fd, msg.seq, kBinderStatusErr);
                    return;
                }
                auto sit = servicesByName_.find(name);
                if (sit == servicesByName_.end()) {
                    sendResponse(fd, msg.seq, kBinderStatusNotFnd);
                    return;
                }
                std::vector<uint8_t> extra;
                appendU32(extra, sit->second.handle);
                appendU32(extra, static_cast<uint32_t>(sit->second.ownerPid));
                appendU32(extra, static_cast<uint32_t>(sit->second.ownerUid));
                appendString(extra, sit->second.interfaceDescriptor);
                sendResponse(fd, msg.seq, kBinderStatusOk, extra);
                break;
            }

            case BinderOp::ListServices: {
                std::vector<uint8_t> extra;
                appendU32(extra, static_cast<uint32_t>(servicesByName_.size()));
                std::vector<std::string> names;
                names.reserve(servicesByName_.size());
                for (const auto& [name, _] : servicesByName_) {
                    names.push_back(name);
                }
                std::sort(names.begin(), names.end());
                for (const std::string& name : names) {
                    const BinderServiceEntry& e = servicesByName_.at(name);
                    appendString(extra, e.name);
                    appendU32(extra, e.handle);
                    appendU32(extra, static_cast<uint32_t>(e.ownerPid));
                }
                sendResponse(fd, msg.seq, kBinderStatusOk, extra);
                break;
            }

            case BinderOp::Transact: {
                uint32_t handle = 0u;
                uint32_t code = 0u;
                uint32_t txFlags = 0u;
                std::vector<uint8_t> parcel;
                if (!readU32(data, size, off, handle) ||
                    !readU32(data, size, off, code) ||
                    !readU32(data, size, off, txFlags) ||
                    !readBlob(data, size, off, parcel)) {
                    sendResponse(fd, msg.seq, kBinderStatusErr);
                    return;
                }
                auto hIt = nameByHandle_.find(handle);
                if (hIt == nameByHandle_.end()) {
                    sendResponse(fd, msg.seq, kBinderStatusNotFnd);
                    return;
                }
                auto sIt = servicesByName_.find(hIt->second);
                if (sIt == servicesByName_.end() || clients_.find(sIt->second.ownerFd) == clients_.end()) {
                    sendResponse(fd, msg.seq, kBinderStatusNotFnd);
                    return;
                }

                const uint32_t brokerTxId = nextTxId_++;
                ++totalTransactions_;
                ++sIt->second.txCount;

                const bool oneway = (txFlags & 0x1u) != 0u;
                if (!oneway) {
                    pendingTx_.emplace(brokerTxId, PendingTransaction{fd, msg.seq, sIt->second.ownerFd, handle});
                }

                std::vector<uint8_t> fwd;
                appendU32(fwd, handle);
                appendU32(fwd, code);
                appendU32(fwd, txFlags);
                appendU32(fwd, static_cast<uint32_t>(clientIt->second.peerPid));
                appendU32(fwd, static_cast<uint32_t>(clientIt->second.peerUid));
                appendBytes(fwd, parcel.data(), parcel.size());
                if (!queueFrame(sIt->second.ownerFd, BinderOp::Transact, brokerTxId, fwd)) {
                    pendingTx_.erase(brokerTxId);
                    sendResponse(fd, msg.seq, kBinderStatusErr);
                } else if (oneway) {
                    sendResponse(fd, msg.seq, kBinderStatusOk);
                }
                break;
            }

            case BinderOp::TransactReply: {
                uint32_t status = kBinderStatusOk;
                std::vector<uint8_t> replyParcel;
                if (!readU32(data, size, off, status) || !readBlob(data, size, off, replyParcel)) {
                    return;
                }
                auto txIt = pendingTx_.find(msg.seq);
                if (txIt == pendingTx_.end()) {
                    return;
                }
                const PendingTransaction pending = txIt->second;
                pendingTx_.erase(txIt);
                if (pending.ownerFd != fd) {
                    return;
                }
                std::vector<uint8_t> extra;
                appendBytes(extra, replyParcel.data(), replyParcel.size());
                sendResponse(pending.callerFd, pending.callerSeq, status, extra);
                break;
            }

            case BinderOp::GetStats: {
                const auto uptimeMs = std::chrono::duration_cast<std::chrono::milliseconds>(
                    std::chrono::steady_clock::now() - startTime_
                ).count();
                std::string json = "{\"clients\":" + std::to_string(clients_.size()) +
                    ",\"services\":" + std::to_string(servicesByName_.size()) +
                    ",\"transactions\":" + std::to_string(totalTransactions_) +
                    ",\"bytesRouted\":" + std::to_string(totalBytesRouted_) +
                    ",\"uptimeMs\":" + std::to_string(uptimeMs) +
                    ",\"serviceList\":[";
                bool first = true;
                for (const auto& [name, entry] : servicesByName_) {
                    if (!first) json += ",";
                    first = false;
                    json += "{\"name\":\"" + escapeJson(name) +
                        "\",\"handle\":" + std::to_string(entry.handle) +
                        ",\"pid\":" + std::to_string(static_cast<int>(entry.ownerPid)) +
                        ",\"tx\":" + std::to_string(entry.txCount) + "}";
                }
                json += "]}";
                std::vector<uint8_t> extra;
                appendString(extra, json);
                sendResponse(fd, msg.seq, kBinderStatusOk, extra);
                break;
            }

            default:
                sendResponse(fd, msg.seq, kBinderStatusErr);
                break;
        }
    }

    void closeClient(int fd) noexcept {
        auto it = clients_.find(fd);
        if (it == clients_.end()) {
            return;
        }
        ::close(fd);
        clients_.erase(it);

        // Remove dead services owned by this client and notify remaining peers
        std::vector<std::pair<uint32_t, std::string>> removedServices;
        for (auto sit = servicesByName_.begin(); sit != servicesByName_.end();) {
            if (sit->second.ownerFd == fd) {
                removedServices.emplace_back(sit->second.handle, sit->first);
                nameByHandle_.erase(sit->second.handle);
                sit = servicesByName_.erase(sit);
            } else {
                ++sit;
            }
        }

        // Fail pending transactions involving the dead client
        for (auto tit = pendingTx_.begin(); tit != pendingTx_.end();) {
            if (tit->second.callerFd == fd) {
                tit = pendingTx_.erase(tit);
            } else if (tit->second.ownerFd == fd) {
                const PendingTransaction deadTx = tit->second;
                tit = pendingTx_.erase(tit);
                sendResponse(deadTx.callerFd, deadTx.callerSeq, kBinderStatusNotFnd);
            } else {
                ++tit;
            }
        }

        for (const auto& [handle, name] : removedServices) {
            std::vector<uint8_t> body;
            appendU32(body, handle);
            appendString(body, name);
            for (const auto& [peerFd, _] : clients_) {
                (void)queueFrame(peerFd, BinderOp::DeathNotify, 0u, body);
            }
        }
    }

    std::string                                        socketPath_;
    int                                                listenFd_{-1};
    uint32_t                                           nextClientId_{1u};
    uint32_t                                           nextHandle_{1u};
    uint32_t                                           nextTxId_{1u};
    uint64_t                                           totalTransactions_{0u};
    uint64_t                                           totalBytesRouted_{0u};
    std::chrono::steady_clock::time_point              startTime_{};
    std::unordered_map<int, BinderClient>              clients_;
    std::unordered_map<std::string, BinderServiceEntry> servicesByName_;
    std::unordered_map<uint32_t, std::string>          nameByHandle_;
    std::unordered_map<uint32_t, PendingTransaction>   pendingTx_;
};

int runProbe(const std::string& socketPath) {
    const int fd = connectBinderSocket(socketPath, 1000);
    if (fd < 0) {
        std::fprintf(stderr, "concorde-binderd: probe failed connecting to %s\n", socketPath.c_str());
        return 1;
    }
    if (!sendBinderFrameBlocking(fd, BinderOp::GetStats, 1u, {})) {
        ::close(fd);
        return 1;
    }
    BinderMessage reply{};
    if (!recvBinderFrameBlocking(fd, reply) || reply.op != BinderOp::Response) {
        ::close(fd);
        return 1;
    }
    ::close(fd);
    size_t off = 0u;
    uint32_t status = kBinderStatusErr;
    std::string json;
    if (!readU32(reply.body.data(), reply.body.size(), off, status) ||
        status != kBinderStatusOk ||
        !readString(reply.body.data(), reply.body.size(), off, json)) {
        return 1;
    }
    std::printf("%s\n", json.c_str());
    return 0;
}

} // namespace

int main(int argc, char* argv[]) {
    if (argc >= 2) {
        const std::string_view cmd(argv[1]);
        if (cmd == "--version" || cmd == "-v") {
            std::puts("ConcordeOS Userspace Binder Broker (concorde-binderd) 1.0.0");
            return 0;
        }
        if (cmd == "--probe" && argc >= 3) {
            return runProbe(argv[2]);
        }
        if (cmd == "--daemon" && argc >= 3) {
            struct sigaction sa{};
            sa.sa_handler = handleStopSignal;
            sigemptyset(&sa.sa_mask);
            sa.sa_flags = 0;
            ::sigaction(SIGTERM, &sa, nullptr);
            ::sigaction(SIGINT, &sa, nullptr);
            ::sigaction(SIGHUP, &sa, nullptr);
            std::signal(SIGPIPE, SIG_IGN);

            BinderBroker broker;
            if (!broker.startListen(argv[2])) {
                return 2;
            }
            return broker.run();
        }
    }

    std::fprintf(
        stderr,
        "Usage:\n"
        "  libconcorde_binder.so --version\n"
        "  libconcorde_binder.so --daemon <socketPath>\n"
        "  libconcorde_binder.so --probe <socketPath>\n"
    );
    return 1;
}
