# ConcordeOS Architecture Specification

This document describes the runtime architecture, IPC wire protocols, native C++20 engine internals, and encrypted snapshot format implemented across the `concorde-os` monorepo.

---

## 1. High-Level Hypervisor Topology

```mermaid
flowchart LR
    subgraph HostApp["host-app (com.concorde.os.host)"]
        UI["Compose UI\nControlDeck - RomHub\nViewport - Settings"]
        Repo["ConcordeVmRepository"]
        Room["VmDatabase (Room)\nvm_instances - vm_snapshots"]
        OTA["OtaRomDownloader\nHTTP Range + SHA-256"]
        Snap["EncryptedSnapshotEngine\nArgon2id + AES-256-GCM"]
        Svc["ConcordeVmService\nForeground SpecialUse"]
    end

    subgraph Engine["native-engine (C++20 NDK)"]
        Bridge["ConcordeNativeBridge.kt"]
        JNI["concorde_jni.cpp"]
        Sup["ContainerSupervisor"]
        Comp["SurfaceCompositor"]
        Mux["IpcBridge (epoll)"]
    end

    subgraph Guest["Guest Rootfs (ARM64 AOSP GSI)"]
        Boot["libconcorde_bootstrap.so"]
        Sud["libconcorde_sud.so"]
        Apps["5 ConcordeOS System APKs"]
    end

    UI --> Repo
    Repo --> Room
    Repo --> OTA
    Repo --> Snap
    Repo --> Svc
    Repo --> Bridge
    Bridge --> JNI
    JNI --> Sup
    JNI --> Comp
    JNI --> Mux
    Sup --> Boot
    Boot --> Sud
    Mux <--> Boot
    Mux <--> Apps
    Comp <--> Apps
```

---

## 2. Container Lifecycle & Boot Sequence

```mermaid
sequenceDiagram
    autonumber
    participant UI as LiveVmViewportScreen
    participant Repo as ConcordeVmRepository
    participant JNI as ConcordeNativeBridge
    participant Sup as ContainerSupervisor
    participant Comp as SurfaceCompositor
    participant Boot as libconcorde_bootstrap.so
    participant Sud as libconcorde_sud.so

    UI->>Repo: bootInstance(vmId)
    Repo->>JNI: initContainer(vmId, rootfsDir, nativeLibDir, socketDir, ramMb)
    JNI->>Sup: Validate rootfs, resolve W^X shims, start epoll IpcBridge
    Repo->>JNI: attachSurface(vmId, surface, width, height, dpi)
    JNI->>Comp: Acquire ANativeWindow, allocate memfd ring, render 60fps kinetic splash
    Repo->>JNI: startGuest(vmId, initRcPath, envVars)
    Sup->>Boot: fork() + setsid() + execve(libconcorde_bootstrap.so --boot ...)
    Boot->>Sud: Launch isolated daemon on concorde_sud.sock
    Boot-->>Mux: Connect concorde_ctrl.sock (boot.state heartbeat)
    Note over Comp,Boot: When guest sets SharedFramebufferHeader.guestReady = 1,<br/>SurfaceCompositor switches seamlessly from boot splash to guest RGBA_8888 frames.
```

---

## 3. Native Display & Input Pipeline (`native-engine/`)

### Double-Buffered Shared Framebuffer (`SurfaceCompositor`)
- Allocates a shared-memory region (`memfd_create` on Linux kernels with fallback to `ASharedMemory_create` and tmpfs `mmap`).
- Prefixed by `SharedFramebufferHeader` (`alignas(64)`, magic `0x43464230` `"CFB0"`, version `1`, `kFramebufferRingSlots = 2`, atomic `guestReady`, `activeSlot`, and `frameSeq`).
- Before the guest compositor marks `guestReady = 1`, `renderBootSplashFrame()` renders a procedural **60fps OxygenOS 16 Live Boot Splash** directly into `ANativeWindow` (`#000000` canvas, counter-orbiting `#EB0028` and `#FFFFFF` anti-aliased kinetic rings, Concorde delta glyph, and pill progress shimmer).

### Binary Multi-Touch & Key Wire Layout (`concorde_input.sock`)
Every touch and key event is packed as a fixed 32-byte little-endian struct (`PackedInputFrame`, verified at compile time with `static_assert(sizeof(PackedInputFrame) == 32)`):

| Offset | Field | Type | Notes |
| :---: | :--- | :--- | :--- |
| `0` | `magic` | `uint16_t` | `0x4349` (`"CI"`) |
| `2` | `kind` | `uint8_t` | `1` = Touch, `2` = Key |
| `3` | `version` | `uint8_t` | `1` |
| `4` | `action` | `int16_t` | Android `MotionEvent` / `KeyEvent` action |
| `6` | `pointerId` | `int16_t` | Pointer ID for touch, `0` for key |
| `8` | `data` | 16-byte union | Touch `(x, y, pressure, flags)` or Key `(keyCode, metaState, scanCode, flags)` |
| `24` | `eventTimeNs` | `int64_t` | Monotonic timestamp in nanoseconds |

---

## 4. Control Channel Protocol (`shared-protocol/` & `concorde_ctrl.sock`)

Every message sent over `<socketDir>/concorde_ctrl.sock` uses `IpcFrameCodec`:
- **4-byte Big-Endian unsigned length prefix (`uint32_be`)**, capped strictly at `MAX_FRAME_BYTES = 4 MiB` to protect against malformed-frame OOM attacks.
- **UTF-8 JSON payload** encoding `IpcEnvelope(protocolVersion = 1, messageId, timestampMs, payload)` using discriminator `"type"`.

| Discriminator (`"type"`) | Kotlin Type | Purpose |
| :--- | :--- | :--- |
| `boot.state` | `BootStateEvent` | VM boot phase transitions (`STOPPED` → `RUNNING` / `ERROR`) |
| `fluid_cloud.event` | `FluidCloudEvent` | Priority-queued live alert pill updates (Root, File Drop, Media, Timer, OTA) |
| `trinity.telemetry` | `TrinityTelemetryEvent` | Live CPU %, RAM/Virtual RAM MB, FPS, frame time, Trinity mode, thermal °C |
| `root.request` | `RootGrantRequest` | Guest `su` request (`uid`, `pid`, `packageName`, `command`) from `concorde-sud` |
| `root.decision` | `RootGrantDecision` | `ALLOW_ONCE` / `ALLOW_ALWAYS` / `DENY` + `rememberPolicy` + `stealthUnmount` |
| `bridge.clipboard` | `ClipboardSyncPayload` | Seamless O+ Connect bidirectional clipboard sync |
| `bridge.file_drop` | `FileDropTransfer` | SHA-256 verified file transfers into `/sdcard/ConcordeShare` |
| `display.config` | `DisplayConfigCommand` | Dynamic width, height, DPI, and refresh rate (`60`/`90`/`120` Hz) |
| `spoof.update` | `SpoofProfileUpdate` | Live hardware identity update (`OnePlus 15`, `OnePlus 13`, `Pixel 9 Pro`, custom) |
| `ack.response` | `ControlAckResponse` | Request correlation acknowledgement |

---

## 5. Fluid Cloud Priority Queue (`FluidCloudStateMachine`)

Active live alerts are deterministically ranked so urgent security prompts always surface at the top pill:

1. `ROOT_PROMPT` (highest priority)
2. `FILE_DROP`
3. `OTA_DOWNLOAD`
4. `SCREEN_RECORD`
5. `TIMER`
6. `MEDIA_PLAYBACK`
7. `VM_STATUS`

---

## 6. Atomic Encrypted Snapshots (`EncryptedSnapshotEngine`)

VM snapshots pack the guest rootfs directory into a `.tar.zst` archive with strict Tar-Slip & symlink-escape hardening (`TarZstArchiveExtractor.resolveSafeEntryTarget`). Optional zero-knowledge encryption wraps the archive using:

- **Header Magic:** `CONCORDE_SNAP_V1` (16 bytes)
- **KDF:** **Argon2id** (`Argon2Parameters.ARGON2_id`, 16-byte random salt, 3 iterations, configurable memory KiB defaulting to 64 MiB, 32-byte derived key)
- **AEAD Cipher:** **AES-256-GCM** (`AES/GCM/NoPadding`, 12-byte random IV, 128-bit authentication tag)

Any wrong passphrase or single-bit ciphertext modification fails GCM tag verification before extraction touches the rootfs directory.
