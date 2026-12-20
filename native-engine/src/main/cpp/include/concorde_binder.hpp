#pragma once

#include <cerrno>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <string>
#include <string_view>
#include <vector>

#include <sys/socket.h>
#include <sys/types.h>
#include <sys/un.h>
#include <unistd.h>

#ifndef MSG_NOSIGNAL
#define MSG_NOSIGNAL 0
#endif

namespace concorde::binder {

// ============================================================================
// ConcordeOS Userspace Binder Wire Protocol (concorde_binder.sock)
//
// Frame layout (UNIX SOCK_STREAM):
//   [4 bytes] payloadLen (big-endian uint32, 12..1048576)
//   [4 bytes] magic      (big-endian uint32 = 0x43424E44 'CBND')
//   [2 bytes] version    (big-endian uint16 = 1)
//   [2 bytes] opcode     (big-endian uint16 = BinderOp)
//   [4 bytes] seq        (big-endian uint32 request correlation ID)
//   [N bytes] body       (opcode-specific packed big-endian fields)
// ============================================================================
inline constexpr uint32_t kBinderMagic        = 0x43424E44u; // 'CBND'
inline constexpr uint16_t kBinderVersion      = 1u;
inline constexpr size_t   kBinderHeaderSize   = 12u;
inline constexpr size_t   kMaxBinderFrameSize = 1024u * 1024u; // 1 MiB
inline constexpr uint32_t kBinderStatusOk     = 0u;
inline constexpr uint32_t kBinderStatusErr    = 1u;
inline constexpr uint32_t kBinderStatusNotFnd = 2u;

enum class BinderOp : uint16_t {
    Ping            = 1u,
    RegisterClient  = 2u,
    AddService      = 3u,
    GetService      = 4u,
    ListServices    = 5u,
    Transact        = 6u,
    TransactReply   = 7u,
    DeathNotify     = 8u,
    GetStats        = 9u,
    Response        = 100u,
};

struct BinderMessage {
    BinderOp             op{BinderOp::Ping};
    uint32_t             seq{0};
    std::vector<uint8_t> body;
};

inline void appendU16(std::vector<uint8_t>& out, uint16_t v) {
    out.push_back(static_cast<uint8_t>((v >> 8u) & 0xFFu));
    out.push_back(static_cast<uint8_t>(v & 0xFFu));
}

inline void appendU32(std::vector<uint8_t>& out, uint32_t v) {
    out.push_back(static_cast<uint8_t>((v >> 24u) & 0xFFu));
    out.push_back(static_cast<uint8_t>((v >> 16u) & 0xFFu));
    out.push_back(static_cast<uint8_t>((v >> 8u) & 0xFFu));
    out.push_back(static_cast<uint8_t>(v & 0xFFu));
}

inline void appendBytes(std::vector<uint8_t>& out, const void* data, size_t len) {
    appendU32(out, static_cast<uint32_t>(len));
    if (len > 0u && data != nullptr) {
        const auto* ptr = static_cast<const uint8_t*>(data);
        out.insert(out.end(), ptr, ptr + len);
    }
}

inline void appendString(std::vector<uint8_t>& out, std::string_view str) {
    appendBytes(out, str.data(), str.size());
}

inline bool readU16(const uint8_t* data, size_t size, size_t& offset, uint16_t& out) noexcept {
    if (offset + 2u > size) {
        return false;
    }
    out = static_cast<uint16_t>(
        (static_cast<uint16_t>(data[offset]) << 8u) |
        static_cast<uint16_t>(data[offset + 1u])
    );
    offset += 2u;
    return true;
}

inline bool readU32(const uint8_t* data, size_t size, size_t& offset, uint32_t& out) noexcept {
    if (offset + 4u > size) {
        return false;
    }
    out = (static_cast<uint32_t>(data[offset]) << 24u) |
          (static_cast<uint32_t>(data[offset + 1u]) << 16u) |
          (static_cast<uint32_t>(data[offset + 2u]) << 8u) |
          static_cast<uint32_t>(data[offset + 3u]);
    offset += 4u;
    return true;
}

inline bool readString(const uint8_t* data, size_t size, size_t& offset, std::string& out) {
    uint32_t len = 0u;
    if (!readU32(data, size, offset, len) || len > size - offset) {
        return false;
    }
    out.assign(reinterpret_cast<const char*>(data + offset), len);
    offset += len;
    return true;
}

inline bool readBlob(const uint8_t* data, size_t size, size_t& offset, std::vector<uint8_t>& out) {
    uint32_t len = 0u;
    if (!readU32(data, size, offset, len) || len > size - offset) {
        return false;
    }
    out.assign(data + offset, data + offset + len);
    offset += len;
    return true;
}

inline std::vector<uint8_t> encodeBinderFrame(
    BinderOp op,
    uint32_t seq,
    const std::vector<uint8_t>& body
) {
    const size_t payloadLen = kBinderHeaderSize + body.size();
    std::vector<uint8_t> frame;
    frame.reserve(4u + payloadLen);
    appendU32(frame, static_cast<uint32_t>(payloadLen));
    appendU32(frame, kBinderMagic);
    appendU16(frame, kBinderVersion);
    appendU16(frame, static_cast<uint16_t>(op));
    appendU32(frame, seq);
    if (!body.empty()) {
        frame.insert(frame.end(), body.begin(), body.end());
    }
    return frame;
}

inline bool decodeBinderPayload(
    const uint8_t* payload,
    size_t payloadLen,
    BinderMessage& outMsg
) {
    if (payload == nullptr || payloadLen < kBinderHeaderSize) {
        return false;
    }
    size_t off = 0u;
    uint32_t magic = 0u;
    uint16_t ver = 0u;
    uint16_t opRaw = 0u;
    uint32_t seq = 0u;
    if (!readU32(payload, payloadLen, off, magic) ||
        !readU16(payload, payloadLen, off, ver) ||
        !readU16(payload, payloadLen, off, opRaw) ||
        !readU32(payload, payloadLen, off, seq)) {
        return false;
    }
    if (magic != kBinderMagic || ver != kBinderVersion) {
        return false;
    }
    outMsg.op = static_cast<BinderOp>(opRaw);
    outMsg.seq = seq;
    outMsg.body.assign(payload + off, payload + payloadLen);
    return true;
}

inline bool sendAllRaw(int fd, const uint8_t* data, size_t len) noexcept {
    size_t sent = 0u;
    while (sent < len) {
        const ssize_t n = ::send(fd, data + sent, len - sent, MSG_NOSIGNAL);
        if (n > 0) {
            sent += static_cast<size_t>(n);
        } else if (n < 0 && errno == EINTR) {
            continue;
        } else {
            return false;
        }
    }
    return true;
}

inline bool recvAllRaw(int fd, uint8_t* dst, size_t len) noexcept {
    size_t got = 0u;
    while (got < len) {
        const ssize_t n = ::recv(fd, dst + got, len - got, 0);
        if (n > 0) {
            got += static_cast<size_t>(n);
        } else if (n < 0 && errno == EINTR) {
            continue;
        } else {
            return false;
        }
    }
    return true;
}

inline bool sendBinderFrameBlocking(
    int fd,
    BinderOp op,
    uint32_t seq,
    const std::vector<uint8_t>& body
) {
    if (fd < 0 || kBinderHeaderSize + body.size() > kMaxBinderFrameSize) {
        return false;
    }
    const std::vector<uint8_t> frame = encodeBinderFrame(op, seq, body);
    return sendAllRaw(fd, frame.data(), frame.size());
}

inline bool recvBinderFrameBlocking(int fd, BinderMessage& outMsg) {
    if (fd < 0) {
        return false;
    }
    uint8_t lenBuf[4]{};
    if (!recvAllRaw(fd, lenBuf, sizeof(lenBuf))) {
        return false;
    }
    size_t off = 0u;
    uint32_t payloadLen = 0u;
    if (!readU32(lenBuf, sizeof(lenBuf), off, payloadLen) ||
        payloadLen < kBinderHeaderSize ||
        payloadLen > kMaxBinderFrameSize) {
        return false;
    }
    std::vector<uint8_t> payload(payloadLen);
    if (!recvAllRaw(fd, payload.data(), payloadLen)) {
        return false;
    }
    return decodeBinderPayload(payload.data(), payload.size(), outMsg);
}

inline int connectBinderSocket(const std::string& socketPath, int timeoutMs = 1000) noexcept {
    sockaddr_un addr{};
    if (socketPath.empty() || socketPath.size() >= sizeof(addr.sun_path)) {
        return -1;
    }
    const int fd = ::socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) {
        return -1;
    }
    if (timeoutMs > 0) {
        timeval tv{};
        tv.tv_sec = timeoutMs / 1000;
        tv.tv_usec = (timeoutMs % 1000) * 1000;
        (void)::setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
        (void)::setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));
    }
    addr.sun_family = AF_UNIX;
    std::memcpy(addr.sun_path, socketPath.c_str(), socketPath.size() + 1u);
    if (::connect(fd, reinterpret_cast<const sockaddr*>(&addr), sizeof(addr)) != 0) {
        ::close(fd);
        return -1;
    }
    return fd;
}

} // namespace concorde::binder
