#include "concorde_binder.hpp"
#include "concorde_hwc.hpp"

#include <array>
#include <cctype>
#include <cerrno>
#include <chrono>
#include <csignal>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <sstream>
#include <string>
#include <string_view>
#include <unordered_map>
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

using namespace concorde::binder;
using concorde::hwc::ElfInspection;
using concorde::hwc::inspectElf64;
using concorde::hwc::readPropFromFile;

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
    return sendAllRaw(fd, hdr, sizeof(hdr)) &&
           sendAllRaw(fd, reinterpret_cast<const uint8_t*>(payload.data()), payload.size());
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

int inspectRootfsCommand(const std::string& rootfsDir) {
    const bool rootExists = isDirectory(rootfsDir);
    const bool hasSystem = rootExists && isDirectory(rootfsDir + "/system");
    const std::string propPath = rootfsDir + "/system/build.prop";
    const std::string androidVer = readPropFromFile(propPath, "ro.build.version.release");
    const std::string model = readPropFromFile(propPath, "ro.product.system.model");
    const std::string concordeVer = readPropFromFile(propPath, "ro.concorde.version");

    const std::array<const char*, 6> probeBins = {
        "/system/bin/init",
        "/system/bin/app_process64",
        "/system/bin/servicemanager",
        "/system/bin/surfaceflinger",
        "/system/lib64/libbinder.so",
        "/system/bin/sh",
    };

    std::string binsJson = "[";
    for (size_t i = 0u; i < probeBins.size(); ++i) {
        if (i > 0u) binsJson += ",";
        const ElfInspection e = inspectElf64(rootfsDir, probeBins[i]);
        binsJson += "{\"path\":\"" + escapeJson(e.relPath) +
                    "\",\"exists\":" + (e.exists ? "true" : "false") +
                    ",\"elf64Arm64\":" + (e.isElf64Arm64 ? "true" : "false") +
                    ",\"machine\":" + std::to_string(e.machine) +
                    ",\"sizeBytes\":" + std::to_string(e.sizeBytes) + "}";
    }
    binsJson += "]";

    std::printf(
        "{\"valid\":%s,\"rootfs\":\"%s\",\"androidRelease\":\"%s\",\"model\":\"%s\",\"concordeVersion\":\"%s\",\"binaries\":%s}\n",
        (rootExists && hasSystem) ? "true" : "false",
        escapeJson(rootfsDir).c_str(),
        escapeJson(androidVer).c_str(),
        escapeJson(model).c_str(),
        escapeJson(concordeVer).c_str(),
        binsJson.c_str()
    );
    return (rootExists && hasSystem) ? 0 : 2;
}

struct RcServiceDef {
    std::string              name;
    std::string              execPath;
    std::vector<std::string> args;
};

struct InitState {
    std::unordered_map<std::string, std::string> props;
    std::vector<RcServiceDef>                    rcServices;
};

void persistProps(const std::string& propsPath, const std::unordered_map<std::string, std::string>& props) {
    const std::string tmpPath = propsPath + ".tmp";
    const int fd = ::open(tmpPath.c_str(), O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    if (fd < 0) return;
    std::string body;
    body.reserve(props.size() * 40u);
    for (const auto& [k, v] : props) {
        body += k + "=" + v + "\n";
    }
    (void)sendAllRaw(fd, reinterpret_cast<const uint8_t*>(body.data()), body.size());
    ::close(fd);
    (void)::rename(tmpPath.c_str(), propsPath.c_str());
}

void parseInitRc(
    const std::string& rootfsDir,
    const std::string& initRcRelPath,
    InitState& state
) {
    std::string fullPath = initRcRelPath;
    if (!fullPath.empty() && fullPath.front() == '/') {
        fullPath = rootfsDir + fullPath;
    } else if (!isRegularFile(fullPath)) {
        fullPath = rootfsDir + "/" + initRcRelPath;
    }
    if (!isRegularFile(fullPath)) {
        const std::string alt = rootfsDir + "/system/etc/init/init.concorde.rc";
        if (isRegularFile(alt)) {
            fullPath = alt;
        }
    }

    std::ifstream in(fullPath);
    if (!in.is_open()) {
        return;
    }

    std::string line;
    std::string section;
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
        if (verb == "on") {
            std::getline(iss, section);
            continue;
        }
        if (verb == "service") {
            RcServiceDef svc{};
            if (iss >> svc.name >> svc.execPath) {
                std::string arg;
                while (iss >> arg) {
                    svc.args.push_back(std::move(arg));
                }
                state.rcServices.push_back(std::move(svc));
                section = "service";
            }
            continue;
        }
        if (section == "service") {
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
        } else if (verb == "setprop") {
            std::string key;
            std::string value;
            if (iss >> key >> value) {
                state.props[key] = value;
            }
        }
    }
}

void closeShmFdIfPresent() noexcept {
    const char* shmFdEnv = std::getenv("CONCORDE_FB_SHM_FD");
    if (shmFdEnv != nullptr && *shmFdEnv != '\0') {
        const int shmFd = std::atoi(shmFdEnv);
        if (shmFd >= 3) {
            ::close(shmFd);
        }
    }
}

pid_t spawnDaemon(
    const char* envBinVar,
    const std::string& arg0,
    const std::vector<std::string>& extraArgs,
    bool inheritShmFd
) noexcept {
    const char* binPath = std::getenv(envBinVar);
    if (binPath == nullptr || *binPath == '\0' || ::access(binPath, X_OK) != 0) {
        return -1;
    }

    const pid_t pid = ::fork();
    if (pid == 0) {
        if (!inheritShmFd) {
            closeShmFdIfPresent();
        }
        std::vector<std::string> storage;
        storage.reserve(extraArgs.size() + 1u);
        storage.push_back(arg0);
        for (const std::string& a : extraArgs) {
            storage.push_back(a);
        }
        std::vector<char*> argv;
        argv.reserve(storage.size() + 1u);
        for (std::string& s : storage) {
            argv.push_back(s.data());
        }
        argv.push_back(nullptr);
        ::execv(binPath, argv.data());
        ::_exit(127);
    }
    return pid;
}

void stopAndReapPid(pid_t pid) noexcept {
    if (pid <= 0) return;
    (void)::kill(pid, SIGTERM);
    int status = 0;
    for (int i = 0; i < 20; ++i) {
        const pid_t wr = ::waitpid(pid, &status, WNOHANG);
        if (wr == pid || (wr < 0 && errno == ECHILD)) {
            return;
        }
        ::usleep(50'000);
    }
    (void)::kill(pid, SIGKILL);
    for (int i = 0; i < 10; ++i) {
        const pid_t wr = ::waitpid(pid, &status, WNOHANG);
        if (wr == pid || (wr < 0 && errno == ECHILD)) {
            return;
        }
        ::usleep(25'000);
    }
}

struct ManagedDaemon {
    const char*              name;
    const char*              envBinVar;
    std::string              arg0;
    std::vector<std::string> args;
    bool                     inheritShmFd{false};
    pid_t                    pid{-1};
    int                      restarts{0};
    uint64_t                 nextRestartAtMs{0};
};

uint64_t steadyNowMs() noexcept {
    return static_cast<uint64_t>(
        std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now().time_since_epoch()
        ).count()
    );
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

    const std::string binderSockPath = socketDir + "/concorde_binder.sock";
    const std::string sudSockPath = socketDir + "/concorde_sud.sock";
    const std::string ctrlSockPath = socketDir + "/concorde_ctrl.sock";
    const std::string propsPath = socketDir + "/guest.props";

    InitState initState{};
    initState.props["sys.concorde.init.pid"] = std::to_string(static_cast<int>(::getpid()));
    initState.props["sys.concorde.runtime.phase"] = "1";
    initState.props["sys.concorde.binder.ready"] = "0";
    initState.props["sys.concorde.hwc.ready"] = "0";
    parseInitRc(rootfsDir, initRc, initState);
    persistProps(propsPath, initState.props);

    // Stage 1: Launch concorde-binderd (no fb shm) & concorde-sud (no fb shm)
    std::array<ManagedDaemon, 3> daemons = {{
        ManagedDaemon{"binder", "CONCORDE_BINDER_BIN", "libconcorde_binder.so", {"--daemon", binderSockPath}, false, -1, 0, 0},
        ManagedDaemon{"sud",    "CONCORDE_SUD_BIN",    "libconcorde_sud.so",    {"--daemon", sudSockPath},    false, -1, 0, 0},
        ManagedDaemon{"hwc",    "CONCORDE_HWC_BIN",    "libconcorde_hwc.so",    {"--daemon", rootfsDir, socketDir}, true, -1, 0, 0},
    }};

    daemons[0].pid = spawnDaemon(daemons[0].envBinVar, daemons[0].arg0, daemons[0].args, daemons[0].inheritShmFd);
    daemons[1].pid = spawnDaemon(daemons[1].envBinVar, daemons[1].arg0, daemons[1].args, daemons[1].inheritShmFd);

    if (daemons[0].pid > 0) initState.props["sys.concorde.binder.pid"] = std::to_string(static_cast<int>(daemons[0].pid));
    if (daemons[1].pid > 0) initState.props["sys.concorde.sud.pid"] = std::to_string(static_cast<int>(daemons[1].pid));

    // Wait up to 2s for concorde_binder.sock to come online before connecting & starting HWC
    int binderFd = -1;
    uint32_t binderSeq = 1u;
    if (daemons[0].pid > 0) {
        for (int attempt = 0; attempt < 40 && gStopRequested == 0; ++attempt) {
            binderFd = connectBinderSocket(binderSockPath, 200);
            if (binderFd >= 0) break;
            ::usleep(50'000);
        }
    }

    auto registerInitOnBinder = [&]() {
        if (binderFd < 0) return;
        std::vector<uint8_t> reg;
        appendString(reg, "concorde-init");
        (void)sendBinderFrameBlocking(binderFd, BinderOp::RegisterClient, binderSeq++, reg);
        BinderMessage discard{};
        (void)recvBinderFrameBlocking(binderFd, discard);

        std::vector<uint8_t> svc1;
        appendString(svc1, "concorde.init");
        appendString(svc1, "com.concorde.os.IConcordeInit");
        (void)sendBinderFrameBlocking(binderFd, BinderOp::AddService, binderSeq++, svc1);
        (void)recvBinderFrameBlocking(binderFd, discard);

        std::vector<uint8_t> svc2;
        appendString(svc2, "concorde.properties");
        appendString(svc2, "com.concorde.os.IGuestProperties");
        (void)sendBinderFrameBlocking(binderFd, BinderOp::AddService, binderSeq++, svc2);
        (void)recvBinderFrameBlocking(binderFd, discard);

        // Switch binderFd to non-blocking for multiplexed supervisor polling
        const int fl = ::fcntl(binderFd, F_GETFL, 0);
        if (fl >= 0) (void)::fcntl(binderFd, F_SETFL, fl | O_NONBLOCK);
        initState.props["sys.concorde.binder.ready"] = "1";
    };

    if (binderFd >= 0) {
        registerInitOnBinder();
        BOOT_LOGI("Registered concorde.init + concorde.properties on concorde-binderd");
    }

    // Stage 2: Launch virtual HWC / shared-framebuffer client (inherits CONCORDE_FB_SHM_FD)
    daemons[2].pid = spawnDaemon(daemons[2].envBinVar, daemons[2].arg0, daemons[2].args, daemons[2].inheritShmFd);
    if (daemons[2].pid > 0) {
        initState.props["sys.concorde.hwc.pid"] = std::to_string(static_cast<int>(daemons[2].pid));
        initState.props["sys.concorde.hwc.ready"] = "1";
    }
    initState.props["sys.boot_completed"] = "1";
    persistProps(propsPath, initState.props);

    int ctrlFd = connectUnixStream(ctrlSockPath);
    if (ctrlFd >= 0) {
        const std::string bootMsg =
            "{\"jsonrpc\":\"2.0\",\"id\":\"boot-1\",\"method\":\"guest.boot_completed\","
            "\"params\":{\"pid\":" + std::to_string(static_cast<int>(::getpid())) +
            ",\"binderPid\":" + std::to_string(static_cast<int>(daemons[0].pid)) +
            ",\"sudPid\":" + std::to_string(static_cast<int>(daemons[1].pid)) +
            ",\"hwcPid\":" + std::to_string(static_cast<int>(daemons[2].pid)) +
            ",\"binderReady\":" + std::string(binderFd >= 0 ? "true" : "false") +
            ",\"hwcReady\":" + std::string(daemons[2].pid > 0 ? "true" : "false") +
            ",\"rcServices\":" + std::to_string(initState.rcServices.size()) +
            ",\"props\":" + std::to_string(initState.props.size()) +
            ",\"rootfs\":\"" + escapeJson(rootfsDir) +
            "\",\"initRc\":\"" + escapeJson(initRc) + "\"}}";
        (void)sendLengthPrefixedFrame(ctrlFd, bootMsg);
    } else {
        BOOT_LOGW("Control socket %s not yet reachable; continuing supervisor loop", ctrlSockPath.c_str());
    }

    uint64_t seq = 1u;
    uint64_t lastHeartbeatMs = steadyNowMs();
    std::vector<uint8_t> binderRx;
    size_t binderRxOff = 0u;

    while (gStopRequested == 0) {
        // Reap any exited child daemons and apply bounded restart backoff
        int wstatus = 0;
        pid_t reaped = -1;
        while ((reaped = ::waitpid(-1, &wstatus, WNOHANG)) > 0) {
            for (ManagedDaemon& d : daemons) {
                if (d.pid == reaped) {
                    BOOT_LOGW("Daemon '%s' (pid=%d) exited (status=%d)", d.name, static_cast<int>(reaped), wstatus);
                    d.pid = -1;
                    if (gStopRequested == 0 && d.restarts < 3) {
                        ++d.restarts;
                        d.nextRestartAtMs = steadyNowMs() + static_cast<uint64_t>(d.restarts) * 1000u;
                    }
                    initState.props[std::string("sys.concorde.") + d.name + ".pid"] = "-1";
                    if (std::strcmp(d.name, "binder") == 0) initState.props["sys.concorde.binder.ready"] = "0";
                    if (std::strcmp(d.name, "hwc") == 0) initState.props["sys.concorde.hwc.ready"] = "0";
                    persistProps(propsPath, initState.props);
                }
            }
        }

        const uint64_t nowMs = steadyNowMs();
        for (ManagedDaemon& d : daemons) {
            if (d.pid <= 0 && d.nextRestartAtMs > 0u && nowMs >= d.nextRestartAtMs) {
                d.nextRestartAtMs = 0u;
                d.pid = spawnDaemon(d.envBinVar, d.arg0, d.args, d.inheritShmFd);
                if (d.pid > 0) {
                    initState.props[std::string("sys.concorde.") + d.name + ".pid"] = std::to_string(static_cast<int>(d.pid));
                    if (std::strcmp(d.name, "hwc") == 0) initState.props["sys.concorde.hwc.ready"] = "1";
                    persistProps(propsPath, initState.props);
                }
            }
        }

        if (ctrlFd < 0) {
            ctrlFd = connectUnixStream(ctrlSockPath);
        }
        if (binderFd < 0 && daemons[0].pid > 0) {
            binderFd = connectBinderSocket(binderSockPath, 100);
            if (binderFd >= 0) {
                registerInitOnBinder();
                persistProps(propsPath, initState.props);
            }
        }

        std::vector<pollfd> pfds;
        if (ctrlFd >= 0) pfds.push_back(pollfd{ctrlFd, POLLIN, 0});
        if (binderFd >= 0) pfds.push_back(pollfd{binderFd, POLLIN, 0});

        if (pfds.empty()) {
            ::usleep(250'000);
            continue;
        }

        const int pr = ::poll(pfds.data(), static_cast<nfds_t>(pfds.size()), 500);
        if (pr > 0) {
            for (const pollfd& p : pfds) {
                if ((p.revents & POLLIN) == 0) continue;
                if (p.fd == ctrlFd) {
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
                } else if (p.fd == binderFd) {
                    uint8_t chunk[4096];
                    while (true) {
                        const ssize_t n = ::recv(binderFd, chunk, sizeof(chunk), 0);
                        if (n > 0) {
                            binderRx.insert(binderRx.end(), chunk, chunk + n);
                        } else if (n == 0) {
                            ::close(binderFd);
                            binderFd = -1;
                            binderRx.clear();
                            binderRxOff = 0u;
                            break;
                        } else {
                            break;
                        }
                    }
                    while (binderFd >= 0 && binderRx.size() - binderRxOff >= 4u) {
                        size_t lenOff = binderRxOff;
                        uint32_t payloadLen = 0u;
                        if (!readU32(binderRx.data(), binderRx.size(), lenOff, payloadLen) ||
                            payloadLen < kBinderHeaderSize ||
                            payloadLen > kMaxBinderFrameSize) {
                            ::close(binderFd);
                            binderFd = -1;
                            binderRx.clear();
                            binderRxOff = 0u;
                            break;
                        }
                        if (binderRx.size() - binderRxOff < 4u + payloadLen) break;
                        BinderMessage msg{};
                        if (decodeBinderPayload(binderRx.data() + binderRxOff + 4u, payloadLen, msg) &&
                            msg.op == BinderOp::Transact) {
                            const std::string replyText = "init_ok:services=" + std::to_string(initState.rcServices.size());
                            std::vector<uint8_t> rbody;
                            appendU32(rbody, kBinderStatusOk);
                            appendString(rbody, replyText);
                            (void)sendBinderFrameBlocking(binderFd, BinderOp::TransactReply, msg.seq, rbody);
                        }
                        binderRxOff += 4u + payloadLen;
                        if (binderRxOff == binderRx.size()) {
                            binderRx.clear();
                            binderRxOff = 0u;
                        }
                    }
                }
            }
        } else if (pr < 0 && errno != EINTR) {
            if (ctrlFd >= 0) {
                ::close(ctrlFd);
                ctrlFd = -1;
            }
        }

        if (ctrlFd >= 0 && steadyNowMs() - lastHeartbeatMs >= 2000u) {
            lastHeartbeatMs = steadyNowMs();
            const std::string hb =
                "{\"jsonrpc\":\"2.0\",\"id\":\"hb-" + std::to_string(seq++) +
                "\",\"method\":\"guest.heartbeat\",\"params\":{\"pid\":" +
                std::to_string(static_cast<int>(::getpid())) +
                ",\"binderPid\":" + std::to_string(static_cast<int>(daemons[0].pid)) +
                ",\"sudPid\":" + std::to_string(static_cast<int>(daemons[1].pid)) +
                ",\"hwcPid\":" + std::to_string(static_cast<int>(daemons[2].pid)) + "}}";
            if (!sendLengthPrefixedFrame(ctrlFd, hb)) {
                ::close(ctrlFd);
                ctrlFd = -1;
            }
        }
    }

    if (binderFd >= 0) ::close(binderFd);
    if (ctrlFd >= 0) ::close(ctrlFd);

    // Stop HWC -> SUD -> Binder in reverse dependency order
    for (int i = 2; i >= 0; --i) {
        stopAndReapPid(daemons[static_cast<size_t>(i)].pid);
    }

    BOOT_LOGI("Concorde bootstrapper exiting cleanly");
    return 0;
}

} // namespace

int main(int argc, char* argv[]) {
    if (argc >= 2) {
        const std::string_view cmd(argv[1]);
        if (cmd == "--version" || cmd == "-v") {
            std::puts("ConcordeOS Userspace Init & Container Bootstrapper 2.0.0 (OxygenOS 16 Edition)");
            return 0;
        }
        if (cmd == "--verify-rootfs" && argc >= 3) {
            return verifyRootfsCommand(argv[2]);
        }
        if (cmd == "--inspect-rootfs" && argc >= 3) {
            return inspectRootfsCommand(argv[2]);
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
        "  libconcorde_bootstrap.so --inspect-rootfs <rootfsDir>\n"
        "  libconcorde_bootstrap.so --boot <rootfsDir> <socketDir> <initRc>\n"
    );
    return 1;
}
