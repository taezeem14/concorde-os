"""Unit & integration test suite for ConcordeOS (OxygenOS 16 Edition) rom-builder."""

from __future__ import annotations

import hashlib
import io
import json
import re
import shutil
import struct
import subprocess
import sys
import tarfile
import zipfile
import zlib
from pathlib import Path

import pytest

ROM_BUILDER_ROOT = Path(__file__).resolve().parents[1]
SCRIPTS_DIR = ROM_BUILDER_ROOT / "scripts"

sys.path.insert(0, str(ROM_BUILDER_ROOT))
sys.path.insert(0, str(SCRIPTS_DIR))

import make_bootanim  # noqa: E402

import build_gsi  # noqa: E402


def _decode_zstd_for_test(zst_path: Path) -> bytes:
    """Decompress `.tar.zst` via `zstd` CLI, `zstandard`, or RFC 8878 Raw_Block parser."""
    raw = zst_path.read_bytes()
    assert raw[:4] == b"\x28\xb5\x2f\xfd", "Missing RFC 8878 Zstandard magic 0xFD2FB528"

    zstd_bin = shutil.which("zstd")
    if zstd_bin:
        res = subprocess.run([zstd_bin, "-d", "-c", str(zst_path)], check=True, capture_output=True)
        return res.stdout

    try:
        import zstandard as zstd_mod  # type: ignore[import-not-found]

        return zstd_mod.ZstdDecompressor().decompress(raw)
    except ImportError:
        pass

    # Parse our RFC 8878 Raw_Block frame directly
    fhd = raw[4]
    single_segment = (fhd >> 5) & 1
    fcs_flag = (fhd >> 6) & 3
    offset = 5 + (0 if single_segment else 1)
    fcs_sizes = {0: (1 if single_segment else 0), 1: 2, 2: 4, 3: 8}
    fcs_len = fcs_sizes[fcs_flag]
    expected_len = int.from_bytes(raw[offset : offset + fcs_len], "little") if fcs_len else None
    offset += fcs_len

    out = bytearray()
    while True:
        bh = int.from_bytes(raw[offset : offset + 3], "little")
        offset += 3
        last_block = bh & 1
        block_type = (bh >> 1) & 3
        block_size = bh >> 3
        assert block_type == 0, f"Unexpected compressed block type {block_type} without zstd CLI"
        out.extend(raw[offset : offset + block_size])
        offset += block_size
        if last_block:
            break

    if expected_len is not None:
        assert len(out) == expected_len
    return bytes(out)


def _parse_and_verify_png(png_bytes: bytes) -> tuple[int, int, bytes]:
    """Validate PNG signature, IHDR 24-bit RGB header, chunk CRC-32s, and inflate scanlines."""
    assert png_bytes.startswith(b"\x89PNG\r\n\x1a\n")
    pos = 8
    width = height = 0
    idat_chunks: list[bytes] = []
    saw_iend = False

    while pos < len(png_bytes):
        length = struct.unpack(">I", png_bytes[pos : pos + 4])[0]
        chunk_type = png_bytes[pos + 4 : pos + 8]
        payload = png_bytes[pos + 8 : pos + 8 + length]
        expected_crc = struct.unpack(">I", png_bytes[pos + 8 + length : pos + 12 + length])[0]
        actual_crc = zlib.crc32(payload, zlib.crc32(chunk_type)) & 0xFFFFFFFF
        assert actual_crc == expected_crc, f"CRC mismatch in PNG chunk {chunk_type!r}"
        pos += 12 + length

        if chunk_type == b"IHDR":
            width, height, bit_depth, color_type, comp, filt, interlace = struct.unpack(
                ">IIBBBBB", payload
            )
            assert bit_depth == 8
            assert color_type in (2, 6)
            assert (comp, filt, interlace) == (0, 0, 0)
        elif chunk_type == b"IDAT":
            idat_chunks.append(payload)
        elif chunk_type == b"IEND":
            saw_iend = True
            break

    assert saw_iend and width > 0 and height > 0
    decompressed = zlib.decompress(b"".join(idat_chunks))
    return width, height, decompressed


def test_all_rom_builder_files_use_strict_lf_endings() -> None:
    text_suffixes = {".py", ".sh", ".rc", ".xml", ".json", ".toml", ".list"}
    checked = 0
    for file_path in ROM_BUILDER_ROOT.rglob("*"):
        if not file_path.is_file():
            continue
        if any(part.startswith(".") or part == "__pycache__" for part in file_path.parts):
            continue
        if file_path.suffix in text_suffixes or file_path.name == ".gitignore":
            raw = file_path.read_bytes()
            assert b"\r\n" not in raw, f"CRLF detected in {file_path}"
            checked += 1
    assert checked >= 12


def test_shell_scripts_hygiene_and_strict_mode() -> None:
    local_cmd_sub_pattern = re.compile(r"^\s*local\s+[A-Za-z_][A-Za-z0-9_]*=\$\((?!\()")
    for script_name in ("fetch_aosp_gsi.sh", "mount_and_patch.sh", "inject_root.sh"):
        script_path = SCRIPTS_DIR / script_name
        assert script_path.is_file()
        lines = script_path.read_text(encoding="utf-8").splitlines()
        assert lines[0] == "#!/usr/bin/env bash"
        assert "set -euo pipefail" in lines[:15]
        for idx, line in enumerate(lines, 1):
            assert not local_cmd_sub_pattern.match(line), (
                f"SC2155 hazard (`local var=$(...)`) in {script_name}:{idx}"
            )


def test_overlays_and_manifest_template_validation() -> None:
    summary = build_gsi.validate_toolchain_and_overlays()
    assert summary["debloatCount"] >= 25
    template = summary["template"]
    assert template["schemaVersion"] == 1
    assert template["channel"] == "oxygen-16-stable"
    rel = template["releases"][0]
    assert rel["preRooted"] is True
    assert rel["downloadUrl"].startswith("https://github.com/taezeem14/concorde-os/releases/download/")
    assert set(rel["includedSuite"]) == {
        "ConcordeLauncher",
        "ConcordeSystemUI",
        "ConcordeSettings",
        "ConcordeSuperuser",
        "ConcordeTerminal",
    }


@pytest.mark.parametrize("force_pure_python", [True, False])
def test_bootanimation_generator_zip_stored_and_rgb_palette(
    tmp_path: Path,
    force_pure_python: bool,
) -> None:
    out_zip = tmp_path / f"bootanim_{force_pure_python}.zip"
    make_bootanim.generate_bootanimation(
        output_zip=out_zip,
        width=180,
        height=320,
        fps=60,
        frames_part0=4,
        frames_part1=4,
        force_pure_python=force_pure_python,
    )
    assert out_zip.is_file()

    with zipfile.ZipFile(out_zip, "r") as zf:
        infos = zf.infolist()
        names = [i.filename for i in infos]
        assert names[0] == "desc.txt"
        for info in infos:
            assert info.compress_type == zipfile.ZIP_STORED, (
                f"{info.filename} must use ZIP_STORED (0), got {info.compress_type}"
            )

        desc_bytes = zf.read("desc.txt")
        assert desc_bytes == b"180 320 60\nc 1 0 part0\nc 0 0 part1\n"

        part0_png = zf.read("part0/00003.png")
        part1_png = zf.read("part1/00001.png")

    w0, h0, raw0 = _parse_and_verify_png(part0_png)
    assert (w0, h0) == (180, 320)
    # Top-left pixel (after filter byte 0) must be pure OLED #000000
    assert raw0[1:4] == b"\x00\x00\x00"
    assert bytes(make_bootanim.SIGNATURE_RED) in raw0
    assert bytes(make_bootanim.CRISP_WHITE) in raw0

    w1, h1, raw1 = _parse_and_verify_png(part1_png)
    assert (w1, h1) == (180, 320)
    assert bytes(make_bootanim.SIGNATURE_RED) in raw1
    assert bytes(make_bootanim.CRISP_WHITE) in raw1


def test_build_gsi_dry_run_end_to_end_with_suite_apks(tmp_path: Path) -> None:
    apks_dir = tmp_path / "apks"
    apks_dir.mkdir()
    for app_name in build_gsi.ALL_SUITE_APPS:
        (apks_dir / f"{app_name}.apk").write_bytes(b"PK\x03\x04MOCK_APK_" + app_name.encode())

    out_dir = tmp_path / "out"
    rc = build_gsi.main(
        [
            "--version",
            "16.0.0-mach1",
            "--apks-dir",
            str(apks_dir),
            "--output-dir",
            str(out_dir),
            "--repo",
            "taezeem14/concorde-os",
            "--dry-run",
        ]
    )
    assert rc == 0

    tar_zst = out_dir / "concorde-os-16.0.0-mach1-arm64.tar.zst"
    manifest_file = out_dir / "rom-manifest.json"
    sums_file = out_dir / "SHA256SUMS.txt"

    assert tar_zst.is_file()
    assert manifest_file.is_file()
    assert sums_file.is_file()

    # Verify SHA256SUMS.txt matches actual file hashes
    expected_zst_sha = hashlib.sha256(tar_zst.read_bytes()).hexdigest()
    expected_manifest_sha = hashlib.sha256(manifest_file.read_bytes()).hexdigest()
    sums_text = sums_file.read_text(encoding="utf-8")
    assert f"{expected_zst_sha}  {tar_zst.name}" in sums_text
    assert f"{expected_manifest_sha}  {manifest_file.name}" in sums_text

    # Verify rom-manifest.json schema and computed digest
    manifest = json.loads(manifest_file.read_text(encoding="utf-8"))
    assert manifest["schemaVersion"] == 1
    assert manifest["channel"] == "oxygen-16-stable"
    assert manifest["latestVersion"] == "16.0.0-mach1"
    release = manifest["releases"][0]
    assert release["sha256"] == expected_zst_sha
    assert release["sizeBytes"] == tar_zst.stat().st_size
    assert release["preRooted"] is True
    assert release["downloadUrl"] == (
        "https://github.com/taezeem14/concorde-os/releases/download/"
        "rom-v16.0.0-mach1/concorde-os-16.0.0-mach1-arm64.tar.zst"
    )

    # Decompress .tar.zst and inspect POSIX permissions and Android hierarchy
    tar_bytes = _decode_zstd_for_test(tar_zst)
    with tarfile.open(fileobj=io.BytesIO(tar_bytes), mode="r:*") as tf:
        members = {m.name: m for m in tf.getmembers()}

        expected_exec = [
            "system/bin/su",
            "system/xbin/su",
            "system/bin/concorde-sud",
            "system/bin/concorde-info",
            "system/bin/concorde-bridge-ping",
        ]
        for exec_path in expected_exec:
            assert exec_path in members, f"Missing executable {exec_path}"
            assert members[exec_path].mode == 0o755

        expected_regular = [
            "system/build.prop",
            "system/etc/init/init.concorde.rc",
            "system/etc/permissions/privapp-permissions-concorde.xml",
            "system/media/bootanimation.zip",
            "product/overlay/ConcordeOxygenTheme/AndroidManifest.xml",
            "system/priv-app/ConcordeLauncher/ConcordeLauncher.apk",
            "system/priv-app/ConcordeSystemUI/ConcordeSystemUI.apk",
            "system/priv-app/ConcordeSettings/ConcordeSettings.apk",
            "system/priv-app/ConcordeSuperuser/ConcordeSuperuser.apk",
            "product/app/ConcordeTerminal/ConcordeTerminal.apk",
        ]
        for reg_path in expected_regular:
            assert reg_path in members, f"Missing rootfs file {reg_path}"
            assert members[reg_path].mode == 0o644

        assert members["system/priv-app/ConcordeLauncher"].mode == 0o755
        assert members["product/app/ConcordeTerminal"].mode == 0o755

        prop_file = tf.extractfile("system/build.prop")
        assert prop_file is not None
        prop_content = prop_file.read().decode("utf-8")
        assert "ro.concorde.version=16.0.0-mach1" in prop_content
        assert "ro.oxygen.parity.version=OS16.0" in prop_content
