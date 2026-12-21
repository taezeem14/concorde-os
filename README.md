<div align="center">

# ConcordeOS — OxygenOS 16 Edition

**Zero-host-root Android-inside-Android virtualization platform powered by a vendored rootless `tawcroot` + `binderd` + Wayland + `gfxstream` Vulkan GPU engine, universal ROM/GSI/`payload.bin` importer, and OxygenOS 16 UI.**

[![CI Verify](https://github.com/taezeem14/concorde-os/actions/workflows/ci-verify.yml/badge.svg)](https://github.com/taezeem14/concorde-os/actions/workflows/ci-verify.yml)
[![Build Host APKs](https://github.com/taezeem14/concorde-os/actions/workflows/build-host-apk.yml/badge.svg)](https://github.com/taezeem14/concorde-os/actions/workflows/build-host-apk.yml)
[![Latest Host Release](https://img.shields.io/badge/Host_Release-v16.4.0--mach1-EB0028?style=flat-square&logo=github)](https://github.com/taezeem14/concorde-os/releases/tag/v16.4.0-mach1)

![Android API](https://img.shields.io/badge/Android-API%2028--35%20(9%E2%80%9316)-1DB954?style=flat-square&logo=android)
![GPU](https://img.shields.io/badge/GPU-gfxstream%20Vulkan%20%2B%20ANGLE-1A73E8?style=flat-square)
![Native](https://img.shields.io/badge/Native-tawcroot%20%2B%20C%2B%2B20%20NDK%20%7C%2016KB-EB0028?style=flat-square&logo=cplusplus)
![Zero Host Root](https://img.shields.io/badge/Host%20Root-Not%20Required-000000?style=flat-square)
![Signing](https://img.shields.io/badge/APK%20Signing-v1%20%2F%20v2%20%2F%20v3-5E6AD2?style=flat-square)

</div>

---

## What's New in `v16.4.0-mach1`

- **Hardware Vulkan GPU Pass-Through (`graphics=gfxstream`):** Ships `libgfxstream_backend.so`, `libvine_kumquat.so`, and Mesa's guest `libvine_vk_gfxstream.so` Vulkan ICD with zero-copy `AHardwareBuffer` / `ASurfaceControl` presentation on Android 10+ (API 29+), toggleable per VM in **Settings → Trinity Engine Lab** (automatically falls back to ANGLE/lavapipe on Android 9).
- **Android 9 (API 28) & Legacy Kernel Seccomp Fixes:** `tawcroot` (`src/compat.c`) detects legacy seccomp policies and pre-4.11 kernels before `usercopy` probing, providing async-signal-safe fallbacks for `process_vm_readv`/`writev`, `memfd_create` (unlinked tmpfiles + `/dev/ashmem` bind), `renameat2 → renameat`, `statx`, `unshare`, and `robust_list`.
- **Universal ROM / GSI Importer (Android 13–16 Experimental):** Import **any** ARM64 ROM format in **ROM Hub** — `.zip` (including full A/B OTA `payload.bin` `CrAU` v2 with `REPLACE`, `BZ2`, `XZ`, `ZSTD`, `ZERO`), `.vrom`, raw or Android sparse `.img`, `.img.xz`, `.img.gz`, `.img.zst`, or `.tar.zst`. `rootless_prep.cpp` automatically unsparses sparse images, extracts multi-partition images (`product.img`, `system_ext.img`, `odm.img`), unpacks packed Android 14–16 `.apex`/`.capex` payloads, and optionally auto-pairs official Waydroid `MAINLINE` `vendor.img`.
- **Real Third-Party Launchers & OxygenOS Guest Setup (No Toy Apps):** Removed the old placeholder `rom-apps/*` modules. Install real open-source launchers & stores (**Lawnchair**, **Kvaesitso**, **Lawnicons**, **Droid-ify**, **Aurora Store**) or sideload any local `.apk` directly into the running guest via `pm install`, plus one-tap **OxygenOS Feel Preset** (`0.75×` snappy animations, OLED dark mode, full-screen gesture navigation).
- **Lag-Free R8-Optimized Host UI:** Enabled R8 minification & resource shrinking (`isMinifyEnabled = true`, `isShrinkResources = true`), restricted ABIs to `arm64-v8a` & `x86_64`, eliminated infinite 60fps idle shimmer/pulse loops and per-pixel overscroll coroutine allocations, memoized `ConcordeOxygenTheme`, and moved all file checks & telemetry off the main thread.

---

## Downloads

Pre-built APKs are compiled, R8-optimized, zipaligned, and v1/v2/v3 signed on GitHub Actions (`minSdk = 28`, Android 9–16).

- **Host App Release:** [`v16.4.0-mach1`](https://github.com/taezeem14/concorde-os/releases/tag/v16.4.0-mach1) (`ConcordeOS-Host-Release.apk`, `ConcordeOS-Host-Debug.apk`, `SHA256SUMS-host.txt`)

> **Honesty & Compatibility Note:** All 19 `arm64-v8a` native & GPU binaries, unit tests (including synthetic `CrAU` v2 `payload.bin` extraction), and R8 Release APK builds are verified on GitHub Actions CI. **Android 13 (Waydroid LineageOS 20)** is the recommended rootless target; **Android 14–16 GSIs** are supported on an **Experimental** basis (dependent on guest HAL/binder compatibility and host kernel/seccomp behavior).

---

## Quickstart

1. Install **`ConcordeOS-Host-Release.apk`** from [`v16.4.0-mach1`](https://github.com/taezeem14/concorde-os/releases/tag/v16.4.0-mach1).
2. Open **ROM Hub**:
   - Tap **Vanilla** or **Google Play** to download official Waydroid LineageOS 20 (Android 13), **OR**
   - Tap **Import Any `.zip` / `.vrom` / `.img` / `.img.xz` / `payload.bin`** to import a custom ROM or Android 14–16 GSI.
3. Boot the instance from **Control Deck** (first boot extracts ext4 partitions & optimizes ART).
4. Once booted, return to **ROM Hub → Guest Launchers & OxygenOS Feel** to install **Lawnchair** / **Kvaesitso**, **Lawnicons**, **Droid-ify**, or **Aurora Store**, and tap **OxygenOS Preset**.
5. *(Android 12–16 hosts)* Run the **Phantom Process Killer Helper** ADB commands inside **Settings** so Android does not kill background container processes (`Signal 9`):

```bash
adb shell "/system/bin/device_config set_sync_disabled_for_tests persistent"
adb shell "/system/bin/device_config put activity_manager max_phantom_processes 2147483647"
adb shell settings put global settings_enable_monitor_phantom_procs false
```

---

## Architecture & Licenses

See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for full attribution and license terms (`Wayondroid` GPL-3.0, `tawcroot` MIT, `gfxstream` Apache-2.0, `Mesa` MIT, `rutabaga_gfx` BSD-3-Clause, and SIL OFL 1.1 fonts).
