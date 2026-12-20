#include <array>
#include <cctype>
#include <cerrno>
#include <csignal>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <string_view>
#include <vector>

#include <fcntl.h>
#include <poll.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <unistd.h>

#if defined(__ANDROID__)
#include <android/log.h>
#define SUD_LOGI(fmt, ...) __android_log_print(ANDROID_LOG_INFO, "ConcordeSud", fmt __VA_OPT__(,) __VA_ARGS__)
#define SUD_LOGW(fmt, ...) __android_log_print(ANDROID_LOG_WARN, "ConcordeSud", fmt __VA_OPT__(,) __VA_ARGS__)
#else
#define SUD_LOGI(fmt, ...) do { if (false) { std::fprintf(stderr, fmt __VA_OPT__(,) __VA_ARGS__); } } while (false)
#define SUD_LOGW(fmt, ...) do { if (false) { std::fprintf(stderr, fmt __VA_OPT__(,) __VA_ARGS__); } } while (false)
#endif

#ifndef MSG_NOSIGNAL
#define MSG_NOSIGNAL 0
#endif

namespace {

volatile std::sig_atomic_t gDaemonStop = 0;

void handleDaemonSignal(int /*signo*/) noexcept {
    gDaemonStop = 1;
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

std::string extractJsonField(std::string_view json, std::string_view key) {
    const std::string needle = "\"" + std::string(key) + "\"";
    const size_t keyPos = json.find(needle);
    if (keyPos == std::string_view::npos) {
        return {};
    }
    size_t pos = json.find(':', keyPos + needle.size());
    if (pos == std::string_view::npos) {
        return {};
    }
    ++pos;
    while (pos < json.size() && std::isspace(static_cast<unsigned char>(json[pos])) != 0) {
        ++pos;
    }
    if (pos >= json.size()) {
        return {};
    }
    if (json[pos] == '"') {
        ++pos;
        std::string val;
        while (pos < json.size()) {
            const char c = json[pos++];
            if (c == '\\' && pos < json.size()) {
                val.push_back(json[pos++]);
            } else if (c == '"') {
                return val;
            } else {
                val.push_back(c);
            }
        }
        return {};
    }
    const size_t start = pos;
    while (pos < json.size() && json[pos] != ',' && json[pos] != '}' &&
           std::isspace(static_cast<unsigned char>(json[pos])) == 0) {
        ++pos;
    }
    return std::string(json.substr(start, pos - start));
}

std::string resolveDefaultSocketPath() {
    const char* envSock = std::getenv("CONCORDE_SUD_SOCK");
    if (envSock != nullptr && *envSock != '\0') {
        return std::string(envSock);
    }
    const char* sockDir = std::getenv("CONCORDE_SOCKET_DIR");
    if (sockDir != nullptr && *sockDir != '\0') {
        return std::string(sockDir) + "/concorde_sud.sock";
    }
    return "/tmp/concorde_sud.sock";
}

int connectUnixSocket(const std::string& path, int timeoutMs = 1500) noexcept {
    sockaddr_un addr{};
    if (path.empty() || path.size() >= sizeof(addr.sun_path)) {
        return -1;
    }

    const int fd = ::socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) {
        return -1;
    }

    timeval tv{};
    tv.tv_sec = timeoutMs / 1000;
    tv.tv_usec = (timeoutMs % 1000) * 1000;
    (void)::setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));
    (void)::setsockopt(fd, SOL_SOCKET, SO_SNDTIMEO, &tv, sizeof(tv));

    addr.sun_family = AF_UNIX;
    std::memcpy(addr.sun_path, path.c_str(), path.size() + 1u);
    if (::connect(fd, reinterpret_cast<const sockaddr*>(&addr), sizeof(addr)) != 0) {
        ::close(fd);
        return -1;
    }
    return fd;
}

bool sendFrame(int fd, std::string_view payload) noexcept {
    if (fd < 0 || payload.size() > 1024u * 1024u) {
        return false;
    }
    const auto len = static_cast<uint32_t>(payload.size());
    const uint8_t hdr[4] = {
        static_cast<uint8_t>((len >> 24u) & 0xFFu),
        static_cast<uint8_t>((len >> 16u) & 0xFFu),
        static_cast<uint8_t>((len >> 8u) & 0xFFu),
        static_cast<uint8_t>(len & 0xFFu)
    };

    auto writeAll = [fd](const uint8_t* buf, size_t count) -> bool {
        size_t sent = 0;
        while (sent < count) {
            const ssize_t n = ::send(fd, buf + sent, count - sent, MSG_NOSIGNAL);
            if (n > 0) {
                sent += static_cast<size_t>(n);
            } else if (n < 0 && errno == EINTR) {
                continue;
            } else {
                return false;
            }
        }
        return true;
    };

    return writeAll(hdr, sizeof(hdr)) &&
           writeAll(reinterpret_cast<const uint8_t*>(payload.data()), payload.size());
}

bool recvFrame(int fd, std::string& outPayload) {
    uint8_t hdr[4]{};
    size_t got = 0;
    while (got < 4u) {
        const ssize_t n = ::recv(fd, hdr + got, 4u - got, 0);
        if (n > 0) {
            got += static_cast<size_t>(n);
        } else if (n < 0 && errno == EINTR) {
            continue;
        } else {
            return false;
        }
    }

    const uint32_t len = (static_cast<uint32_t>(hdr[0]) << 24u) |
                         (static_cast<uint32_t>(hdr[1]) << 16u) |
                         (static_cast<uint32_t>(hdr[2]) << 8u) |
                         static_cast<uint32_t>(hdr[3]);
    if (len > 1024u * 1024u) {
        return false;
    }

    outPayload.resize(len);
    size_t bodyGot = 0;
    while (bodyGot < len) {
        const ssize_t n = ::recv(fd, outPayload.data() + bodyGot, len - bodyGot, 0);
        if (n > 0) {
            bodyGot += static_cast<size_t>(n);
        } else if (n < 0 && errno == EINTR) {
            continue;
        } else {
            return false;
        }
    }
    return true;
}

bool queryFluidCloudPolicy(
    const std::string& reqId,
    uid_t callerUid,
    pid_t callerPid,
    const std::string& command,
    bool& outAllow
) {
    // SECURITY: Fail CLOSED whenever Fluid Cloud policy bridge is unreachable, fails, or times out.
    outAllow = false;
    const char* ctrlSock = std::getenv("CONCORDE_CTRL_SOCK");
    if (ctrlSock == nullptr || *ctrlSock == '\0') {
        return false;
    }

    const int ctrlFd = connectUnixSocket(ctrlSock, 1200);
    if (ctrlFd < 0) {
        return false;
    }

    const std::string requestJson =
        "{\"jsonrpc\":\"2.0\",\"id\":\"" + escapeJson(reqId) +
        "\",\"method\":\"root.request\",\"params\":{\"callerUid\":" +
        std::to_string(static_cast<unsigned int>(callerUid)) +
        ",\"callerPid\":" + std::to_string(static_cast<int>(callerPid)) +
        ",\"command\":\"" + escapeJson(command) + "\"}}";

    if (!sendFrame(ctrlFd, requestJson)) {
        ::close(ctrlFd);
        return false;
    }

    pollfd pfd{};
    pfd.fd = ctrlFd;
    pfd.events = POLLIN;
    const int pr = ::poll(&pfd, 1, 30000); // 30s approval window for user to tap Allow/Deny
    if (pr > 0 && (pfd.revents & POLLIN) != 0) {
        std::string reply;
        if (recvFrame(ctrlFd, reply)) {
            const std::string allowField = extractJsonField(reply, "allow");
            const std::string decisionField = extractJsonField(reply, "decision");
            const std::string verdictField = extractJsonField(reply, "verdict");
            const std::string stealthField = extractJsonField(reply, "stealthUnmount");
            ::close(ctrlFd);
            if (stealthField == "true" || allowField == "false" ||
                decisionField == "deny" || verdictField == "DENY") {
                outAllow = false;
                return true;
            }
            if (allowField == "true" || decisionField == "allow" ||
                verdictField == "ALLOW_ONCE" || verdictField == "ALLOW_ALWAYS") {
                outAllow = true;
                return true;
            }
            return false;
        }
    }

    ::close(ctrlFd);
    return false;
}

int runSudDaemon(const std::string& socketPath) {
    sockaddr_un addr{};
    if (socketPath.empty() || socketPath.size() >= sizeof(addr.sun_path)) {
        std::fprintf(stderr, "concorde-sud: invalid socket path: %s\n", socketPath.c_str());
        return 2;
    }

    struct sigaction sa{};
    sa.sa_handler = handleDaemonSignal;
    sigemptyset(&sa.sa_mask);
    sa.sa_flags = 0;
    ::sigaction(SIGTERM, &sa, nullptr);
    ::sigaction(SIGINT, &sa, nullptr);
    ::sigaction(SIGHUP, &sa, nullptr);
    std::signal(SIGPIPE, SIG_IGN);

    ::unlink(socketPath.c_str());
    const int listenFd = ::socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (listenFd < 0) {
        return 2;
    }

    addr.sun_family = AF_UNIX;
    std::memcpy(addr.sun_path, socketPath.c_str(), socketPath.size() + 1u);
    if (::bind(listenFd, reinterpret_cast<const sockaddr*>(&addr), sizeof(addr)) != 0) {
        ::close(listenFd);
        return 2;
    }
    ::chmod(socketPath.c_str(), 0660);

    if (::listen(listenFd, 16) != 0) {
        ::close(listenFd);
        ::unlink(socketPath.c_str());
        return 2;
    }

    const std::string stealthFlagFile = socketPath + ".stealth";
    bool stealthUnmounted = (::access(stealthFlagFile.c_str(), F_OK) == 0);
    SUD_LOGI("concorde-sud listening on %s (stealth=%d)", socketPath.c_str(), stealthUnmounted ? 1 : 0);

    while (gDaemonStop == 0) {
        pollfd pfd{};
        pfd.fd = listenFd;
        pfd.events = POLLIN;
        const int pr = ::poll(&pfd, 1, 1000);
        if (pr <= 0) {
            continue;
        }

        const int clientFd = ::accept(listenFd, nullptr, nullptr);
        if (clientFd < 0) {
            continue;
        }

        // Prevent a stalled or malicious client from hanging the single-threaded daemon forever.
        timeval clientTv{};
        clientTv.tv_sec = 5;
        clientTv.tv_usec = 0;
        (void)::setsockopt(clientFd, SOL_SOCKET, SO_RCVTIMEO, &clientTv, sizeof(clientTv));
        (void)::setsockopt(clientFd, SOL_SOCKET, SO_SNDTIMEO, &clientTv, sizeof(clientTv));

        uid_t peerUid = 0;
        pid_t peerPid = 0;
#if defined(SO_PEERCRED)
        ucred cred{};
        socklen_t credLen = sizeof(cred);
        if (::getsockopt(clientFd, SOL_SOCKET, SO_PEERCRED, &cred, &credLen) == 0) {
            peerUid = cred.uid;
            peerPid = cred.pid;
        }
#endif

        std::string reqPayload;
        if (recvFrame(clientFd, reqPayload)) {
            std::string reqId = extractJsonField(reqPayload, "id");
            if (reqId.empty()) reqId = extractJsonField(reqPayload, "messageId");
            if (reqId.empty()) reqId = extractJsonField(reqPayload, "requestId");
            std::string method = extractJsonField(reqPayload, "method");
            if (method.empty()) method = extractJsonField(reqPayload, "type");
            const std::string safeId = reqId.empty() ? "sud-0" : reqId;

            if (method == "root.stealth_unmount") {
                const std::string stealthArg = extractJsonField(reqPayload, "stealth");
                stealthUnmounted = (stealthArg != "false");
                if (stealthUnmounted) {
                    const int flagFd = ::open(stealthFlagFile.c_str(), O_WRONLY | O_CREAT | O_TRUNC, 0600);
                    if (flagFd >= 0) {
                        ::close(flagFd);
                    }
                } else {
                    ::unlink(stealthFlagFile.c_str());
                }

                const std::string resp =
                    "{\"jsonrpc\":\"2.0\",\"id\":\"" + escapeJson(safeId) +
                    "\",\"method\":\"root.decision\",\"result\":{\"status\":\"ok\",\"stealth\":" +
                    std::string(stealthUnmounted ? "true" : "false") + "}}";
                (void)sendFrame(clientFd, resp);
            } else if (method == "root.decision") {
                // Support shared-protocol IpcEnvelope root.decision (stealthUnmount update + ack)
                const std::string stealthArg = extractJsonField(reqPayload, "stealthUnmount");
                if (!stealthArg.empty()) {
                    stealthUnmounted = (stealthArg == "true");
                    if (stealthUnmounted) {
                        const int flagFd = ::open(stealthFlagFile.c_str(), O_WRONLY | O_CREAT | O_TRUNC, 0600);
                        if (flagFd >= 0) ::close(flagFd);
                    } else {
                        ::unlink(stealthFlagFile.c_str());
                    }
                }
                const std::string verdictArg = extractJsonField(reqPayload, "verdict");
                const std::string resp =
                    "{\"jsonrpc\":\"2.0\",\"id\":\"" + escapeJson(safeId) +
                    "\",\"method\":\"ack.response\",\"result\":{\"ok\":true,\"verdict\":\"" +
                    escapeJson(verdictArg.empty() ? "DENY" : verdictArg) +
                    "\",\"stealth\":" + std::string(stealthUnmounted ? "true" : "false") + "}}";
                (void)sendFrame(clientFd, resp);
            } else if (method == "root.request") {
                const std::string command = extractJsonField(reqPayload, "command");
                bool allow = false;
                std::string reason = "granted";

                if (stealthUnmounted || ::access(stealthFlagFile.c_str(), F_OK) == 0) {
                    allow = false;
                    reason = "stealth_unmount_active";
                } else {
                    (void)queryFluidCloudPolicy(safeId, peerUid, peerPid, command, allow);
                    if (!allow) {
                        reason = "denied_by_superuser_policy";
                    }
                }

                const std::string decisionJson =
                    "{\"jsonrpc\":\"2.0\",\"id\":\"" + escapeJson(safeId) +
                    "\",\"method\":\"root.decision\",\"result\":{\"allow\":" +
                    std::string(allow ? "true" : "false") +
                    ",\"decision\":\"" + std::string(allow ? "allow" : "deny") +
                    "\",\"reason\":\"" + escapeJson(reason) + "\"}}";
                (void)sendFrame(clientFd, decisionJson);
            }
        }

        ::close(clientFd);
    }

    ::close(listenFd);
    ::unlink(socketPath.c_str());
    return 0;
}

int triggerStealthUnmount(const std::string& socketPath) {
    const int fd = connectUnixSocket(socketPath, 1000);
    if (fd >= 0) {
        const std::string msg =
            "{\"jsonrpc\":\"2.0\",\"id\":\"stealth-1\",\"method\":\"root.stealth_unmount\","
            "\"params\":{\"stealth\":true}}";
        std::string reply;
        const bool ok = sendFrame(fd, msg) && recvFrame(fd, reply);
        ::close(fd);
        if (ok) {
            std::printf("%s\n", reply.c_str());
            return 0;
        }
    }

    // Offline persistence fallback so daemon starts in stealth-unmounted state
    const std::string stealthFlagFile = socketPath + ".stealth";
    const int flagFd = ::open(stealthFlagFile.c_str(), O_WRONLY | O_CREAT | O_TRUNC, 0600);
    if (flagFd >= 0) {
        ::close(flagFd);
        std::puts("{\"status\":\"stealth_persisted\",\"stealth\":true}");
        return 0;
    }

    std::fprintf(stderr, "concorde-sud: failed to enable stealth unmount on %s\n", socketPath.c_str());
    return 1;
}

std::string resolveGuestShell() {
    const char* rootfs = std::getenv("CONCORDE_ROOTFS");
    if (rootfs != nullptr && *rootfs != '\0') {
        const std::string guestSh = std::string(rootfs) + "/system/bin/sh";
        if (::access(guestSh.c_str(), X_OK) == 0) {
            return guestSh;
        }
    }
    if (::access("/system/bin/sh", X_OK) == 0) {
        return "/system/bin/sh";
    }
    return "/bin/sh";
}

int runSuClient(int argc, char* argv[]) {
    std::string command;
    std::string customShell;

    for (int i = 1; i < argc; ++i) {
        const std::string_view arg(argv[i]);
        if ((arg == "-c" || arg == "--command") && i + 1 < argc) {
            command = argv[++i];
        } else if ((arg == "-s" || arg == "--shell") && i + 1 < argc) {
            customShell = argv[++i];
        } else if (arg == "-" || arg == "-l" || arg == "--login" || arg == "root" || arg == "0") {
            continue;
        } else if (command.empty() && !arg.empty() && arg.front() != '-') {
            command = std::string(arg);
        }
    }

    const std::string sockPath = resolveDefaultSocketPath();
    const std::string stealthFlagFile = sockPath + ".stealth";
    if (::access(stealthFlagFile.c_str(), F_OK) == 0) {
        std::fprintf(stderr, "su: not found\n");
        return 127;
    }

    const int fd = connectUnixSocket(sockPath, 3000);
    if (fd < 0) {
        std::fprintf(stderr, "Permission denied (concorde-sud unreachable at %s)\n", sockPath.c_str());
        return 13;
    }

    const std::string reqId = "su-" + std::to_string(static_cast<int>(::getpid()));
    const std::string effectiveCmd = command.empty() ? "<interactive-shell>" : command;
    const std::string reqJson =
        "{\"jsonrpc\":\"2.0\",\"id\":\"" + escapeJson(reqId) +
        "\",\"method\":\"root.request\",\"params\":{\"callerUid\":" +
        std::to_string(static_cast<unsigned int>(::getuid())) +
        ",\"callerPid\":" + std::to_string(static_cast<int>(::getpid())) +
        ",\"command\":\"" + escapeJson(effectiveCmd) + "\"}}";

    std::string decisionJson;
    if (!sendFrame(fd, reqJson) || !recvFrame(fd, decisionJson)) {
        ::close(fd);
        std::fprintf(stderr, "Permission denied (concorde-sud IPC handshake failed)\n");
        return 13;
    }
    ::close(fd);

    const std::string allowField = extractJsonField(decisionJson, "allow");
    const std::string decisionField = extractJsonField(decisionJson, "decision");
    if (allowField != "true" && decisionField != "allow") {
        std::fprintf(stderr, "Permission denied (ConcordeSuperuser)\n");
        return 13;
    }

    // Transition into isolated guest container superuser environment
    ::setenv("USER", "root", 1);
    ::setenv("LOGNAME", "root", 1);
    ::setenv("CONCORDE_EFFECTIVE_UID", "0", 1);
    ::setenv("PS1", "concorde:/ # ", 1);

    const char* rootfs = std::getenv("CONCORDE_ROOTFS");
    if (rootfs != nullptr && *rootfs != '\0') {
        (void)::chdir(rootfs);
    }

    const std::string shellBin = customShell.empty() ? resolveGuestShell() : customShell;
    const pid_t child = ::fork();
    if (child < 0) {
        return 1;
    }

    if (child == 0) {
        std::string shArg0 = "sh";
        if (!command.empty()) {
            std::string flagC = "-c";
            std::array<char*, 4> shArgv = {shArg0.data(), flagC.data(), command.data(), nullptr};
            ::execv(shellBin.c_str(), shArgv.data());
        } else {
            std::array<char*, 2> shArgv = {shArg0.data(), nullptr};
            ::execv(shellBin.c_str(), shArgv.data());
        }
        ::_exit(127);
    }

    int wstatus = 0;
    while (::waitpid(child, &wstatus, 0) < 0 && errno == EINTR) {}
    if (WIFEXITED(wstatus)) {
        return WEXITSTATUS(wstatus);
    }
    if (WIFSIGNALED(wstatus)) {
        return 128 + WTERMSIG(wstatus);
    }
    return 1;
}

} // namespace

int main(int argc, char* argv[]) {
    if (argc >= 2) {
        const std::string_view mode(argv[1]);
        if (mode == "--version" || mode == "-v") {
            std::puts("ConcordeOS Isolated Guest Superuser Daemon (concorde-sud) 1.0.0");
            return 0;
        }
        if (mode == "--daemon") {
            const std::string sock = (argc >= 3) ? std::string(argv[2]) : resolveDefaultSocketPath();
            return runSudDaemon(sock);
        }
        if (mode == "--stealth-unmount") {
            const std::string sock = (argc >= 3) ? std::string(argv[2]) : resolveDefaultSocketPath();
            return triggerStealthUnmount(sock);
        }
    }

    return runSuClient(argc, argv);
}
