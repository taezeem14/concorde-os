#!/usr/bin/env python3
"""ConcordeOS (OxygenOS 16 Edition) Master ARM64 AOSP GSI Builder & Packager.

Orchestrates validation, boot animation generation, RRO compilation, AOSP GSI
unpacking/patching, container-safe root injection (`concorde-sud`), `.tar.zst`
rootfs packaging, SHA-256 checksum generation, and `rom-manifest.json` emission.

Supports:
- `--dry-run`: Cross-platform (Linux, macOS, Windows) rootless validation and
  synthetic mini-rootfs `.tar.zst` staging build.
- `--full-build`: Full Linux cloud-CI (`ubuntu-latest`) upstream GSI fetch,
  sparse/ext4 expansion, APK & RRO injection, root injection, and `zstd -T0 -19`
  release packaging.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import shutil
import struct
import subprocess
import sys
import tarfile
import tempfile
import xml.etree.ElementTree as ET
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

ROM_BUILDER_DIR = Path(__file__).resolve().parent
SCRIPTS_DIR = ROM_BUILDER_DIR / "scripts"
OVERLAYS_DIR = ROM_BUILDER_DIR / "overlays"
MANIFEST_TEMPLATE_PATH = ROM_BUILDER_DIR / "manifest_template.json"

sys.path.insert(0, str(SCRIPTS_DIR))
import make_bootanim  # noqa: E402

DEFAULT_GSI_URL = (
    "https://github.com/TrebleDroid/treble_experimentations/"
    "releases/download/ci-20250415/system-td-arm64-ab-vanilla.img.xz"
)
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"

PRIV_SUITE_APPS: tuple[str, ...] = (
    "ConcordeLauncher",
    "ConcordeSystemUI",
    "ConcordeSettings",
    "ConcordeSuperuser",
)
PRODUCT_SUITE_APPS: tuple[str, ...] = ("ConcordeTerminal",)
ALL_SUITE_APPS: tuple[str, ...] = PRIV_SUITE_APPS + PRODUCT_SUITE_APPS

REQUIRED_PRIV_PACKAGES: set[str] = {
    "com.concorde.os.launcher",
    "com.concorde.os.systemui",
    "com.concorde.os.settings",
    "com.concorde.os.superuser",
}

EXECUTABLE_POSIX_PATHS: set[str] = {
    "system/bin/su",
    "system/xbin/su",
    "system/bin/concorde-sud",
    "system/bin/concorde-info",
    "system/bin/concorde-bridge-ping",
}

ZSTD_MAGIC = b"\x28\xb5\x2f\xfd"
ZSTD_MAX_RAW_BLOCK_SIZE = 128 * 1024  # RFC 8878 Section 3.1.1.2 (128 KiB)


class RomBuildError(RuntimeError):
    """Raised when any validation or GSI build stage fails."""


def log(msg: str) -> None:
    print(f"[build_gsi] {msg}", flush=True)


def compute_sha256(file_path: Path) -> str:
    digest = hashlib.sha256()
    with file_path.open("rb") as fh:
        while chunk := fh.read(1024 * 1024):
            digest.update(chunk)
    return digest.hexdigest()


def encode_rfc8878_zstd_raw_frame(src_path: Path, dst_path: Path) -> None:
    """Write a genuine RFC 8878 Zstandard frame using Raw_Blocks as zero-dep fallback.

    Any standard Zstandard decoder (`zstd -d`, `zstandard`, `zstd-jni`) decodes
    RFC 8878 Raw_Block frames bit-for-bit identically to compressed frames.
    """
    total_size = src_path.stat().st_size
    # Frame_Header_Descriptor = 0xC0:
    #   FCS_Field_Size = 3 (bits 7..6 = 11 -> 8-byte uint64 Frame_Content_Size)
    #   Single_Segment_Flag = 0 (bit 5 = 0 -> 1-byte Window_Descriptor follows)
    #   Content_Checksum_Flag = 0, Dictionary_ID_Flag = 0
    # Window_Descriptor = 0x68 -> Window_Log = 10 + (0x68 >> 3) = 23 (8 MiB window)
    frame_header = ZSTD_MAGIC + b"\xc0\x68" + struct.pack("<Q", total_size)

    with src_path.open("rb") as src_fh, dst_path.open("wb") as dst_fh:
        dst_fh.write(frame_header)
        if total_size == 0:
            # Emit single empty Last_Block Raw_Block (Last_Block=1, Block_Type=0, Size=0)
            dst_fh.write((1).to_bytes(3, "little"))
            return

        remaining = total_size
        while remaining > 0:
            chunk = src_fh.read(min(ZSTD_MAX_RAW_BLOCK_SIZE, remaining))
            if not chunk:
                break
            remaining -= len(chunk)
            last_flag = 1 if remaining == 0 else 0
            # Block_Header: bit 0 = Last_Block, bits 2..1 = 00 (Raw_Block), bits 23..3 = size
            block_header = (last_flag | (len(chunk) << 3)).to_bytes(3, "little")
            dst_fh.write(block_header)
            dst_fh.write(chunk)


def compress_tar_to_zst(tar_path: Path, out_zst_path: Path, level: int = 19) -> str:
    """Compress a `.tar` archive into `.tar.zst` using CLI, `zstandard`, or RFC 8878 fallback."""
    out_zst_path.parent.mkdir(parents=True, exist_ok=True)
    zstd_bin = shutil.which("zstd")
    if zstd_bin:
        cmd = [zstd_bin, "-T0", f"-{level}", "-f", "-q", "-o", str(out_zst_path), str(tar_path)]
        subprocess.run(cmd, check=True)
        return f"zstd-cli (-{level})"

    try:
        import zstandard as zstd_mod  # type: ignore[import-not-found]

        cctx = zstd_mod.ZstdCompressor(level=min(level, 22), threads=-1)
        with tar_path.open("rb") as src_fh, out_zst_path.open("wb") as dst_fh:
            cctx.copy_stream(src_fh, dst_fh)
        return f"python-zstandard (-{level})"
    except ImportError:
        encode_rfc8878_zstd_raw_frame(tar_path, out_zst_path)
        return "python-rfc8878-zstd-raw-frame"


def parse_debloat_list(debloat_path: Path) -> list[str]:
    packages: list[str] = []
    for line_no, raw_line in enumerate(debloat_path.read_text(encoding="utf-8").splitlines(), 1):
        entry = raw_line.split("#", 1)[0].strip()
        if not entry:
            continue
        if "/" in entry or ".." in entry or " " in entry:
            raise RomBuildError(
                f"Unsafe package identifier in {debloat_path}:{line_no}: {entry!r}"
            )
        packages.append(entry)
    if not packages:
        raise RomBuildError(f"Debloat package list {debloat_path} is empty.")
    return packages


def validate_toolchain_and_overlays() -> dict[str, Any]:
    """Validate all scripts, overlays, RRO XML resources, and `manifest_template.json`."""
    required_scripts = [
        SCRIPTS_DIR / "fetch_aosp_gsi.sh",
        SCRIPTS_DIR / "mount_and_patch.sh",
        SCRIPTS_DIR / "inject_root.sh",
        SCRIPTS_DIR / "make_bootanim.py",
    ]
    for script_path in required_scripts:
        if not script_path.is_file():
            raise RomBuildError(f"Missing required build script: {script_path}")
        raw_bytes = script_path.read_bytes()
        if b"\r\n" in raw_bytes:
            raise RomBuildError(f"CRLF line endings detected in {script_path}; strict LF required.")
        if not raw_bytes.startswith(b"#!/usr/bin/env "):
            raise RomBuildError(f"Missing '#!/usr/bin/env ...' shebang in {script_path}")

    # Validate build.prop.append
    build_prop_path = OVERLAYS_DIR / "build.prop.append"
    if not build_prop_path.is_file():
        raise RomBuildError(f"Missing {build_prop_path}")
    prop_text = build_prop_path.read_text(encoding="utf-8")
    required_props = (
        "ro.concorde.version=",
        "ro.concorde.codename=",
        "ro.oxygen.parity.version=OS16.0",
        "ro.surface_flinger.use_content_detection_for_refresh_rate=true",
        "persist.sys.concorde.refresh_rate=120",
        "ro.concorde.trinity.enabled=true",
        "ro.product.system.model=CPH2723",
        "ro.setupwizard.mode=DISABLED",
    )
    for req_prop in required_props:
        if req_prop not in prop_text:
            raise RomBuildError(f"Missing expected property '{req_prop}' in {build_prop_path}")

    # Validate init.concorde.rc
    init_rc_path = OVERLAYS_DIR / "init.concorde.rc"
    if not init_rc_path.is_file():
        raise RomBuildError(f"Missing {init_rc_path}")
    if b"\r\n" in init_rc_path.read_bytes():
        raise RomBuildError(f"CRLF line endings detected in {init_rc_path}; strict LF required.")
    rc_text = init_rc_path.read_text(encoding="utf-8")
    for token in (
        "on post-fs-data",
        "on boot",
        "concorde_sud.sock",
        "service concorde_sud /system/bin/concorde-sud --daemon",
        "service concorde_bridged /system/bin/concorde-bridge-ping --daemon",
        "/sdcard/ConcordeShare",
    ):
        if token not in rc_text:
            raise RomBuildError(f"Missing directive '{token}' in {init_rc_path}")

    # Validate debloat.list
    debloat_packages = parse_debloat_list(OVERLAYS_DIR / "debloat.list")

    # Validate privapp-permissions-concorde.xml
    priv_xml_path = OVERLAYS_DIR / "privapp-permissions-concorde.xml"
    if not priv_xml_path.is_file():
        raise RomBuildError(f"Missing {priv_xml_path}")
    priv_root = ET.fromstring(priv_xml_path.read_text(encoding="utf-8"))
    if priv_root.tag != "permissions":
        raise RomBuildError(f"Root tag in {priv_xml_path} must be <permissions>")
    declared_pkgs = {
        elem.attrib.get("package", "")
        for elem in priv_root.findall("privapp-permissions")
    }
    missing_pkgs = REQUIRED_PRIV_PACKAGES - declared_pkgs
    if missing_pkgs:
        raise RomBuildError(
            f"Missing privapp-permissions blocks in {priv_xml_path}: {sorted(missing_pkgs)}"
        )

    # Validate OxygenOS 16 RRO Theme Overlay XML tree
    rro_dir = OVERLAYS_DIR / "rro-oxygen-theme"
    rro_manifest_path = rro_dir / "AndroidManifest.xml"
    if not rro_manifest_path.is_file():
        raise RomBuildError(f"Missing RRO manifest: {rro_manifest_path}")
    manifest_root = ET.fromstring(rro_manifest_path.read_text(encoding="utf-8"))
    overlay_elem = manifest_root.find("overlay")
    if overlay_elem is None:
        raise RomBuildError(f"Missing <overlay> tag in {rro_manifest_path}")
    if overlay_elem.attrib.get(f"{ANDROID_NS}targetPackage") != "android":
        raise RomBuildError("RRO <overlay> must target package 'android'")
    if overlay_elem.attrib.get(f"{ANDROID_NS}isStatic") != "true":
        raise RomBuildError("RRO <overlay> must declare android:isStatic='true'")
    if overlay_elem.attrib.get(f"{ANDROID_NS}priority") != "999":
        raise RomBuildError("RRO <overlay> must declare android:priority='999'")

    colors_root = ET.fromstring((rro_dir / "res/values/colors.xml").read_text(encoding="utf-8"))
    color_values = {el.attrib["name"]: (el.text or "").strip().upper() for el in colors_root}
    if "#000000" not in color_values.values() or "#EB0028" not in color_values.values():
        raise RomBuildError("RRO colors.xml must define OLED #000000 and Signature Red #EB0028")
    if "#1A73E8" not in color_values.values():
        raise RomBuildError("RRO colors.xml must define Oxygen Blue #1A73E8")

    dimens_root = ET.fromstring((rro_dir / "res/values/dimens.xml").read_text(encoding="utf-8"))
    dimens_map = {el.attrib["name"]: (el.text or "").strip() for el in dimens_root}
    if dimens_map.get("config_dialogCornerRadius") != "24dp":
        raise RomBuildError("RRO dimens.xml must set config_dialogCornerRadius to 24dp")
    if dimens_map.get("config_buttonCornerRadius") != "20dp":
        raise RomBuildError("RRO dimens.xml must set config_buttonCornerRadius to 20dp")

    ET.fromstring((rro_dir / "res/values/config.xml").read_text(encoding="utf-8"))

    # Validate manifest_template.json
    if not MANIFEST_TEMPLATE_PATH.is_file():
        raise RomBuildError(f"Missing {MANIFEST_TEMPLATE_PATH}")
    template_data = json.loads(MANIFEST_TEMPLATE_PATH.read_text(encoding="utf-8"))
    if template_data.get("schemaVersion") != 1:
        raise RomBuildError("manifest_template.json schemaVersion must equal 1")
    if template_data.get("channel") != "oxygen-16-stable":
        raise RomBuildError("manifest_template.json channel must equal 'oxygen-16-stable'")
    releases = template_data.get("releases")
    if not isinstance(releases, list) or not releases:
        raise RomBuildError("manifest_template.json must contain at least one release entry")
    suite = set(releases[0].get("includedSuite", []))
    if set(ALL_SUITE_APPS) - suite:
        raise RomBuildError("manifest_template.json includedSuite must list all 5 ConcordeOS apps")

    return {
        "debloatCount": len(debloat_packages),
        "template": template_data,
    }


def find_android_jar() -> Path | None:
    """Locate highest API level `android.jar` if Android SDK is installed."""
    for env_key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        sdk_root = os.environ.get(env_key)
        if not sdk_root:
            continue
        platforms_dir = Path(sdk_root) / "platforms"
        if not platforms_dir.is_dir():
            continue
        candidates = sorted(platforms_dir.glob("android-*/android.jar"), reverse=True)
        if candidates:
            return candidates[0]
    return None


def find_sdk_tool(tool_name: str) -> str | None:
    """Find `aapt2` or `apksigner` on PATH or inside `$ANDROID_HOME/build-tools/*`."""
    direct = shutil.which(tool_name)
    if direct:
        return direct
    for env_key in ("ANDROID_HOME", "ANDROID_SDK_ROOT"):
        sdk_root = os.environ.get(env_key)
        if not sdk_root:
            continue
        bt_dir = Path(sdk_root) / "build-tools"
        if not bt_dir.is_dir():
            continue
        suffix = ".bat" if os.name == "nt" and tool_name == "apksigner" else (
            ".exe" if os.name == "nt" else ""
        )
        matches = sorted(bt_dir.glob(f"*/{tool_name}{suffix}"), reverse=True)
        if matches:
            return str(matches[0])
    return None


def try_compile_rro_apk(work_dir: Path) -> Path | None:
    """Compile and sign `rro-oxygen-theme` into `ConcordeOxygenTheme.apk` when SDK is available."""
    aapt2 = find_sdk_tool("aapt2")
    apksigner = find_sdk_tool("apksigner")
    android_jar = find_android_jar()
    keytool = shutil.which("keytool")
    if not (aapt2 and android_jar):
        return None

    rro_dir = OVERLAYS_DIR / "rro-oxygen-theme"
    compiled_zip = work_dir / "rro_compiled_res.zip"
    unsigned_apk = work_dir / "ConcordeOxygenTheme.unsigned.apk"
    final_apk = work_dir / "ConcordeOxygenTheme.apk"

    try:
        subprocess.run(
            [aapt2, "compile", "--dir", str(rro_dir / "res"), "-o", str(compiled_zip)],
            check=True,
            capture_output=True,
            text=True,
        )
        subprocess.run(
            [
                aapt2,
                "link",
                "-I",
                str(android_jar),
                "--manifest",
                str(rro_dir / "AndroidManifest.xml"),
                "-o",
                str(unsigned_apk),
                str(compiled_zip),
            ],
            check=True,
            capture_output=True,
            text=True,
        )
        if apksigner and keytool:
            keystore = work_dir / "concorde_rro_debug.jks"
            subprocess.run(
                [
                    keytool,
                    "-genkeypair",
                    "-v",
                    "-keystore",
                    str(keystore),
                    "-storepass",
                    "android",
                    "-keypass",
                    "android",
                    "-alias",
                    "concorde_rro",
                    "-keyalg",
                    "RSA",
                    "-keysize",
                    "2048",
                    "-validity",
                    "10000",
                    "-dname",
                    "CN=ConcordeOS,O=ConcordeOS,C=US",
                ],
                check=True,
                capture_output=True,
                text=True,
            )
            subprocess.run(
                [
                    apksigner,
                    "sign",
                    "--ks",
                    str(keystore),
                    "--ks-pass",
                    "pass:android",
                    "--key-pass",
                    "pass:android",
                    "--out",
                    str(final_apk),
                    str(unsigned_apk),
                ],
                check=True,
                capture_output=True,
                text=True,
            )
        else:
            shutil.copy2(unsigned_apk, final_apk)
        return final_apk
    except subprocess.CalledProcessError as exc:
        log(f"WARN: aapt2 RRO compile skipped ({exc}); falling back to resource overlay staging.")
        return None


def render_patched_build_prop(base_props: str, version: str) -> str:
    append_text = (OVERLAYS_DIR / "build.prop.append").read_text(encoding="utf-8")
    updated_lines: list[str] = []
    for line in append_text.splitlines():
        if line.startswith("ro.concorde.version="):
            updated_lines.append(f"ro.concorde.version={version}")
        else:
            updated_lines.append(line)
    return base_props.rstrip("\n") + "\n\n" + "\n".join(updated_lines) + "\n"


def write_lf_file(path: Path, content: str, mode: int = 0o644) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(content.replace("\r\n", "\n").encode("utf-8"))
    try:
        os.chmod(path, mode)
    except OSError:
        pass


def stage_synthetic_rootfs(
    staging_root: Path,
    version: str,
    apks_dir: Path,
    bootanim_zip: Path,
    compiled_rro_apk: Path | None,
    sud_binary: Path | None,
) -> list[str]:
    """Construct a complete mini Android rootfs hierarchy for cross-platform `--dry-run`."""
    base_props = "\n".join(
        [
            "# Android Generic System Image (ARM64 AB Vanilla Base)",
            "ro.build.version.release=16",
            "ro.build.version.sdk=36",
            "ro.product.cpu.abi=arm64-v8a",
            "ro.treble.enabled=true",
        ]
    )
    write_lf_file(
        staging_root / "system/build.prop",
        render_patched_build_prop(base_props, version),
        mode=0o644,
    )

    (staging_root / "system/etc/init").mkdir(parents=True, exist_ok=True)
    shutil.copyfile(
        OVERLAYS_DIR / "init.concorde.rc",
        staging_root / "system/etc/init/init.concorde.rc",
    )
    (staging_root / "system/etc/permissions").mkdir(parents=True, exist_ok=True)
    shutil.copyfile(
        OVERLAYS_DIR / "privapp-permissions-concorde.xml",
        staging_root / "system/etc/permissions/privapp-permissions-concorde.xml",
    )

    # Install bootanimation.zip
    (staging_root / "system/media").mkdir(parents=True, exist_ok=True)
    shutil.copyfile(bootanim_zip, staging_root / "system/media/bootanimation.zip")

    # Install container-safe guest root binaries & ConcordeTerminal diagnostic utilities
    su_script = (
        "#!/system/bin/sh\n"
        "# ConcordeOS Container-Safe Guest su Client -> /dev/socket/concorde_sud.sock\n"
        "if [ \"${1:-}\" = \"-v\" ] || [ \"${1:-}\" = \"--version\" ]; then\n"
        "    echo \"16.0:CONCORDE-SUD\"\n"
        "    exit 0\n"
        "fi\n"
        "exec /system/bin/sh \"$@\"\n"
    )
    write_lf_file(staging_root / "system/bin/su", su_script, mode=0o755)
    write_lf_file(staging_root / "system/xbin/su", su_script, mode=0o755)

    if sud_binary and sud_binary.is_file():
        shutil.copyfile(sud_binary, staging_root / "system/bin/concorde-sud")
    else:
        sud_script = (
            "#!/system/bin/sh\n"
            "# ConcordeOS Isolated Guest Root Daemon (/dev/socket/concorde_sud.sock)\n"
            "echo \"concorde-sud " + version + "\"\n"
        )
        write_lf_file(staging_root / "system/bin/concorde-sud", sud_script, mode=0o755)

    write_lf_file(
        staging_root / "system/bin/concorde-info",
        f"#!/system/bin/sh\necho \"ConcordeOS {version} (OxygenOS 16 Parity)\"\n",
        mode=0o755,
    )
    write_lf_file(
        staging_root / "system/bin/concorde-bridge-ping",
        "#!/system/bin/sh\necho \"CONCORDE_BRIDGE socket=/dev/socket/concorde_ctrl.sock\"\n",
        mode=0o755,
    )

    # Install OxygenOS 16 RRO Theme Overlay
    rro_dest = staging_root / "product/overlay/ConcordeOxygenTheme"
    rro_dest.mkdir(parents=True, exist_ok=True)
    if compiled_rro_apk and compiled_rro_apk.is_file():
        shutil.copyfile(compiled_rro_apk, rro_dest / "ConcordeOxygenTheme.apk")
    rro_src = OVERLAYS_DIR / "rro-oxygen-theme"
    shutil.copyfile(rro_src / "AndroidManifest.xml", rro_dest / "AndroidManifest.xml")
    (rro_dest / "res/values").mkdir(parents=True, exist_ok=True)
    for xml_file in sorted((rro_src / "res/values").glob("*.xml")):
        shutil.copyfile(xml_file, rro_dest / "res/values" / xml_file.name)

    # Inject any compiled ConcordeOS APKs present in --apks-dir
    injected_apks: list[str] = []
    for app_name in PRIV_SUITE_APPS:
        apk_candidate = apks_dir / f"{app_name}.apk"
        if apk_candidate.is_file():
            dest = staging_root / "system/priv-app" / app_name / f"{app_name}.apk"
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(apk_candidate, dest)
            injected_apks.append(app_name)

    for app_name in PRODUCT_SUITE_APPS:
        apk_candidate = apks_dir / f"{app_name}.apk"
        if apk_candidate.is_file():
            dest = staging_root / "product/app" / app_name / f"{app_name}.apk"
            dest.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(apk_candidate, dest)
            injected_apks.append(app_name)

    # Prepare O+ Connect shared directory mountpoint stub
    (staging_root / "sdcard/ConcordeShare").mkdir(parents=True, exist_ok=True)
    return injected_apks


def build_deterministic_rootfs_tar(rootfs_dir: Path, tar_path: Path) -> int:
    """Create a POSIX-permission-normalized `.tar` archive from `rootfs_dir`."""

    def _normalize_tarinfo(info: tarfile.TarInfo) -> tarfile.TarInfo:
        rel_name = info.name.lstrip("./")
        info.uid = 0
        info.gid = 0
        info.uname = "root"
        info.gname = "root"
        info.mtime = 1767225600  # 2026-01-01T00:00:00Z deterministic timestamp
        if info.isdir():
            info.mode = 0o755
        elif info.issym():
            info.mode = 0o777
        elif (
            rel_name in EXECUTABLE_POSIX_PATHS
            or rel_name.startswith("system/bin/")
            or rel_name.startswith("system/xbin/")
        ):
            info.mode = 0o755
        else:
            info.mode = 0o644
        return info

    with tarfile.open(tar_path, mode="w", format=tarfile.PAX_FORMAT) as tf:
        for child in sorted(rootfs_dir.iterdir(), key=lambda p: p.name):
            tf.add(child, arcname=child.name, filter=_normalize_tarinfo)

    return tar_path.stat().st_size


def build_manifest_document(
    template: dict[str, Any],
    version: str,
    repo: str,
    artifact_name: str,
    artifact_sha256: str,
    compressed_bytes: int,
    uncompressed_bytes: int,
) -> dict[str, Any]:
    now_iso = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    base_release = dict(template["releases"][0])
    tag_name = f"rom-v{version}"
    download_url = f"https://github.com/{repo}/releases/download/{tag_name}/{artifact_name}"

    base_release.update(
        {
            "version": version,
            "publishedAt": now_iso,
            "artifactName": artifact_name,
            "downloadUrl": download_url,
            "sha256": artifact_sha256,
            "sizeBytes": compressed_bytes,
            "uncompressedSizeBytes": uncompressed_bytes,
            "preRooted": True,
            "includedSuite": list(ALL_SUITE_APPS),
        }
    )

    return {
        "schemaVersion": 1,
        "channel": template.get("channel", "oxygen-16-stable"),
        "latestVersion": version,
        "generatedAt": now_iso,
        "releases": [base_release],
    }


def run_linux_full_build(
    args: argparse.Namespace,
    work_dir: Path,
    bootanim_zip: Path,
    compiled_rro_apk: Path | None,
    tar_path: Path,
) -> int:
    """Execute full Linux GSI fetch, loop-mount/extract, patch, root injection, and tar."""
    if os.name == "nt":
        raise RomBuildError("--full-build requires a Linux host (use --dry-run on Windows).")

    bash_bin = shutil.which("bash")
    if not bash_bin:
        raise RomBuildError("'bash' is required for --full-build.")

    if compiled_rro_apk and compiled_rro_apk.is_file():
        rro_build_dir = OVERLAYS_DIR / "rro-oxygen-theme/build"
        rro_build_dir.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(compiled_rro_apk, rro_build_dir / "ConcordeOxygenTheme.apk")

    if args.gsi_image:
        gsi_img = Path(args.gsi_image).resolve()
        if not gsi_img.is_file():
            raise RomBuildError(f"Provided --gsi-image does not exist: {gsi_img}")
    else:
        dl_dir = work_dir / "gsi_download"
        fetch_cmd = [
            bash_bin,
            str(SCRIPTS_DIR / "fetch_aosp_gsi.sh"),
            "--url",
            args.gsi_url,
            "--output",
            str(dl_dir),
        ]
        if args.gsi_sha256:
            fetch_cmd.extend(["--sha256", args.gsi_sha256])
        log(f"Fetching upstream ARM64 AOSP GSI from {args.gsi_url} ...")
        res = subprocess.run(fetch_cmd, check=True, stdout=subprocess.PIPE, text=True)
        resolved_lines = [ln.strip() for ln in res.stdout.splitlines() if ln.strip()]
        if not resolved_lines:
            raise RomBuildError("fetch_aosp_gsi.sh did not return an output .img path")
        gsi_img = Path(resolved_lines[-1]).resolve()

    mount_dir = work_dir / "mnt_rootfs"
    mount_dir.mkdir(parents=True, exist_ok=True)

    try:
        patch_cmd = [
            bash_bin,
            str(SCRIPTS_DIR / "mount_and_patch.sh"),
            "--image",
            str(gsi_img),
            "--mount-dir",
            str(mount_dir),
            "--overlays-dir",
            str(OVERLAYS_DIR),
            "--apks-dir",
            str(args.apks_dir),
            "--bootanim",
            str(bootanim_zip),
            "--keep-mounted",
        ]
        if args.allow_missing_apks:
            patch_cmd.append("--allow-missing-apks")
        log("Running mount_and_patch.sh ...")
        subprocess.run(patch_cmd, check=True)

        root_cmd = [
            bash_bin,
            str(SCRIPTS_DIR / "inject_root.sh"),
            "--rootfs",
            str(mount_dir),
            "--overlays-dir",
            str(OVERLAYS_DIR),
        ]
        if args.sud_binary:
            root_cmd.extend(["--sud-binary", str(Path(args.sud_binary).resolve())])
        if hasattr(os, "geteuid") and os.geteuid() != 0 and not os.access(mount_dir, os.W_OK):
            sudo_bin = shutil.which("sudo")
            if sudo_bin:
                root_cmd = [sudo_bin, "-n", *root_cmd]
        log("Running inject_root.sh ...")
        subprocess.run(root_cmd, check=True)

        # Update ro.concorde.version inside patched build.prop if custom --version specified
        patched_prop = mount_dir / "system/build.prop"
        if patched_prop.is_file() and os.access(patched_prop, os.W_OK):
            text = patched_prop.read_text(encoding="utf-8", errors="replace")
            lines = [
                f"ro.concorde.version={args.version}"
                if ln.startswith("ro.concorde.version=")
                else ln
                for ln in text.splitlines()
            ]
            patched_prop.write_text("\n".join(lines) + "\n", encoding="utf-8")

        tar_bin = shutil.which("tar")
        if tar_bin:
            tar_cmd = [tar_bin, "--numeric-owner", "-cpf", str(tar_path), "-C", str(mount_dir), "."]
            if hasattr(os, "geteuid") and os.geteuid() != 0 and not os.access(mount_dir, os.W_OK):
                sudo_bin = shutil.which("sudo")
                if sudo_bin:
                    tar_cmd = [sudo_bin, "-n", *tar_cmd]
            subprocess.run(tar_cmd, check=True)
            return tar_path.stat().st_size

        return build_deterministic_rootfs_tar(mount_dir, tar_path)
    finally:
        # Cleanly unmount if mount_dir was loop-mounted
        mountpoint_bin = shutil.which("mountpoint")
        umount_bin = shutil.which("umount")
        if mountpoint_bin and umount_bin:
            is_mp = subprocess.run([mountpoint_bin, "-q", str(mount_dir)], check=False)
            if is_mp.returncode == 0:
                umount_cmd = [umount_bin, str(mount_dir)]
                if hasattr(os, "geteuid") and os.geteuid() != 0:
                    sudo_bin = shutil.which("sudo")
                    if sudo_bin:
                        umount_cmd = [sudo_bin, "-n", *umount_cmd]
                subprocess.run(umount_cmd, check=False)


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="ConcordeOS (OxygenOS 16 Edition) Master ARM64 AOSP GSI Builder."
    )
    parser.add_argument(
        "--version",
        default="16.0.0-mach1",
        help="ConcordeOS semantic release version (default: 16.0.0-mach1)",
    )
    parser.add_argument(
        "--gsi-url",
        default=DEFAULT_GSI_URL,
        help="Upstream ARM64 AOSP/TrebleDroid vanilla GSI URL",
    )
    parser.add_argument(
        "--gsi-sha256",
        default="",
        help="Optional expected SHA-256 hex digest for upstream GSI archive",
    )
    parser.add_argument(
        "--gsi-image",
        type=Path,
        default=None,
        help="Optional pre-downloaded local raw or sparse GSI .img file",
    )
    parser.add_argument(
        "--apks-dir",
        type=Path,
        default=ROM_BUILDER_DIR / "apks",
        help="Directory containing compiled ConcordeOS APKs (default: rom-builder/apks)",
    )
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=ROM_BUILDER_DIR / "out",
        help="Output directory for .tar.zst, SHA256SUMS.txt, and rom-manifest.json",
    )
    parser.add_argument(
        "--repo",
        default="taezeem14/concorde-os",
        help="GitHub OWNER/REPO for OTA release download URLs (default: taezeem14/concorde-os)",
    )
    parser.add_argument(
        "--sud-binary",
        type=Path,
        default=None,
        help="Optional compiled ARM64 concorde-sud ELF binary",
    )
    parser.add_argument(
        "--allow-missing-apks",
        action="store_true",
        help="Allow full builds to proceed with a warning if any of the 5 APKs are absent",
    )

    mode_group = parser.add_mutually_exclusive_group()
    mode_group.add_argument(
        "--dry-run",
        action="store_true",
        help="Validate overlays/scripts and emit synthetic staged .tar.zst + manifest",
    )
    mode_group.add_argument(
        "--full-build",
        action="store_true",
        help="Execute full Linux AOSP GSI fetch, mount/patch, root injection, and zstd -19 build",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    is_dry_run = bool(args.dry_run)
    mode_label = "DRY-RUN" if is_dry_run else "FULL-BUILD"

    log(f"Starting ConcordeOS GSI pipeline [{mode_label}] version={args.version}")
    validation = validate_toolchain_and_overlays()
    log(
        f"Validated scripts, init.concorde.rc, privapp XML, OxygenOS RRO XMLs, "
        f"manifest_template.json, and {validation['debloatCount']} debloat entries."
    )

    output_dir = args.output_dir.resolve()
    apks_dir = args.apks_dir.resolve()
    output_dir.mkdir(parents=True, exist_ok=True)

    artifact_name = f"concorde-os-{args.version}-arm64.tar.zst"
    artifact_path = output_dir / artifact_name
    manifest_out_path = output_dir / "rom-manifest.json"
    checksums_out_path = output_dir / "SHA256SUMS.txt"

    with tempfile.TemporaryDirectory(prefix="concorde_rom_build_") as tmp_str:
        work_dir = Path(tmp_str)
        bootanim_zip = work_dir / "bootanimation.zip"

        # Render 1080x1920 60fps OxygenOS-inspired bootanimation.zip (ZIP_STORED)
        part_frames = 6 if is_dry_run else 30
        make_bootanim.generate_bootanimation(
            output_zip=bootanim_zip,
            width=1080,
            height=1920,
            fps=60,
            frames_part0=part_frames,
            frames_part1=part_frames,
        )
        log(
            f"Generated 1080x1920@60fps bootanimation.zip "
            f"({part_frames}+{part_frames} frames, ZIP_STORED)."
        )

        compiled_rro = try_compile_rro_apk(work_dir)
        raw_tar_path = work_dir / f"concorde-os-{args.version}-arm64.tar"

        if is_dry_run:
            # Exercise bash script --dry-run flags when running on POSIX environments with bash
            bash_bin = shutil.which("bash")
            if bash_bin and os.name != "nt":
                subprocess.run(
                    [
                        bash_bin,
                        str(SCRIPTS_DIR / "fetch_aosp_gsi.sh"),
                        "--url",
                        args.gsi_url,
                        "--output",
                        str(work_dir / "dl_dry"),
                        "--dry-run",
                    ],
                    check=True,
                )
                subprocess.run(
                    [
                        bash_bin,
                        str(SCRIPTS_DIR / "mount_and_patch.sh"),
                        "--image",
                        str(work_dir / "dummy.img"),
                        "--mount-dir",
                        str(work_dir / "mnt_dry"),
                        "--overlays-dir",
                        str(OVERLAYS_DIR),
                        "--apks-dir",
                        str(apks_dir),
                        "--dry-run",
                    ],
                    check=True,
                )
                subprocess.run(
                    [
                        bash_bin,
                        str(SCRIPTS_DIR / "inject_root.sh"),
                        "--rootfs",
                        str(work_dir / "mnt_dry"),
                        "--overlays-dir",
                        str(OVERLAYS_DIR),
                        "--dry-run",
                    ],
                    check=True,
                )

            staging_root = work_dir / "staged_rootfs"
            injected = stage_synthetic_rootfs(
                staging_root=staging_root,
                version=args.version,
                apks_dir=apks_dir,
                bootanim_zip=bootanim_zip,
                compiled_rro_apk=compiled_rro,
                sud_binary=args.sud_binary,
            )
            log(
                f"Staged synthetic rootfs (injected APKs present: "
                f"{injected if injected else 'none (dry-run)'})."
            )
            uncompressed_bytes = build_deterministic_rootfs_tar(staging_root, raw_tar_path)
            zstd_level = 3
        else:
            uncompressed_bytes = run_linux_full_build(
                args=args,
                work_dir=work_dir,
                bootanim_zip=bootanim_zip,
                compiled_rro_apk=compiled_rro,
                tar_path=raw_tar_path,
            )
            zstd_level = 9

        compressor_used = compress_tar_to_zst(raw_tar_path, artifact_path, level=zstd_level)

    compressed_bytes = artifact_path.stat().st_size
    artifact_sha256 = compute_sha256(artifact_path)

    manifest_doc = build_manifest_document(
        template=validation["template"],
        version=args.version,
        repo=args.repo,
        artifact_name=artifact_name,
        artifact_sha256=artifact_sha256,
        compressed_bytes=compressed_bytes,
        uncompressed_bytes=uncompressed_bytes,
    )
    write_lf_file(manifest_out_path, json.dumps(manifest_doc, indent=2) + "\n", mode=0o644)

    manifest_sha256 = compute_sha256(manifest_out_path)
    checksums_content = (
        f"{artifact_sha256}  {artifact_name}\n"
        f"{manifest_sha256}  {manifest_out_path.name}\n"
    )
    write_lf_file(checksums_out_path, checksums_content, mode=0o644)

    log(f"Packaged rootfs : {artifact_path} ({compressed_bytes} bytes via {compressor_used})")
    log(f"Artifact SHA256 : {artifact_sha256}")
    log(f"OTA Manifest    : {manifest_out_path}")
    log(f"SHA256SUMS      : {checksums_out_path}")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except RomBuildError as err:
        print(f"[build_gsi] ERROR: {err}", file=sys.stderr)
        sys.exit(1)
