#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <string>
#include <string_view>
#include <vector>

#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

namespace concorde::hwc {

// Mirror of SharedFramebufferHeader in concorde_engine.hpp (kept header-independent for standalone PIE shims)
inline constexpr uint32_t kFbMagic      = 0x43464230u; // 'CFB0'
inline constexpr uint32_t kFbVersion    = 1u;
inline constexpr uint32_t kFbRingSlots  = 2u;

struct alignas(64) FramebufferHeader {
    uint32_t              magic;
    uint32_t              version;
    uint32_t              width;
    uint32_t              height;
    uint32_t              stridePixels;
    uint32_t              format;
    std::atomic<uint32_t> guestReady;
    std::atomic<uint32_t> activeSlot;
    std::atomic<uint64_t> frameSeq;
    uint64_t              lastPublishTimeNs;
    uint32_t              slotByteSize;
    uint32_t              slotOffsets[kFbRingSlots];
};

// Mirror of PackedInputFrame (32 bytes exact)
#pragma pack(push, 1)
struct InputFrame {
    uint16_t magic;       // 0x4349 'CI'
    uint8_t  kind;        // 1 = Touch, 2 = Key
    uint8_t  version;     // 1
    int16_t  action;
    int16_t  pointerId;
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
    } data;
    int64_t eventTimeNs;
};
#pragma pack(pop)
static_assert(sizeof(InputFrame) == 32, "InputFrame wire layout must be 32 bytes");

inline constexpr uint16_t kInputMagic = 0x4349u;

[[nodiscard]] inline constexpr uint32_t rgba(uint8_t r, uint8_t g, uint8_t b, uint8_t a = 0xFFu) noexcept {
    return static_cast<uint32_t>(r) |
           (static_cast<uint32_t>(g) << 8u) |
           (static_cast<uint32_t>(b) << 16u) |
           (static_cast<uint32_t>(a) << 24u);
}

struct ElfInspection {
    std::string relPath;
    bool        exists{false};
    bool        isElf64Arm64{false};
    uint16_t    machine{0};
    uint64_t    sizeBytes{0};
};

inline ElfInspection inspectElf64(const std::string& rootfsDir, const std::string& relPath) noexcept {
    ElfInspection info{};
    info.relPath = relPath;
    const std::string full = rootfsDir + relPath;
    struct stat st{};
    if (::stat(full.c_str(), &st) != 0) {
        return info;
    }
    info.exists = true;
    info.sizeBytes = static_cast<uint64_t>(st.st_size);
    if (!S_ISREG(st.st_mode) || st.st_size < 20) {
        return info;
    }
    const int fd = ::open(full.c_str(), O_RDONLY | O_CLOEXEC);
    if (fd < 0) {
        return info;
    }
    uint8_t hdr[20]{};
    const ssize_t n = ::read(fd, hdr, sizeof(hdr));
    ::close(fd);
    if (n == 20 && hdr[0] == 0x7Fu && hdr[1] == 'E' && hdr[2] == 'L' && hdr[3] == 'F') {
        const uint8_t elfClass = hdr[4]; // 2 = ELFCLASS64
        const uint16_t eMachine = static_cast<uint16_t>(hdr[18]) |
                                  static_cast<uint16_t>(static_cast<uint16_t>(hdr[19]) << 8u);
        info.machine = eMachine;
        info.isElf64Arm64 = (elfClass == 2u && eMachine == 183u); // EM_AARCH64 == 183
    }
    return info;
}

inline std::string readPropFromFile(const std::string& path, std::string_view key) {
    std::ifstream in(path);
    if (!in.is_open()) {
        return {};
    }
    std::string line;
    const std::string prefix = std::string(key) + "=";
    while (std::getline(in, line)) {
        if (!line.empty() && line.back() == '\r') {
            line.pop_back();
        }
        if (line.rfind(prefix, 0) == 0) {
            return line.substr(prefix.size());
        }
    }
    return {};
}

// ============================================================================
// Compact 5x7 ASCII Bitmap Font (0x20..0x7E) for crisp zero-dependency HWC text
// Each byte encodes 5 columns in bits 4..0 (MSB = leftmost pixel).
// ============================================================================
inline const uint8_t* glyph5x7(char c) noexcept {
    static constexpr uint8_t kSpace[7] = {0, 0, 0, 0, 0, 0, 0};
    static constexpr uint8_t kFont[95][7] = {
        {0x00,0x00,0x00,0x00,0x00,0x00,0x00}, // ' '
        {0x04,0x04,0x04,0x04,0x04,0x00,0x04}, // '!'
        {0x0A,0x0A,0x0A,0x00,0x00,0x00,0x00}, // '"'
        {0x0A,0x0A,0x1F,0x0A,0x1F,0x0A,0x0A}, // '#'
        {0x04,0x0F,0x14,0x0E,0x05,0x1E,0x04}, // '$'
        {0x18,0x19,0x02,0x04,0x08,0x13,0x03}, // '%'
        {0x0C,0x12,0x14,0x08,0x15,0x12,0x0D}, // '&'
        {0x0C,0x04,0x08,0x00,0x00,0x00,0x00}, // '\''
        {0x02,0x04,0x08,0x08,0x08,0x04,0x02}, // '('
        {0x08,0x04,0x02,0x02,0x02,0x04,0x08}, // ')'
        {0x00,0x04,0x15,0x0E,0x15,0x04,0x00}, // '*'
        {0x00,0x04,0x04,0x1F,0x04,0x04,0x00}, // '+'
        {0x00,0x00,0x00,0x00,0x0C,0x04,0x08}, // ','
        {0x00,0x00,0x00,0x1F,0x00,0x00,0x00}, // '-'
        {0x00,0x00,0x00,0x00,0x00,0x0C,0x0C}, // '.'
        {0x00,0x01,0x02,0x04,0x08,0x10,0x00}, // '/'
        {0x0E,0x11,0x13,0x15,0x19,0x11,0x0E}, // '0'
        {0x04,0x0C,0x04,0x04,0x04,0x04,0x0E}, // '1'
        {0x0E,0x11,0x01,0x02,0x04,0x08,0x1F}, // '2'
        {0x1F,0x02,0x04,0x02,0x01,0x11,0x0E}, // '3'
        {0x02,0x06,0x0A,0x12,0x1F,0x02,0x02}, // '4'
        {0x1F,0x10,0x1E,0x01,0x01,0x11,0x0E}, // '5'
        {0x06,0x08,0x10,0x1E,0x11,0x11,0x0E}, // '6'
        {0x1F,0x01,0x02,0x04,0x08,0x08,0x08}, // '7'
        {0x0E,0x11,0x11,0x0E,0x11,0x11,0x0E}, // '8'
        {0x0E,0x11,0x11,0x0F,0x01,0x02,0x0C}, // '9'
        {0x00,0x0C,0x0C,0x00,0x0C,0x0C,0x00}, // ':'
        {0x00,0x0C,0x0C,0x00,0x0C,0x04,0x08}, // ';'
        {0x02,0x04,0x08,0x10,0x08,0x04,0x02}, // '<'
        {0x00,0x00,0x1F,0x00,0x1F,0x00,0x00}, // '='
        {0x08,0x04,0x02,0x01,0x02,0x04,0x08}, // '>'
        {0x0E,0x11,0x01,0x02,0x04,0x00,0x04}, // '?'
        {0x0E,0x11,0x01,0x0D,0x15,0x15,0x0E}, // '@'
        {0x0E,0x11,0x11,0x1F,0x11,0x11,0x11}, // 'A'
        {0x1E,0x11,0x11,0x1E,0x11,0x11,0x1E}, // 'B'
        {0x0E,0x11,0x10,0x10,0x10,0x11,0x0E}, // 'C'
        {0x1C,0x12,0x11,0x11,0x11,0x12,0x1C}, // 'D'
        {0x1F,0x10,0x10,0x1E,0x10,0x10,0x1F}, // 'E'
        {0x1F,0x10,0x10,0x1E,0x10,0x10,0x10}, // 'F'
        {0x0E,0x11,0x10,0x17,0x11,0x11,0x0F}, // 'G'
        {0x11,0x11,0x11,0x1F,0x11,0x11,0x11}, // 'H'
        {0x0E,0x04,0x04,0x04,0x04,0x04,0x0E}, // 'I'
        {0x07,0x02,0x02,0x02,0x02,0x12,0x0C}, // 'J'
        {0x11,0x12,0x14,0x18,0x14,0x12,0x11}, // 'K'
        {0x10,0x10,0x10,0x10,0x10,0x10,0x1F}, // 'L'
        {0x11,0x1B,0x15,0x15,0x11,0x11,0x11}, // 'M'
        {0x11,0x11,0x19,0x15,0x13,0x11,0x11}, // 'N'
        {0x0E,0x11,0x11,0x11,0x11,0x11,0x0E}, // 'O'
        {0x1E,0x11,0x11,0x1E,0x10,0x10,0x10}, // 'P'
        {0x0E,0x11,0x11,0x11,0x15,0x12,0x0D}, // 'Q'
        {0x1E,0x11,0x11,0x1E,0x14,0x12,0x11}, // 'R'
        {0x0F,0x10,0x10,0x0E,0x01,0x01,0x1E}, // 'S'
        {0x1F,0x04,0x04,0x04,0x04,0x04,0x04}, // 'T'
        {0x11,0x11,0x11,0x11,0x11,0x11,0x0E}, // 'U'
        {0x11,0x11,0x11,0x11,0x11,0x0A,0x04}, // 'V'
        {0x11,0x11,0x11,0x15,0x15,0x15,0x0A}, // 'W'
        {0x11,0x11,0x0A,0x04,0x0A,0x11,0x11}, // 'X'
        {0x11,0x11,0x11,0x0A,0x04,0x04,0x04}, // 'Y'
        {0x1F,0x01,0x02,0x04,0x08,0x10,0x1F}, // 'Z'
        {0x0E,0x08,0x08,0x08,0x08,0x08,0x0E}, // '['
        {0x00,0x10,0x08,0x04,0x02,0x01,0x00}, // '\\'
        {0x0E,0x02,0x02,0x02,0x02,0x02,0x0E}, // ']'
        {0x04,0x0A,0x11,0x00,0x00,0x00,0x00}, // '^'
        {0x00,0x00,0x00,0x00,0x00,0x00,0x1F}, // '_'
        {0x08,0x04,0x02,0x00,0x00,0x00,0x00}, // '`'
        {0x00,0x00,0x0E,0x01,0x0F,0x11,0x0F}, // 'a'
        {0x10,0x10,0x16,0x19,0x11,0x11,0x1E}, // 'b'
        {0x00,0x00,0x0E,0x10,0x10,0x11,0x0E}, // 'c'
        {0x01,0x01,0x0D,0x13,0x11,0x11,0x0F}, // 'd'
        {0x00,0x00,0x0E,0x11,0x1F,0x10,0x0E}, // 'e'
        {0x06,0x09,0x08,0x1C,0x08,0x08,0x08}, // 'f'
        {0x00,0x0F,0x11,0x11,0x0F,0x01,0x0E}, // 'g'
        {0x10,0x10,0x16,0x19,0x11,0x11,0x11}, // 'h'
        {0x04,0x00,0x0C,0x04,0x04,0x04,0x0E}, // 'i'
        {0x02,0x00,0x06,0x02,0x02,0x12,0x0C}, // 'j'
        {0x10,0x10,0x12,0x14,0x18,0x14,0x12}, // 'k'
        {0x0C,0x04,0x04,0x04,0x04,0x04,0x0E}, // 'l'
        {0x00,0x00,0x1A,0x15,0x15,0x11,0x11}, // 'm'
        {0x00,0x00,0x16,0x19,0x11,0x11,0x11}, // 'n'
        {0x00,0x00,0x0E,0x11,0x11,0x11,0x0E}, // 'o'
        {0x00,0x00,0x1E,0x11,0x1E,0x10,0x10}, // 'p'
        {0x00,0x00,0x0D,0x13,0x0F,0x01,0x01}, // 'q'
        {0x00,0x00,0x16,0x19,0x10,0x10,0x10}, // 'r'
        {0x00,0x00,0x0E,0x10,0x0E,0x01,0x1E}, // 's'
        {0x08,0x08,0x1C,0x08,0x08,0x09,0x06}, // 't'
        {0x00,0x00,0x11,0x11,0x11,0x13,0x0D}, // 'u'
        {0x00,0x00,0x11,0x11,0x11,0x0A,0x04}, // 'v'
        {0x00,0x00,0x11,0x11,0x15,0x15,0x0A}, // 'w'
        {0x00,0x00,0x11,0x0A,0x04,0x0A,0x11}, // 'x'
        {0x00,0x00,0x11,0x11,0x0F,0x01,0x0E}, // 'y'
        {0x00,0x00,0x1F,0x02,0x04,0x08,0x1F}, // 'z'
        {0x02,0x04,0x04,0x08,0x04,0x04,0x02}, // '{'
        {0x04,0x04,0x04,0x04,0x04,0x04,0x04}, // '|'
        {0x08,0x04,0x04,0x02,0x04,0x04,0x08}, // '}'
        {0x00,0x00,0x08,0x15,0x02,0x00,0x00}, // '~'
    };
    const auto uc = static_cast<unsigned char>(c);
    if (uc < 0x20u || uc > 0x7Eu) {
        return kSpace;
    }
    return kFont[uc - 0x20u];
}

struct Canvas {
    uint32_t* pixels{nullptr};
    int32_t   width{0};
    int32_t   height{0};
    int32_t   stride{0};

    void clear(uint32_t color) noexcept {
        for (int32_t y = 0; y < height; ++y) {
            std::fill_n(pixels + static_cast<size_t>(y) * stride, width, color);
        }
    }

    void fillRect(int32_t x, int32_t y, int32_t w, int32_t h, uint32_t color) noexcept {
        const int32_t x0 = std::max(0, x);
        const int32_t y0 = std::max(0, y);
        const int32_t x1 = std::min(width, x + w);
        const int32_t y1 = std::min(height, y + h);
        for (int32_t py = y0; py < y1; ++py) {
            std::fill_n(pixels + static_cast<size_t>(py) * stride + x0, x1 - x0, color);
        }
    }

    void fillRoundedRect(int32_t x, int32_t y, int32_t w, int32_t h, int32_t r, uint32_t color) noexcept {
        const int32_t cr = std::min({r, w / 2, h / 2});
        fillRect(x + cr, y, w - cr * 2, h, color);
        fillRect(x, y + cr, w, h - cr * 2, color);
        fillCircle(x + cr, y + cr, cr, color);
        fillCircle(x + w - cr - 1, y + cr, cr, color);
        fillCircle(x + cr, y + h - cr - 1, cr, color);
        fillCircle(x + w - cr - 1, y + h - cr - 1, cr, color);
    }

    void strokeRect(int32_t x, int32_t y, int32_t w, int32_t h, int32_t t, uint32_t color) noexcept {
        fillRect(x, y, w, t, color);
        fillRect(x, y + h - t, w, t, color);
        fillRect(x, y, t, h, color);
        fillRect(x + w - t, y, t, h, color);
    }

    void fillCircle(int32_t cx, int32_t cy, int32_t r, uint32_t color) noexcept {
        if (r <= 0) return;
        const int32_t r2 = r * r;
        const int32_t y0 = std::max(0, cy - r);
        const int32_t y1 = std::min(height - 1, cy + r);
        for (int32_t y = y0; y <= y1; ++y) {
            const int32_t dy = y - cy;
            const int32_t x0 = std::max(0, cx - r);
            const int32_t x1 = std::min(width - 1, cx + r);
            uint32_t* row = pixels + static_cast<size_t>(y) * stride;
            for (int32_t x = x0; x <= x1; ++x) {
                const int32_t dx = x - cx;
                if (dx * dx + dy * dy <= r2) {
                    row[x] = color;
                }
            }
        }
    }

    void strokeCircle(int32_t cx, int32_t cy, int32_t r, int32_t thickness, uint32_t color) noexcept {
        if (r <= 0) return;
        const int32_t rOuter = r;
        const int32_t rInner = std::max(0, r - thickness);
        const int32_t ro2 = rOuter * rOuter;
        const int32_t ri2 = rInner * rInner;
        const int32_t y0 = std::max(0, cy - rOuter);
        const int32_t y1 = std::min(height - 1, cy + rOuter);
        for (int32_t y = y0; y <= y1; ++y) {
            const int32_t dy = y - cy;
            const int32_t x0 = std::max(0, cx - rOuter);
            const int32_t x1 = std::min(width - 1, cx + rOuter);
            uint32_t* row = pixels + static_cast<size_t>(y) * stride;
            for (int32_t x = x0; x <= x1; ++x) {
                const int32_t dx = x - cx;
                const int32_t d2 = dx * dx + dy * dy;
                if (d2 <= ro2 && d2 >= ri2) {
                    row[x] = color;
                }
            }
        }
    }

    void drawText(
        int32_t x,
        int32_t y,
        std::string_view text,
        int32_t scale,
        uint32_t color,
        bool redOnes = false
    ) noexcept {
        const uint32_t kRed = rgba(0xEB, 0x00, 0x28);
        int32_t curX = x;
        for (const char ch : text) {
            if (curX + 5 * scale > width) break;
            const uint8_t* g = glyph5x7(ch);
            const uint32_t ink = (redOnes && ch == '1') ? kRed : color;
            for (int32_t row = 0; row < 7; ++row) {
                const uint8_t bits = g[row];
                if (bits == 0) continue;
                for (int32_t col = 0; col < 5; ++col) {
                    if ((bits & (1u << (4 - col))) != 0) {
                        fillRect(curX + col * scale, y + row * scale, scale, scale, ink);
                    }
                }
            }
            curX += 6 * scale;
        }
    }
};

} // namespace concorde::hwc
