#include "concorde_engine.hpp"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <limits>

#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <unistd.h>

#if defined(__ANDROID__)
#include <android/native_window.h>
#include <android/sharedmem.h>
#endif

#ifndef MFD_CLOEXEC
#define MFD_CLOEXEC 0x0001U
#endif

namespace concorde::engine {

namespace {

[[nodiscard]] constexpr float clamp01(float v) noexcept {
    return v < 0.0f ? 0.0f : (v > 1.0f ? 1.0f : v);
}

[[nodiscard]] constexpr float smoothstep(float edge0, float edge1, float x) noexcept {
    if (edge1 <= edge0) {
        return x < edge0 ? 0.0f : 1.0f;
    }
    const float t = clamp01((x - edge0) / (edge1 - edge0));
    return t * t * (3.0f - 2.0f * t);
}

[[nodiscard]] constexpr uint32_t packRgba8888(uint8_t r, uint8_t g, uint8_t b, uint8_t a = 0xFFu) noexcept {
    return static_cast<uint32_t>(r) |
           (static_cast<uint32_t>(g) << 8u) |
           (static_cast<uint32_t>(b) << 16u) |
           (static_cast<uint32_t>(a) << 24u);
}

[[nodiscard]] size_t alignUp64(size_t value) noexcept {
    return (value + 63u) & ~static_cast<size_t>(63u);
}

} // namespace

SurfaceCompositor::SurfaceCompositor()
    : splashEpochNs_(
          std::chrono::duration_cast<std::chrono::nanoseconds>(
              std::chrono::steady_clock::now().time_since_epoch()
          ).count()
      ) {}

SurfaceCompositor::~SurfaceCompositor() {
    shutdown();
}

EngineStatus SurfaceCompositor::configureSharedMemory(
    uint32_t width,
    uint32_t height,
    const std::string& fallbackDir
) {
    if (width == 0 || height == 0 || width > 7680 || height > 7680) {
        return EngineStatus::InvalidArgument;
    }

    // Overflow-safe buffer size math
    const uint64_t pixelCount = static_cast<uint64_t>(width) * static_cast<uint64_t>(height);
    if (pixelCount > (std::numeric_limits<size_t>::max() / 16u)) {
        return EngineStatus::InvalidArgument;
    }
    const size_t slotBytes = static_cast<size_t>(pixelCount) * 4u;
    const size_t headerBytes = alignUp64(sizeof(SharedFramebufferHeader));
    const size_t totalBytes = headerBytes + (slotBytes * kFramebufferRingSlots);
    if (totalBytes <= headerBytes || totalBytes > (512u * 1024u * 1024u)) {
        return EngineStatus::InvalidArgument;
    }

    std::lock_guard<std::mutex> shmLock(shmMutex_);
    unmapSharedMemoryLocked();

    int fd = -1;
    std::string fallbackPath;

    // 1. Primary Android 9-16 zero-copy shared memory path: official NDK ASharedMemory_create
    // (uses ashmem on API 28 and memfd on API 29+ without raw syscalls blocked by Zygote seccomp-bpf).
#if defined(__ANDROID__)
    fd = ASharedMemory_create("concorde_fb_ring", totalBytes);
#endif

    // 2. Fallback / non-Android Linux path: memfd_create (guarded to API 29+ on Android)
#if defined(__NR_memfd_create)
    if (fd < 0) {
#if defined(__ANDROID__)
        if (__builtin_available(android 29, *)) {
            fd = static_cast<int>(::syscall(__NR_memfd_create, "concorde_fb_ring", MFD_CLOEXEC));
        }
#else
        fd = static_cast<int>(::syscall(__NR_memfd_create, "concorde_fb_ring", MFD_CLOEXEC));
#endif
        if (fd >= 0) {
            if (::ftruncate(fd, static_cast<off_t>(totalBytes)) != 0) {
                ::close(fd);
                fd = -1;
            }
        }
    }
#endif

    // 3. Fallback to private tmpfs/socketDir mmap backing file
    if (fd < 0 && !fallbackDir.empty()) {
        ::mkdir(fallbackDir.c_str(), 0700);
        fallbackPath = fallbackDir + "/concorde_fb.shm";
        fd = ::open(fallbackPath.c_str(), O_RDWR | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
        if (fd >= 0) {
            if (::ftruncate(fd, static_cast<off_t>(totalBytes)) != 0) {
                ::close(fd);
                ::unlink(fallbackPath.c_str());
                fd = -1;
                fallbackPath.clear();
            }
        }
    }

    if (fd < 0) {
        CONCORDE_LOGE("Failed to allocate shared framebuffer ring (%ux%u)", width, height);
        return EngineStatus::ShmAllocFailed;
    }

    void* mapped = ::mmap(nullptr, totalBytes, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
    if (mapped == MAP_FAILED || mapped == nullptr) {
        ::close(fd);
        if (!fallbackPath.empty()) {
            ::unlink(fallbackPath.c_str());
        }
        return EngineStatus::ShmAllocFailed;
    }

    std::memset(mapped, 0, headerBytes);
    auto* header = static_cast<SharedFramebufferHeader*>(mapped);
    header->magic = kFramebufferMagic;
    header->version = kFramebufferVersion;
    header->width = width;
    header->height = height;
    header->stridePixels = width;
    header->format = 1u; // RGBA_8888
    header->guestReady.store(0u, std::memory_order_relaxed);
    header->activeSlot.store(0u, std::memory_order_relaxed);
    header->frameSeq.store(0u, std::memory_order_relaxed);
    header->lastPublishTimeNs = 0u;
    header->slotByteSize = static_cast<uint32_t>(slotBytes);
    for (uint32_t i = 0; i < kFramebufferRingSlots; ++i) {
        header->slotOffsets[i] = static_cast<uint32_t>(headerBytes + (static_cast<size_t>(i) * slotBytes));
    }

    shmFd_.store(fd, std::memory_order_release);
    shmBase_ = mapped;
    shmTotalBytes_ = totalBytes;
    shmHeader_ = header;
    shmFallbackPath_ = std::move(fallbackPath);
    guestFbAttached_.store(false, std::memory_order_relaxed);
    lastConsumedSeq_ = 0;

    return EngineStatus::Ok;
}

EngineStatus SurfaceCompositor::attachSurface(
    ANativeWindow* window,
    int32_t width,
    int32_t height,
    int32_t dpi
) {
    if (window == nullptr || width <= 0 || height <= 0) {
        return EngineStatus::InvalidArgument;
    }

    const int32_t safeDpi = dpi > 0 ? dpi : 480;
    std::lock_guard<std::mutex> lifecycleLock(lifecycleMutex_);

    std::thread staleThread;
    bool needStartThread = false;

    {
        std::lock_guard<std::mutex> lock(windowMutex_);
        releaseWindowLocked();

#if defined(__ANDROID__)
        ANativeWindow_acquire(window);
        const int32_t geomResult = ANativeWindow_setBuffersGeometry(
            window,
            width,
            height,
            WINDOW_FORMAT_RGBA_8888
        );
        if (geomResult < 0) {
            CONCORDE_LOGW("ANativeWindow_setBuffersGeometry returned %d", geomResult);
            ANativeWindow_release(window);
            return EngineStatus::SurfaceAttachFailed;
        }
#endif

        window_ = window;
        width_.store(width, std::memory_order_relaxed);
        height_.store(height, std::memory_order_relaxed);
        dpi_.store(safeDpi, std::memory_order_relaxed);
        splashEpochNs_.store(
            std::chrono::duration_cast<std::chrono::nanoseconds>(
                std::chrono::steady_clock::now().time_since_epoch()
            ).count(),
            std::memory_order_release
        );

        if (!running_.load(std::memory_order_relaxed)) {
            if (renderThread_.joinable()) {
                staleThread = std::move(renderThread_);
            }
            running_.store(true, std::memory_order_release);
            needStartThread = true;
        }
    }

    // Join outside windowMutex_ so renderLoop cannot deadlock on loopCv_.wait_until re-lock.
    if (staleThread.joinable()) {
        loopCv_.notify_all();
        staleThread.join();
    }

    if (needStartThread) {
        renderThread_ = std::thread(&SurfaceCompositor::renderLoop, this);
    } else {
        loopCv_.notify_all();
    }

    CONCORDE_LOGI("Surface attached (%dx%d @ %d dpi)", width, height, safeDpi);
    return EngineStatus::Ok;
}

EngineStatus SurfaceCompositor::detachSurface() {
    std::lock_guard<std::mutex> lifecycleLock(lifecycleMutex_);
    {
        std::lock_guard<std::mutex> lock(windowMutex_);
        releaseWindowLocked();
        fps_.store(0.0, std::memory_order_relaxed);
        frameTimeMs_.store(0.0, std::memory_order_relaxed);
    }
    loopCv_.notify_all();
    return EngineStatus::Ok;
}

void SurfaceCompositor::setSplashActive(bool active) noexcept {
    splashActive_.store(active, std::memory_order_release);
    loopCv_.notify_all();
}

void SurfaceCompositor::resetGuestFramebuffer() noexcept {
    std::lock_guard<std::mutex> shmLock(shmMutex_);
    if (shmHeader_ != nullptr) {
        shmHeader_->guestReady.store(0u, std::memory_order_release);
        shmHeader_->frameSeq.store(0u, std::memory_order_release);
    }
    guestFbAttached_.store(false, std::memory_order_relaxed);
    lastConsumedSeq_ = 0;
    splashEpochNs_.store(
        std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now().time_since_epoch()
        ).count(),
        std::memory_order_release
    );
}

void SurfaceCompositor::shutdown() noexcept {
    std::lock_guard<std::mutex> lifecycleLock(lifecycleMutex_);
    std::thread threadToJoin;
    {
        std::lock_guard<std::mutex> lock(windowMutex_);
        running_.store(false, std::memory_order_release);
        releaseWindowLocked();
        if (renderThread_.joinable()) {
            threadToJoin = std::move(renderThread_);
        }
    }
    loopCv_.notify_all();
    if (threadToJoin.joinable()) {
        threadToJoin.join();
    }
    {
        std::lock_guard<std::mutex> shmLock(shmMutex_);
        unmapSharedMemoryLocked();
    }
    fps_.store(0.0, std::memory_order_relaxed);
    frameTimeMs_.store(0.0, std::memory_order_relaxed);
}

std::string SurfaceCompositor::sharedMemoryPath() const {
    std::lock_guard<std::mutex> shmLock(shmMutex_);
    return shmFallbackPath_;
}

void SurfaceCompositor::releaseWindowLocked() noexcept {
    if (window_ != nullptr) {
#if defined(__ANDROID__)
        ANativeWindow_release(window_);
#endif
        window_ = nullptr;
    }
}

void SurfaceCompositor::unmapSharedMemoryLocked() noexcept {
    if (shmBase_ != nullptr && shmTotalBytes_ > 0) {
        ::munmap(shmBase_, shmTotalBytes_);
    }
    shmBase_ = nullptr;
    shmHeader_ = nullptr;
    shmTotalBytes_ = 0;

    const int oldFd = shmFd_.exchange(-1, std::memory_order_acq_rel);
    if (oldFd >= 0) {
        ::close(oldFd);
    }
    if (!shmFallbackPath_.empty()) {
        ::unlink(shmFallbackPath_.c_str());
        shmFallbackPath_.clear();
    }
}

void SurfaceCompositor::renderLoop() {
    using Clock = std::chrono::steady_clock;
    constexpr auto kActiveFrameInterval = std::chrono::nanoseconds(16'666'667); // 60.0 FPS
    constexpr auto kIdleFrameInterval = std::chrono::nanoseconds(66'666'667);   // 15.0 FPS ambient

    auto lastPresentTime = Clock::now();
    double smoothedFps = 0.0;
    int consecutiveLockFailures = 0;

    while (running_.load(std::memory_order_acquire)) {
        ANativeWindow* activeWindow = nullptr;
        {
            std::unique_lock<std::mutex> lock(windowMutex_);
            if (window_ == nullptr) {
                loopCv_.wait(lock, [this]() {
                    return !running_.load(std::memory_order_acquire) || window_ != nullptr;
                });
                if (!running_.load(std::memory_order_acquire)) {
                    break;
                }
                lastPresentTime = Clock::now();
                continue;
            }
            activeWindow = window_;
#if defined(__ANDROID__)
            ANativeWindow_acquire(activeWindow);
#endif
        }

        const auto frameStart = Clock::now();
        bool postedFrame = false;

#if defined(__ANDROID__)
        ANativeWindow_Buffer outBuffer{};
        const int32_t lockRc = ANativeWindow_lock(activeWindow, &outBuffer, nullptr);
        if (lockRc == 0) {
            consecutiveLockFailures = 0;
            if (outBuffer.bits != nullptr && outBuffer.width > 0 && outBuffer.height > 0 &&
                outBuffer.stride >= outBuffer.width &&
                (outBuffer.format == WINDOW_FORMAT_RGBA_8888 ||
                 outBuffer.format == WINDOW_FORMAT_RGBX_8888)) {
                auto* dstPixels = static_cast<uint32_t*>(outBuffer.bits);
                bool usedGuestFb = false;
                {
                    std::lock_guard<std::mutex> shmLock(shmMutex_);
                    usedGuestFb = blitGuestFrameLocked(
                        dstPixels,
                        outBuffer.width,
                        outBuffer.height,
                        outBuffer.stride,
                        outBuffer.format
                    );
                }
                if (!usedGuestFb) {
                    const int64_t nowNs = std::chrono::duration_cast<std::chrono::nanoseconds>(
                        frameStart.time_since_epoch()
                    ).count();
                    const int64_t epochNs = splashEpochNs_.load(std::memory_order_acquire);
                    const float elapsedSec = std::max(0.0f, static_cast<float>(nowNs - epochNs) * 1e-9f);
                    renderBootSplashFrame(
                        dstPixels,
                        outBuffer.width,
                        outBuffer.height,
                        outBuffer.stride,
                        elapsedSec
                    );
                }
                postedFrame = true;
            }
            // Always balance a successful ANativeWindow_lock even when bits == nullptr.
            ANativeWindow_unlockAndPost(activeWindow);

            if (postedFrame) {
                const auto frameEnd = Clock::now();
                const double workMs = std::chrono::duration<double, std::milli>(frameEnd - frameStart).count();
                const double intervalSec = std::chrono::duration<double>(frameEnd - lastPresentTime).count();
                lastPresentTime = frameEnd;

                if (intervalSec > 0.0005 && intervalSec < 1.0) {
                    const double instFps = 1.0 / intervalSec;
                    smoothedFps = (smoothedFps <= 0.1) ? instFps : ((smoothedFps * 0.85) + (instFps * 0.15));
                }
                fps_.store(std::clamp(smoothedFps, 0.0, 120.0), std::memory_order_relaxed);
                frameTimeMs_.store(workMs, std::memory_order_relaxed);
                renderedFrames_.fetch_add(1u, std::memory_order_relaxed);
            }
        } else {
            ++consecutiveLockFailures;
            if (consecutiveLockFailures >= 10) {
                CONCORDE_LOGW("Detaching broken ANativeWindow after %d lock failures (rc=%d)", consecutiveLockFailures, lockRc);
                std::lock_guard<std::mutex> lock(windowMutex_);
                if (window_ == activeWindow) {
                    releaseWindowLocked();
                }
                consecutiveLockFailures = 0;
            }
        }
        ANativeWindow_release(activeWindow);
#else
        (void)activeWindow;
        (void)postedFrame;
        (void)lastPresentTime;
        (void)smoothedFps;
        (void)consecutiveLockFailures;
#endif

        const auto interval = (guestFbAttached_.load(std::memory_order_relaxed) ||
                               splashActive_.load(std::memory_order_relaxed))
            ? kActiveFrameInterval
            : kIdleFrameInterval;
        const auto now = Clock::now();
        const auto nextDeadline = std::max(now + std::chrono::milliseconds(1), frameStart + interval);
        std::unique_lock<std::mutex> waitLock(windowMutex_);
        loopCv_.wait_until(waitLock, nextDeadline, [this]() {
            return !running_.load(std::memory_order_acquire);
        });
    }
}

bool SurfaceCompositor::blitGuestFrameLocked(
    uint32_t* dstPixels,
    int32_t dstWidth,
    int32_t dstHeight,
    int32_t dstStridePixels,
    int32_t dstFormat
) noexcept {
    if (shmHeader_ == nullptr || shmBase_ == nullptr || dstPixels == nullptr ||
        dstWidth <= 0 || dstHeight <= 0 || dstStridePixels < dstWidth) {
        guestFbAttached_.store(false, std::memory_order_relaxed);
        return false;
    }

#if defined(__ANDROID__)
    if (dstFormat != WINDOW_FORMAT_RGBA_8888 && dstFormat != WINDOW_FORMAT_RGBX_8888) {
        return false;
    }
#else
    (void)dstFormat;
#endif

    if (shmHeader_->magic != kFramebufferMagic ||
        shmHeader_->guestReady.load(std::memory_order_acquire) == 0u) {
        guestFbAttached_.store(false, std::memory_order_relaxed);
        return false;
    }

    const uint32_t srcW = shmHeader_->width;
    const uint32_t srcH = shmHeader_->height;
    const uint32_t srcStride = shmHeader_->stridePixels;
    const uint32_t slot = shmHeader_->activeSlot.load(std::memory_order_acquire) % kFramebufferRingSlots;
    const size_t offset = shmHeader_->slotOffsets[slot];

    if (srcW == 0 || srcH == 0 || srcStride < srcW ||
        offset < sizeof(SharedFramebufferHeader) ||
        (offset & 3u) != 0u ||
        offset >= shmTotalBytes_) {
        return false;
    }
    const size_t remaining = shmTotalBytes_ - offset;
    if (static_cast<size_t>(srcH) > (remaining / 4u) / static_cast<size_t>(srcStride)) {
        return false;
    }

    const auto* srcPixels = reinterpret_cast<const uint32_t*>(
        static_cast<const uint8_t*>(shmBase_) + offset
    );

    if (static_cast<int32_t>(srcW) == dstWidth && static_cast<int32_t>(srcH) == dstHeight) {
        const size_t rowBytes = static_cast<size_t>(dstWidth) * sizeof(uint32_t);
        for (int32_t y = 0; y < dstHeight; ++y) {
            std::memcpy(
                dstPixels + (static_cast<size_t>(y) * static_cast<size_t>(dstStridePixels)),
                srcPixels + (static_cast<size_t>(y) * static_cast<size_t>(srcStride)),
                rowBytes
            );
        }
    } else {
        // Fast fixed-point nearest/bilinear scanline scaling when guest resolution != viewport
        for (int32_t y = 0; y < dstHeight; ++y) {
            const uint32_t sy = static_cast<uint32_t>(
                (static_cast<uint64_t>(y) * srcH) / static_cast<uint32_t>(dstHeight)
            );
            const uint32_t* srcRow = srcPixels + (static_cast<size_t>(sy) * srcStride);
            uint32_t* dstRow = dstPixels + (static_cast<size_t>(y) * static_cast<size_t>(dstStridePixels));
            for (int32_t x = 0; x < dstWidth; ++x) {
                const uint32_t sx = static_cast<uint32_t>(
                    (static_cast<uint64_t>(x) * srcW) / static_cast<uint32_t>(dstWidth)
                );
                dstRow[x] = srcRow[sx];
            }
        }
    }

    lastConsumedSeq_ = shmHeader_->frameSeq.load(std::memory_order_relaxed);
    guestFbAttached_.store(true, std::memory_order_relaxed);
    return true;
}

void SurfaceCompositor::renderBootSplashFrame(
    uint32_t* dstPixels,
    int32_t width,
    int32_t height,
    int32_t stridePixels,
    float elapsedSeconds
) noexcept {
    if (dstPixels == nullptr || width <= 0 || height <= 0 || stridePixels < width) {
        return;
    }

    // 1. Pure OLED #000000 canvas fill (opaque alpha 0xFF)
    constexpr uint32_t kOledBlack = packRgba8888(0x00u, 0x00u, 0x00u, 0xFFu);
    for (int32_t y = 0; y < height; ++y) {
        uint32_t* row = dstPixels + (static_cast<size_t>(y) * static_cast<size_t>(stridePixels));
        std::fill_n(row, width, kOledBlack);
    }

    // 2. Geometry & kinetic orbital parameters (OxygenOS 16 Red #EB0028 + Crisp White #FFFFFF)
    const float minDim = static_cast<float>(std::min(width, height));
    const float unit = std::clamp(minDim * 0.165f, 44.0f, 240.0f);
    const float cx = static_cast<float>(width) * 0.5f;
    const float cy = static_cast<float>(height) * 0.455f;

    const float outerRadius = unit * 0.96f;
    const float innerRadius = unit * 0.72f;
    const float ringHalfWidth = std::max(1.6f, unit * 0.024f);
    const float aaWidth = 1.35f;

    const float outerAngle = elapsedSeconds * 1.95f;
    const float innerAngle = -elapsedSeconds * 2.85f + 1.1f;
    const float cosOuter = std::cos(outerAngle);
    const float sinOuter = std::sin(outerAngle);
    const float cosInner = std::cos(innerAngle);
    const float sinInner = std::sin(innerAngle);
    const float pulse = 0.5f + 0.5f * std::sin(elapsedSeconds * 2.4f);

    // Bounded emblem rasterization region for sub-millisecond 60fps CPU budget
    const float boxExtent = unit * 1.25f;
    const int32_t minX = std::max(0, static_cast<int32_t>(std::floor(cx - boxExtent)));
    const int32_t maxX = std::min(width - 1, static_cast<int32_t>(std::ceil(cx + boxExtent)));
    const int32_t minY = std::max(0, static_cast<int32_t>(std::floor(cy - boxExtent)));
    const int32_t maxY = std::min(height - 1, static_cast<int32_t>(std::ceil(cy + boxExtent)));

    const float glyphScale = unit * 0.42f;
    const float invGlyphScale = 1.0f / glyphScale;

    for (int32_t y = minY; y <= maxY; ++y) {
        uint32_t* row = dstPixels + (static_cast<size_t>(y) * static_cast<size_t>(stridePixels));
        const float dy = (static_cast<float>(y) + 0.5f) - cy;

        for (int32_t x = minX; x <= maxX; ++x) {
            const float dx = (static_cast<float>(x) + 0.5f) - cx;
            const float distSq = (dx * dx) + (dy * dy);
            const float dist = std::sqrt(distSq);

            // Subtle ambient crimson radial halo (#EB0028 at gentle OLED intensity)
            const float normDist = dist / boxExtent;
            float rAcc = 0.0f;
            float gAcc = 0.0f;
            float bAcc = 0.0f;

            if (normDist < 1.0f) {
                const float halo = (1.0f - normDist) * (1.0f - normDist) * (0.09f + 0.05f * pulse);
                rAcc += 235.0f * halo;
                bAcc += 40.0f * halo;
            }

            // Outer orbiting #FFFFFF white kinetic ring + comet head
            const float dOuter = std::abs(dist - outerRadius);
            if (dOuter < ringHalfWidth + aaWidth * 3.0f && dist > 1.0f) {
                const float rx = (dx * cosOuter) + (dy * sinOuter);
                const float ry = (-dx * sinOuter) + (dy * cosOuter);
                const float sweep = clamp01(((rx / dist) + 0.75f) * 0.58f) *
                                    (ry >= -0.25f * dist ? 1.0f : 0.32f);
                const float ringAlpha = (1.0f - smoothstep(ringHalfWidth - 0.3f, ringHalfWidth + aaWidth, dOuter)) *
                                        (0.14f + 0.86f * sweep);

                const float headDx = rx - outerRadius;
                const float headDist = std::sqrt((headDx * headDx) + (ry * ry));
                const float headGlow = 1.0f - smoothstep(ringHalfWidth * 0.8f, ringHalfWidth * 3.2f, headDist);
                const float wIntensity = clamp01(ringAlpha + headGlow * 0.75f);

                rAcc += (255.0f - rAcc) * wIntensity;
                gAcc += (255.0f - gAcc) * wIntensity;
                bAcc += (255.0f - bAcc) * wIntensity;
            }

            // Inner counter-orbiting #EB0028 Signature Red kinetic ring + comet head
            const float dInner = std::abs(dist - innerRadius);
            if (dInner < ringHalfWidth * 1.15f + aaWidth * 3.5f && dist > 1.0f) {
                const float rx = (dx * cosInner) + (dy * sinInner);
                const float ry = (-dx * sinInner) + (dy * cosInner);
                const float sweep = clamp01(((rx / dist) + 0.80f) * 0.56f) *
                                    (ry <= 0.30f * dist ? 1.0f : 0.25f);
                const float ringAlpha = (1.0f - smoothstep(ringHalfWidth * 0.85f, ringHalfWidth * 1.15f + aaWidth, dInner)) *
                                        (0.18f + 0.82f * sweep);

                const float headDx = rx - innerRadius;
                const float headDist = std::sqrt((headDx * headDx) + (ry * ry));
                const float headGlow = 1.0f - smoothstep(ringHalfWidth, ringHalfWidth * 3.8f, headDist);
                const float redIntensity = clamp01(ringAlpha + headGlow * 0.85f);

                rAcc = rAcc * (1.0f - redIntensity) + 235.0f * redIntensity;
                gAcc = gAcc * (1.0f - redIntensity) + 8.0f * headGlow;
                bAcc = bAcc * (1.0f - redIntensity) + 40.0f * redIntensity;
            }

            // Center Concorde Supersonic Delta Emblem (anti-aliased SDF)
            if (dist < glyphScale * 1.2f) {
                const float gx = std::abs(dx) * invGlyphScale;
                const float gy = dy * invGlyphScale; // -0.95 (nose apex) .. +0.80 (swept tail)
                const float aaG = aaWidth * invGlyphScale;

                const float wingHalfSpan = (gy + 0.95f) * 0.36f;
                const float edgeDelta = wingHalfSpan - gx;
                const float topMask = smoothstep(-0.96f - aaG, -0.96f + aaG, gy);
                const float tailEdge = (0.74f - gx * 0.42f) - gy;
                const float tailMask = smoothstep(-aaG, aaG, tailEdge);
                const float sideMask = smoothstep(-aaG, aaG, edgeDelta);

                // Precision supersonic fuselage channel cutout along lower wing body
                const float slitWidth = 0.042f;
                const float slitMask = (gy > -0.28f)
                    ? smoothstep(slitWidth - aaG * 0.7f, slitWidth + aaG * 0.7f, gx)
                    : 1.0f;

                const float deltaAlpha = topMask * tailMask * sideMask * slitMask;
                if (deltaAlpha > 0.002f) {
                    // Nose cone tip highlighted in OnePlus/Concorde Signature Red (#EB0028)
                    const float noseRedMix = 1.0f - smoothstep(-0.42f, -0.22f, gy);
                    const float glyphR = 255.0f * (1.0f - noseRedMix) + 235.0f * noseRedMix;
                    const float glyphG = 255.0f * (1.0f - noseRedMix);
                    const float glyphB = 255.0f * (1.0f - noseRedMix) + 40.0f * noseRedMix;

                    rAcc = rAcc * (1.0f - deltaAlpha) + glyphR * deltaAlpha;
                    gAcc = gAcc * (1.0f - deltaAlpha) + glyphG * deltaAlpha;
                    bAcc = bAcc * (1.0f - deltaAlpha) + glyphB * deltaAlpha;
                }
            }

            if (rAcc > 0.5f || gAcc > 0.5f || bAcc > 0.5f) {
                const auto r8 = static_cast<uint8_t>(std::clamp(rAcc, 0.0f, 255.0f));
                const auto g8 = static_cast<uint8_t>(std::clamp(gAcc, 0.0f, 255.0f));
                const auto b8 = static_cast<uint8_t>(std::clamp(bAcc, 0.0f, 255.0f));
                row[x] = packRgba8888(r8, g8, b8, 0xFFu);
            }
        }
    }

    // 3. Minimalist OxygenOS 16 pill progress shimmer track below emblem
    const float barCy = cy + unit * 1.48f;
    const float barHalfW = unit * 0.70f;
    const float barHalfH = std::max(2.2f, unit * 0.026f);
    const float shimmerCenter = std::sin(elapsedSeconds * 2.6f) * (barHalfW * 0.62f);
    const float shimmerHalfW = barHalfW * 0.36f;

    const int32_t bMinX = std::max(0, static_cast<int32_t>(std::floor(cx - barHalfW - 3.0f)));
    const int32_t bMaxX = std::min(width - 1, static_cast<int32_t>(std::ceil(cx + barHalfW + 3.0f)));
    const int32_t bMinY = std::max(0, static_cast<int32_t>(std::floor(barCy - barHalfH - 3.0f)));
    const int32_t bMaxY = std::min(height - 1, static_cast<int32_t>(std::ceil(barCy + barHalfH + 3.0f)));

    for (int32_t y = bMinY; y <= bMaxY; ++y) {
        uint32_t* row = dstPixels + (static_cast<size_t>(y) * static_cast<size_t>(stridePixels));
        const float dy = std::abs((static_cast<float>(y) + 0.5f) - barCy);

        for (int32_t x = bMinX; x <= bMaxX; ++x) {
            const float relX = (static_cast<float>(x) + 0.5f) - cx;
            const float clampedX = std::clamp(relX, -(barHalfW - barHalfH), (barHalfW - barHalfH));
            const float pillDist = std::sqrt(((relX - clampedX) * (relX - clampedX)) + (dy * dy));
            const float pillAlpha = 1.0f - smoothstep(barHalfH - 0.5f, barHalfH + 0.9f, pillDist);

            if (pillAlpha > 0.01f) {
                const float activeDist = std::abs(relX - shimmerCenter);
                const float activeMix = 1.0f - smoothstep(shimmerHalfW * 0.55f, shimmerHalfW, activeDist);

                // Track #1F1F23 -> Active #EB0028
                const float rF = (31.0f * (1.0f - activeMix) + 235.0f * activeMix) * pillAlpha;
                const float gF = (31.0f * (1.0f - activeMix)) * pillAlpha;
                const float bF = (35.0f * (1.0f - activeMix) + 40.0f * activeMix) * pillAlpha;

                row[x] = packRgba8888(
                    static_cast<uint8_t>(std::clamp(rF, 0.0f, 255.0f)),
                    static_cast<uint8_t>(std::clamp(gF, 0.0f, 255.0f)),
                    static_cast<uint8_t>(std::clamp(bF, 0.0f, 255.0f)),
                    0xFFu
                );
            }
        }
    }
}

} // namespace concorde::engine
