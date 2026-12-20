# Android Kernel, Security & Virtualization Constraints

ConcordeOS runs an ARM64 Android container inside an unrooted host Android phone (API 29–35). This document captures the OS-level constraints and the exact engineering mitigations implemented in the codebase.

---

## 1. Android 10–16 W^X Enforcement & `noexec` Data Partitions

Beginning with Android 10 (API 29), SELinux forbids executing binaries from writable app data directories (`/data/data/<pkg>/files` is effectively `W^X` / `noexec`).

### ConcordeOS Mitigation (`native-engine/src/main/cpp/CMakeLists.txt` & `host-app/build.gradle.kts`)
1. Both executable helper binaries—`concorde_bootstrap` and `concorde_sud`—are built as **Position-Independent Executables (PIE)** and named `libconcorde_bootstrap.so` and `libconcorde_sud.so` inside the APK's `lib/<abi>/` directory.
2. `host-app/build.gradle.kts` enables `packaging.jniLibs.useLegacyPackaging = true` and `AndroidManifest.xml` sets `android:extractNativeLibs="true"`.
3. Android's `PackageManager` extracts these ELFs into `applicationInfo.nativeLibraryDir` (read-only, labeled for executable mapping) with `0755` permissions, allowing `ContainerSupervisor` to invoke them via `execve()` without host root.

---

## 2. 16 KB Page-Size Alignment (Android 15 & 16 Flagships)

Recent ARM64 devices (Android 15/16) ship with 16 KB memory pages. Unaligned native `.so` binaries fail `dlopen()` or installation.

- `native-engine/src/main/cpp/CMakeLists.txt` applies `-Wl,-z,max-page-size=16384` to `concorde_engine`, `concorde_bootstrap`, and `concorde_sud` on Android NDK targets.

---

## 3. Android 12–16 Phantom Process Killer

Android 12 introduced `PhantomProcessList`, killing background child processes (such as guest container daemons, terminals, and zygote workers) once total system phantom processes exceed `32` or consume high CPU while backgrounded.

### Recommended One-Time Wireless ADB Configuration

```bash
adb shell "/system/bin/device_config set_sync_disabled_for_tests persistent"
adb shell "/system/bin/device_config put activity_manager max_phantom_processes 2147483647"
adb shell settings put global settings_enable_monitor_phantom_procs false
```

On Android 14–16, you can also toggle **Settings → Developer options → Disable child process restrictions** without ADB. These exact commands are surfaced with one-tap copy buttons inside **Host App → Settings → Phantom Process Killer Helper**.

---

## 4. Foreground Service (`specialUse`) Compliance

On Android 14+ (API 34+), keeping a guest container alive while the user switches apps requires a typed foreground service:

- `ConcordeVmService` declares `android:foregroundServiceType="specialUse"` and includes the required `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE` manifest property.
- Persistent notification actions allow immediate `Stop VM` and `Quick Snapshot` control.

---

## 5. Security Isolation & Zero-Host-Root Model (`concorde-sud`)

| Layer | Host Device | Guest ConcordeOS Container |
| :--- | :--- | :--- |
| **Root Privileges** | Unrooted (`UID` normal app) | Pre-rooted via `concorde-sud` (`su` wrapper + Unix socket) |
| **Play Integrity / Keybox** | Completely untouched | Isolated guest `ro.product.*` spoof properties |
| **Archive Extraction** | Hardened against Tar-Slip (`..`), absolute paths, NUL bytes, and symlink escapes | Isolated per-VM rootfs directory |
| **IPC Framing** | `IpcFrameCodec` rejects frames `> 4 MiB` | Local Unix domain sockets (`0660`/`0666` inside private `socketDir`) |
| **Stealth Unmount** | N/A | `concorde-sud --stealth-unmount` hides `/system/bin/su` from guest root detectors |
| **Snapshots** | Optional Argon2id + AES-256-GCM encryption | Restored atomically only after GCM tag validation |

> [!NOTE]
> Inside unrooted Android, unprivileged processes do not have `CAP_SYS_ADMIN` for kernel-level `mount`/`chroot` namespaces unless the kernel exposes unprivileged user namespaces (`unshare`). `libconcorde_bootstrap.so` opportunistically attempts namespace isolation and cleanly operates in user-space rootfs bridge mode so boot diagnostics, IPC, root policy prompts, and the OxygenOS 16 suite operate reliably on stock kernels.
