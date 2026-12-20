# ConcordeOS Userspace Android Runtime Architecture (Twoyi-Style)

ConcordeOS runs unprivileged under the host app's UID on Android 9–16 (`arm64-v8a` / `x86_64`), with zero host root required. All native executables link `c++_static` and `-Wl,-z,max-page-size=16384`.

## Phase 1 — Implemented (`16.2.0-mach1`)

| Component | Binary | Role |
|---|---|---|
| Host Supervisor & Compositor | `libconcorde_engine.so` | Allocates `CFB0` `ASharedMemory_create` double-buffered ring (`1080×2400 RGBA_8888`), runs `epoll` IPC (`concorde_ctrl.sock`, `concorde_input.sock`), supervises `libconcorde_bootstrap.so` |
| Userspace `init` Supervisor | `libconcorde_bootstrap.so` | Parses `init.concorde.rc`, maintains `<socketDir>/guest.props`, registers `concorde.init` + `concorde.properties` on `concorde-binderd`, spawns/restarts daemons with bounded backoff, provides `--inspect-rootfs` ELF64 probe |
| Userspace Binder Broker | `libconcorde_binder.so` | Non-blocking `poll()` UNIX-socket Binder broker (`concorde_binder.sock`, magic `0x43424E44` `'CBND'`) implementing `Ping`, `RegisterClient`, `AddService`, `GetService`, `ListServices`, `Transact`/`TransactReply`, `DeathNotify`, `GetStats` |
| Guest Superuser Daemon | `libconcorde_sud.so` | Fail-closed root policy daemon (`concorde_sud.sock`) bridged to host Fluid Cloud alerts |
| Virtual HWC & Input Client | `libconcorde_hwc.so` | Registers `concorde.surfaceflinger`, `concorde.hwc`, `concorde.input`, `concorde.display` on `concorde-binderd`, reads `PackedInputFrame` events from `concorde_input.sock`, and publishes interactive `CFB0` frames at ~30 FPS |

### Phase 1 Live Screen
After the 1.6-second orbital boot animation, `libconcorde_hwc.so` flips `guestReady = 1` and renders the **Phase 1 Userspace Runtime Console** showing live daemon PIDs, real Binder stats, real rootfs ELF64 inspection, an interactive **PING BINDER** button (round-trip `BINDER_OP_TRANSACT` latency in µs), **SCAN ROOTFS**, and a live touch/key canvas driven by `concorde_input.sock`.

## Phase 2 — What Full Nested AOSP Boot Requires

Stock TrebleDroid AOSP 14/15 `init` / `Zygote` / `SurfaceFlinger` binaries cannot execute directly inside an unprivileged Android 9 app sandbox because they require `CAP_SYS_ADMIN` mounts, `selinuxfs`, and isolated kernel `/dev/binder`.

To boot a real nested Android UI on top of ConcordeOS Phase 1:
1. **Patched Userspace Rootfs** (e.g., an MPL-2.0 Twoyi-compatible `rootfs.7z` or a custom-built AOSP tree compiled on a 32–64 GB RAM / 500 GB SSD Linux host):
   - Patch `libbinder` / `servicemanager` to speak the `concorde_binder.sock` (`CBND`) protocol instead of `/dev/binder`.
   - Patch `hwcomposer` / `gralloc` to write RGBA frames into `CONCORDE_FB_SHM_FD` (`CFB0`).
   - Patch `inputflinger` / `EventHub` to consume 32-byte `PackedInputFrame` events from `concorde_input.sock`.
2. **Syscall / VFS Redirection Layer**: Redirect `/system`, `/data`, `/dev/socket/*`, and `/proc` accesses into `<rootfsDir>` and `<socketDir>` (via patched Bionic or `ptrace` tracer where host seccomp allows).
3. **Host-side Audio / Network / Camera Bridges**: Forward AudioFlinger PCM, NAT sockets, and Camera2 buffers over dedicated `concorde_*.sock` channels.
