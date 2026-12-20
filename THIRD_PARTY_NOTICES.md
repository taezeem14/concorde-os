# Third-Party Notices

ConcordeOS integrates the following open-source components to enable real rootless Android 13+ container execution (`Waydroid LineageOS 20` and compatible `.vrom` images):

## 1. Wayondroid (`third_party/wayondroid/cpp/`, `third_party/wayondroid/rom/hwc/`)
- **Upstream:** https://github.com/yoro1836/wayondroid
- **License:** GNU General Public License v3.0 (GPL-3.0) — see `third_party/wayondroid/LICENSE`
- **Usage:** Rootless helper daemon (`libvine_helper.so`), Wayland-to-`vinefb` compositor (`libvine_wl.so`), PulseAudio-to-AAudio server (`libvine_pulse.so`), userspace `lmkd`, `gralloc`/`vold` shims, `ext4` image extractor, and `libvine_runtime.so` frame bridge.
- **Modifications:** Updated JNI symbol prefix in `cpp/vine_runtime.cpp` to `com.concorde.os.engine.WayondroidNativeBridge`, adjusted relative include paths in `cpp/CMakeLists.txt`, and removed unused host test scaffolding.
- **Compliance:** Binaries compiled with `third_party/wayondroid/` are distributed under GPL-3.0 terms with full source included in this repository.

## 2. tawcroot (`third_party/wayondroid/tawcroot/`)
- **Upstream:** TAWC / Wayondroid (`tawcroot`)
- **License:** MIT License — see `third_party/wayondroid/tawcroot/LICENSE.MIT`
- **Usage:** Seccomp `RET_TRAP` / `SIGSYS` rootless container runtime (`libtawcroot.so`).
- **Modifications:** Adjusted `tawcroot/build.sh` to build standalone without external test dependencies and target `android28` clang for `libtawcroot.so` / `libbinderd.so`.

## 3. Guest ROM Images (Downloaded On Demand — Not Bundled)
- **Upstream:** Waydroid / LineageOS (`https://ota.waydro.id/`)
- **License:** Apache-2.0 and respective AOSP/LineageOS component licenses.
- ConcordeOS does **not** redistribute Waydroid/LineageOS image binaries; users download them directly from `ota.waydro.id` or import local `.vrom` archives.
