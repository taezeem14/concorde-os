# ConcordeOS — OxygenOS 16 Edition

[![CI Verify](https://github.com/taezeem14/concorde-os/actions/workflows/ci-verify.yml/badge.svg)](https://github.com/taezeem14/concorde-os/actions/workflows/ci-verify.yml)
[![Build Host APKs](https://github.com/taezeem14/concorde-os/actions/workflows/build-host-apk.yml/badge.svg)](https://github.com/taezeem14/concorde-os/actions/workflows/build-host-apk.yml)
[![Build ConcordeOS ROM](https://github.com/taezeem14/concorde-os/actions/workflows/build-concorde-rom.yml/badge.svg)](https://github.com/taezeem14/concorde-os/actions/workflows/build-concorde-rom.yml)
![Android API](https://img.shields.io/badge/Android-API%2029--35-1DB954?style=flat-square&logo=android)
![C++20 NDK](https://img.shields.io/badge/Native-C%2B%2B20%20NDK%20%7C%2016KB%20Pages-EB0028?style=flat-square&logo=cplusplus)
![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21%20%7C%20Compose-1A73E8?style=flat-square&logo=kotlin)
![Zero Host Root](https://img.shields.io/badge/Host%20Root-Not%20Required-000000?style=flat-square)

**ConcordeOS** is an open-source, VMOS-class **Android-inside-Android virtualization platform** that runs a custom, pre-rooted **ARM64 AOSP Generic System Image (GSI)** inside a standard unrooted host Android device—featuring a 1:1 visual, kinetic, and functional recreation of **OnePlus OxygenOS 16**.

- **Pure OLED Luminous Glass UI:** True `#000000` OLED dark / `#F7F7F9` ceramic light themes, API-adaptive Gaussian blur, specular `1dp` top-edge highlights, and the signature OnePlus **Red `1`** (`#EB0028`) typography engine.
- **Zero Host Root, Full Guest Root:** Keep Play Integrity untouched on your daily driver while running an isolated guest root environment (`concorde-sud`) bridged live into **Fluid Cloud** approval prompts and one-tap **Stealth Unmount**.
- **Cloud-Compiled ROM Pipeline:** Build the Host Hypervisor APK, all 5 built-in OxygenOS 16 guest system APKs, and repacked ARM64 AOSP GSI `.tar.zst` releases 100% on GitHub Actions.

---

## System Architecture

```mermaid
flowchart TD
    subgraph Host["Unrooted Host Android (API 29-35)"]
        UI["host-app (Jetpack Compose)\nControl Deck - ROM Hub - Viewport"]
        Svc["ConcordeVmService\nOTA Engine - Argon2id+AES-GCM Snapshots"]
        JNI["ConcordeNativeBridge (JNI)"]
        subgraph NDK["native-engine (C++20 NDK)"]
            Sup["ContainerSupervisor\nW^X nativeLibraryDir Shims"]
            Comp["SurfaceCompositor\nANativeWindow + memfd Ring"]
            IPC["IpcBridge (epoll)\nconcorde_ctrl.sock - concorde_input.sock"]
        end
    end

    subgraph Guest["Isolated ConcordeOS Guest (ARM64 AOSP GSI)"]
        Init["init.concorde.rc + concorde_bootstrap"]
        Sud["concorde-sud + su Wrapper"]
        RRO["ConcordeOxygenTheme RRO"]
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
    IPC <==>|"Root Grant & Audit"| Sud
    Sud <--> Suite
```

---

## Feature Comparison

| Capability | **ConcordeOS** | VMOS Pro | Twoyi | Waydroid / Chroot |
| :--- | :---: | :---: | :---: | :---: |
| **Host Root Required** | **No (Zero Host Root)** | No (needs Shizuku/ADB helper on A12+) | No | Yes (Linux kernel / container) |
| **Android 10–16 W^X `jniLibs` Shims** | **Yes (`libconcorde_*.so` PIE)** | Partial | Legacy | N/A |
| **16 KB Page-Size Alignment (A15/A16)** | **Yes (`-Wl,-z,max-page-size=16384`)** | Varies | No | Host-dependent |
| **Pre-Rooted Guest + Stealth Unmount** | **Yes (`concorde-sud` + Fluid Cloud)** | Paid VIP / Magisk | Limited | Manual |
| **OxygenOS 16 Design & Spring Physics** | **Native (`:shared-design`)** | Stock/skinned ROMs | Stock AOSP | Stock LineageOS |
| **Fluid Cloud Host↔Guest Live Alerts** | **Yes (`FluidCloudStateMachine`)** | No | No | No |
| **Encrypted Atomic Snapshots** | **Argon2id + AES-256-GCM `.tar.zst`** | Unencrypted backups | No | Manual tar |
| **Open-Source Cloud GSI Pipeline** | **Yes (GitHub Actions)** | Closed source | Archived | Community scripts |

---

## Monorepo Structure

```text
concorde-os/
├── .github/workflows/
│   ├── ci-verify.yml               # shellcheck, ruff, pytest, C++20 check, Gradle tests & debug APKs
│   ├── build-host-apk.yml          # Builds NDK + Host App Debug/Release APKs & GitHub Releases
│   └── build-concorde-rom.yml      # Builds 5 rom-apps + repacks ARM64 AOSP GSI -> GitHub Release
├── gradle/libs.versions.toml       # Centralized Gradle version catalog (AGP 8.7.3, Kotlin 2.0.21)
├── shared-design/                  # OxygenOS 16 palettes, GaussianGlass, RedOneText, OxygenMotion
├── shared-protocol/                # Pure Kotlin IPC envelopes, IpcFrameCodec, FluidCloud, Spoof presets
├── native-engine/                  # C++20 NDK runtime, JNI bridge, compositor, epoll IPC, W^X shims
├── host-app/                       # Hypervisor app (Control Deck, ROM Hub, Live Viewport, Settings)
├── rom-apps/
│   ├── concorde-launcher/          # Flux Themes 2.0, Resizable 1x2/2x2 icons, Shelf, Drawer, Sidebar
│   ├── concorde-systemui/          # Fluid Cloud pill, Split Control Center, Floating Window / Open Canvas
│   ├── concorde-settings/          # Grouped Settings, About Bento Grid, Trinity Engine, Identity Spoofer
│   ├── concorde-superuser/         # concorde-sud client, Ring prompts, Audit log, Stealth Unmount, Modules
│   └── concorde-terminal/          # Multi-tab shell, su quick chip, extra key bar, bridge diagnostics
├── rom-builder/                    # Python/Bash GSI fetcher, ext4 patcher, RRO theme, 60fps bootanim
└── docs/                           # Architecture, OxygenOS Design Spec, Kernel Constraints, Build Guide
```

---

## Quickstart

### 1. Build Host APK & Run All Tests Locally

```bash
# Run unit tests across protocol, design tokens, native bridge fallback, and host security
./gradlew :shared-protocol:test :shared-design:testDebugUnitTest :native-engine:testDebugUnitTest :host-app:testDebugUnitTest

# Assemble the Host Hypervisor APK (requires Android SDK 35, CMake 3.22.1, NDK 26.1.10909125)
./gradlew :host-app:assembleDebug
```

### 2. Validate the ROM Builder (`--dry-run`)

```bash
ruff check rom-builder
pytest rom-builder -v
python3 rom-builder/build_gsi.py --version 16.0.0-mach1 --dry-run
```

This validates every shell script, overlay XML, `init.concorde.rc`, renders a 1080×1920@60fps `ZIP_STORED` ConcordeOS boot animation, packages a staged `concorde-os-16.0.0-mach1-arm64.tar.zst`, and emits `SHA256SUMS.txt` + `rom-manifest.json`.

### 3. Trigger a Cloud ARM64 AOSP GSI Build

1. Open **Actions → Build ConcordeOS ROM (ARM64 AOSP GSI)** on GitHub.
2. Click **Run workflow**, set `rom_version` (e.g. `16.0.0-mach1`), leave `gsi_source_url` blank for the default TrebleDroid ARM64 vanilla GSI, and toggle `dry_run` to `false` for a live multi-GB image repack and GitHub Release.
3. Alternatively, push a tag matching `rom-v*` (e.g. `git tag rom-v16.0.0-mach1 && git push --tags`).

### 4. Disable Android 12–16 Phantom Process Killer (Wireless ADB)

Stock Android 12–16 restricts background child processes to 32 across the OS. Run once over ADB (also available as a one-tap copyable sheet inside **Host Settings**):

```bash
adb shell "/system/bin/device_config set_sync_disabled_for_tests persistent"
adb shell "/system/bin/device_config put activity_manager max_phantom_processes 2147483647"
adb shell settings put global settings_enable_monitor_phantom_procs false
```

---

## Documentation

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — Hypervisor topology, IPC framing, shared-memory compositor, and encrypted snapshot format
- [docs/OXYGEN_DESIGN_SPEC.md](docs/OXYGEN_DESIGN_SPEC.md) — Complete OxygenOS 16 visual tokens, `"Red 1"` rule, glass blur, and Parallel Processing 2.0 motion physics
- [docs/KERNEL_CONSTRAINTS.md](docs/KERNEL_CONSTRAINTS.md) — W^X `jniLibs`, 16 KB page alignment, Phantom Process Killer, and isolated guest root security model
- [docs/ROM_BUILD_GUIDE.md](docs/ROM_BUILD_GUIDE.md) — Customizing `rom-builder/`, RRO overlays, pre-installed APKs, and cloud GSI releases
