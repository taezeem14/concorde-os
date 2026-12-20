#include <array>
#include <cctype>
#include <cerrno>
#include <csignal>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <sstream>
#include <string>
#include <string_view>
#include <vector>

#include <fcntl.h>
#include <poll.h>
#include <sched.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/un.h>
#include <sys/wait.h>
#include <unistd.h>

#if defined(__ANDROID__)
#include <android/log.h>
#define BOOT_LOGI(fmt, ...) __android_log_print(ANDROID_LOG_INFO, "ConcordeBootstrap", fmt __VA_OPT__(,) __VA_ARGS__)
#define BOOT_LOGW(fmt, ...) __android_log_print(ANDROID_LOG_WARN, "ConcordeBootstrap", fmt __VA_OPT__(,) __VA_ARGS__)
#else
#define BOOT_LOGI(fmt, ...) do { if (false) { std::fprintf(stderr, fmt __VA_OPT__(,) __VA_ARGS__); } } while (false)
#define BOOT_LOGW(fmt, ...) do { if (false) { std::fprintf(stderr, fmt __VA_OPT__(,) __VA_ARGS__); } } while (false)
#endif

#ifndef MSG_NOSIGNAL
#define MSG_NOSIGNAL 0
#endif

namespace {

volatile std::sig_atomic_t gStopRequested = 0;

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

bool isDirectory(const std::string& path) noexcept {
    struct stat st{};
    return ::stat(path.c_str(), &st) == 0 && S_ISDIR(st.st_mode);
}

bool isRegularFile(const std::string& path) noexcept {
    struct stat st{};
    return ::stat(path.c_str(), &st) == 0 && S_ISREG(st.st_mode);
}

void ensureDirectory(const std::string& path, mode_t mode = 0755) noexcept {
    if (!isDirectory(path)) {
        (void)::mkdir(path.c_str(), mode);
    }
}

int connectUnixStream(const std::string& sockPath) noexcept {
    sockaddr_un addr{};
    if (sockPath.empty() || sockPath.size() >= sizeof(addr.sun_path)) {
        return -1;
    }
    const int fd = ::socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    if (fd < 0) {
        return -1;
    }
    addr.sun_family = AF_UNIX;
    std::memcpy(addr.sun_path, sockPath.c_str(), sockPath.size() + 1u);
    if (::connect(fd, reinterpret_cast<const sockaddr*>(&addr), sizeof(addr)) != 0) {
        ::close(fd);
        return -1;
    }
    return fd;
}

bool sendLengthPrefixedFrame(int fd, std::string_view payload) noexcept {
    if (fd < 0 || payload.size() > 4u * 1024u * 1024u) {
        return false;
    }
    const auto len = static_cast<uint32_t>(payload.size());
    const uint8_t hdr[4] = {
        static_cast<uint8_t>((len >> 24u) & 0xFFu),
        static_cast<uint8_t>((len >> 16u) & 0xFFu),
        static_cast<uint8_t>((len >> 8u) & 0xFFu),
        static_cast<uint8_t>(len & 0xFFu)
    };

    auto writeAll = [fd](const uint8_t* ptr, size_t count) -> bool {
        size_t sent = 0;
        while (sent < count) {
            const ssize_t n = ::send(fd, ptr + sent, count - sent, MSG_NOSIGNAL);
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

bool recvLengthPrefixedFrame(int fd, std::string& outPayload) {
    uint8_t hdr[4]{};
    size_t got = 0;
    while (got < 4u) {
        const ssize_t n = ::recv(fd, hdr + got, 4u - got, 0);
        if (n > 0) {
            got += static_cast<size_t>(n);
        } else if (n < 0 && errno == EINTR) {
            if (gStopRequested != 0) return false;
            continue;
        } else {
            return false;
        }
    }

    const uint32_t len = (static_cast<uint32_t>(hdr[0]) << 24u) |
                         (static_cast<uint32_t>(hdr[1]) << 16u) |
                         (static_cast<uint32_t>(hdr[2]) << 8u) |
                         static_cast<uint32_t>(hdr[3]);
    if (len == 0u || len > 4u * 1024u * 1024u) {
        return false;
    }

    outPayload.resize(len);
    size_t bodyGot = 0;
    while (bodyGot < len) {
        const ssize_t n = ::recv(fd, outPayload.data() + bodyGot, len - bodyGot, 0);
        if (n > 0) {
            bodyGot += static_cast<size_t>(n);
        } else if (n < 0 && errno == EINTR) {
            if (gStopRequested != 0) return false;
            continue;
        } else {
            return false;
        }
    }
    return true;
}

int verifyRootfsCommand(const std::string& rootfsDir) {
    const bool rootExists = isDirectory(rootfsDir);
    const bool hasSystem = rootExists && isDirectory(rootfsDir + "/system");
    const bool hasBuildProp = hasSystem && isRegularFile(rootfsDir + "/system/build.prop");
    const bool hasInitRc = rootExists &&
        (isRegularFile(rootfsDir + "/init.concorde.rc") ||
         isRegularFile(rootfsDir + "/system/etc/init/init.concorde.rc"));
    const bool valid = rootExists && hasSystem;

    std::printf(
        "{\"valid\":%s,\"rootfs\":\"%s\",\"hasSystem\":%s,\"hasBuildProp\":%s,\"hasInitRc\":%s}\n",
        valid ? "true" : "false",
        escapeJson(rootfsDir).c_str(),
        hasSystem ? "true" : "false",
        hasBuildProp ? "true" : "false",
        hasInitRc ? "true" : "false"
    );
    return valid ? 0 : 2;
}

void applyInitRcDirectives(const std::string& rootfsDir, const std::string& initRcRelPath) {
    std::string fullPath = initRcRelPath;
    if (!fullPath.empty() && fullPath.front() == '/') {
        fullPath = rootfsDir + fullPath;
    } else if (!isRegularFile(fullPath)) {
        fullPath = rootfsDir + "/" + initRcRelPath;
    }

    std::ifstream in(fullPath);
    if (!in.is_open()) {
        return;
    }

    std::string line;
    while (std::getline(in, line)) {
        const size_t hashPos = line.find('#');
        if (hashPos != std::string::npos) {
            line.erase(hashPos);
        }
        std::istringstream iss(line);
        std::string verb;
        if (!(iss >> verb)) {
            continue;
        }
        if (verb == "export") {
            std::string key;
            std::string value;
            if (iss >> key >> value) {
                ::setenv(key.c_str(), value.c_str(), 1);
            }
        } else if (verb == "mkdir") {
            std::string targetDir;
            if (iss >> targetDir && !targetDir.empty() &&
                targetDir.front() == '/' &&
                targetDir.find("..") == std::string::npos) {
                ensureDirectory(rootfsDir + targetDir, 0755);
            }
        }
    }
}

pid_t launchSudDaemonIfAvailable(const std::string& socketDir) noexcept {
    const char* sudBin = std::getenv("CONCORDE_SUD_BIN");
    if (sudBin == nullptr || *sudBin == '\0' || ::access(sudBin, X_OK) != 0) {
        return -1;
    }

    const std::string sudSock = socketDir + "/concorde_sud.sock";
    const pid_t pid = ::fork();
    if (pid == 0) {
        // Ensure shared framebuffer fd is never leaked into concorde-sud
        const char* shmFdEnv = std::getenv("CONCORDE_FB_SHM_FD");
        if (shmFdEnv != nullptr && *shmFdEnv != '\0') {
            const int shmFd = std::atoi(shmFdEnv);
            if (shmFd >= 3) {
                ::close(shmFd);
            }
        }
        std::string arg0 = "libconcorde_sud.so";
        std::string arg1 = "--daemon";
        std::string arg2 = sudSock;
        std::array<char*, 4> argv = {arg0.data(), arg1.data(), arg2.data(), nullptr};
        ::execv(sudBin, argv.data());
        ::_exit(127);
    }
    return pid;
}

int bootContainerLoop(
    const std::string& rootfsDir,
    const std::string& socketDir,
    const std::string& initRc
) {
    if (!isDirectory(rootfsDir)) {
        std::fprintf(stderr, "concorde_bootstrap: invalid rootfs directory: %s\n", rootfsDir.c_str());
        return 2;
    }

    struct sigaction sa{};
    sa.sa_handler = handleStopSignal;
    sigemptyset(&sa.sa_mask);
    sa.sa_flags = 0;
    ::sigaction(SIGTERM, &sa, nullptr);
    ::sigaction(SIGINT, &sa, nullptr);
    ::sigaction(SIGHUP, &sa, nullptr);
    std::signal(SIGPIPE, SIG_IGN);

    // Prepare isolated container directory hierarchy & runtime environment
    ensureDirectory(rootfsDir + "/data", 0755);
    ensureDirectory(rootfsDir + "/data/local", 0755);
    ensureDirectory(rootfsDir + "/data/local/tmp", 0771);
    ensureDirectory(rootfsDir + "/tmp", 0777);
    ensureDirectory(rootfsDir + "/sdcard", 0755);
    ensureDirectory(rootfsDir + "/sdcard/ConcordeShare", 0755);
    ensureDirectory(socketDir, 0700);

    ::setenv("CONCORDE_CONTAINER", "1", 1);
    ::setenv("CONCORDE_ROOTFS", rootfsDir.c_str(), 1);
    ::setenv("CONCORDE_SOCKET_DIR", socketDir.c_str(), 1);
    ::setenv("ANDROID_ROOT", (rootfsDir + "/system").c_str(), 1);
    ::setenv("ANDROID_DATA", (rootfsDir + "/data").c_str(), 1);
    ::setenv("TMPDIR", (rootfsDir + "/tmp").c_str(), 1);

    // Opportunistic namespace isolation only when privileged or explicitly opted in.
    // On stock unprivileged Android 9-16 builds, Zygote's seccomp-bpf filter can kill
    // processes calling unshare(CLONE_NEWUSER | CLONE_NEWNS) directly with SIGSYS.
#if defined(CLONE_NEWUSER) && defined(CLONE_NEWNS)
    const char* unshareOptIn = std::getenv("CONCORDE_ENABLE_UNSHARE");
    const bool tryUnshare = (::geteuid() == 0) || (unshareOptIn != nullptr && std::strcmp(unshareOptIn, "1") == 0);
    if (tryUnshare) {
        const uid_t hostUid = ::getuid();
        const gid_t hostGid = ::getgid();
        if (::unshare(CLONE_NEWUSER | CLONE_NEWNS) == 0) {
            auto writeProcText = [](const char* path, const std::string& value) {
                const int pfd = ::open(path, O_WRONLY | O_CLOEXEC);
                if (pfd >= 0) {
                    const ssize_t ignored = ::write(pfd, value.data(), value.size());
                    (void)ignored;
                    ::close(pfd);
                }
            };
            writeProcText("/proc/self/setgroups", "deny");
            writeProcText("/proc/self/uid_map", "0 " + std::to_string(static_cast<unsigned int>(hostUid)) + " 1\n");
            writeProcText("/proc/self/gid_map", "0 " + std::to_string(static_cast<unsigned int>(hostGid)) + " 1\n");
            BOOT_LOGI("Entered isolated user+mount namespace for rootfs=%s", rootfsDir.c_str());
        }
    }
#endif
    (void)::chdir(rootfsDir.c_str());

    applyInitRcDirectives(rootfsDir, initRc);

    const pid_t sudPid = launchSudDaemonIfAvailable(socketDir);
    const std::string ctrlSockPath = socketDir + "/concorde_ctrl.sock";
    int ctrlFd = connectUnixStream(ctrlSockPath);

    if (ctrlFd >= 0) {
        const std::string bootMsg =
            "{\"jsonrpc\":\"2.0\",\"id\":\"boot-1\",\"method\":\"guest.boot_completed\","
            "\"params\":{\"pid\":" + std::to_string(static_cast<int>(::getpid())) +
            ",\"rootfs\":\"" + escapeJson(rootfsDir) +
            "\",\"initRc\":\"" + escapeJson(initRc) + "\"}}";
        (void)sendLengthPrefixedFrame(ctrlFd, bootMsg);
    } else {
        BOOT_LOGW("Control socket %s not yet reachable; continuing supervisor loop", ctrlSockPath.c_str());
    }

    uint64_t seq = 1u;
    while (gStopRequested == 0) {
        // Reap any exited children without blocking
        int wstatus = 0;
        while (::waitpid(-1, &wstatus, WNOHANG) > 0) {}

        if (ctrlFd < 0) {
            ctrlFd = connectUnixStream(ctrlSockPath);
        }

        if (ctrlFd >= 0) {
            pollfd pfd{};
            pfd.fd = ctrlFd;
            pfd.events = POLLIN;
            const int pr = ::poll(&pfd, 1, 2000);
            if (pr > 0 && (pfd.revents & POLLIN) != 0) {
                std::string inbound;
                if (!recvLengthPrefixedFrame(ctrlFd, inbound)) {
                    ::close(ctrlFd);
                    ctrlFd = -1;
                } else {
                    const std::string method = extractJsonField(inbound, "method");
                    const std::string reqId = extractJsonField(inbound, "id");
                    if (method == "guest.shutdown") {
                        if (!reqId.empty()) {
                            const std::string ack =
                                "{\"jsonrpc\":\"2.0\",\"id\":\"" + escapeJson(reqId) +
                                "\",\"result\":{\"status\":\"shutting_down\"}}";
                            (void)sendLengthPrefixedFrame(ctrlFd, ack);
                        }
                        gStopRequested = 1;
                        break;
                    }
                    if (!method.empty() && !reqId.empty()) {
                        const std::string ack =
                            "{\"jsonrpc\":\"2.0\",\"id\":\"" + escapeJson(reqId) +
                            "\",\"result\":{\"status\":\"applied\",\"method\":\"" + escapeJson(method) + "\"}}";
                        (void)sendLengthPrefixedFrame(ctrlFd, ack);
                    }
                }
            } else if (pr == 0) {
                const std::string hb =
                    "{\"jsonrpc\":\"2.0\",\"id\":\"hb-" + std::to_string(seq++) +
                    "\",\"method\":\"guest.heartbeat\",\"params\":{\"pid\":" +
                    std::to_string(static_cast<int>(::getpid())) + "}}";
                if (!sendLengthPrefixedFrame(ctrlFd, hb)) {
                    ::close(ctrlFd);
                    ctrlFd = -1;
                }
            } else if (pr < 0 && errno != EINTR) {
                ::close(ctrlFd);
                ctrlFd = -1;
            }
        } else {
            ::usleep(500'000);
        }
    }

    if (ctrlFd >= 0) {
        ::close(ctrlFd);
    }

    if (sudPid > 0) {
        (void)::kill(sudPid, SIGTERM);
        int sudStatus = 0;
        bool sudReaped = false;
        for (int i = 0; i < 20; ++i) {
            const pid_t wr = ::waitpid(sudPid, &sudStatus, WNOHANG);
            if (wr == sudPid || (wr < 0 && errno == ECHILD)) {
                sudReaped = true;
                break;
            }
            ::usleep(50'000);
        }
        if (!sudReaped) {
            (void)::kill(sudPid, SIGKILL);
            for (int i = 0; i < 10; ++i) {
                const pid_t wr = ::waitpid(sudPid, &sudStatus, WNOHANG);
                if (wr == sudPid || (wr < 0 && errno == ECHILD)) {
                    break;
                }
                ::usleep(25'000);
            }
        }
    }

    BOOT_LOGI("Concorde bootstrapper exiting cleanly");
    return 0;
}

} // namespace

int main(int argc, char* argv[]) {
    if (argc >= 2) {
        const std::string_view cmd(argv[1]);
        if (cmd == "--version" || cmd == "-v") {
            std::puts("ConcordeOS W^X Container Bootstrapper 1.0.0 (OxygenOS 16 Edition)");
            return 0;
        }
        if (cmd == "--verify-rootfs" && argc >= 3) {
            return verifyRootfsCommand(argv[2]);
        }
        if (cmd == "--boot" && argc >= 5) {
            return bootContainerLoop(argv[2], argv[3], argv[4]);
        }
    }

    std::fprintf(
        stderr,
        "Usage:\n"
        "  libconcorde_bootstrap.so --version\n"
        "  libconcorde_bootstrap.so --verify-rootfs <rootfsDir>\n"
        "  libconcorde_bootstrap.so --boot <rootfsDir> <socketDir> <initRc>\n"
    );
    return 1;
}
