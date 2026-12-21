# Third-Party Notices

ConcordeOS integrates the following open-source components to enable real rootless Android 13+ container execution (Waydroid LineageOS 20, compatible `.vrom` / `.zip` / `payload.bin` / GSI images, and Vulkan GPU acceleration):

## 1. Wayondroid (`third_party/wayondroid/cpp/`, `third_party/wayondroid/rom/hwc/`, `third_party/wayondroid/gpu/kumquat/`)
- **Upstream:** https://github.com/yoro1836/wayondroid
- **License:** GNU General Public License v3.0 (GPL-3.0) — see `third_party/wayondroid/LICENSE`; `gpu/kumquat` is MIT-licensed.
- **Usage:** Rootless helper daemon (`libvine_helper.so`), Wayland-to-`vinefb` compositor (`libvine_wl.so`), PulseAudio-to-AAudio server (`libvine_pulse.so`), userspace `lmkd`, `gralloc`/`vold` shims, `ext4` image extractor, `vine_kumquat` GPU server (`libvine_kumquat.so`), and `libvine_runtime.so` frame bridge.
- **Modifications:** Updated JNI symbol prefix in `cpp/vine_runtime.cpp` to `com.concorde.os.engine.WayondroidNativeBridge`, added Android 9 (API 28) legacy seccomp compatibility, sparse image unsparsing, multi-partition (`product`/`system_ext`/`odm`) & packed `.apex`/`.capex` extraction in `rootless_prep.cpp`, and adjusted build staging paths for ConcordeOS.
- **Compliance:** Binaries compiled with `third_party/wayondroid/` are distributed under GPL-3.0 terms with full source included in this repository.

## 2. tawcroot (`third_party/wayondroid/tawcroot/`)
- **Upstream:** TAWC / Wayondroid (`tawcroot`)
- **License:** MIT License — see `third_party/wayondroid/tawcroot/LICENSE.MIT`
- **Usage:** Seccomp `RET_TRAP` / `SIGSYS` rootless container runtime (`libtawcroot.so`) and userspace binder driver (`libbinderd.so`).
- **Modifications:** Standalone build in `tawcroot/build.sh` targeting `android28`, plus `src/compat.c` providing Android 9 (API 28) / pre-4.11 kernel compatibility (`memfd_create` unlinked-file fallback, direct same-VM usercopy fallback, `renameat2 -> renameat`, `statx` / `unshare` / `robust_list` guards).

## 3. gfxstream (`libgfxstream_backend.so`), Mesa gfxstream-vk (`libvine_vk_gfxstream.so`), and rutabaga_gfx (`kumquat_virtio`)
- **Upstreams (pinned in `third_party/wayondroid/deps/deps.list`):**
  - `google/gfxstream` — Apache-2.0 License
  - `mesa/mesa` (25.3.6 `gfxstream` Vulkan ICD) — MIT License
  - `magma-gpu/rutabaga_gfx` — BSD-3-Clause License
- **Usage:** Hardware Vulkan GPU pass-through (`graphics=gfxstream`) from the guest Android container to the host device's Vulkan GPU via `libvine_kumquat.so` + `ASurfaceControl` `AHardwareBuffer` zero-copy presentation on Android 10+ (API 29+).

## 4. Guest ROM Images & Third-Party Launchers (Downloaded On Demand — Not Bundled)
- **Waydroid / LineageOS:** https://ota.waydro.id/ (Apache-2.0 and respective AOSP/LineageOS licenses).
- **Optional Third-Party Open-Source Guest Apps:** Lawnchair (Apache-2.0), Kvaesitso (GPL-3.0), Lawnicons (Apache-2.0), Droid-ify (GPL-3.0), and Aurora Store (GPL-3.0) are downloaded directly by the user from their official GitHub Releases / F-Droid endpoints on demand and are not bundled inside the ConcordeOS APK.
