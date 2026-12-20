#pragma once

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstddef>
#include <cstdint>
#include <cstdio>
#include <deque>
#include <functional>
#include <memory>
#include <mutex>
#include <shared_mutex>
#include <string>
#include <string_view>
#include <thread>
#include <unordered_map>
#include <vector>

#include <sys/types.h>

#if defined(__ANDROID__)
#include <android/log.h>
#include <android/native_window.h>
#else
struct ANativeWindow;
#endif

namespace concorde::engine {

// ============================================================================
// Logging Macros (NDK logcat on Android, no-op/stderr safe on host Linux checks)
// ============================================================================
inline constexpr const char* kLogTag = "ConcordeEngine";

#if defined(__ANDROID__)
#define CONCORDE_LOGI(fmt, ...) \
    __android_log_print(ANDROID_LOG_INFO, ::concorde::engine::kLogTag, fmt __VA_OPT__(,) __VA_ARGS__)
#define CONCORDE_LOGW(fmt, ...) \
    __android_log_print(ANDROID_LOG_WARN, ::concorde::engine::kLogTag, fmt __VA_OPT__(,) __VA_ARGS__)
#define CONCORDE_LOGE(fmt, ...) \
    __android_log_print(ANDROID_LOG_ERROR, ::concorde::engine::kLogTag, fmt __VA_OPT__(,) __VA_ARGS__)
#else
#define CONCORDE_LOGI(fmt, ...) \
    do { if (false) { std::fprintf(stderr, fmt __VA_OPT__(,) __VA_ARGS__); } } while (false)
#define CONCORDE_LOGW(fmt, ...) \
    do { if (false) { std::fprintf(stderr, fmt __VA_OPT__(,) __VA_ARGS__); } } while (false)
#define CONCORDE_LOGE(fmt, ...) \
    do { if (false) { std::fprintf(stderr, fmt __VA_OPT__(,) __VA_ARGS__); } } while (false)
#endif

// ============================================================================
// Engine Status & VM Lifecycle Types
// ============================================================================
enum class EngineStatus : int32_t {
    Ok                  = 0,
    InvalidArgument     = -1,
    NotFound            = -2,
    AlreadyRunning      = -3,
    RootfsInvalid       = -4,
    ShimMissing         = -5,
    SocketBindFailed    = -6,
    ProcessSpawnFailed  = -7,
    SurfaceAttachFailed = -8,
    IpcNotConnected     = -9,
    ShmAllocFailed      = -10,
    InternalError       = -99,
};

[[nodiscard]] constexpr int32_t toStatusCode(EngineStatus status) noexcept {
    return static_cast<int32_t>(status);
}

enum class VmLifecycleState : uint8_t {
    Uninitialized = 0,
    Configured    = 1,
    Booting       = 2,
    Running       = 3,
    Stopping      = 4,
    Stopped       = 5,
    Crashed       = 6,
};

[[nodiscard]] constexpr const char* lifecycleStateToString(VmLifecycleState state) noexcept {
    switch (state) {
        case VmLifecycleState::Uninitialized: return "UNINITIALIZED";
        case VmLifecycleState::Configured:    return "CONFIGURED";
        case VmLifecycleState::Booting:       return "BOOTING";
        case VmLifecycleState::Running:       return "RUNNING";
        case VmLifecycleState::Stopping:      return "STOPPING";
        case VmLifecycleState::Stopped:       return "STOPPED";
        case VmLifecycleState::Crashed:       return "CRASHED";
    }
    return "UNKNOWN";
}

// ============================================================================
// Wire Protocol Structures (concorde_input.sock & Shared Framebuffer Ring)
// ============================================================================
inline constexpr uint16_t kInputFrameMagic   = 0x4349u; // 'CI'
inline constexpr uint8_t  kInputFrameVersion = 1u;

enum class InputEventKind : uint8_t {
    Touch = 1u,
    Key   = 2u,
};

#pragma pack(push, 1)
struct PackedInputFrame {
    uint16_t magic;       // kInputFrameMagic (0x4349)
    uint8_t  kind;        // InputEventKind (1 = Touch, 2 = Key)
    uint8_t  version;     // kInputFrameVersion (1)
    int16_t  action;      // Android MotionEvent / KeyEvent action
    int16_t  pointerId;   // Pointer index/ID for Touch, 0 for Key
    union {
        struct {
            float    x;
            float    y;
            float    pressure;
            uint32_t flags;
        } touch;
        struct {
            int32_t  keyCode;
            int32_t  metaState;
            int32_t  scanCode;
            uint32_t flags;
        } key;
    } data;               // 16 bytes
    int64_t  eventTimeNs; // Monotonic timestamp in nanoseconds
};
#pragma pack(pop)

static_assert(sizeof(PackedInputFrame) == 32, "PackedInputFrame wire layout must be exactly 32 bytes");

inline constexpr uint32_t kFramebufferMagic     = 0x43464230u; // 'CFB0'
inline constexpr uint32_t kFramebufferVersion   = 1u;
inline constexpr uint32_t kFramebufferRingSlots = 2u;
inline constexpr uint32_t kMaxControlFrameBytes = 4u * 1024u * 1024u; // 4 MiB cap

struct alignas(64) SharedFramebufferHeader {
    uint32_t              magic;
    uint32_t              version;
    uint32_t              width;
    uint32_t              height;
    uint32_t              stridePixels;
    uint32_t              format; // 1 = RGBA_8888
    std::atomic<uint32_t> guestReady;
    std::atomic<uint32_t> activeSlot;
    std::atomic<uint64_t> frameSeq;
    uint64_t              lastPublishTimeNs;
    uint32_t              slotByteSize;
    uint32_t              slotOffsets[kFramebufferRingSlots];
};

// ============================================================================
// Trinity Engine Telemetry Snapshot
// ============================================================================
struct TrinityMetricsSnapshot {
    double           cpuPercent{0.0};
    uint32_t         usedRamMb{0};
    uint32_t         allocatedRamMb{0};
    double           fps{0.0};
    double           frameTimeMs{0.0};
    double           thermalCelsius{36.0};
    uint64_t         uptimeMs{0};
    uint64_t         renderedFrames{0};
    int32_t          guestPid{-1};
    VmLifecycleState state{VmLifecycleState::Uninitialized};
    bool             guestFramebufferAttached{false};

    [[nodiscard]] std::string toJson(std::string_view vmId) const;
};

// ============================================================================
// JSON Escaping & Lightweight Protocol Helpers
// ============================================================================
[[nodiscard]] std::string jsonEscape(std::string_view raw);
[[nodiscard]] std::string extractJsonStringField(std::string_view json, std::string_view key);
[[nodiscard]] std::string extractJsonObjectField(std::string_view json, std::string_view key);

// ============================================================================
// SurfaceCompositor: Thread-safe ANativeWindow + Shared-Memory Ring +
//                    60fps OxygenOS 16 Live Boot Splash Renderer
// ============================================================================
class SurfaceCompositor {
public:
    SurfaceCompositor();
    ~SurfaceCompositor();

    SurfaceCompositor(const SurfaceCompositor&) = delete;
    SurfaceCompositor& operator=(const SurfaceCompositor&) = delete;

    EngineStatus configureSharedMemory(
        uint32_t width,
        uint32_t height,
        const std::string& fallbackDir
    );

    EngineStatus attachSurface(
        ANativeWindow* window,
        int32_t width,
        int32_t height,
        int32_t dpi
    );

    EngineStatus detachSurface();
    void setSplashActive(bool active) noexcept;
    void resetGuestFramebuffer() noexcept;
    void shutdown() noexcept;

    [[nodiscard]] int sharedMemoryFd() const noexcept {
        return shmFd_.load(std::memory_order_acquire);
    }
    [[nodiscard]] std::string sharedMemoryPath() const;
    [[nodiscard]] double currentFps() const noexcept {
        return fps_.load(std::memory_order_relaxed);
    }
    [[nodiscard]] double currentFrameTimeMs() const noexcept {
        return frameTimeMs_.load(std::memory_order_relaxed);
    }
    [[nodiscard]] uint64_t renderedFrameCount() const noexcept {
        return renderedFrames_.load(std::memory_order_relaxed);
    }
    [[nodiscard]] bool isGuestFramebufferAttached() const noexcept {
        return guestFbAttached_.load(std::memory_order_relaxed);
    }
    [[nodiscard]] int32_t surfaceWidth() const noexcept {
        return width_.load(std::memory_order_relaxed);
    }
    [[nodiscard]] int32_t surfaceHeight() const noexcept {
        return height_.load(std::memory_order_relaxed);
    }
    [[nodiscard]] int32_t surfaceDpi() const noexcept {
        return dpi_.load(std::memory_order_relaxed);
    }

private:
    void renderLoop();
    void releaseWindowLocked() noexcept;
    void unmapSharedMemoryLocked() noexcept;

    void renderBootSplashFrame(
        uint32_t* dstPixels,
        int32_t width,
        int32_t height,
        int32_t stridePixels,
        float elapsedSeconds
    ) noexcept;

    bool blitGuestFrameLocked(
        uint32_t* dstPixels,
        int32_t dstWidth,
        int32_t dstHeight,
        int32_t dstStridePixels,
        int32_t dstFormat = 1
    ) noexcept;

    mutable std::mutex       lifecycleMutex_;
    mutable std::mutex       windowMutex_;
    mutable std::mutex       shmMutex_;
    std::condition_variable  loopCv_;
    ANativeWindow*           window_{nullptr};
    std::atomic<int32_t>     width_{1080};
    std::atomic<int32_t>     height_{2400};
    std::atomic<int32_t>     dpi_{480};

    std::atomic<int>         shmFd_{-1};
    void*                    shmBase_{nullptr};
    size_t                   shmTotalBytes_{0};
    SharedFramebufferHeader* shmHeader_{nullptr};
    std::string              shmFallbackPath_;

    std::thread              renderThread_;
    std::atomic<bool>        running_{false};
    std::atomic<bool>        splashActive_{false};
    std::atomic<bool>        guestFbAttached_{false};
    std::atomic<double>      fps_{0.0};
    std::atomic<double>      frameTimeMs_{0.0};
    std::atomic<uint64_t>    renderedFrames_{0};
    uint64_t                 lastConsumedSeq_{0};
    std::atomic<int64_t>     splashEpochNs_{0};
};

// ============================================================================
// IpcBridge: Non-blocking Linux epoll Unix Domain Socket Multiplexer
//            - <socketDir>/concorde_ctrl.sock  (uint32_be + UTF-8 JSON-RPC 2.0)
//            - <socketDir>/concorde_input.sock (packed 32-byte binary frames)
// ============================================================================
class IpcBridge {
public:
    using ControlMessageHandler = std::function<void(const std::string& payload)>;

    IpcBridge();
    ~IpcBridge();

    IpcBridge(const IpcBridge&) = delete;
    IpcBridge& operator=(const IpcBridge&) = delete;

    EngineStatus start(const std::string& vmId, const std::string& socketDir);
    void stop() noexcept;

    void setControlMessageHandler(ControlMessageHandler handler);

    EngineStatus dispatchTouchEvent(
        int32_t action,
        int32_t pointerId,
        float x,
        float y,
        float pressure,
        int64_t eventTimeNs
    );

    EngineStatus dispatchKeyEvent(
        int32_t action,
        int32_t keyCode,
        int32_t metaState,
        int64_t eventTimeNs
    );

    [[nodiscard]] std::string sendControlMessage(const std::string& jsonPayload);

    [[nodiscard]] std::string controlSocketPath() const;
    [[nodiscard]] std::string inputSocketPath() const;
    [[nodiscard]] size_t connectedControlClients() const noexcept;
    [[nodiscard]] size_t connectedInputClients() const noexcept;

private:
    enum class ChannelKind : uint8_t {
        Control = 1,
        Input   = 2,
    };

    struct ClientConnection {
        int                  fd{-1};
        ChannelKind          channel{ChannelKind::Control};
        std::vector<uint8_t> rxBuffer;
        size_t               rxOffset{0};
        std::vector<uint8_t> txBuffer;
        size_t               txOffset{0};
    };

    void stopLocked() noexcept;
    void epollLoop();
    int createUnixListenSocket(const std::string& path);
    void acceptPendingClients(int listenFd, ChannelKind channel);
    void handleClientReadable(int clientFd);
    void drainControlFramesLocked(ClientConnection& conn, std::vector<std::string>& outMessages);
    void handleClientWritable(int clientFd);
    void closeClientLocked(int clientFd) noexcept;
    void updateClientEpollEventsLocked(const ClientConnection& conn) noexcept;
    void enqueueToChannelLocked(ChannelKind channel, const uint8_t* data, size_t len, size_t& deliveredCount);
    void wakeLoop() noexcept;

    mutable std::mutex                          lifecycleMutex_;
    mutable std::mutex                          mutex_;
    std::condition_variable                     replyCv_;
    std::string                                 vmId_;
    std::string                                 socketDir_;
    std::string                                 ctrlSockPath_;
    std::string                                 inputSockPath_;

    int                                         epollFd_{-1};
    std::atomic<int>                            wakeEventFd_{-1};
    int                                         ctrlListenFd_{-1};
    int                                         inputListenFd_{-1};

    std::unordered_map<int, ClientConnection>   clients_;
    std::unordered_map<std::string, std::string> recentRepliesById_;
    std::deque<std::string>                     replyOrder_;
    std::string                                 lastInboundCtrlMsg_;
    ControlMessageHandler                       ctrlHandler_;

    std::thread                                 ioThread_;
    std::atomic<bool>                           running_{false};
    std::atomic<size_t>                         ctrlClientCount_{0};
    std::atomic<size_t>                         inputClientCount_{0};
};

// ============================================================================
// VmRuntimeContext & ContainerSupervisor
// ============================================================================
struct CpuSampleState {
    uint64_t lastProcTicks{0};
    std::chrono::steady_clock::time_point lastSampleTime{};
    bool     initialized{false};
    double   cachedCpuPercent{0.0};
};

struct VmRuntimeContext {
    std::string                         vmId;
    std::string                         rootfsDir;
    std::string                         nativeLibDir;
    std::string                         socketDir;
    std::string                         bootstrapBinPath;
    std::string                         sudBinPath;
    std::string                         binderBinPath;
    std::string                         hwcBinPath;
    uint32_t                            ramLimitMb{2048};

    mutable std::mutex                  processLifecycleMutex;
    mutable std::mutex                  stateMutex;
    VmLifecycleState                    state{VmLifecycleState::Uninitialized};
    pid_t                               guestPid{-1};
    uint32_t                            displayWidth{1080};
    uint32_t                            displayHeight{2400};
    uint32_t                            displayDpi{480};
    std::chrono::steady_clock::time_point bootTimestamp{};
    CpuSampleState                      cpuSample{};
    std::string                         trinityMode{"BALANCED"};

    std::unique_ptr<SurfaceCompositor>  compositor;
    std::unique_ptr<IpcBridge>          ipcBridge;
};

class ContainerSupervisor {
public:
    static ContainerSupervisor& instance();

    ContainerSupervisor() = default;
    ~ContainerSupervisor();

    ContainerSupervisor(const ContainerSupervisor&) = delete;
    ContainerSupervisor& operator=(const ContainerSupervisor&) = delete;

    EngineStatus initContainer(
        const std::string& vmId,
        const std::string& rootfsDir,
        const std::string& nativeLibDir,
        const std::string& socketDir,
        int32_t ramLimitMb
    );

    EngineStatus startGuest(
        const std::string& vmId,
        const std::string& initPath,
        const std::vector<std::string>& envVars
    );

    EngineStatus stopGuest(
        const std::string& vmId,
        bool forceKill
    );

    EngineStatus attachSurface(
        const std::string& vmId,
        ANativeWindow* window,
        int32_t width,
        int32_t height,
        int32_t dpi
    );

    EngineStatus detachSurface(const std::string& vmId);

    EngineStatus dispatchTouchEvent(
        const std::string& vmId,
        int32_t action,
        int32_t pointerId,
        float x,
        float y,
        float pressure,
        int64_t eventTimeNs
    );

    EngineStatus dispatchKeyEvent(
        const std::string& vmId,
        int32_t action,
        int32_t keyCode,
        int32_t metaState,
        int64_t eventTimeNs
    );

    [[nodiscard]] std::string sendControlMessage(
        const std::string& vmId,
        const std::string& jsonPayload
    );

    [[nodiscard]] std::string getTrinityMetricsJson(const std::string& vmId);

    void shutdownAll() noexcept;

private:
    [[nodiscard]] std::shared_ptr<VmRuntimeContext> findContext(const std::string& vmId) const;
    EngineStatus stopGuestContext(const std::shared_ptr<VmRuntimeContext>& ctx, bool forceKill);
    static bool validateAndPrepareRootfs(const std::string& rootfsDir);
    static bool containsUnsafePathTraversal(std::string_view path) noexcept;
    static void refreshChildLivenessLocked(VmRuntimeContext& ctx, bool& outExited) noexcept;
    static double sampleProcCpuPercentLocked(VmRuntimeContext& ctx) noexcept;
    static uint32_t sampleProcRssMb(pid_t pid) noexcept;
    static double sampleDeviceThermalCelsius() noexcept;

    std::mutex                                                         initMutex_;
    mutable std::shared_mutex                                          registryMutex_;
    std::unordered_map<std::string, std::shared_ptr<VmRuntimeContext>> vms_;
};

} // namespace concorde::engine
