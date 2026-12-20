# ConcordeOS ROM Build & Customization Guide

This guide covers customizing `rom-builder/`, running local dry-run validations, performing full Linux AOSP GSI repacks, and triggering automated GitHub Actions cloud builds.

---

## 1. Pipeline Overview

`rom-builder/build_gsi.py` orchestrates four modular stages:

1. **Validate Overlays & Scripts:** Checks LF line endings, shebangs, `build.prop.append`, `init.concorde.rc`, `debloat.list`, `privapp-permissions-concorde.xml`, OxygenOS RRO XMLs, and `manifest_template.json`.
2. **Generate Boot Animation (`scripts/make_bootanim.py`):** Procedurally renders a `1080×1920 @ 60fps` pure-OLED `#000000` + `#EB0028` + `#FFFFFF` kinetic ring & Concorde delta emblem animation packed strictly with `ZIP_STORED`.
3. **Fetch, Patch & Inject Root (Full Build):**
   - `scripts/fetch_aosp_gsi.sh` downloads and optionally verifies SHA-256 for an upstream ARM64 AOSP/TrebleDroid vanilla GSI (`.img.xz`/`.img.gz`/`.zip`).
   - `scripts/mount_and_patch.sh` detects Android sparse images (`0xED26FF3A`), runs `simg2img`, expands ext4 via `e2fsck`/`resize2fs`, removes bloat from `overlays/debloat.list`, appends `overlays/build.prop.append`, installs `ConcordeOxygenTheme` RRO, and injects all 5 APKs (`0755` dirs, `0644` files).
   - `scripts/inject_root.sh` installs `/system/bin/su`, `/system/xbin/su`, `/system/bin/concorde-sud`, `/system/bin/concorde-info`, `/system/bin/concorde-bridge-ping`, and `/system/etc/init/init.concorde.rc`.
4. **Package & Sign Metadata:** Compresses rootfs to `concorde-os-<version>-arm64.tar.zst` (`zstd -T0 -19` on Linux CI, with Python `zstandard` and RFC 8878 fallback), writes `SHA256SUMS.txt`, and generates `rom-manifest.json` matching `shared-protocol`'s `RomManifest` schema.

---

## 2. Customizing the Guest ROM

| File | What to Edit |
| :--- | :--- |
| `rom-builder/overlays/debloat.list` | Add or remove stock AOSP package directory names to strip (one per line; `#` comments supported). |
| `rom-builder/overlays/build.prop.append` | Default OxygenOS 16 branding, refresh rate (`120`), Trinity Engine flags, and initial spoof identity (`CPH2723`). |
| `rom-builder/overlays/rro-oxygen-theme/res/values/` | Framework-wide corner radii (`24dp` dialog / `20dp` button), `#000000` / `#EB0028` / `#1A73E8` colors, and squircle icon mask. |
| `rom-builder/overlays/privapp-permissions-concorde.xml` | Privileged permission whitelists for `/system/priv-app` ConcordeOS apps. |
| `rom-builder/scripts/make_bootanim.py` | Resolution, FPS, frame counts, ring radii, colors, or wordmark styling. |

### Adding Your Own Pre-Installed APK
1. Drop the signed APK into `rom-builder/apks/` (ignored by git).
2. Add it to `PRIV_SUITE_APPS` (for `/system/priv-app/`) or `PRODUCT_SUITE_APPS` (for `/product/app/`) in `build_gsi.py` and `mount_and_patch.sh`.
3. If placed in `/system/priv-app/`, declare its privileged permissions in `overlays/privapp-permissions-concorde.xml`.

---

## 3. Local Commands

```bash
# Lint & unit tests (works on Windows, macOS, and Linux)
ruff check rom-builder
pytest rom-builder -v

# Cross-platform synthetic staging dry-run
python3 rom-builder/build_gsi.py --version 16.0.0-mach1 --dry-run

# Full Linux repack using a local ARM64 GSI image
python3 rom-builder/build_gsi.py \
  --version 16.0.0-mach1 \
  --gsi-image /path/to/system-arm64-ab-vanilla.img \
  --apks-dir rom-builder/apks \
  --output-dir dist/rom \
  --full-build
```

---

## 4. Cloud Builds via GitHub Actions

`.github/workflows/build-concorde-rom.yml` compiles all 5 `rom-apps` APKs + the ARM64 `libconcorde_sud.so` daemon automatically before invoking `build_gsi.py`:

- **Manual Run (`workflow_dispatch`):**
  - `rom_version`: e.g. `16.0.0-mach1`
  - `gsi_source_url`: Leave blank for the default upstream TrebleDroid ARM64 vanilla GSI, or paste any direct `.img.xz` / `.img.gz` / `.zip` GSI URL.
  - `dry_run`: `true` for fast validation; `false` to download, repack, and publish a GitHub Release.
- **Tag Release:** Pushing a tag matching `rom-v*` (e.g. `rom-v16.0.0-mach1`) automatically runs a full build and publishes `concorde-os-<version>-arm64.tar.zst`, `SHA256SUMS.txt`, `rom-manifest.json`, and all 5 standalone APKs to GitHub Releases.
