#include "concorde_engine.hpp"

#include <algorithm>
#include <array>
#include <cerrno>
#include <cmath>
#include <csignal>
#include <cstdio>
#include <cstdlib>
#include <cstring>

#include <fcntl.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>

namespace concorde::engine {

namespace {

[[nodiscard]] double sanitizeFinite(double value, double fallback = 0.0) noexcept {
    return std::isfinite(value) ? value : fallback;
}

bool ensureDirExists(const std::string& path, mode_t mode = 0755) noexcept {
    struct stat st{};
    if (::stat(path.c_str(), &st) == 0) {
        return S_ISDIR(st.st_mode);
    }
    if (::mkdir(path.c_str(), mode) == 0 || errno == EEXIST) {
        return ::stat(path.c_str(), &st) == 0 && S_ISDIR(st.st_mode);
    }
    return false;
}

int createCloexecPipe(int pipeFds[2]) noexcept {
#if defined(__linux__) || defined(__ANDROID__)
    if (::pipe2(pipeFds, O_CLOEXEC) == 0) {
        return 0;
    }
#endif
    if (::pipe(pipeFds) != 0) {
        return -1;
    }
    ::fcntl(pipeFds[0], F_SETFD, FD_CLOEXEC);
    ::fcntl(pipeFds[1], F_SETFD, FD_CLOEXEC);
    return 0;
}

} // namespace

std::string TrinityMetricsSnapshot::toJson(std::string_view vmId) const {
    char numBuf[256]{};
    std::snprintf(
        numBuf,
        sizeof(numBuf),
        "\"cpuPercent\":%.2f,\"usedRamMb\":%u,\"allocatedRamMb\":%u,"
        "\"fps\":%.2f,\"frameTimeMs\":%.2f,\"thermalCelsius\":%.1f,"
        "\"uptimeMs\":%llu,\"renderedFrames\":%llu,\"guestPid\":%d,\"guestFramebufferAttached\":%s",
        sanitizeFinite(cpuPercent, 0.0),
        usedRamMb,
        allocatedRamMb,
        sanitizeFinite(fps, 0.0),
        sanitizeFinite(frameTimeMs, 0.0),
        sanitizeFinite(thermalCelsius, 36.0),
        static_cast<unsigned long long>(uptimeMs),
        static_cast<unsigned long long>(renderedFrames),
        guestPid,
        guestFramebufferAttached ? "true" : "false"
    );

    std::string json;
    json.reserve(384u);
    json += "{\"vmId\":\"";
    json += jsonEscape(vmId);
    json += "\",\"state\":\"";
    json += lifecycleStateToString(state);
    json += "\",";
    json += numBuf;
    json += "}";
    return json;
}

ContainerSupervisor& ContainerSupervisor::instance() {
    static ContainerSupervisor supervisor;
    return supervisor;
}

ContainerSupervisor::~ContainerSupervisor() {
    shutdownAll();
}

bool ContainerSupervisor::containsUnsafePathTraversal(std::string_view path) noexcept {
    if (path.empty() || path.front() != '/') {
        return true;
    }
    size_t pos = 0;
    while (pos < path.size()) {
        const size_t slash = path.find('/', pos);
        const std::string_view segment = (slash == std::string_view::npos)
            ? path.substr(pos)
            : path.substr(pos, slash - pos);
        if (segment == "..") {
            return true;
        }
        if (slash == std::string_view::npos) {
            break;
        }
        pos = slash + 1u;
    }
    return false;
}

bool ContainerSupervisor::validateAndPrepareRootfs(const std::string& rootfsDir) {
    struct stat st{};
    if (::stat(rootfsDir.c_str(), &st) != 0 || !S_ISDIR(st.st_mode)) {
        return false;
    }

    // Require at least one real guest rootfs marker BEFORE creating mountpoint stubs.
    struct stat markerSt{};
    const bool hasBuildProp =
        ::stat((rootfsDir + "/system/build.prop").c_str(), &markerSt) == 0 && S_ISREG(markerSt.st_mode);
    const bool hasGuestSh =
        ::stat((rootfsDir + "/system/bin/sh").c_str(), &markerSt) == 0 &&
        (S_ISREG(markerSt.st_mode) || S_ISLNK(markerSt.st_mode));
    const bool hasInitRc =
        (::stat((rootfsDir + "/system/etc/init/init.concorde.rc").c_str(), &markerSt) == 0 && S_ISREG(markerSt.st_mode)) ||
        (::stat((rootfsDir + "/init.concorde.rc").c_str(), &markerSt) == 0 && S_ISREG(markerSt.st_mode));
    if (!hasBuildProp && !hasGuestSh && !hasInitRc) {
        return false;
    }

    static constexpr std::array<const char*, 7> kMountDirs = {
        "/system",
        "/data",
        "/tmp",
        "/dev",
        "/proc",
        "/sdcard",
        "/sdcard/ConcordeShare"
    };
    for (const char* sub : kMountDirs) {
        (void)ensureDirExists(rootfsDir + sub, 0755);
    }
    return true;
}

std::shared_ptr<VmRuntimeContext> ContainerSupervisor::findContext(const std::string& vmId) const {
    std::shared_lock<std::shared_mutex> lock(registryMutex_);
    auto it = vms_.find(vmId);
    return (it != vms_.end()) ? it->second : nullptr;
}

void ContainerSupervisor::refreshChildLivenessLocked(VmRuntimeContext& ctx, bool& outExited) noexcept {
    outExited = false;
    if (ctx.guestPid <= 0) {
        return;
    }

    int wstatus = 0;
    const pid_t result = ::waitpid(ctx.guestPid, &wstatus, WNOHANG);
    if (result == ctx.guestPid || (result < 0 && errno == ECHILD)) {
        const bool cleanStop = (ctx.state == VmLifecycleState::Stopping) ||
                               (result == ctx.guestPid && WIFEXITED(wstatus) && WEXITSTATUS(wstatus) == 0);
        CONCORDE_LOGI(
            "Guest VM %s (pid=%d) exited (clean=%d)",
            ctx.vmId.c_str(),
            static_cast<int>(ctx.guestPid),
            cleanStop ? 1 : 0
        );
        ctx.guestPid = -1;
        ctx.cpuSample = CpuSampleState{};
        ctx.state = cleanStop ? VmLifecycleState::Stopped : VmLifecycleState::Crashed;
        outExited = true;
    }
}

EngineStatus ContainerSupervisor::initContainer(
    const std::string& vmId,
    const std::string& rootfsDir,
    const std::string& nativeLibDir,
    const std::string& socketDir,
    int32_t ramLimitMb
) {
    if (vmId.empty() || ramLimitMb < 128 || ramLimitMb > 65536 ||
        containsUnsafePathTraversal(rootfsDir) ||
        containsUnsafePathTraversal(nativeLibDir) ||
        containsUnsafePathTraversal(socketDir)) {
        CONCORDE_LOGE("initContainer rejected invalid parameters for vmId=%s", vmId.c_str());
        return EngineStatus::InvalidArgument;
    }

    if (!validateAndPrepareRootfs(rootfsDir)) {
        CONCORDE_LOGE("Rootfs validation failed for %s", rootfsDir.c_str());
        return EngineStatus::RootfsInvalid;
    }

    // Discover Android 9-16 W^X compliant PIE shims extracted into applicationInfo.nativeLibraryDir
    const std::string bootstrapPath = nativeLibDir + "/libconcorde_bootstrap.so";
    const std::string sudPath = nativeLibDir + "/libconcorde_sud.so";
    const std::string binderPath = nativeLibDir + "/libconcorde_binder.so";
    const std::string hwcPath = nativeLibDir + "/libconcorde_hwc.so";
    if (::access(bootstrapPath.c_str(), X_OK) != 0) {
        CONCORDE_LOGE("W^X bootstrap shim missing or non-executable: %s (errno=%d)", bootstrapPath.c_str(), errno);
        return EngineStatus::ShimMissing;
    }

    if (!ensureDirExists(socketDir, 0700)) {
        CONCORDE_LOGE("Failed to prepare socketDir: %s", socketDir.c_str());
        return EngineStatus::SocketBindFailed;
    }

    // Serialize initContainer() so concurrent calls for the same vmId cannot race on sockets.
    std::lock_guard<std::mutex> initLock(initMutex_);

    // Cleanly tear down previous VM instance context OUTSIDE ctx->stateMutex to prevent AB-BA deadlock
    // with ipcBridge's ioThread_ ctrlHandler_ locking locked->stateMutex.
    std::shared_ptr<VmRuntimeContext> previousCtx;
    {
        std::unique_lock<std::shared_mutex> regLock(registryMutex_);
        auto it = vms_.find(vmId);
        if (it != vms_.end()) {
            previousCtx = it->second;
            vms_.erase(it);
        }
    }
    if (previousCtx) {
        (void)stopGuestContext(previousCtx, true);
        if (previousCtx->ipcBridge) {
            previousCtx->ipcBridge->stop();
        }
        if (previousCtx->compositor) {
            previousCtx->compositor->shutdown();
        }
    }

    auto ctx = std::make_shared<VmRuntimeContext>();
    ctx->vmId = vmId;
    ctx->rootfsDir = rootfsDir;
    ctx->nativeLibDir = nativeLibDir;
    ctx->socketDir = socketDir;
    ctx->bootstrapBinPath = bootstrapPath;
    ctx->sudBinPath = (::access(sudPath.c_str(), X_OK) == 0) ? sudPath : "";
    ctx->binderBinPath = (::access(binderPath.c_str(), X_OK) == 0) ? binderPath : "";
    ctx->hwcBinPath = (::access(hwcPath.c_str(), X_OK) == 0) ? hwcPath : "";
    ctx->ramLimitMb = static_cast<uint32_t>(ramLimitMb);
    ctx->compositor = std::make_unique<SurfaceCompositor>();
    ctx->ipcBridge = std::make_unique<IpcBridge>();

    const EngineStatus shmStatus = ctx->compositor->configureSharedMemory(1080u, 2400u, socketDir);
    if (shmStatus != EngineStatus::Ok) {
        return shmStatus;
    }

    const EngineStatus ipcStatus = ctx->ipcBridge->start(vmId, socketDir);
    if (ipcStatus != EngineStatus::Ok) {
        ctx->compositor->shutdown();
        return ipcStatus;
    }

    std::weak_ptr<VmRuntimeContext> weakCtx = ctx;
    ctx->ipcBridge->setControlMessageHandler([weakCtx](const std::string& payload) {
        auto locked = weakCtx.lock();
        if (!locked) {
            return;
        }
        const std::string method = extractJsonStringField(payload, "method");
        if (method == "guest.boot_completed") {
            std::lock_guard<std::mutex> stateLock(locked->stateMutex);
            if (locked->guestPid > 0) {
                locked->state = VmLifecycleState::Running;
            }
        } else if (method == "trinity.set_mode") {
            const std::string mode = extractJsonStringField(payload, "mode");
            if (!mode.empty()) {
                std::lock_guard<std::mutex> stateLock(locked->stateMutex);
                locked->trinityMode = mode;
            }
        }
    });

    ctx->state = VmLifecycleState::Configured;

    {
        std::unique_lock<std::shared_mutex> regLock(registryMutex_);
        vms_[vmId] = std::move(ctx);
    }

    CONCORDE_LOGI(
        "Container %s initialized (rootfs=%s, ram=%d MB)",
        vmId.c_str(),
        rootfsDir.c_str(),
        static_cast<int>(ramLimitMb)
    );
    return EngineStatus::Ok;
}

EngineStatus ContainerSupervisor::startGuest(
    const std::string& vmId,
    const std::string& initPath,
    const std::vector<std::string>& envVars
) {
    auto ctx = findContext(vmId);
    if (!ctx) {
        return EngineStatus::NotFound;
    }

    std::lock_guard<std::mutex> procLock(ctx->processLifecycleMutex);
    {
        bool exited = false;
        std::lock_guard<std::mutex> lock(ctx->stateMutex);
        refreshChildLivenessLocked(*ctx, exited);
        if (exited && ctx->compositor) {
            ctx->compositor->resetGuestFramebuffer();
        }
        if (ctx->guestPid > 0 &&
            (ctx->state == VmLifecycleState::Running || ctx->state == VmLifecycleState::Booting)) {
            return EngineStatus::AlreadyRunning;
        }
    }

    if (::access(ctx->bootstrapBinPath.c_str(), X_OK) != 0) {
        return EngineStatus::ShimMissing;
    }

    const std::string effectiveInit = initPath.empty() ? "/init.concorde.rc" : initPath;
    const std::string consoleLogPath = ctx->socketDir + "/guest_console.log";
    const int shmFd = ctx->compositor ? ctx->compositor->sharedMemoryFd() : -1;
    const std::string shmPath = ctx->compositor ? ctx->compositor->sharedMemoryPath() : std::string{};

    // Pre-assemble environment strings prior to fork() so child executes strictly async-signal-safe syscalls
    std::vector<std::string> envStorage;
    envStorage.reserve(18u + envVars.size());
    envStorage.push_back("CONCORDE_VM_ID=" + ctx->vmId);
    envStorage.push_back("CONCORDE_ROOTFS=" + ctx->rootfsDir);
    envStorage.push_back("CONCORDE_SOCKET_DIR=" + ctx->socketDir);
    envStorage.push_back("CONCORDE_CTRL_SOCK=" + ctx->socketDir + "/concorde_ctrl.sock");
    envStorage.push_back("CONCORDE_INPUT_SOCK=" + ctx->socketDir + "/concorde_input.sock");
    envStorage.push_back("CONCORDE_SUD_SOCK=" + ctx->socketDir + "/concorde_sud.sock");
    envStorage.push_back("CONCORDE_BINDER_SOCK=" + ctx->socketDir + "/concorde_binder.sock");
    envStorage.push_back("CONCORDE_RAM_LIMIT_MB=" + std::to_string(ctx->ramLimitMb));
    envStorage.push_back("ANDROID_ROOT=/system");
    envStorage.push_back("ANDROID_DATA=/data");
    envStorage.push_back("PATH=/system/bin:/system/xbin:/sbin:/vendor/bin");
    envStorage.push_back("HOME=/data/local/tmp");
    envStorage.push_back("TERM=xterm-256color");

    if (!ctx->sudBinPath.empty()) {
        envStorage.push_back("CONCORDE_SUD_BIN=" + ctx->sudBinPath);
    }
    if (!ctx->binderBinPath.empty()) {
        envStorage.push_back("CONCORDE_BINDER_BIN=" + ctx->binderBinPath);
    }
    if (!ctx->hwcBinPath.empty()) {
        envStorage.push_back("CONCORDE_HWC_BIN=" + ctx->hwcBinPath);
    }
    if (shmFd >= 0) {
        envStorage.push_back("CONCORDE_FB_SHM_FD=" + std::to_string(shmFd));
    }
    if (!shmPath.empty()) {
        envStorage.push_back("CONCORDE_FB_SHM_PATH=" + shmPath);
    }
    for (const std::string& entry : envVars) {
        if (!entry.empty() && entry.find('=') != std::string::npos) {
            envStorage.push_back(entry);
        }
    }

    std::vector<char*> envp;
    envp.reserve(envStorage.size() + 1u);
    for (std::string& s : envStorage) {
        envp.push_back(s.data());
    }
    envp.push_back(nullptr);

    std::string arg0 = "libconcorde_bootstrap.so";
    std::string arg1 = "--boot";
    std::string arg2 = ctx->rootfsDir;
    std::string arg3 = ctx->socketDir;
    std::string arg4 = effectiveInit;
    std::array<char*, 6> argv = {
        arg0.data(),
        arg1.data(),
        arg2.data(),
        arg3.data(),
        arg4.data(),
        nullptr
    };

    int execErrPipe[2]{-1, -1};
    if (createCloexecPipe(execErrPipe) != 0) {
        return EngineStatus::ProcessSpawnFailed;
    }

    const char* bootstrapCStr = ctx->bootstrapBinPath.c_str();
    const char* logPathCStr = consoleLogPath.c_str();

    ctx->state = VmLifecycleState::Booting;
    const pid_t pid = ::fork();
    if (pid < 0) {
        ::close(execErrPipe[0]);
        ::close(execErrPipe[1]);
        ctx->state = VmLifecycleState::Crashed;
        return EngineStatus::ProcessSpawnFailed;
    }

    if (pid == 0) {
        // Isolated guest container leader: create new session & process group (pgid == pid)
        (void)::setsid();
        ::close(execErrPipe[0]);

        std::signal(SIGTERM, SIG_DFL);
        std::signal(SIGINT, SIG_DFL);
        std::signal(SIGQUIT, SIG_DFL);
        std::signal(SIGPIPE, SIG_DFL);
        std::signal(SIGCHLD, SIG_DFL);
        std::signal(SIGHUP, SIG_DFL);

        sigset_t emptyMask{};
        sigemptyset(&emptyMask);
        ::sigprocmask(SIG_SETMASK, &emptyMask, nullptr);

        // Apply unprivileged-safe resource limits (compatible with Android Bionic Scudo VMA layout)
        struct rlimit coreLim{0u, 0u};
        (void)::setrlimit(RLIMIT_CORE, &coreLim);

        struct rlimit curNofile{};
        if (::getrlimit(RLIMIT_NOFILE, &curNofile) == 0) {
            const rlim_t targetFds = std::min<rlim_t>(4096u, curNofile.rlim_max);
            struct rlimit nextNofile{targetFds, curNofile.rlim_max};
            (void)::setrlimit(RLIMIT_NOFILE, &nextNofile);
        }

        const int devNull = ::open("/dev/null", O_RDONLY);
        if (devNull >= 0) {
            (void)::dup2(devNull, STDIN_FILENO);
            if (devNull > STDERR_FILENO) {
                ::close(devNull);
            }
        }

        // Truncate guest console log if it exceeds 2 MiB to prevent unbounded disk growth
        struct stat logSt{};
        int logOpenFlags = O_WRONLY | O_CREAT | O_APPEND;
        if (::stat(logPathCStr, &logSt) == 0 && logSt.st_size > (2 * 1024 * 1024)) {
            logOpenFlags = O_WRONLY | O_CREAT | O_TRUNC;
        }
        const int logFd = ::open(logPathCStr, logOpenFlags, 0600);
        if (logFd >= 0) {
            (void)::dup2(logFd, STDOUT_FILENO);
            (void)::dup2(logFd, STDERR_FILENO);
            if (logFd > STDERR_FILENO) {
                ::close(logFd);
            }
        }

        // Relocate execErrPipe[1] and shmFd away from 0/1/2 if ever collided
        int safeExecPipe = execErrPipe[1];
        if (safeExecPipe >= 0 && safeExecPipe <= STDERR_FILENO) {
            const int moved = ::fcntl(safeExecPipe, F_DUPFD_CLOEXEC, 3);
            if (moved >= 3) {
                safeExecPipe = moved;
            }
        }
        int safeShmFd = shmFd;
        if (safeShmFd >= 0 && safeShmFd <= STDERR_FILENO) {
            const int moved = ::fcntl(safeShmFd, F_DUPFD, 3);
            if (moved >= 3) {
                safeShmFd = moved;
            }
        }
        if (safeShmFd >= 0) {
            const int oldFlags = ::fcntl(safeShmFd, F_GETFD, 0);
            if (oldFlags >= 0) {
                (void)::fcntl(safeShmFd, F_SETFD, oldFlags & ~FD_CLOEXEC);
            }
        }

        // Scrub inherited JVM/host descriptors above STDERR except safeExecPipe & safeShmFd
        long openMax = ::sysconf(_SC_OPEN_MAX);
        struct rlimit fdLim{};
        if (::getrlimit(RLIMIT_NOFILE, &fdLim) == 0 && fdLim.rlim_cur > 0) {
            openMax = static_cast<long>(std::min<rlim_t>(fdLim.rlim_cur, 16384u));
        }
        const int maxFd = (openMax > 3) ? static_cast<int>(openMax) : 4096;
        for (int fd = 3; fd < maxFd; ++fd) {
            if (fd != safeExecPipe && fd != safeShmFd) {
                ::close(fd);
            }
        }

        ::execve(bootstrapCStr, argv.data(), envp.data());

        const int execErrno = errno;
        const ssize_t ignored = ::write(safeExecPipe, &execErrno, sizeof(execErrno));
        (void)ignored;
        ::_exit(127);
    }

    ::close(execErrPipe[1]);
    int childExecErrno = 0;
    size_t errGot = 0;
    while (errGot < sizeof(childExecErrno)) {
        const ssize_t n = ::read(
            execErrPipe[0],
            reinterpret_cast<uint8_t*>(&childExecErrno) + errGot,
            sizeof(childExecErrno) - errGot
        );
        if (n > 0) {
            errGot += static_cast<size_t>(n);
        } else if (n < 0 && errno == EINTR) {
            continue;
        } else {
            break;
        }
    }
    ::close(execErrPipe[0]);

    if (errGot > 0) {
        int wstatus = 0;
        while (::waitpid(pid, &wstatus, 0) < 0 && errno == EINTR) {}
        {
            std::lock_guard<std::mutex> lock(ctx->stateMutex);
            ctx->guestPid = -1;
            ctx->state = VmLifecycleState::Crashed;
        }
        if (ctx->compositor) {
            ctx->compositor->setSplashActive(false);
        }
        CONCORDE_LOGE("execve(%s) failed inside child: errno=%d", bootstrapCStr, childExecErrno);
        return EngineStatus::ProcessSpawnFailed;
    }

    {
        std::lock_guard<std::mutex> lock(ctx->stateMutex);
        ctx->guestPid = pid;
        ctx->bootTimestamp = std::chrono::steady_clock::now();
        ctx->cpuSample = CpuSampleState{};
        // Stay Booting until guest sends guest.boot_completed (caller polls state).
        ctx->state = VmLifecycleState::Booting;
    }
    if (ctx->compositor) {
        ctx->compositor->setSplashActive(true);
    }

    CONCORDE_LOGI(
        "Guest VM %s spawned (pid=%d, init=%s)",
        vmId.c_str(),
        static_cast<int>(pid),
        effectiveInit.c_str()
    );
    return EngineStatus::Ok;
}

EngineStatus ContainerSupervisor::stopGuest(const std::string& vmId, bool forceKill) {
    auto ctx = findContext(vmId);
    if (!ctx) {
        return EngineStatus::NotFound;
    }
    return stopGuestContext(ctx, forceKill);
}

EngineStatus ContainerSupervisor::stopGuestContext(
    const std::shared_ptr<VmRuntimeContext>& ctx,
    bool forceKill
) {
    if (!ctx) {
        return EngineStatus::NotFound;
    }

    std::lock_guard<std::mutex> procLock(ctx->processLifecycleMutex);
    pid_t pid = -1;
    {
        bool exited = false;
        std::lock_guard<std::mutex> lock(ctx->stateMutex);
        refreshChildLivenessLocked(*ctx, exited);
        if (ctx->guestPid <= 0) {
            ctx->state = VmLifecycleState::Stopped;
            pid = -1;
        } else {
            pid = ctx->guestPid;
            ctx->state = VmLifecycleState::Stopping;
        }
    }

    if (pid <= 0) {
        if (ctx->compositor) {
            ctx->compositor->setSplashActive(false);
            ctx->compositor->resetGuestFramebuffer();
        }
        return EngineStatus::Ok;
    }

    bool reaped = false;
    int wstatus = 0;

    // Sleep/wait OUTSIDE ctx->stateMutex so telemetry reads never stall for 1.2s+!
    if (!forceKill) {
        if (::kill(-pid, SIGTERM) != 0) {
            (void)::kill(pid, SIGTERM);
        }
        constexpr int kPollIterations = 48; // 48 * 25ms = 1200ms graceful drain window
        for (int i = 0; i < kPollIterations; ++i) {
            const pid_t wr = ::waitpid(pid, &wstatus, WNOHANG);
            if (wr == pid || (wr < 0 && errno == ECHILD)) {
                reaped = true;
                break;
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(25));
        }
    }

    if (!reaped) {
        if (::kill(-pid, SIGKILL) != 0) {
            (void)::kill(pid, SIGKILL);
        }
        // Bounded waitpid after SIGKILL so D-state kernel hangs cannot wedge the app forever
        for (int i = 0; i < 40; ++i) {
            const pid_t wr = ::waitpid(pid, &wstatus, WNOHANG);
            if (wr == pid || (wr < 0 && errno == ECHILD)) {
                reaped = true;
                break;
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(25));
        }
    }

    {
        std::lock_guard<std::mutex> lock(ctx->stateMutex);
        ctx->guestPid = -1;
        ctx->cpuSample = CpuSampleState{};
        ctx->state = VmLifecycleState::Stopped;
    }
    if (ctx->compositor) {
        ctx->compositor->setSplashActive(false);
        ctx->compositor->resetGuestFramebuffer();
    }

    CONCORDE_LOGI(
        "Guest VM %s stopped (pid=%d, forced=%d, reaped=%d)",
        ctx->vmId.c_str(),
        static_cast<int>(pid),
        forceKill ? 1 : 0,
        reaped ? 1 : 0
    );
    return EngineStatus::Ok;
}

EngineStatus ContainerSupervisor::attachSurface(
    const std::string& vmId,
    ANativeWindow* window,
    int32_t width,
    int32_t height,
    int32_t dpi
) {
    auto ctx = findContext(vmId);
    if (!ctx || !ctx->compositor) {
        return EngineStatus::NotFound;
    }
    return ctx->compositor->attachSurface(window, width, height, dpi);
}

EngineStatus ContainerSupervisor::detachSurface(const std::string& vmId) {
    auto ctx = findContext(vmId);
    if (!ctx || !ctx->compositor) {
        return EngineStatus::NotFound;
    }
    return ctx->compositor->detachSurface();
}

EngineStatus ContainerSupervisor::dispatchTouchEvent(
    const std::string& vmId,
    int32_t action,
    int32_t pointerId,
    float x,
    float y,
    float pressure,
    int64_t eventTimeNs
) {
    auto ctx = findContext(vmId);
    if (!ctx || !ctx->ipcBridge) {
        return EngineStatus::NotFound;
    }
    return ctx->ipcBridge->dispatchTouchEvent(action, pointerId, x, y, pressure, eventTimeNs);
}

EngineStatus ContainerSupervisor::dispatchKeyEvent(
    const std::string& vmId,
    int32_t action,
    int32_t keyCode,
    int32_t metaState,
    int64_t eventTimeNs
) {
    auto ctx = findContext(vmId);
    if (!ctx || !ctx->ipcBridge) {
        return EngineStatus::NotFound;
    }
    return ctx->ipcBridge->dispatchKeyEvent(action, keyCode, metaState, eventTimeNs);
}

std::string ContainerSupervisor::sendControlMessage(
    const std::string& vmId,
    const std::string& jsonPayload
) {
    auto ctx = findContext(vmId);
    if (!ctx || !ctx->ipcBridge) {
        return "{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32004,\"message\":\"VM instance not initialized\"}}";
    }
    return ctx->ipcBridge->sendControlMessage(jsonPayload);
}

double ContainerSupervisor::sampleProcCpuPercentLocked(VmRuntimeContext& ctx) noexcept {
    if (ctx.guestPid <= 0) {
        return 0.0;
    }

    char statPath[64]{};
    std::snprintf(statPath, sizeof(statPath), "/proc/%d/stat", static_cast<int>(ctx.guestPid));
    const int fd = ::open(statPath, O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        return 0.0;
    }

    char buf[1024]{};
    const ssize_t n = ::read(fd, buf, sizeof(buf) - 1u);
    ::close(fd);
    if (n <= 0) {
        return 0.0;
    }
    buf[n] = '\0';

    // Locate closing ')' of comm field safely even if process name contains spaces or parens
    const char* rparen = std::strrchr(buf, ')');
    if (rparen == nullptr || *(rparen + 1) == '\0') {
        return 0.0;
    }

    // Fields after ") ": 1=state, 2=ppid ... 12=utime, 13=stime, 14=cutime, 15=cstime
    const char* cursor = rparen + 2;
    unsigned long long utime = 0;
    unsigned long long stime = 0;
    long long cutime = 0;
    long long cstime = 0;

    int fieldIdx = 1;
    while (*cursor != '\0' && fieldIdx <= 15) {
        while (*cursor == ' ') {
            ++cursor;
        }
        if (*cursor == '\0') {
            break;
        }
        char* endPtr = nullptr;
        if (fieldIdx == 12) {
            utime = std::strtoull(cursor, &endPtr, 10);
        } else if (fieldIdx == 13) {
            stime = std::strtoull(cursor, &endPtr, 10);
        } else if (fieldIdx == 14) {
            cutime = std::strtoll(cursor, &endPtr, 10);
        } else if (fieldIdx == 15) {
            cstime = std::strtoll(cursor, &endPtr, 10);
        } else {
            (void)std::strtoll(cursor, &endPtr, 10);
            if (endPtr == cursor) {
                while (*cursor != '\0' && *cursor != ' ') {
                    ++cursor;
                }
                endPtr = const_cast<char*>(cursor);
            }
        }
        cursor = endPtr;
        ++fieldIdx;
    }

    const uint64_t totalTicks = static_cast<uint64_t>(utime) +
                                static_cast<uint64_t>(stime) +
                                static_cast<uint64_t>(std::max<long long>(0, cutime)) +
                                static_cast<uint64_t>(std::max<long long>(0, cstime));

    const auto now = std::chrono::steady_clock::now();
    if (!ctx.cpuSample.initialized) {
        ctx.cpuSample.lastProcTicks = totalTicks;
        ctx.cpuSample.lastSampleTime = now;
        ctx.cpuSample.initialized = true;
        ctx.cpuSample.cachedCpuPercent = 0.0;
        return 0.0;
    }

    const double elapsedSec = std::chrono::duration<double>(now - ctx.cpuSample.lastSampleTime).count();
    if (elapsedSec < 0.08) {
        return ctx.cpuSample.cachedCpuPercent;
    }

    const long clkTckRaw = ::sysconf(_SC_CLK_TCK);
    const double clkTck = (clkTckRaw > 0) ? static_cast<double>(clkTckRaw) : 100.0;
    const long coresRaw = ::sysconf(_SC_NPROCESSORS_ONLN);
    const double cores = (coresRaw > 0) ? static_cast<double>(coresRaw) : 1.0;

    const uint64_t deltaTicks = (totalTicks >= ctx.cpuSample.lastProcTicks)
        ? (totalTicks - ctx.cpuSample.lastProcTicks)
        : 0u;

    ctx.cpuSample.lastProcTicks = totalTicks;
    ctx.cpuSample.lastSampleTime = now;

    const double cpuPct = (static_cast<double>(deltaTicks) / (elapsedSec * clkTck * cores)) * 100.0;
    ctx.cpuSample.cachedCpuPercent = std::clamp(cpuPct, 0.0, 100.0);
    return ctx.cpuSample.cachedCpuPercent;
}

uint32_t ContainerSupervisor::sampleProcRssMb(pid_t pid) noexcept {
    if (pid <= 0) {
        return 0u;
    }

    char statusPath[64]{};
    std::snprintf(statusPath, sizeof(statusPath), "/proc/%d/status", static_cast<int>(pid));
    const int fd = ::open(statusPath, O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        return 0u;
    }

    char buf[4096]{};
    const ssize_t n = ::read(fd, buf, sizeof(buf) - 1u);
    ::close(fd);
    if (n <= 0) {
        return 0u;
    }
    buf[n] = '\0';

    const char* rssTag = (std::strncmp(buf, "VmRSS:", 6) == 0)
        ? buf
        : std::strstr(buf, "\nVmRSS:");
    if (rssTag == nullptr) {
        return 0u;
    }
    if (*rssTag == '\n') {
        ++rssTag;
    }
    rssTag += 6;
    while (*rssTag == ' ' || *rssTag == '\t') {
        ++rssTag;
    }

    const unsigned long long rssKb = std::strtoull(rssTag, nullptr, 10);
    return static_cast<uint32_t>((rssKb + 512ull) / 1024ull);
}

double ContainerSupervisor::sampleDeviceThermalCelsius() noexcept {
    for (int zone = 0; zone < 8; ++zone) {
        char path[96]{};
        std::snprintf(path, sizeof(path), "/sys/class/thermal/thermal_zone%d/temp", zone);
        const int fd = ::open(path, O_RDONLY | O_CLOEXEC);
        if (fd < 0) {
            continue;
        }
        char buf[32]{};
        const ssize_t n = ::read(fd, buf, sizeof(buf) - 1u);
        ::close(fd);
        if (n <= 0) {
            continue;
        }
        buf[n] = '\0';

        char* endPtr = nullptr;
        const long rawTemp = std::strtol(buf, &endPtr, 10);
        if (endPtr == buf || rawTemp <= 0) {
            continue;
        }

        double celsius = (rawTemp > 1000L)
            ? (static_cast<double>(rawTemp) / 1000.0)
            : (rawTemp > 200L ? (static_cast<double>(rawTemp) / 10.0) : static_cast<double>(rawTemp));
        if (celsius >= 15.0 && celsius <= 105.0) {
            return celsius;
        }
    }
    return 36.4;
}

std::string ContainerSupervisor::getTrinityMetricsJson(const std::string& vmId) {
    auto ctx = findContext(vmId);
    if (!ctx) {
        TrinityMetricsSnapshot empty{};
        return empty.toJson(vmId);
    }

    TrinityMetricsSnapshot snap{};
    bool childExited = false;
    {
        std::lock_guard<std::mutex> lock(ctx->stateMutex);
        refreshChildLivenessLocked(*ctx, childExited);

        snap.allocatedRamMb = ctx->ramLimitMb;
        snap.guestPid = static_cast<int32_t>(ctx->guestPid);
        snap.state = ctx->state;

        if (ctx->guestPid > 0 &&
            (ctx->state == VmLifecycleState::Running || ctx->state == VmLifecycleState::Booting)) {
            snap.cpuPercent = sampleProcCpuPercentLocked(*ctx);
            snap.usedRamMb = std::max<uint32_t>(12u, sampleProcRssMb(ctx->guestPid));
            const auto elapsed = std::chrono::steady_clock::now() - ctx->bootTimestamp;
            snap.uptimeMs = static_cast<uint64_t>(
                std::max<int64_t>(0, std::chrono::duration_cast<std::chrono::milliseconds>(elapsed).count())
            );
        }
    }

    if (childExited && ctx->compositor) {
        ctx->compositor->setSplashActive(false);
        ctx->compositor->resetGuestFramebuffer();
    }

    if (ctx->compositor) {
        snap.fps = ctx->compositor->currentFps();
        snap.frameTimeMs = ctx->compositor->currentFrameTimeMs();
        snap.renderedFrames = ctx->compositor->renderedFrameCount();
        snap.guestFramebufferAttached = ctx->compositor->isGuestFramebufferAttached();
    }
    snap.thermalCelsius = sampleDeviceThermalCelsius();

    return snap.toJson(vmId);
}

void ContainerSupervisor::shutdownAll() noexcept {
    std::vector<std::shared_ptr<VmRuntimeContext>> contexts;
    {
        std::unique_lock<std::shared_mutex> regLock(registryMutex_);
        contexts.reserve(vms_.size());
        for (auto& [_, ctx] : vms_) {
            if (ctx) {
                contexts.push_back(std::move(ctx));
            }
        }
        vms_.clear();
    }

    // Stop child processes, IPC bridge, and compositor OUTSIDE any stateMutex to avoid AB-BA deadlocks.
    for (const auto& ctx : contexts) {
        (void)stopGuestContext(ctx, true);
        if (ctx->ipcBridge) {
            ctx->ipcBridge->stop();
        }
        if (ctx->compositor) {
            ctx->compositor->shutdown();
        }
    }
}

} // namespace concorde::engine
