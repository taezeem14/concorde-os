#include "concorde_binder.hpp"
#include "concorde_hwc.hpp"

#include <algorithm>
#include <array>
#include <chrono>
#include <csignal>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <deque>
#include <sstream>
#include <string>
#include <vector>

#include <fcntl.h>
#include <poll.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/un.h>
#include <unistd.h>

#if defined(__ANDROID__)
#include <android/log.h>
#define HWC_LOGI(fmt, ...) __android_log_print(ANDROID_LOG_INFO, "ConcordeHwc", fmt __VA_OPT__(,) __VA_ARGS__)
#define HWC_LOGW(fmt, ...) __android_log_print(ANDROID_LOG_WARN, "ConcordeHwc", fmt __VA_OPT__(,) __VA_ARGS__)
#else
#define HWC_LOGI(fmt, ...) do { if (false) { std::fprintf(stderr, fmt __VA_OPT__(,) __VA_ARGS__); } } while (false)
#define HWC_LOGW(fmt, ...) do { if (false) { std::fprintf(stderr, fmt __VA_OPT__(,) __VA_ARGS__); } } while (false)
#endif

namespace {

using namespace concorde::hwc;
using namespace concorde::binder;

volatile std::sig_atomic_t gStopRequested = 0;

void handleStopSignal(int /*signo*/) noexcept {
    gStopRequested = 1;
}

struct SharedFbMapping {
    int                fd{-1};
    bool               ownsFd{false};
    void*              base{nullptr};
    size_t             totalBytes{0};
    FramebufferHeader* header{nullptr};

    bool openFromEnv() {
        const char* fdEnv = std::getenv("CONCORDE_FB_SHM_FD");
        if (fdEnv != nullptr && *fdEnv != '\0') {
            const int envFd = std::atoi(fdEnv);
            if (envFd >= 3) {
                struct stat st{};
                if (::fstat(envFd, &st) == 0 && st.st_size >= static_cast<off_t>(sizeof(FramebufferHeader))) {
                    fd = envFd;
                    ownsFd = false;
                    totalBytes = static_cast<size_t>(st.st_size);
                }
            }
        }
        if (fd < 0) {
            const char* pathEnv = std::getenv("CONCORDE_FB_SHM_PATH");
            if (pathEnv != nullptr && *pathEnv != '\0') {
                const int pathFd = ::open(pathEnv, O_RDWR | O_CLOEXEC);
                if (pathFd >= 0) {
                    struct stat st{};
                    if (::fstat(pathFd, &st) == 0 && st.st_size >= static_cast<off_t>(sizeof(FramebufferHeader))) {
                        fd = pathFd;
                        ownsFd = true;
                        totalBytes = static_cast<size_t>(st.st_size);
                    } else {
                        ::close(pathFd);
                    }
                }
            }
        }
        if (fd < 0) {
            return false;
        }
        void* mapped = ::mmap(nullptr, totalBytes, PROT_READ | PROT_WRITE, MAP_SHARED, fd, 0);
        if (mapped == MAP_FAILED || mapped == nullptr) {
            if (ownsFd) {
                ::close(fd);
            }
            fd = -1;
            return false;
        }
        auto* hdr = static_cast<FramebufferHeader*>(mapped);
        if (hdr->magic != kFbMagic || hdr->version != kFbVersion ||
            hdr->width == 0u || hdr->height == 0u || hdr->stridePixels < hdr->width) {
            ::munmap(mapped, totalBytes);
            if (ownsFd) {
                ::close(fd);
            }
            fd = -1;
            return false;
        }
        const size_t slotBytes = static_cast<size_t>(hdr->stridePixels) * static_cast<size_t>(hdr->height) * 4u;
        for (uint32_t i = 0u; i < kFbRingSlots; ++i) {
            const size_t off = hdr->slotOffsets[i];
            if (off < sizeof(FramebufferHeader) || (off & 3u) != 0u || off > totalBytes || slotBytes > totalBytes - off) {
                ::munmap(mapped, totalBytes);
                if (ownsFd) {
                    ::close(fd);
                }
                fd = -1;
                return false;
            }
        }
        base = mapped;
        header = hdr;
        return true;
    }

    uint32_t* backBuffer(uint32_t& outSlot) noexcept {
        const uint32_t cur = header->activeSlot.load(std::memory_order_acquire) % kFbRingSlots;
        outSlot = (cur + 1u) % kFbRingSlots;
        return reinterpret_cast<uint32_t*>(static_cast<uint8_t*>(base) + header->slotOffsets[outSlot]);
    }

    void present(uint32_t slot, uint64_t nowNs) noexcept {
        header->lastPublishTimeNs = nowNs;
        header->activeSlot.store(slot, std::memory_order_release);
        header->frameSeq.fetch_add(1u, std::memory_order_release);
        header->guestReady.store(1u, std::memory_order_release);
    }

    void close() noexcept {
        if (header != nullptr) {
            header->guestReady.store(0u, std::memory_order_release);
        }
        if (base != nullptr && totalBytes > 0u) {
            ::munmap(base, totalBytes);
            base = nullptr;
            header = nullptr;
        }
        if (ownsFd && fd >= 0) {
            ::close(fd);
        }
        fd = -1;
    }
};

struct TouchPoint {
    int32_t  x{0};
    int32_t  y{0};
    uint64_t bornMs{0};
};

struct HitRect {
    int32_t x{0};
    int32_t y{0};
    int32_t w{0};
    int32_t h{0};

    [[nodiscard]] bool contains(int32_t px, int32_t py) const noexcept {
        return px >= x && px < x + w && py >= y && py < y + h;
    }
};

struct RootfsReport {
    std::string                 androidVer{"unknown"};
    std::string                 model{"unknown"};
    std::string                 concordeVer{"unknown"};
    std::vector<ElfInspection>  bins;
    bool                        hasSystemDir{false};
};

RootfsReport scanRootfs(const std::string& rootfsDir) {
    RootfsReport r{};
    struct stat st{};
    r.hasSystemDir = (::stat((rootfsDir + "/system").c_str(), &st) == 0 && S_ISDIR(st.st_mode));
    const std::string propPath = rootfsDir + "/system/build.prop";
    const std::string rel = readPropFromFile(propPath, "ro.build.version.release");
    if (!rel.empty()) r.androidVer = rel;
    const std::string mdl = readPropFromFile(propPath, "ro.product.system.model");
    if (!mdl.empty()) {
        r.model = mdl;
    } else {
        const std::string mdl2 = readPropFromFile(propPath, "ro.product.model");
        if (!mdl2.empty()) r.model = mdl2;
    }
    const std::string cver = readPropFromFile(propPath, "ro.concorde.version");
    if (!cver.empty()) r.concordeVer = cver;

    r.bins = {
        inspectElf64(rootfsDir, "/system/bin/init"),
        inspectElf64(rootfsDir, "/system/bin/app_process64"),
        inspectElf64(rootfsDir, "/system/bin/servicemanager"),
        inspectElf64(rootfsDir, "/system/bin/surfaceflinger"),
        inspectElf64(rootfsDir, "/system/lib64/libbinder.so"),
        inspectElf64(rootfsDir, "/system/bin/sh"),
    };
    return r;
}

std::string jsonPickString(std::string_view json, std::string_view key) {
    const std::string needle = "\"" + std::string(key) + "\"";
    const size_t pos = json.find(needle);
    if (pos == std::string_view::npos) return {};
    size_t i = json.find(':', pos + needle.size());
    if (i == std::string_view::npos) return {};
    ++i;
    while (i < json.size() && (json[i] == ' ' || json[i] == '\t')) ++i;
    if (i >= json.size()) return {};
    if (json[i] == '"') {
        ++i;
        std::string out;
        while (i < json.size() && json[i] != '"') {
            if (json[i] == '\\' && i + 1u < json.size()) ++i;
            out.push_back(json[i++]);
        }
        return out;
    }
    const size_t start = i;
    while (i < json.size() && json[i] != ',' && json[i] != '}' && json[i] != ']') ++i;
    return std::string(json.substr(start, i - start));
}

int connectNonBlockingUnix(const std::string& path) noexcept {
    sockaddr_un addr{};
    if (path.empty() || path.size() >= sizeof(addr.sun_path)) {
        return -1;
    }
    const int fd = ::socket(AF_UNIX, SOCK_STREAM | SOCK_NONBLOCK | SOCK_CLOEXEC, 0);
    if (fd < 0) {
        return -1;
    }
    addr.sun_family = AF_UNIX;
    std::memcpy(addr.sun_path, path.c_str(), path.size() + 1u);
    if (::connect(fd, reinterpret_cast<const sockaddr*>(&addr), sizeof(addr)) != 0 &&
        errno != EINPROGRESS) {
        ::close(fd);
        return -1;
    }
    return fd;
}

uint64_t nowMs() noexcept {
    return static_cast<uint64_t>(
        std::chrono::duration_cast<std::chrono::milliseconds>(
            std::chrono::steady_clock::now().time_since_epoch()
        ).count()
    );
}

uint64_t nowNs() noexcept {
    return static_cast<uint64_t>(
        std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now().time_since_epoch()
        ).count()
    );
}

uint64_t nowUs() noexcept {
    return static_cast<uint64_t>(
        std::chrono::duration_cast<std::chrono::microseconds>(
            std::chrono::steady_clock::now().time_since_epoch()
        ).count()
    );
}

int runHwcDaemon(const std::string& rootfsDir, const std::string& socketDir) {
    struct sigaction sa{};
    sa.sa_handler = handleStopSignal;
    sigemptyset(&sa.sa_mask);
    sa.sa_flags = 0;
    ::sigaction(SIGTERM, &sa, nullptr);
    ::sigaction(SIGINT, &sa, nullptr);
    ::sigaction(SIGHUP, &sa, nullptr);
    std::signal(SIGPIPE, SIG_IGN);

    SharedFbMapping fb{};
    if (!fb.openFromEnv()) {
        HWC_LOGW("CONCORDE_FB_SHM_FD unavailable; running headless without framebuffer output");
        return 2;
    }

    const int32_t W = static_cast<int32_t>(fb.header->width);
    const int32_t H = static_cast<int32_t>(fb.header->height);
    const int32_t stride = static_cast<int32_t>(fb.header->stridePixels);

    // Pre-render static OxygenOS 16 OLED runtime console chrome into baseFrame for fast memcpy per frame.
    std::vector<uint32_t> baseFrame(static_cast<size_t>(stride) * static_cast<size_t>(H), rgba(0, 0, 0));
    Canvas bg{baseFrame.data(), W, H, stride};

    const uint32_t kBg       = rgba(0x00, 0x00, 0x00);
    const uint32_t kCard     = rgba(0x13, 0x13, 0x17);
    const uint32_t kCardAlt  = rgba(0x1A, 0x1A, 0x20);
    const uint32_t kBorder   = rgba(0x2B, 0x2B, 0x33);
    const uint32_t kRed      = rgba(0xEB, 0x00, 0x28);
    const uint32_t kEmerald  = rgba(0x00, 0xC8, 0x53);
    const uint32_t kBlue     = rgba(0x1A, 0x73, 0xE8);
    const uint32_t kAmber    = rgba(0xFF, 0xA7, 0x26);
    const uint32_t kWhite    = rgba(0xF5, 0xF5, 0xF7);
    const uint32_t kMuted    = rgba(0x9A, 0x9A, 0xA6);
    const uint32_t kSubtle   = rgba(0x6C, 0x6C, 0x78);

    bg.clear(kBg);
    // Top Header Bar
    bg.fillRoundedRect(36, 72, W - 72, 176, 28, kCard);
    bg.fillRect(68, 108, 10, 104, kRed);
    bg.drawText(98, 104, "ConcordeOS 16 Runtime", 4, kWhite, true);
    bg.drawText(98, 152, "PHASE 1 USERSPACE CONSOLE", 3, kEmerald, false);
    bg.drawText(98, 192, "BINDER + CFB0 SHMEM + INPUT LIVE", 2, kMuted, false);

    // Card 1: Daemons & Binder Stats
    bg.fillRoundedRect(36, 276, W - 72, 320, 28, kCard);
    bg.drawText(68, 308, "USERSPACE DAEMONS & BINDER BROKER", 3, kBlue, false);
    bg.fillRect(68, 344, W - 136, 2, kBorder);

    // Card 2: Rootfs ELF64 Inspection
    bg.fillRoundedRect(36, 624, W - 72, 412, 28, kCard);
    bg.drawText(68, 656, "GUEST ROOTFS & ELF64 PROBE", 3, kAmber, false);
    bg.fillRect(68, 692, W - 136, 2, kBorder);

    // Card 3: Interactive Actions
    const HitRect btnPing{36, 1064, 324, 104};
    const HitRect btnScan{378, 1064, 324, 104};
    const HitRect btnClear{720, 1064, 324, 104};

    bg.fillRoundedRect(btnPing.x, btnPing.y, btnPing.w, btnPing.h, 24, kRed);
    bg.drawText(btnPing.x + 36, btnPing.y + 40, "PING BINDER", 3, kWhite, false);

    bg.fillRoundedRect(btnScan.x, btnScan.y, btnScan.w, btnScan.h, 24, kCardAlt);
    bg.strokeRect(btnScan.x, btnScan.y, btnScan.w, btnScan.h, 2, kBorder);
    bg.drawText(btnScan.x + 42, btnScan.y + 40, "SCAN ROOTFS", 3, kWhite, false);

    bg.fillRoundedRect(btnClear.x, btnClear.y, btnClear.w, btnClear.h, 24, kCardAlt);
    bg.strokeRect(btnClear.x, btnClear.y, btnClear.w, btnClear.h, 2, kBorder);
    bg.drawText(btnClear.x + 42, btnClear.y + 40, "CLEAR TRAIL", 3, kWhite, false);

    // Card 4: Live Touch & Key Canvas
    const int32_t padX = 36;
    const int32_t padY = 1196;
    const int32_t padW = W - 72;
    const int32_t padH = 740;
    bg.fillRoundedRect(padX, padY, padW, padH, 28, kCard);
    bg.drawText(padX + 32, padY + 28, "LIVE INPUT SURFACE (concorde_input.sock)", 2, kEmerald, false);
    bg.fillRect(padX + 32, padY + 62, padW - 64, 2, kBorder);
    // Subtle alignment grid inside touch pad
    for (int32_t gx = padX + 96; gx < padX + padW - 32; gx += 120) {
        bg.fillRect(gx, padY + 76, 1, padH - 104, rgba(0x20, 0x20, 0x28));
    }
    for (int32_t gy = padY + 136; gy < padY + padH - 32; gy += 120) {
        bg.fillRect(padX + 32, gy, padW - 64, 1, rgba(0x20, 0x20, 0x28));
    }

    // Card 5: Honest Architecture Status Banner
    bg.fillRoundedRect(36, 1968, W - 72, 232, 28, kCard);
    bg.fillRect(68, 2002, 8, 164, kAmber);
    bg.drawText(94, 2002, "AOSP STATUS", 3, kAmber, false);
    bg.drawText(94, 2046, "Binder, HWC shmem & Input run live under app UID.", 2, kWhite, false);
    bg.drawText(94, 2082, "Full Android Zygote/SurfaceFlinger requires a", 2, kMuted, false);
    bg.drawText(94, 2116, "patched userspace AOSP rootfs (Phase 2).", 2, kMuted, false);
    bg.drawText(94, 2154, "Zero host root required  |  16KB page aligned", 2, kSubtle, false);

    // State
    RootfsReport rootfs = scanRootfs(rootfsDir);
    const std::string binderSock = socketDir + "/concorde_binder.sock";
    const std::string inputSock = socketDir + "/concorde_input.sock";
    const std::string propsPath = socketDir + "/guest.props";

    int binderFd = -1;
    uint32_t binderSeq = 1u;
    bool binderRegistered = false;
    uint32_t initServiceHandle = 0u;
    std::string binderClientsStr = "0";
    std::string binderServicesStr = "0";
    std::string binderTxStr = "0";
    std::string binderServiceNames = "-";
    std::vector<uint8_t> binderRx;
    size_t binderRxOff = 0u;
    std::string lastBinderPing = "Tap PING BINDER";
    uint32_t pendingPingSeq = 0u;
    uint64_t pendingPingStartUs = 0u;
    uint32_t pendingStatsSeq = 0u;
    uint32_t pendingGetInitSeq = 0u;

    int inputFd = -1;
    std::vector<uint8_t> inputRx;
    std::deque<TouchPoint> trail;
    int32_t lastTouchX = -1;
    int32_t lastTouchY = -1;
    bool touchDown = false;
    uint64_t touchCount = 0u;
    int32_t lastKeyCode = -1;
    std::string actionBanner = "Ready";

    std::string propBinderPid = "-";
    std::string propSudPid = "-";
    std::string propInitPid = "-";
    const uint64_t bootMs = nowMs();
    uint64_t lastStatsMs = 0u;
    uint64_t lastPropsMs = 0u;
    uint64_t frameCount = 0u;
    bool splashDelayComplete = false;

    auto sendBinderReq = [&](BinderOp op, const std::vector<uint8_t>& body) -> uint32_t {
        if (binderFd < 0) return 0u;
        const uint32_t seq = binderSeq++;
        if (!sendBinderFrameBlocking(binderFd, op, seq, body)) {
            ::close(binderFd);
            binderFd = -1;
            binderRegistered = false;
            initServiceHandle = 0u;
            return 0u;
        }
        return seq;
    };

    auto registerHwcServices = [&]() {
        std::vector<uint8_t> regBody;
        appendString(regBody, "concorde-hwc");
        (void)sendBinderReq(BinderOp::RegisterClient, regBody);

        const std::array<const char*, 4> services = {
            "concorde.surfaceflinger",
            "concorde.hwc",
            "concorde.input",
            "concorde.display",
        };
        for (const char* name : services) {
            std::vector<uint8_t> body;
            appendString(body, name);
            appendString(body, "com.concorde.os.I" + std::string(name + 9));
            (void)sendBinderReq(BinderOp::AddService, body);
        }

        std::vector<uint8_t> q;
        appendString(q, "concorde.init");
        pendingGetInitSeq = sendBinderReq(BinderOp::GetService, q);
        binderRegistered = (binderFd >= 0);
    };

    auto processBinderInbound = [&]() {
        if (binderFd < 0) return;
        uint8_t buf[8192];
        while (true) {
            const ssize_t n = ::recv(binderFd, buf, sizeof(buf), 0);
            if (n > 0) {
                binderRx.insert(binderRx.end(), buf, buf + n);
            } else if (n == 0) {
                ::close(binderFd);
                binderFd = -1;
                binderRegistered = false;
                initServiceHandle = 0u;
                binderRx.clear();
                binderRxOff = 0u;
                return;
            } else if (errno == EINTR) {
                continue;
            } else {
                break;
            }
        }
        while (binderRx.size() - binderRxOff >= 4u) {
            size_t lenOff = binderRxOff;
            uint32_t payloadLen = 0u;
            if (!readU32(binderRx.data(), binderRx.size(), lenOff, payloadLen) ||
                payloadLen < kBinderHeaderSize ||
                payloadLen > kMaxBinderFrameSize) {
                ::close(binderFd);
                binderFd = -1;
                binderRegistered = false;
                initServiceHandle = 0u;
                binderRx.clear();
                binderRxOff = 0u;
                return;
            }
            if (binderRx.size() - binderRxOff < 4u + payloadLen) {
                break;
            }
            BinderMessage msg{};
            if (decodeBinderPayload(binderRx.data() + binderRxOff + 4u, payloadLen, msg)) {
                if (msg.op == BinderOp::Transact) {
                    // Incoming transaction targeting one of our registered services -> reply live status
                    const std::string replyText = "hwc_ok:frames=" + std::to_string(frameCount) +
                                                  ":touches=" + std::to_string(touchCount);
                    std::vector<uint8_t> rbody;
                    appendU32(rbody, kBinderStatusOk);
                    appendString(rbody, replyText);
                    (void)sendBinderFrameBlocking(binderFd, BinderOp::TransactReply, msg.seq, rbody);
                } else if (msg.op == BinderOp::Response) {
                    size_t off = 0u;
                    uint32_t status = kBinderStatusErr;
                    if (readU32(msg.body.data(), msg.body.size(), off, status)) {
                        if (msg.seq == pendingStatsSeq && status == kBinderStatusOk) {
                            std::string json;
                            if (readString(msg.body.data(), msg.body.size(), off, json)) {
                                const std::string c = jsonPickString(json, "clients");
                                const std::string s = jsonPickString(json, "services");
                                const std::string tx = jsonPickString(json, "transactions");
                                if (!c.empty()) binderClientsStr = c;
                                if (!s.empty()) binderServicesStr = s;
                                if (!tx.empty()) binderTxStr = tx;
                                // Compact service names list
                                std::string names;
                                size_t search = 0u;
                                while (true) {
                                    const size_t k = json.find("\"name\":\"", search);
                                    if (k == std::string::npos) break;
                                    const size_t start = k + 8u;
                                    const size_t end = json.find('"', start);
                                    if (end == std::string::npos) break;
                                    std::string nm = json.substr(start, end - start);
                                    if (nm.rfind("concorde.", 0) == 0) nm.erase(0, 9);
                                    if (!names.empty()) names += ", ";
                                    names += nm;
                                    search = end + 1u;
                                }
                                binderServiceNames = names.empty() ? "-" : names;
                            }
                        } else if (msg.seq == pendingGetInitSeq && status == kBinderStatusOk) {
                            uint32_t handle = 0u;
                            if (readU32(msg.body.data(), msg.body.size(), off, handle)) {
                                initServiceHandle = handle;
                            }
                        } else if (msg.seq == pendingPingSeq) {
                            const uint64_t rttUs = (nowUs() > pendingPingStartUs) ? (nowUs() - pendingPingStartUs) : 0u;
                            if (status == kBinderStatusOk) {
                                std::string replyStr;
                                (void)readString(msg.body.data(), msg.body.size(), off, replyStr);
                                lastBinderPing = "OK " + std::to_string(rttUs) + "us " +
                                                 (replyStr.empty() ? "pong" : replyStr.substr(0, 22));
                            } else {
                                lastBinderPing = "ERR status=" + std::to_string(status);
                            }
                            pendingPingSeq = 0u;
                        }
                    }
                }
            }
            binderRxOff += 4u + payloadLen;
            if (binderRxOff == binderRx.size()) {
                binderRx.clear();
                binderRxOff = 0u;
            }
        }
    };

    auto triggerBinderPing = [&]() {
        if (binderFd < 0) {
            lastBinderPing = "Binder offline";
            return;
        }
        pendingPingStartUs = nowUs();
        if (initServiceHandle > 0u) {
            std::vector<uint8_t> parcel;
            appendString(parcel, "ping");
            std::vector<uint8_t> body;
            appendU32(body, initServiceHandle);
            appendU32(body, 1u); // code=1 (PING_INIT)
            appendU32(body, 0u); // flags=0 (two-way)
            appendBytes(body, parcel.data(), parcel.size());
            pendingPingSeq = sendBinderReq(BinderOp::Transact, body);
        } else {
            pendingPingSeq = sendBinderReq(BinderOp::Ping, {});
        }
        actionBanner = "Binder round-trip dispatched";
    };

    auto processInputInbound = [&]() {
        if (inputFd < 0) return;
        uint8_t buf[1024];
        while (true) {
            const ssize_t n = ::recv(inputFd, buf, sizeof(buf), 0);
            if (n > 0) {
                inputRx.insert(inputRx.end(), buf, buf + n);
            } else if (n == 0) {
                ::close(inputFd);
                inputFd = -1;
                inputRx.clear();
                return;
            } else if (errno == EINTR) {
                continue;
            } else {
                break;
            }
        }
        while (inputRx.size() >= sizeof(InputFrame)) {
            InputFrame f{};
            std::memcpy(&f, inputRx.data(), sizeof(InputFrame));
            inputRx.erase(inputRx.begin(), inputRx.begin() + static_cast<ptrdiff_t>(sizeof(InputFrame)));
            if (f.magic != kInputMagic) {
                continue;
            }
            if (f.kind == 1u) {
                const int32_t tx = std::clamp(static_cast<int32_t>(f.data.touch.x), 0, W - 1);
                const int32_t ty = std::clamp(static_cast<int32_t>(f.data.touch.y), 0, H - 1);
                lastTouchX = tx;
                lastTouchY = ty;
                const int act = f.action & 0xFF;
                if (act == 0 || act == 5) {
                    touchDown = true;
                    ++touchCount;
                    if (btnPing.contains(tx, ty)) {
                        triggerBinderPing();
                    } else if (btnScan.contains(tx, ty)) {
                        rootfs = scanRootfs(rootfsDir);
                        actionBanner = "Rootfs rescanned";
                    } else if (btnClear.contains(tx, ty)) {
                        trail.clear();
                        actionBanner = "Touch trail cleared";
                    }
                } else if (act == 1 || act == 3 || act == 6) {
                    touchDown = false;
                }
                if (ty >= padY + 66 && ty < padY + padH - 12 && tx >= padX + 12 && tx < padX + padW - 12) {
                    trail.push_back(TouchPoint{tx, ty, nowMs()});
                    while (trail.size() > 96u) {
                        trail.pop_front();
                    }
                }
            } else if (f.kind == 2u) {
                lastKeyCode = f.data.key.keyCode;
                actionBanner = "Key event code=" + std::to_string(lastKeyCode);
            }
        }
    };

    HWC_LOGI("concorde-hwc started (%dx%d, rootfs=%s)", W, H, rootfsDir.c_str());

    while (gStopRequested == 0) {
        const uint64_t tNowMs = nowMs();

        if (binderFd < 0) {
            const int cfd = connectBinderSocket(binderSock, 150);
            if (cfd >= 0) {
                const int fl = ::fcntl(cfd, F_GETFL, 0);
                if (fl >= 0) (void)::fcntl(cfd, F_SETFL, fl | O_NONBLOCK);
                binderFd = cfd;
                binderRegistered = false;
                registerHwcServices();
            }
        } else if (!binderRegistered) {
            registerHwcServices();
        } else {
            processBinderInbound();
            if (tNowMs - lastStatsMs >= 900u) {
                pendingStatsSeq = sendBinderReq(BinderOp::GetStats, {});
                if (initServiceHandle == 0u) {
                    std::vector<uint8_t> q;
                    appendString(q, "concorde.init");
                    pendingGetInitSeq = sendBinderReq(BinderOp::GetService, q);
                }
                lastStatsMs = tNowMs;
            }
        }

        if (inputFd < 0) {
            inputFd = connectNonBlockingUnix(inputSock);
        } else {
            processInputInbound();
        }

        if (tNowMs - lastPropsMs >= 1200u) {
            propInitPid = readPropFromFile(propsPath, "sys.concorde.init.pid");
            propBinderPid = readPropFromFile(propsPath, "sys.concorde.binder.pid");
            propSudPid = readPropFromFile(propsPath, "sys.concorde.sud.pid");
            if (propInitPid.empty()) propInitPid = "-";
            if (propBinderPid.empty()) propBinderPid = "-";
            if (propSudPid.empty()) propSudPid = "-";
            lastPropsMs = tNowMs;
        }

        // Wait ~1.6s after spawn so the Concorde orbital boot splash animates cleanly before handoff.
        if (!splashDelayComplete) {
            if (tNowMs - bootMs >= 1600u) {
                splashDelayComplete = true;
            } else {
                ::usleep(40'000);
                continue;
            }
        }

        // Expire old touch trail points smoothly
        while (!trail.empty() && tNowMs - trail.front().bornMs > 3200u) {
            trail.pop_front();
        }

        uint32_t slot = 0u;
        uint32_t* dst = fb.backBuffer(slot);
        std::memcpy(dst, baseFrame.data(), baseFrame.size() * sizeof(uint32_t));
        Canvas c{dst, W, H, stride};

        // Top-right live heartbeat dot + frame count
        const bool pulseOn = ((tNowMs / 500u) % 2u) == 0u;
        c.fillCircle(W - 88, 128, 11, pulseOn ? kEmerald : rgba(0x00, 0x6A, 0x2C));
        c.drawText(W - 220, 168, "F:" + std::to_string(frameCount), 2, kMuted, true);

        // Card 1: Daemons & Binder Stats
        const std::string lineDaemons =
            "init:" + propInitPid + "  binder:" + propBinderPid +
            "  sud:" + propSudPid + "  hwc:" + std::to_string(static_cast<int>(::getpid()));
        c.drawText(68, 368, lineDaemons, 2, kWhite, true);
        c.drawText(68, 404,
            "Binder Sock: " + std::string(binderFd >= 0 ? "CONNECTED" : "RECONNECTING") +
            "   Clients: " + binderClientsStr + "   Services: " + binderServicesStr +
            "   Tx: " + binderTxStr,
            2, binderFd >= 0 ? kEmerald : kAmber, false);
        c.drawText(68, 440, "Services: " + binderServiceNames.substr(0, 56), 2, kMuted, false);
        c.drawText(68, 476, "Binder Ping: " + lastBinderPing.substr(0, 52), 2, kWhite, false);
        c.drawText(68, 512, "Input Sock: " + std::string(inputFd >= 0 ? "ATTACHED" : "WAITING") +
            "   Touches: " + std::to_string(touchCount) +
            "   LastKey: " + (lastKeyCode >= 0 ? std::to_string(lastKeyCode) : "-"),
            2, inputFd >= 0 ? kEmerald : kAmber, false);
        c.drawText(68, 548, "Action: " + actionBanner.substr(0, 54), 2, kSubtle, false);

        // Card 2: Rootfs ELF64 Inspection
        c.drawText(68, 712,
            "Android: " + rootfs.androidVer.substr(0, 12) +
            "   Model: " + rootfs.model.substr(0, 14) +
            "   ROM: " + rootfs.concordeVer.substr(0, 16),
            2, kWhite, false);
        int32_t rowY = 754;
        for (const ElfInspection& bin : rootfs.bins) {
            std::string shortName = bin.relPath;
            if (shortName.size() > 26u) {
                shortName = shortName.substr(shortName.size() - 26u);
            }
            const std::string status = !bin.exists
                ? "MISSING"
                : (bin.isElf64Arm64
                    ? ("ELF64 ARM64  " + std::to_string(bin.sizeBytes / 1024u) + "KB")
                    : ("PRESENT      " + std::to_string(bin.sizeBytes / 1024u) + "KB"));
            const uint32_t col = !bin.exists ? kRed : (bin.isElf64Arm64 ? kEmerald : kAmber);
            c.drawText(68, rowY, shortName, 2, kMuted, false);
            c.drawText(510, rowY, status, 2, col, false);
            rowY += 42;
        }

        // Card 4: Touch trail & crosshair
        for (const TouchPoint& pt : trail) {
            const uint64_t age = tNowMs > pt.bornMs ? (tNowMs - pt.bornMs) : 0u;
            const int32_t rad = static_cast<int32_t>(std::max<int64_t>(4, 22 - static_cast<int64_t>(age / 160u)));
            const uint32_t ringCol = (age < 400u) ? kRed : kBlue;
            c.fillCircle(pt.x, pt.y, rad / 2, ringCol);
        }
        if (lastTouchX >= 0 && lastTouchY >= 0) {
            const std::string coord = "X=" + std::to_string(lastTouchX) +
                                      "  Y=" + std::to_string(lastTouchY) +
                                      (touchDown ? "  DOWN" : "  UP");
            c.drawText(padX + 660, padY + 28, coord, 2, touchDown ? kRed : kWhite, false);
            if (lastTouchY >= padY + 66 && lastTouchY < padY + padH - 10) {
                c.strokeCircle(lastTouchX, lastTouchY, touchDown ? 42 : 28, 3, touchDown ? kRed : kEmerald);
                c.fillRect(lastTouchX - 24, lastTouchY, 48, 2, kWhite);
                c.fillRect(lastTouchX, lastTouchY - 24, 2, 48, kWhite);
            }
        }

        // Footer uptime
        const uint64_t upSec = (tNowMs - bootMs) / 1000u;
        c.drawText(68, H - 110,
            "Uptime: " + std::to_string(upSec) + "s   Framebuffer: " +
            std::to_string(W) + "x" + std::to_string(H) + " RGBA_8888  slot=" + std::to_string(slot),
            2, kSubtle, true);

        fb.present(slot, nowNs());
        ++frameCount;

        // ~30 FPS pacing (fast response, gentle CPU footprint on mid-range ARM64 cores)
        ::usleep(33'000);
    }

    if (binderFd >= 0) ::close(binderFd);
    if (inputFd >= 0) ::close(inputFd);
    fb.close();
    HWC_LOGI("concorde-hwc exited cleanly after %llu frames", static_cast<unsigned long long>(frameCount));
    return 0;
}

} // namespace

int main(int argc, char* argv[]) {
    if (argc >= 2) {
        const std::string_view cmd(argv[1]);
        if (cmd == "--version" || cmd == "-v") {
            std::puts("ConcordeOS Virtual HWC & Shared-Framebuffer Client (concorde-hwc) 1.0.0");
            return 0;
        }
        if (cmd == "--daemon" && argc >= 4) {
            return runHwcDaemon(argv[2], argv[3]);
        }
    }

    std::fprintf(
        stderr,
        "Usage:\n"
        "  libconcorde_hwc.so --version\n"
        "  libconcorde_hwc.so --daemon <rootfsDir> <socketDir>\n"
    );
    return 1;
}
