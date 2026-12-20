#include "concorde_engine.hpp"

#include <algorithm>
#include <array>
#include <cctype>
#include <cerrno>
#include <cstdio>
#include <cstring>

#include <fcntl.h>
#include <sys/epoll.h>
#include <sys/eventfd.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <unistd.h>

#ifndef MSG_NOSIGNAL
#define MSG_NOSIGNAL 0
#endif

namespace concorde::engine {

namespace {

constexpr size_t kMaxClientTxBufferBytes = kMaxControlFrameBytes + 1024u; // >= max 4 MiB control frame
constexpr size_t kMaxCachedReplies = 64u;
constexpr size_t kMaxClientsPerChannel = 16u;
constexpr size_t kMaxReadBytesPerTurn = 64u * 1024u; // Prevent single-client epoll starvation

void encodeUint32Be(uint32_t value, uint8_t out[4]) noexcept {
    out[0] = static_cast<uint8_t>((value >> 24u) & 0xFFu);
    out[1] = static_cast<uint8_t>((value >> 16u) & 0xFFu);
    out[2] = static_cast<uint8_t>((value >> 8u) & 0xFFu);
    out[3] = static_cast<uint8_t>(value & 0xFFu);
}

[[nodiscard]] uint32_t decodeUint32Be(const uint8_t in[4]) noexcept {
    return (static_cast<uint32_t>(in[0]) << 24u) |
           (static_cast<uint32_t>(in[1]) << 16u) |
           (static_cast<uint32_t>(in[2]) << 8u) |
           static_cast<uint32_t>(in[3]);
}

} // namespace

std::string jsonEscape(std::string_view raw) {
    std::string out;
    out.reserve(raw.size() + 8u);
    for (const unsigned char ch : raw) {
        switch (ch) {
            case '"':  out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b";  break;
            case '\f': out += "\\f";  break;
            case '\n': out += "\\n";  break;
            case '\r': out += "\\r";  break;
            case '\t': out += "\\t";  break;
            default:
                if (ch < 0x20u) {
                    char hexBuf[8]{};
                    std::snprintf(hexBuf, sizeof(hexBuf), "\\u%04x", static_cast<unsigned int>(ch));
                    out += hexBuf;
                } else {
                    out.push_back(static_cast<char>(ch));
                }
                break;
        }
    }
    return out;
}

// Structural JSON top-level key lookup (ignores keys embedded inside string values).
std::string extractJsonValueRaw(std::string_view json, std::string_view key, bool unquoteString) {
    if (json.empty() || key.empty()) {
        return {};
    }
    int depth = 0;
    bool inString = false;
    bool escaped = false;
    size_t i = 0;

    while (i < json.size()) {
        const char c = json[i];
        if (inString) {
            if (escaped) {
                escaped = false;
            } else if (c == '\\') {
                escaped = true;
            } else if (c == '"') {
                inString = false;
            }
            ++i;
            continue;
        }

        if (c == '{' || c == '[') {
            ++depth;
            ++i;
            continue;
        }
        if (c == '}' || c == ']') {
            --depth;
            ++i;
            continue;
        }
        if (c == '"' && depth == 1) {
            const size_t keyStart = i + 1u;
            size_t j = keyStart;
            bool keyEsc = false;
            while (j < json.size()) {
                if (keyEsc) {
                    keyEsc = false;
                } else if (json[j] == '\\') {
                    keyEsc = true;
                } else if (json[j] == '"') {
                    break;
                }
                ++j;
            }
            if (j >= json.size()) {
                return {};
            }
            const std::string_view parsedKey = json.substr(keyStart, j - keyStart);
            size_t cursor = j + 1u;
            while (cursor < json.size() && std::isspace(static_cast<unsigned char>(json[cursor])) != 0) {
                ++cursor;
            }
            if (cursor < json.size() && json[cursor] == ':' && parsedKey == key) {
                ++cursor;
                while (cursor < json.size() && std::isspace(static_cast<unsigned char>(json[cursor])) != 0) {
                    ++cursor;
                }
                if (cursor >= json.size()) {
                    return {};
                }
                if (json[cursor] == '"') {
                    ++cursor;
                    if (!unquoteString) {
                        const size_t rawStart = cursor - 1u;
                        bool vEsc = false;
                        while (cursor < json.size()) {
                            if (vEsc) vEsc = false;
                            else if (json[cursor] == '\\') vEsc = true;
                            else if (json[cursor] == '"') { ++cursor; break; }
                            ++cursor;
                        }
                        return std::string(json.substr(rawStart, cursor - rawStart));
                    }
                    std::string value;
                    while (cursor < json.size()) {
                        const char vc = json[cursor++];
                        if (vc == '\\' && cursor < json.size()) {
                            const char esc = json[cursor++];
                            switch (esc) {
                                case '"':  value.push_back('"');  break;
                                case '\\': value.push_back('\\'); break;
                                case '/':  value.push_back('/');  break;
                                case 'b':  value.push_back('\b'); break;
                                case 'f':  value.push_back('\f'); break;
                                case 'n':  value.push_back('\n'); break;
                                case 'r':  value.push_back('\r'); break;
                                case 't':  value.push_back('\t'); break;
                                default:   value.push_back(esc);  break;
                            }
                        } else if (vc == '"') {
                            return value;
                        } else {
                            value.push_back(vc);
                        }
                    }
                    return {};
                }
                if (json[cursor] == '{' || json[cursor] == '[') {
                    const size_t start = cursor;
                    int nested = 0;
                    bool ns = false;
                    bool ne = false;
                    while (cursor < json.size()) {
                        const char nc = json[cursor++];
                        if (ns) {
                            if (ne) ne = false;
                            else if (nc == '\\') ne = true;
                            else if (nc == '"') ns = false;
                        } else if (nc == '"') {
                            ns = true;
                        } else if (nc == '{' || nc == '[') {
                            ++nested;
                        } else if (nc == '}' || nc == ']') {
                            --nested;
                            if (nested == 0) {
                                return std::string(json.substr(start, cursor - start));
                            }
                        }
                    }
                    return {};
                }
                const size_t start = cursor;
                while (cursor < json.size()) {
                    const char tc = json[cursor];
                    if (tc == ',' || tc == '}' || tc == ']' || std::isspace(static_cast<unsigned char>(tc)) != 0) {
                        break;
                    }
                    ++cursor;
                }
                const std::string_view token = json.substr(start, cursor - start);
                return (token == "null") ? std::string{} : std::string(token);
            }
            i = j + 1u;
            continue;
        }
        if (c == '"') {
            inString = true;
        }
        ++i;
    }
    return {};
}

std::string extractJsonObjectField(std::string_view json, std::string_view key) {
    return extractJsonValueRaw(json, key, false);
}

std::string extractJsonStringField(std::string_view json, std::string_view key) {
    return extractJsonValueRaw(json, key, true);
}

IpcBridge::IpcBridge() = default;

IpcBridge::~IpcBridge() {
    stop();
}

int IpcBridge::createUnixListenSocket(const std::string& path) {
    sockaddr_un addr{};
    if (path.empty() || path.size() >= sizeof(addr.sun_path)) {
        CONCORDE_LOGE("UNIX socket path exceeds sun_path limit (%zu): %s", path.size(), path.c_str());
        return -1;
    }

    ::unlink(path.c_str());

    int fd = ::socket(AF_UNIX, SOCK_STREAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
    if (fd < 0) {
        // Fallback for older kernels without socket type flags
        fd = ::socket(AF_UNIX, SOCK_STREAM, 0);
        if (fd < 0) {
            return -1;
        }
        const int flags = ::fcntl(fd, F_GETFL, 0);
        if (flags >= 0) {
            ::fcntl(fd, F_SETFL, flags | O_NONBLOCK);
        }
        ::fcntl(fd, F_SETFD, FD_CLOEXEC);
    }

    addr.sun_family = AF_UNIX;
    std::memcpy(addr.sun_path, path.c_str(), path.size() + 1u);

    if (::bind(fd, reinterpret_cast<const sockaddr*>(&addr), sizeof(addr)) != 0) {
        CONCORDE_LOGE("bind(%s) failed: errno=%d", path.c_str(), errno);
        ::close(fd);
        return -1;
    }

    ::chmod(path.c_str(), 0600);

    if (::listen(fd, 16) != 0) {
        CONCORDE_LOGE("listen(%s) failed: errno=%d", path.c_str(), errno);
        ::close(fd);
        ::unlink(path.c_str());
        return -1;
    }

    return fd;
}

EngineStatus IpcBridge::start(const std::string& vmId, const std::string& socketDir) {
    if (vmId.empty() || socketDir.empty()) {
        return EngineStatus::InvalidArgument;
    }

    stop();

    ::mkdir(socketDir.c_str(), 0700);
    const std::string ctrlPath = socketDir + "/concorde_ctrl.sock";
    const std::string inputPath = socketDir + "/concorde_input.sock";

    const int epFd = ::epoll_create1(EPOLL_CLOEXEC);
    if (epFd < 0) {
        CONCORDE_LOGE("epoll_create1 failed: errno=%d", errno);
        return EngineStatus::SocketBindFailed;
    }

    const int wakeFd = ::eventfd(0, EFD_NONBLOCK | EFD_CLOEXEC);
    if (wakeFd < 0) {
        ::close(epFd);
        return EngineStatus::SocketBindFailed;
    }

    const int ctrlFd = createUnixListenSocket(ctrlPath);
    if (ctrlFd < 0) {
        ::close(wakeFd);
        ::close(epFd);
        return EngineStatus::SocketBindFailed;
    }

    const int inputFd = createUnixListenSocket(inputPath);
    if (inputFd < 0) {
        ::close(ctrlFd);
        ::unlink(ctrlPath.c_str());
        ::close(wakeFd);
        ::close(epFd);
        return EngineStatus::SocketBindFailed;
    }

    auto registerEpollIn = [epFd](int fd) -> bool {
        epoll_event ev{};
        ev.events = EPOLLIN;
        ev.data.fd = fd;
        return ::epoll_ctl(epFd, EPOLL_CTL_ADD, fd, &ev) == 0;
    };

    if (!registerEpollIn(wakeFd) || !registerEpollIn(ctrlFd) || !registerEpollIn(inputFd)) {
        ::close(inputFd);
        ::close(ctrlFd);
        ::unlink(inputPath.c_str());
        ::unlink(ctrlPath.c_str());
        ::close(wakeFd);
        ::close(epFd);
        return EngineStatus::SocketBindFailed;
    }

    {
        std::lock_guard<std::mutex> lock(mutex_);
        vmId_ = vmId;
        socketDir_ = socketDir;
        ctrlSockPath_ = ctrlPath;
        inputSockPath_ = inputPath;
        epollFd_ = epFd;
        wakeEventFd_.store(wakeFd, std::memory_order_release);
        ctrlListenFd_ = ctrlFd;
        inputListenFd_ = inputFd;
        clients_.clear();
        recentRepliesById_.clear();
        replyOrder_.clear();
        ctrlClientCount_.store(0u, std::memory_order_relaxed);
        inputClientCount_.store(0u, std::memory_order_relaxed);
        running_.store(true, std::memory_order_release);
    }

    ioThread_ = std::thread(&IpcBridge::epollLoop, this);
    CONCORDE_LOGI("IpcBridge started for vm=%s dir=%s", vmId.c_str(), socketDir.c_str());
    return EngineStatus::Ok;
}

void IpcBridge::wakeLoop() noexcept {
    const int wfd = wakeEventFd_.load(std::memory_order_acquire);
    if (wfd >= 0) {
        const uint64_t one = 1u;
        const ssize_t ignored = ::write(wfd, &one, sizeof(one));
        (void)ignored;
    }
}

void IpcBridge::stop() noexcept {
    // Serialize stop() callers so every caller waits for ioThread_ before closing FDs.
    std::lock_guard<std::mutex> lifecycleLock(lifecycleMutex_);
    stopLocked();
}

void IpcBridge::stopLocked() noexcept {
    running_.store(false, std::memory_order_release);
    wakeLoop();
    replyCv_.notify_all();

    if (ioThread_.joinable()) {
        ioThread_.join();
    }

    std::lock_guard<std::mutex> lock(mutex_);
    for (auto& [fd, conn] : clients_) {
        (void)conn;
        if (fd >= 0) {
            ::close(fd);
        }
    }
    clients_.clear();
    recentRepliesById_.clear();
    replyOrder_.clear();
    ctrlClientCount_.store(0u, std::memory_order_relaxed);
    inputClientCount_.store(0u, std::memory_order_relaxed);

    if (ctrlListenFd_ >= 0) {
        ::close(ctrlListenFd_);
        ctrlListenFd_ = -1;
    }
    if (inputListenFd_ >= 0) {
        ::close(inputListenFd_);
        inputListenFd_ = -1;
    }
    if (!ctrlSockPath_.empty()) {
        ::unlink(ctrlSockPath_.c_str());
        ctrlSockPath_.clear();
    }
    if (!inputSockPath_.empty()) {
        ::unlink(inputSockPath_.c_str());
        inputSockPath_.clear();
    }
    const int wfd = wakeEventFd_.exchange(-1, std::memory_order_acq_rel);
    if (wfd >= 0) {
        ::close(wfd);
    }
    if (epollFd_ >= 0) {
        ::close(epollFd_);
        epollFd_ = -1;
    }
}

void IpcBridge::setControlMessageHandler(ControlMessageHandler handler) {
    std::lock_guard<std::mutex> lock(mutex_);
    ctrlHandler_ = std::move(handler);
}

std::string IpcBridge::controlSocketPath() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return ctrlSockPath_;
}

std::string IpcBridge::inputSocketPath() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return inputSockPath_;
}

size_t IpcBridge::connectedControlClients() const noexcept {
    return ctrlClientCount_.load(std::memory_order_relaxed);
}

size_t IpcBridge::connectedInputClients() const noexcept {
    return inputClientCount_.load(std::memory_order_relaxed);
}

void IpcBridge::epollLoop() {
    constexpr int kMaxEvents = 24;
    std::array<epoll_event, kMaxEvents> events{};

    while (running_.load(std::memory_order_acquire)) {
        const int nfds = ::epoll_wait(epollFd_, events.data(), kMaxEvents, 500);
        if (nfds < 0) {
            if (errno == EINTR) {
                continue;
            }
            CONCORDE_LOGW("epoll_wait error: errno=%d", errno);
            break;
        }

        for (int i = 0; i < nfds; ++i) {
            const int fd = events[static_cast<size_t>(i)].data.fd;
            const uint32_t evMask = events[static_cast<size_t>(i)].events;

            const int wakeFd = wakeEventFd_.load(std::memory_order_acquire);
            if (fd == wakeFd && wakeFd >= 0) {
                uint64_t val = 0;
                while (::read(wakeFd, &val, sizeof(val)) > 0) {}
                continue;
            }

            if (fd == ctrlListenFd_) {
                acceptPendingClients(ctrlListenFd_, ChannelKind::Control);
                continue;
            }

            if (fd == inputListenFd_) {
                acceptPendingClients(inputListenFd_, ChannelKind::Input);
                continue;
            }

            if ((evMask & (EPOLLERR | EPOLLHUP | EPOLLRDHUP)) != 0u) {
                if ((evMask & EPOLLIN) != 0u) {
                    handleClientReadable(fd);
                }
                std::lock_guard<std::mutex> lock(mutex_);
                closeClientLocked(fd);
                continue;
            }

            if ((evMask & EPOLLIN) != 0u) {
                handleClientReadable(fd);
            }

            if ((evMask & EPOLLOUT) != 0u) {
                handleClientWritable(fd);
            }
        }
    }
}

void IpcBridge::acceptPendingClients(int listenFd, ChannelKind channel) {
    while (true) {
        int clientFd = ::accept4(listenFd, nullptr, nullptr, SOCK_NONBLOCK | SOCK_CLOEXEC);
        if (clientFd < 0) {
            if (errno == EAGAIN || errno == EWOULDBLOCK) {
                break;
            }
            if (errno == EINTR) {
                continue;
            }
            break;
        }

        {
            std::lock_guard<std::mutex> lock(mutex_);
            const size_t currentCount = (channel == ChannelKind::Control)
                ? ctrlClientCount_.load(std::memory_order_relaxed)
                : inputClientCount_.load(std::memory_order_relaxed);
            if (currentCount >= kMaxClientsPerChannel) {
                ::close(clientFd);
                continue;
            }

            epoll_event ev{};
            ev.events = EPOLLIN | EPOLLRDHUP;
            ev.data.fd = clientFd;
            if (::epoll_ctl(epollFd_, EPOLL_CTL_ADD, clientFd, &ev) != 0) {
                ::close(clientFd);
                continue;
            }

            ClientConnection conn{};
            conn.fd = clientFd;
            conn.channel = channel;
            conn.rxBuffer.reserve(1024u);
            clients_.emplace(clientFd, std::move(conn));

            if (channel == ChannelKind::Control) {
                ctrlClientCount_.fetch_add(1u, std::memory_order_relaxed);
            } else {
                inputClientCount_.fetch_add(1u, std::memory_order_relaxed);
            }
        }
    }
}

void IpcBridge::handleClientReadable(int clientFd) {
    std::vector<std::string> inboundControlMessages;
    ControlMessageHandler handlerCopy;

    {
        std::lock_guard<std::mutex> lock(mutex_);
        auto it = clients_.find(clientFd);
        if (it == clients_.end()) {
            return;
        }

        ClientConnection& conn = it->second;
        std::array<uint8_t, 8192> chunk{};
        size_t bytesReadThisTurn = 0;

        while (bytesReadThisTurn < kMaxReadBytesPerTurn) {
            const ssize_t n = ::recv(clientFd, chunk.data(), chunk.size(), MSG_DONTWAIT);
            if (n > 0) {
                bytesReadThisTurn += static_cast<size_t>(n);
                if (conn.channel == ChannelKind::Control) {
                    const size_t buffered = conn.rxBuffer.size() - conn.rxOffset;
                    if (buffered + static_cast<size_t>(n) > (kMaxControlFrameBytes + 4u)) {
                        CONCORDE_LOGW("Dropping flooding control client fd=%d", clientFd);
                        closeClientLocked(clientFd);
                        return;
                    }
                    conn.rxBuffer.insert(
                        conn.rxBuffer.end(),
                        chunk.data(),
                        chunk.data() + static_cast<size_t>(n)
                    );
                    if (conn.rxBuffer.size() - conn.rxOffset >= 4u) {
                        const uint32_t peekLen = decodeUint32Be(conn.rxBuffer.data() + conn.rxOffset);
                        if (peekLen == 0u || peekLen > kMaxControlFrameBytes) {
                            CONCORDE_LOGW("Dropping control client fd=%d due to invalid frame size=%u", clientFd, peekLen);
                            closeClientLocked(clientFd);
                            return;
                        }
                    }
                }
            } else if (n == 0) {
                closeClientLocked(clientFd);
                return;
            } else {
                if (errno == EINTR) {
                    continue;
                }
                if (errno == EAGAIN || errno == EWOULDBLOCK) {
                    break;
                }
                closeClientLocked(clientFd);
                return;
            }
        }

        if (conn.channel == ChannelKind::Control) {
            drainControlFramesLocked(conn, inboundControlMessages);
            handlerCopy = ctrlHandler_;
        }
    }

    if (handlerCopy) {
        for (const std::string& msg : inboundControlMessages) {
            handlerCopy(msg);
        }
    }
}

void IpcBridge::drainControlFramesLocked(
    ClientConnection& conn,
    std::vector<std::string>& outMessages
) {
    while ((conn.rxBuffer.size() - conn.rxOffset) >= 4u) {
        const uint8_t* ptr = conn.rxBuffer.data() + conn.rxOffset;
        const uint32_t payloadLen = decodeUint32Be(ptr);
        if (payloadLen == 0u || payloadLen > kMaxControlFrameBytes) {
            closeClientLocked(conn.fd);
            return;
        }
        if ((conn.rxBuffer.size() - conn.rxOffset) < 4u + static_cast<size_t>(payloadLen)) {
            break;
        }

        std::string payload(reinterpret_cast<const char*>(ptr + 4u), static_cast<size_t>(payloadLen));
        conn.rxOffset += 4u + static_cast<size_t>(payloadLen);

        lastInboundCtrlMsg_ = payload;
        std::string msgId = extractJsonStringField(payload, "id");
        if (msgId.empty()) msgId = extractJsonStringField(payload, "correlationId");
        if (msgId.empty()) msgId = extractJsonStringField(payload, "requestId");
        if (msgId.empty()) msgId = extractJsonStringField(payload, "messageId");

        std::string method = extractJsonStringField(payload, "method");
        if (method.empty()) {
            const std::string nestedPayload = extractJsonObjectField(payload, "payload");
            if (!nestedPayload.empty()) {
                method = extractJsonStringField(nestedPayload, "type");
            }
        }
        if (method.empty()) {
            method = extractJsonStringField(payload, "type");
        }

        if (method == "guest.heartbeat" || method == "guest.ping") {
            std::string ack = "{\"jsonrpc\":\"2.0\",\"id\":\"" + jsonEscape(msgId.empty() ? "0" : msgId) +
                              "\",\"result\":{\"status\":\"alive\",\"vmId\":\"" + jsonEscape(vmId_) + "\"}}";
            const size_t ackFrameSize = 4u + ack.size();
            const size_t pendingTx = conn.txBuffer.size() - conn.txOffset;
            if (pendingTx + ackFrameSize <= kMaxClientTxBufferBytes) {
                uint8_t lenPrefix[4]{};
                encodeUint32Be(static_cast<uint32_t>(ack.size()), lenPrefix);
                conn.txBuffer.insert(conn.txBuffer.end(), lenPrefix, lenPrefix + 4);
                conn.txBuffer.insert(conn.txBuffer.end(), ack.begin(), ack.end());
                updateClientEpollEventsLocked(conn);
            }
        } else if ((method.empty() || method == "ack.response" || method == "root.decision") && !msgId.empty()) {
            while (recentRepliesById_.size() >= kMaxCachedReplies && !replyOrder_.empty()) {
                recentRepliesById_.erase(replyOrder_.front());
                replyOrder_.pop_front();
            }
            if (recentRepliesById_.find(msgId) == recentRepliesById_.end()) {
                replyOrder_.push_back(msgId);
            }
            recentRepliesById_[msgId] = payload;
            replyCv_.notify_all();
        }

        outMessages.push_back(std::move(payload));
    }

    if (conn.rxOffset >= conn.rxBuffer.size()) {
        conn.rxBuffer.clear();
        conn.rxOffset = 0;
    } else if (conn.rxOffset >= 4096u) {
        conn.rxBuffer.erase(conn.rxBuffer.begin(), conn.rxBuffer.begin() + static_cast<std::ptrdiff_t>(conn.rxOffset));
        conn.rxOffset = 0;
    }
}

void IpcBridge::handleClientWritable(int clientFd) {
    std::lock_guard<std::mutex> lock(mutex_);
    auto it = clients_.find(clientFd);
    if (it == clients_.end()) {
        return;
    }

    ClientConnection& conn = it->second;
    while (conn.txOffset < conn.txBuffer.size()) {
        const ssize_t sent = ::send(
            clientFd,
            conn.txBuffer.data() + conn.txOffset,
            conn.txBuffer.size() - conn.txOffset,
            MSG_NOSIGNAL | MSG_DONTWAIT
        );
        if (sent > 0) {
            conn.txOffset += static_cast<size_t>(sent);
        } else if (sent < 0 && errno == EINTR) {
            continue;
        } else if (sent < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
            break;
        } else {
            closeClientLocked(clientFd);
            return;
        }
    }
    if (conn.txOffset >= conn.txBuffer.size()) {
        conn.txBuffer.clear();
        conn.txOffset = 0;
    } else if (conn.txOffset >= 8192u) {
        conn.txBuffer.erase(conn.txBuffer.begin(), conn.txBuffer.begin() + static_cast<std::ptrdiff_t>(conn.txOffset));
        conn.txOffset = 0;
    }

    updateClientEpollEventsLocked(conn);
}

void IpcBridge::closeClientLocked(int clientFd) noexcept {
    auto it = clients_.find(clientFd);
    if (it == clients_.end()) {
        return;
    }

    const ChannelKind channel = it->second.channel;
    if (epollFd_ >= 0) {
        ::epoll_ctl(epollFd_, EPOLL_CTL_DEL, clientFd, nullptr);
    }
    ::close(clientFd);
    clients_.erase(it);

    if (channel == ChannelKind::Control) {
        const size_t prev = ctrlClientCount_.load(std::memory_order_relaxed);
        if (prev > 0) {
            ctrlClientCount_.fetch_sub(1u, std::memory_order_relaxed);
        }
    } else {
        const size_t prev = inputClientCount_.load(std::memory_order_relaxed);
        if (prev > 0) {
            inputClientCount_.fetch_sub(1u, std::memory_order_relaxed);
        }
    }
}

void IpcBridge::updateClientEpollEventsLocked(const ClientConnection& conn) noexcept {
    if (epollFd_ < 0 || conn.fd < 0) {
        return;
    }
    epoll_event ev{};
    const bool hasPendingTx = (conn.txOffset < conn.txBuffer.size());
    ev.events = EPOLLIN | EPOLLRDHUP | (hasPendingTx ? EPOLLOUT : 0u);
    ev.data.fd = conn.fd;
    ::epoll_ctl(epollFd_, EPOLL_CTL_MOD, conn.fd, &ev);
}

void IpcBridge::enqueueToChannelLocked(
    ChannelKind channel,
    const uint8_t* data,
    size_t len,
    size_t& deliveredCount
) {
    deliveredCount = 0;
    if (data == nullptr || len == 0) {
        return;
    }

    std::vector<int> deadFds;
    for (auto& [fd, conn] : clients_) {
        if (conn.channel != channel) {
            continue;
        }

        // Enforce TX cap atomically BEFORE sending a single byte so stream framing never splits!
        const size_t pendingTx = conn.txBuffer.size() - conn.txOffset;
        if (pendingTx + len > kMaxClientTxBufferBytes) {
            CONCORDE_LOGW("TX buffer full for client fd=%d; dropping whole frame (%zu bytes)", fd, len);
            continue;
        }

        size_t offset = 0;
        if (pendingTx == 0u) {
            while (offset < len) {
                const ssize_t sent = ::send(
                    fd,
                    data + offset,
                    len - offset,
                    MSG_NOSIGNAL | MSG_DONTWAIT
                );
                if (sent > 0) {
                    offset += static_cast<size_t>(sent);
                } else if (sent < 0 && errno == EINTR) {
                    continue;
                } else if (sent < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
                    break;
                } else {
                    deadFds.push_back(fd);
                    offset = len;
                    break;
                }
            }
        }

        if (std::find(deadFds.begin(), deadFds.end(), fd) != deadFds.end()) {
            continue;
        }

        if (offset < len) {
            conn.txBuffer.insert(conn.txBuffer.end(), data + offset, data + len);
            updateClientEpollEventsLocked(conn);
        }
        ++deliveredCount;
    }

    for (const int deadFd : deadFds) {
        closeClientLocked(deadFd);
    }
}

EngineStatus IpcBridge::dispatchTouchEvent(
    int32_t action,
    int32_t pointerId,
    float x,
    float y,
    float pressure,
    int64_t eventTimeNs
) {
    if (!running_.load(std::memory_order_acquire)) {
        return EngineStatus::IpcNotConnected;
    }

    PackedInputFrame frame{};
    frame.magic = kInputFrameMagic;
    frame.kind = static_cast<uint8_t>(InputEventKind::Touch);
    frame.version = kInputFrameVersion;
    frame.action = static_cast<int16_t>(action);
    frame.pointerId = static_cast<int16_t>(pointerId);
    frame.data.touch.x = x;
    frame.data.touch.y = y;
    frame.data.touch.pressure = pressure;
    frame.data.touch.flags = 0u;
    frame.eventTimeNs = eventTimeNs;

    size_t delivered = 0;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        enqueueToChannelLocked(
            ChannelKind::Input,
            reinterpret_cast<const uint8_t*>(&frame),
            sizeof(frame),
            delivered
        );
    }
    return EngineStatus::Ok;
}

EngineStatus IpcBridge::dispatchKeyEvent(
    int32_t action,
    int32_t keyCode,
    int32_t metaState,
    int64_t eventTimeNs
) {
    if (!running_.load(std::memory_order_acquire)) {
        return EngineStatus::IpcNotConnected;
    }

    PackedInputFrame frame{};
    frame.magic = kInputFrameMagic;
    frame.kind = static_cast<uint8_t>(InputEventKind::Key);
    frame.version = kInputFrameVersion;
    frame.action = static_cast<int16_t>(action);
    frame.pointerId = 0;
    frame.data.key.keyCode = keyCode;
    frame.data.key.metaState = metaState;
    frame.data.key.scanCode = 0;
    frame.data.key.flags = 0u;
    frame.eventTimeNs = eventTimeNs;

    size_t delivered = 0;
    {
        std::lock_guard<std::mutex> lock(mutex_);
        enqueueToChannelLocked(
            ChannelKind::Input,
            reinterpret_cast<const uint8_t*>(&frame),
            sizeof(frame),
            delivered
        );
    }
    return EngineStatus::Ok;
}

std::string IpcBridge::sendControlMessage(const std::string& jsonPayload) {
    if (jsonPayload.empty() || jsonPayload.size() > kMaxControlFrameBytes) {
        return "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32600,\"message\":\"Invalid JSON-RPC frame size\"}}";
    }

    std::string reqId = extractJsonStringField(jsonPayload, "id");
    if (reqId.empty()) {
        reqId = extractJsonStringField(jsonPayload, "messageId");
    }
    if (reqId.empty()) {
        reqId = extractJsonStringField(jsonPayload, "requestId");
    }
    std::string method = extractJsonStringField(jsonPayload, "method");
    if (method.empty()) {
        method = extractJsonStringField(jsonPayload, "type");
    }
    const std::string idField = reqId.empty() ? "null" : ("\"" + jsonEscape(reqId) + "\"");

    if (!running_.load(std::memory_order_acquire)) {
        return "{\"jsonrpc\":\"2.0\",\"id\":" + idField +
               ",\"error\":{\"code\":-32001,\"message\":\"Concorde IPC bridge is offline\"}}";
    }

    std::vector<uint8_t> wireFrame(4u + jsonPayload.size());
    encodeUint32Be(static_cast<uint32_t>(jsonPayload.size()), wireFrame.data());
    std::memcpy(wireFrame.data() + 4u, jsonPayload.data(), jsonPayload.size());

    size_t delivered = 0;
    std::string vmIdCopy;

    {
        std::unique_lock<std::mutex> lock(mutex_);
        vmIdCopy = vmId_;
        if (!reqId.empty()) {
            recentRepliesById_.erase(reqId);
        }

        enqueueToChannelLocked(ChannelKind::Control, wireFrame.data(), wireFrame.size(), delivered);

        if (delivered > 0 && !reqId.empty()) {
            const bool gotReply = replyCv_.wait_for(
                lock,
                std::chrono::milliseconds(120),
                [this, &reqId]() {
                    return !running_.load(std::memory_order_relaxed) ||
                           recentRepliesById_.find(reqId) != recentRepliesById_.end();
                }
            );
            if (gotReply) {
                auto replyIt = recentRepliesById_.find(reqId);
                if (replyIt != recentRepliesById_.end()) {
                    std::string reply = std::move(replyIt->second);
                    recentRepliesById_.erase(replyIt);
                    return reply;
                }
            }
        }
    }

    return "{\"jsonrpc\":\"2.0\",\"id\":" + idField +
           ",\"result\":{\"status\":\"" + (delivered > 0 ? std::string("delivered") : std::string("queued")) +
           "\",\"vmId\":\"" + jsonEscape(vmIdCopy) +
           "\",\"method\":\"" + jsonEscape(method.empty() ? "control.dispatch" : method) +
           "\",\"deliveredClients\":" + std::to_string(delivered) + "}}";
}

} // namespace concorde::engine
