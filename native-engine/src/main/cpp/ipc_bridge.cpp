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

constexpr size_t kMaxClientTxBufferBytes = 512u * 1024u; // 512 KiB backpressure cap per client
constexpr size_t kMaxCachedReplies = 64u;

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

std::string extractJsonStringField(std::string_view json, std::string_view key) {
    if (json.empty() || key.empty()) {
        return {};
    }

    std::string quotedKey;
    quotedKey.reserve(key.size() + 2u);
    quotedKey.push_back('"');
    quotedKey.append(key);
    quotedKey.push_back('"');

    size_t searchPos = 0;
    while (searchPos < json.size()) {
        const size_t keyPos = json.find(quotedKey, searchPos);
        if (keyPos == std::string_view::npos) {
            return {};
        }

        size_t cursor = keyPos + quotedKey.size();
        while (cursor < json.size() && std::isspace(static_cast<unsigned char>(json[cursor])) != 0) {
            ++cursor;
        }
        if (cursor >= json.size() || json[cursor] != ':') {
            searchPos = keyPos + quotedKey.size();
            continue;
        }

        ++cursor;
        while (cursor < json.size() && std::isspace(static_cast<unsigned char>(json[cursor])) != 0) {
            ++cursor;
        }
        if (cursor >= json.size()) {
            return {};
        }

        if (json[cursor] == '"') {
            ++cursor;
            std::string value;
            while (cursor < json.size()) {
                const char c = json[cursor++];
                if (c == '\\' && cursor < json.size()) {
                    const char esc = json[cursor++];
                    switch (esc) {
                        case '"':  value.push_back('"');  break;
                        case '\\': value.push_back('\\'); break;
                        case '/':  value.push_back('/');  break;
                        case 'n':  value.push_back('\n'); break;
                        case 'r':  value.push_back('\r'); break;
                        case 't':  value.push_back('\t'); break;
                        default:   value.push_back(esc);  break;
                    }
                } else if (c == '"') {
                    return value;
                } else {
                    value.push_back(c);
                }
            }
            return {};
        }

        // Unquoted JSON scalar (numeric / boolean ID)
        const size_t start = cursor;
        while (cursor < json.size()) {
            const char c = json[cursor];
            if (c == ',' || c == '}' || c == ']' || std::isspace(static_cast<unsigned char>(c)) != 0) {
                break;
            }
            ++cursor;
        }
        std::string_view token = json.substr(start, cursor - start);
        if (token == "null") {
            return {};
        }
        return std::string(token);
    }
    return {};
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
        wakeEventFd_ = wakeFd;
        ctrlListenFd_ = ctrlFd;
        inputListenFd_ = inputFd;
        clients_.clear();
        recentRepliesById_.clear();
        ctrlClientCount_.store(0u, std::memory_order_relaxed);
        inputClientCount_.store(0u, std::memory_order_relaxed);
        running_.store(true, std::memory_order_release);
    }

    ioThread_ = std::thread(&IpcBridge::epollLoop, this);
    CONCORDE_LOGI("IpcBridge started for vm=%s dir=%s", vmId.c_str(), socketDir.c_str());
    return EngineStatus::Ok;
}

void IpcBridge::wakeLoop() noexcept {
    if (wakeEventFd_ >= 0) {
        const uint64_t one = 1u;
        const ssize_t ignored = ::write(wakeEventFd_, &one, sizeof(one));
        (void)ignored;
    }
}

void IpcBridge::stop() noexcept {
    const bool wasRunning = running_.exchange(false, std::memory_order_acq_rel);
    if (wasRunning) {
        wakeLoop();
    }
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
    if (wakeEventFd_ >= 0) {
        ::close(wakeEventFd_);
        wakeEventFd_ = -1;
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

            if (fd == wakeEventFd_) {
                uint64_t val = 0;
                while (::read(wakeEventFd_, &val, sizeof(val)) > 0) {}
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

        epoll_event ev{};
        ev.events = EPOLLIN | EPOLLRDHUP;
        ev.data.fd = clientFd;
        if (::epoll_ctl(epollFd_, EPOLL_CTL_ADD, clientFd, &ev) != 0) {
            ::close(clientFd);
            continue;
        }

        std::lock_guard<std::mutex> lock(mutex_);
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

        while (true) {
            const ssize_t n = ::recv(clientFd, chunk.data(), chunk.size(), MSG_DONTWAIT);
            if (n > 0) {
                if (conn.channel == ChannelKind::Control) {
                    conn.rxBuffer.insert(
                        conn.rxBuffer.end(),
                        chunk.data(),
                        chunk.data() + static_cast<size_t>(n)
                    );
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
            while (conn.rxBuffer.size() >= 4u) {
                const uint32_t payloadLen = decodeUint32Be(conn.rxBuffer.data());
                if (payloadLen == 0u || payloadLen > kMaxControlFrameBytes) {
                    CONCORDE_LOGW("Dropping control client fd=%d due to invalid frame size=%u", clientFd, payloadLen);
                    closeClientLocked(clientFd);
                    return;
                }
                if (conn.rxBuffer.size() < 4u + static_cast<size_t>(payloadLen)) {
                    break;
                }

                std::string payload(
                    reinterpret_cast<const char*>(conn.rxBuffer.data() + 4),
                    static_cast<size_t>(payloadLen)
                );
                conn.rxBuffer.erase(
                    conn.rxBuffer.begin(),
                    conn.rxBuffer.begin() + static_cast<std::ptrdiff_t>(4u + payloadLen)
                );

                lastInboundCtrlMsg_ = payload;
                std::string msgId = extractJsonStringField(payload, "id");
                if (msgId.empty()) {
                    msgId = extractJsonStringField(payload, "correlationId");
                }
                if (msgId.empty()) {
                    msgId = extractJsonStringField(payload, "requestId");
                }
                if (msgId.empty()) {
                    msgId = extractJsonStringField(payload, "messageId");
                }
                std::string method = extractJsonStringField(payload, "method");
                if (method.empty()) {
                    method = extractJsonStringField(payload, "type");
                }

                // Auto-respond to guest container heartbeat / ping frames
                if (method == "guest.heartbeat" || method == "guest.ping") {
                    std::string ack = "{\"jsonrpc\":\"2.0\",\"id\":\"" + jsonEscape(msgId.empty() ? "0" : msgId) +
                                      "\",\"result\":{\"status\":\"alive\",\"vmId\":\"" + jsonEscape(vmId_) + "\"}}";
                    uint8_t lenPrefix[4]{};
                    encodeUint32Be(static_cast<uint32_t>(ack.size()), lenPrefix);
                    conn.txBuffer.insert(conn.txBuffer.end(), lenPrefix, lenPrefix + 4);
                    conn.txBuffer.insert(conn.txBuffer.end(), ack.begin(), ack.end());
                    updateClientEpollEventsLocked(conn);
                } else if ((method.empty() || method == "ack.response" || method == "root.decision") && !msgId.empty()) {
                    if (recentRepliesById_.size() >= kMaxCachedReplies) {
                        recentRepliesById_.erase(recentRepliesById_.begin());
                    }
                    recentRepliesById_[msgId] = payload;
                    replyCv_.notify_all();
                }

                inboundControlMessages.push_back(std::move(payload));
            }
            handlerCopy = ctrlHandler_;
        }
    }

    if (handlerCopy) {
        for (const std::string& msg : inboundControlMessages) {
            handlerCopy(msg);
        }
    }
}

void IpcBridge::handleClientWritable(int clientFd) {
    std::lock_guard<std::mutex> lock(mutex_);
    auto it = clients_.find(clientFd);
    if (it == clients_.end()) {
        return;
    }

    ClientConnection& conn = it->second;
    while (!conn.txBuffer.empty()) {
        const ssize_t sent = ::send(
            clientFd,
            conn.txBuffer.data(),
            conn.txBuffer.size(),
            MSG_NOSIGNAL | MSG_DONTWAIT
        );
        if (sent > 0) {
            conn.txBuffer.erase(
                conn.txBuffer.begin(),
                conn.txBuffer.begin() + static_cast<std::ptrdiff_t>(sent)
            );
        } else if (sent < 0 && errno == EINTR) {
            continue;
        } else if (sent < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
            break;
        } else {
            closeClientLocked(clientFd);
            return;
        }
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
    ev.events = EPOLLIN | EPOLLRDHUP | (conn.txBuffer.empty() ? 0u : EPOLLOUT);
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

        size_t offset = 0;
        if (conn.txBuffer.empty()) {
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
                    offset = len; // mark handled via deadFds
                    break;
                }
            }
        }

        if (std::find(deadFds.begin(), deadFds.end(), fd) != deadFds.end()) {
            continue;
        }

        if (offset < len) {
            const size_t remaining = len - offset;
            if (conn.txBuffer.size() + remaining <= kMaxClientTxBufferBytes) {
                conn.txBuffer.insert(conn.txBuffer.end(), data + offset, data + len);
                updateClientEpollEventsLocked(conn);
                ++deliveredCount;
            }
        } else {
            ++deliveredCount;
        }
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
