<div align="center">

# ConcordeOS — OxygenOS 16 Edition

**Zero-host-root Android-inside-Android virtualization platform running a custom, pre-rooted ARM64 AOSP GSI with 1:1 OnePlus OxygenOS 16 visual, typographic, and motion parity.**

[![CI Verify](https://github.com/taezeem14/concorde-os/actions/workflows/ci-verify.yml/badge.svg)](https://github.com/taezeem14/concorde-os/actions/workflows/ci-verify.yml)
[![Build Host APKs](https://github.com/taezeem14/concorde-os/actions/workflows/build-host-apk.yml/badge.svg)](https://github.com/taezeem14/concorde-os/actions/workflows/build-host-apk.yml)
[![Build ConcordeOS ROM](https://github.com/taezeem14/concorde-os/actions/workflows/build-concorde-rom.yml/badge.svg)](https://github.com/taezeem14/concorde-os/actions/workflows/build-concorde-rom.yml)
[![Latest Host Release](https://img.shields.io/badge/Host_Release-v16.1.0--mach1-EB0028?style=flat-square&logo=github)](https://github.com/taezeem14/concorde-os/releases/tag/v16.1.0-mach1)
[![Latest ROM Release](https://img.shields.io/badge/ARM64_ROM-rom--v16.1.0--mach1-1DB954?style=flat-square&logo=android)](https://github.com/taezeem14/concorde-os/releases/tag/rom-v16.1.0-mach1)

![Android API](https://img.shields.io/badge/Android-API%2028--35%20(9%E2%80%9316)-1DB954?style=flat-square&logo=android)
![C++20 NDK](https://img.shields.io/badge/Native-C%2B%2B20%20NDK%20%7C%2016KB%20Pages-EB0028?style=flat-square&logo=cplusplus)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21%20%7C%20Compose-1A73E8?style=flat-square&logo=kotlin)
![Zero Host Root](https://img.shields.io/badge/Host%20Root-Not%20Required-000000?style=flat-square)
![Signing](https://img.shields.io/badge/APK%20Signing-v1%20%2F%20v2%20%2F%20v3-5E6AD2?style=flat-square)

[Downloads](#downloads) • [Highlights](#oxygenos-16-highlights) • [Architecture](#system-architecture) • [Suite Apps](#concordeos-system-suite) • [Quickstart](#quickstart) • [Troubleshooting](#troubleshooting) • [Docs](#documentation)

</div>

---

## Downloads

Pre-built artifacts are compiled and signed on GitHub Actions from commit `4bf99de` (`minSdk = 28`, Android 9 Pie through Android 16, v1/v2/v3 APK signing). Always verify checksums before installing or flashing.

### Host Hypervisor App — [`v16.1.0-mach1`](https://github.com/taezeem14/concorde-os/releases/tag/v16.1.0-mach1)

| Artifact | Size | Notes | Download |
| :--- | ---: | :--- | :---: |
| **`ConcordeOS-Host-Release.apk`** | 55.0 MB | Zipaligned & v1/v2/v3 signed (recommended) | [Download](https://github.com/taezeem14/concorde-os/releases/download/v16.1.0-mach1/ConcordeOS-Host-Release.apk) |
| **`ConcordeOS-Host-Debug.apk`** | 72.2 MB | Debug build for diagnostics | [Download](https://github.com/taezeem14/concorde-os/releases/download/v16.1.0-mach1/ConcordeOS-Host-Debug.apk) |
| `SHA256SUMS-host.txt` | 186 B | SHA-256 checksums | [Download](https://github.com/taezeem14/concorde-os/releases/download/v16.1.0-mach1/SHA256SUMS-host.txt) |

### Full ARM64 AOSP GSI & System Suite — [`rom-v16.1.0-mach1`](https://github.com/taezeem14/concorde-os/releases/tag/rom-v16.1.0-mach1)

| Artifact | Size | Description | Download |
| :--- | ---: | :--- | :---: |
| **`concorde-os-16.1.0-mach1-arm64.tar.zst`** | 902.8 MB | Repacked ARM64 AOSP GSI rootfs (`zstd -9`) | [Download](https://github.com/taezeem14/concorde-os/releases/download/rom-v16.1.0-mach1/concorde-os-16.1.0-mach1-arm64.tar.zst) |
| `ConcordeLauncher.apk` | 58.1 MB | Standalone OxygenOS 16 launcher & Flux Themes 2.0 | [Download](https://github.com/taezeem14/concorde-os/releases/download/rom-v16.1.0-mach1/ConcordeLauncher.apk) |
| `ConcordeSettings.apk` | 58.0 MB | Grouped Settings, About Bento Grid & Trinity Engine | [Download](https://github.com/taezeem14/concorde-os/releases/download/rom-v16.1.0-mach1/ConcordeSettings.apk) |
| `ConcordeSystemUI.apk` | 58.0 MB | Fluid Cloud, Split Control Center & Open Canvas | [Download](https://github.com/taezeem14/concorde-os/releases/download/rom-v16.1.0-mach1/ConcordeSystemUI.apk) |
| `ConcordeTerminal.apk` | 57.9 MB | Multi-tab ARM64 shell with `su` bridge & extra keys | [Download](https://github.com/taezeem14/concorde-os/releases/download/rom-v16.1.0-mach1/ConcordeTerminal.apk) |
| `ConcordeSuperuser.apk` | 57.9 MB | `concorde-sud` policy manager, ring auth & Stealth | [Download](https://github.com/taezeem14/concorde-os/releases/download/rom-v16.1.0-mach1/ConcordeSuperuser.apk) |
| `rom-manifest.json` | 1.7 KB | OTA catalog manifest for Host ROM Hub | [Download](https://github.com/taezeem14/concorde-os/releases/download/rom-v16.1.0-mach1/rom-manifest.json) |
| `SHA256SUMS.txt` | 189 B | SHA-256 checksums | [Download](https://github.com/taezeem14/concorde-os/releases/download/rom-v16.1.0-mach1/SHA256SUMS.txt) |

> **Compatibility note:** The Host APK and all 5 suite APKs target `minSdk = 28` (Android 9+). Full guest container virtualization requires an **ARM64 (`arm64-v8a`)** device; standalone preview mode works across the suite APKs when the container Unix sockets are unbound.

---

## OxygenOS 16 Highlights

- **Pure OLED Dark & Ceramic Light Dual Themes:** True `#000000` OLED canvas (`#141416` elevated cards) and `#F7F7F9` Ceramic Light canvas (`#FFFFFF` cards), WCAG AA semantic contrast helpers (`oxygenOnAccent`, `oxygenSemanticText`), dynamic edge-to-edge system bar luminance, and API-adaptive Gaussian glass with `1dp` specular borders.
- **Bundled Static OFL Typography (API 28–35 Safe):** 9 static TTF font files bundled directly inside `:shared-design` — no variable-font tables (`fvar`/`STAT`) so rendering stays identical on Android 9 through 16:
  - **One Sans** (Light, Regular, Medium, SemiBold, Bold) — *Plus Jakarta Sans*
  - **Flux Serif** (Regular) — *DM Serif Display*
  - **Concorde Mono** (Regular, Medium, Bold) — *JetBrains Mono*
  - Automatic tabular numerals (`tnum`) and OnePlus signature **Red `1`** (`#EB0028`) glyph styling via `RedOneText` and `OnePlusClockText`.
- **Parallel Processing 2.0 Motion & Micro-Interactions:**
  - `oxygenPressScale` spring squish feedback on cards, tiles, chips, tabs, and dock buttons.
  - `oxygenEntranceReveal` staggered rise + scale entrance animations across feeds and settings groups.
  - `oxygenShimmer` specular light sweep on hero cards, active transfers, and booting VM states.
  - `AnimatedRedOneCounter` rolling vertical digit transitions for clocks, uptime, RAM, and sliders.
  - Fluid thumb stretch (`22dp → 25dp`) on `OxygenSwitch`, sliding bottom navigation dock indicator, concentric `#EB0028` hold-to-unlock `RefractiveRingUnlock` rings, and interruptible rubber-band overscroll.
- **Zero Host Root, Fail-Closed Guest Root:** Keep your daily driver unrooted while running an isolated guest `concorde-sud` broker that fails closed whenever the Fluid Cloud approval bridge is unreachable or times out, paired with one-tap **Stealth Unmount**.
- **Chunked Encrypted Atomic Snapshots (`CONCORDE_SNAP_V2`):** Constant-memory streaming Argon2id + per-256 KiB chunk AES-256-GCM `.tar.zst` backups (with legacy `CONCORDE_SNAP_V1` read compatibility, per-chunk AAD, and atomic swap + rollback).
- **Hardened OTA & Archive Security:** Resumable HTTP `Range` downloads with ETag validation, HTTPS downgrade rejection, constant-time SHA-256 verification (all-zero placeholders rejected), and strict Tar-Slip / symlink containment checking.

---

## System Architecture

```mermaid
flowchart TD
    subgraph Host["Unrooted Host Android (API 28-35 / Android 9-16)"]
        UI["host-app (Jetpack Compose)\nControl Deck - ROM Hub - Viewport - Settings"]
        Svc["ConcordeVmService\nOTA Engine - V2 Argon2id+AES-GCM Snapshots"]
        JNI["ConcordeNativeBridge (JNI, UTF-8 safe)"]
        subgraph NDK["native-engine (C++20 NDK, 16 KB aligned)"]
            Sup["ContainerSupervisor\nW^X nativeLibraryDir Shims"]
            Comp["SurfaceCompositor\nANativeWindow + memfd Ring (15/60 fps)"]
            IPC["IpcBridge (epoll, bounded TX)\nconcorde_ctrl.sock - concorde_input.sock"]
        end
    end

    subgraph Guest["Isolated ConcordeOS Guest (ARM64 AOSP GSI)"]
        Init["init.concorde.rc + concorde_bootstrap"]
        Sud["concorde-sud (fail-closed) + su Wrapper"]
        RRO["ConcordeOxygenTheme RRO (priority 999)"]
        Suite["5 Built-in OxygenOS 16 APKs\nLauncher - SystemUI - Settings\nSuperuser - Terminal"]
    end

    UI --> Svc
    UI --> JNI
    Svc --> JNI
    JNI --> Sup
    JNI --> Comp
    JNI --> IPC
    Sup ==>|"execve(libconcorde_bootstrap.so)"| Init
    Comp <==>|"Double-Buffered RGBA_8888"| Suite
    IPC <==>|"uint32_be JSON-RPC 2.0"| Init
    IPC <==>|"Root Grant, Stealth & Audit"| Sud
    Sud <--> Suite
```

---

## ConcordeOS System Suite

All 5 guest apps share `:shared-design` and `:shared-protocol`, compile cleanly for API 28–35, and include standalone preview behavior when booted outside the container:

| App | Package | Key Capabilities |
| :--- | :--- | :--- |
| **ConcordeLauncher** | `com.concorde.os.launcher` | Flux Themes 2.0 editor, persisted `1×1` / `1×2` / `2×2` resizable tiles & shortcuts, Concorde Shelf, Fuzzy App Drawer with A–Z drag scrubbing, and Smart Sidebar |
| **ConcordeSystemUI** | `com.concorde.os.systemui` | Fluid Cloud live-alert capsule with overflow queue, Split Control Center, responsive Media Player card, vertical drag sliders, reorderable quick tiles, and Open Canvas split launcher |
| **ConcordeSettings** | `com.concorde.os.settings` | Searchable grouped settings (preserved across navigation), About ConcordeOS Bento spec grid with real `StatFs` storage, Trinity Engine lab, Hardware Identity Spoofer (`build.prop` preview), and `/sdcard/ConcordeShare` inspector |
| **ConcordeSuperuser** | `com.concorde.os.superuser` | `concorde-sud` JSON-RPC client (`root.stealth_unmount` + `root.decision`), hold-to-confirm `RefractiveRingUnlock` approval dialog (no bypass button), persistent per-app policies, module scanner, and audit log (`allowBackup="false"`) |
| **ConcordeTerminal** | `com.concorde.os.terminal` | Multi-tab shell with per-tab drafts/modifiers, cancellable commands (`Stop` / `ESC`), 50 ms batched 2,000-line ring buffer, `TextFieldValue` arrow-key cursor, `SelectionContainer`, Light/Dark ANSI contrast, and `guest.ping` diagnostics |

---

## Feature Comparison

| Capability | **ConcordeOS** | VMOS Pro | Twoyi | Waydroid / Chroot |
| :--- | :---: | :---: | :---: | :---: |
| **Host Root Required** | **No (Zero Host Root)** | No (ADB helper on A12+) | No | Yes (Linux kernel / container) |
| **Android 9–16 (`minSdk 28`) + W^X Shims** | **Yes (`libconcorde_*.so` PIE)** | Partial | Legacy | N/A |
| **16 KB Page-Size Alignment (A15/A16)** | **Yes (`-Wl,-z,max-page-size=16384`)** | Varies | No | Host-dependent |
| **Pre-Rooted Guest + Fail-Closed Stealth** | **Yes (`concorde-sud` + Fluid Cloud)** | Paid VIP / Magisk | Limited | Manual |
| **OxygenOS 16 Design, Fonts & Physics** | **Native (`:shared-design`)** | Stock/skinned ROMs | Stock AOSP | Stock LineageOS |
| **Fluid Cloud Host↔Guest Live Alerts** | **Yes (`FluidCloudStateMachine`)** | No | No | No |
| **Encrypted Streaming Snapshots** | **V2 Argon2id + AES-256-GCM `.tar.zst`** | Unencrypted backups | No | Manual tar |
| **Open-Source Cloud GSI Pipeline** | **Yes (GitHub Actions)** | Closed source | Archived | Community scripts |

---

## Monorepo Structure

```text
concorde-os/
├── .github/workflows/
│   ├── ci-verify.yml               # shellcheck, ruff, pytest, C++20 check, 9-module unit tests & debug APKs
│   ├── build-host-apk.yml          # Builds NDK + Host App Debug/Release APKs (v1/v2/v3 signed) & Releases
│   └── build-concorde-rom.yml      # Builds 5 rom-apps + repacks ARM64 AOSP GSI -> GitHub Release
├── gradle/libs.versions.toml       # Centralized catalog (AGP 8.7.3, Kotlin 2.0.21, Compose BOM 2024.12.01)
├── shared-design/                  # OxygenOS 16 tokens, 9 static OFL TTF fonts, GaussianGlass, OxygenMotion
├── shared-protocol/                # Pure Kotlin IPC envelopes, IpcFrameCodec, FluidCloud, Spoof presets
├── native-engine/                  # C++20 NDK runtime, JNI bridge, compositor, epoll IPC, W^X shims
├── host-app/                       # Hypervisor app (Control Deck, ROM Hub, Live Viewport, Settings)
├── rom-apps/                       # 5 OxygenOS 16 guest system APKs (suite v16.1.0, minSdk 28)
│   ├── concorde-launcher/
│   ├── concorde-systemui/
│   ├── concorde-settings/
│   ├── concorde-superuser/
│   └── concorde-terminal/
├── rom-builder/                    # Python/Bash GSI fetcher, ext4 patcher, RRO theme, 60fps bootanim
└── docs/                           # Architecture, OxygenOS Design Spec, Kernel Constraints, Build Guide
```

---

## Quickstart

### 1. Install on an Android Phone (Android 9–16)

1. Download **`ConcordeOS-Host-Release.apk`** from [`v16.1.0-mach1`](https://github.com/taezeem14/concorde-os/releases/tag/v16.1.0-mach1) and verify its hash against `SHA256SUMS-host.txt`.
2. Install the APK (enable *Install unknown apps* if prompted).
3. Open **ROM Hub**, tap **Check for Updates** to load the latest verified `rom-manifest.json`, and download the ARM64 GSI — or tap **Sideload Local Archive** to import `concorde-os-16.1.0-mach1-arm64.tar.zst`.
4. *(Android 12–16 hosts)* Run the **Phantom Process Killer Helper** commands in the next section (also copyable directly inside **Host Settings**).

### 2. Disable Android 12–16 Phantom Process Killer (Wireless ADB)

Stock Android 12–16 terminates background child processes once more than 32 phantom processes exist (`Signal 9`). Run once via Wireless Debugging or desktop ADB:

```bash
adb shell "/system/bin/device_config set_sync_disabled_for_tests persistent"
adb shell "/system/bin/device_config put activity_manager max_phantom_processes 2147483647"
adb shell settings put global settings_enable_monitor_phantom_procs false
```

### 3. Build & Test Locally

```bash
# Run unit tests across all 9 Gradle modules
./gradlew \
  :shared-protocol:test \
  :shared-design:testDebugUnitTest \
  :native-engine:testDebugUnitTest \
  :host-app:testDebugUnitTest \
  :rom-apps:concorde-launcher:testDebugUnitTest \
  :rom-apps:concorde-systemui:testDebugUnitTest \
  :rom-apps:concorde-settings:testDebugUnitTest \
  :rom-apps:concorde-superuser:testDebugUnitTest \
  :rom-apps:concorde-terminal:testDebugUnitTest

# Assemble Host Hypervisor APK (requires Android SDK 35, CMake 3.22.1, NDK 26.1.10909125)
./gradlew :host-app:assembleDebug :host-app:assembleRelease
```

### 4. Validate the ROM Builder (`--dry-run`)

```bash
ruff check rom-builder
pytest rom-builder -v
python3 rom-builder/build_gsi.py --version 16.1.0-mach1 --dry-run
```

This checks shell scripts, overlay XMLs, and `init.concorde.rc`, renders the 1080×1920@60fps `ZIP_STORED` boot animation, packages a staged `.tar.zst`, and emits `SHA256SUMS.txt` + `rom-manifest.json`.

### 5. Trigger a Cloud ARM64 AOSP GSI Release

1. Open **Actions → Build ConcordeOS ROM (ARM64 AOSP GSI)** on GitHub, click **Run workflow**, set `rom_version`, optionally override `gsi_source_url` (blank uses TrebleDroid `ci-20250415` vanilla ARM64), and set `dry_run` to `false`.
2. Or push a release tag matching `rom-v*` (Host APKs release on `v*`):

```bash
git tag v16.1.0-mach1 && git tag rom-v16.1.0-mach1
git push origin v16.1.0-mach1 rom-v16.1.0-mach1
```

---

## Troubleshooting

| Symptom | Cause & Fix |
| :--- | :--- |
| **APK parsing error on Android 9** | Ensure you install **`v16.1.0-mach1`** (or `v16.0.1-mach1+`), which lowers `minSdk` to `28` and signs with v1/v2/v3. Older `v16.0.0-mach1` required API 29. |
| **VM closes abruptly with Signal 9** | Android 12–16 Phantom Process Killer terminated child processes. Run the 3 ADB commands from **Host Settings → Phantom Process Killer Helper**. |
| **OTA refuses to install offline catalog** | By design, the built-in offline fallback manifest carries an all-zero placeholder SHA-256 and refuses unverified installation. Connect to refresh the live `rom-manifest.json` or sideload a verified `.tar.zst`. |
| **Standalone suite APKs show "Preview" / unavailable sockets** | Expected when launching `ConcordeSystemUI`, `ConcordeSuperuser`, `ConcordeSettings`, or `ConcordeTerminal` directly on a host phone outside a booted ConcordeOS guest container. |
| **Display/RAM/Trinity changes while VM is running** | Saved immediately to Room DB; restart the guest VM instance for compositor geometry, memory pool, and scheduler updates to take full effect. |

---

## Documentation

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — Hypervisor topology, IPC framing, shared-memory compositor, and encrypted snapshot format
- [docs/OXYGEN_DESIGN_SPEC.md](docs/OXYGEN_DESIGN_SPEC.md) — OxygenOS 16 visual tokens, **Red `1`** rule, glass blur, typography, and Parallel Processing 2.0 motion physics
- [docs/KERNEL_CONSTRAINTS.md](docs/KERNEL_CONSTRAINTS.md) — W^X `jniLibs`, 16 KB page alignment, Phantom Process Killer, and isolated guest root security model
- [docs/ROM_BUILD_GUIDE.md](docs/ROM_BUILD_GUIDE.md) — Customizing `rom-builder/`, RRO overlays, pre-installed APKs, and cloud GSI releases

---

## Credits & Open-Source Fonts

- **Typography (SIL Open Font License 1.1):** *Plus Jakarta Sans* (`One Sans`), *DM Serif Display* (`Flux Serif`), and *JetBrains Mono* (`Concorde Mono`).
- **Upstream Base GSI:** Built on TrebleDroid AOSP ARM64 AB Vanilla GSI releases (`ci-20250415`).
- **Compression & Crypto:** `zstd-jni`, Apache Commons Compress, and Bouncy Castle (`Argon2id`).

> **Scope note:** Android/NDK compilation and all 9 Gradle unit test suites are verified in CI on `ubuntu-latest`. Real-device behavior (especially unprivileged namespace permissions and OEM background limits) varies across Android 9–16 kernels and ROMs; please report device-specific findings via GitHub Issues.
