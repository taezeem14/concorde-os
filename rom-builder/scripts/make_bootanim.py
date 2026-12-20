#!/usr/bin/env python3
"""ConcordeOS (OxygenOS 16 Edition) Procedural 60fps Boot Animation Generator.

Renders an OxygenOS-inspired boot animation on a pure OLED #000000 canvas:
- part0: Orbiting Signature Red (#EB0028) and crisp White (#FFFFFF) concentric
  kinetic rings converging smoothly into a geometric Concorde supersonic delta emblem.
- part1: Continuous luminous pulse around the Concorde delta emblem paired with
  minimalist geometric "CONCORDE OS" and "BREAK MACH" wordmarks.

Outputs Android-compliant `bootanimation.zip` packed strictly with `ZIP_STORED`
(zero compression) and LF-terminated `desc.txt`. Uses Pillow (`PIL`) when available
and includes a fast pure-Python 24-bit RGB chunked PNG encoder fallback so builds
succeed anywhere with zero native C-extension dependencies.
"""

from __future__ import annotations

import argparse
import io
import math
import struct
import sys
import zipfile
import zlib
from pathlib import Path
from typing import TYPE_CHECKING

if TYPE_CHECKING:
    pass

try:
    from PIL import Image, ImageDraw

    HAS_PILLOW = True
except ImportError:
    HAS_PILLOW = False

OLED_BLACK: tuple[int, int, int] = (0, 0, 0)
SIGNATURE_RED: tuple[int, int, int] = (235, 0, 40)  # #EB0028
CRISP_WHITE: tuple[int, int, int] = (255, 255, 255)  # #FFFFFF

# Minimalist 5x7 geometric pixel-vector bitmap glyphs for crisp resolution-independent text
GLYPHS_5X7: dict[str, tuple[int, ...]] = {
    "A": (0b01110, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001),
    "B": (0b11110, 0b10001, 0b10001, 0b11110, 0b10001, 0b10001, 0b11110),
    "C": (0b01111, 0b10000, 0b10000, 0b10000, 0b10000, 0b10000, 0b01111),
    "D": (0b11110, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b11110),
    "E": (0b11111, 0b10000, 0b10000, 0b11110, 0b10000, 0b10000, 0b11111),
    "H": (0b10001, 0b10001, 0b10001, 0b11111, 0b10001, 0b10001, 0b10001),
    "K": (0b10001, 0b10010, 0b10100, 0b11000, 0b10100, 0b10010, 0b10001),
    "M": (0b10001, 0b11011, 0b10101, 0b10101, 0b10001, 0b10001, 0b10001),
    "N": (0b10001, 0b11001, 0b10101, 0b10011, 0b10001, 0b10001, 0b10001),
    "O": (0b01110, 0b10001, 0b10001, 0b10001, 0b10001, 0b10001, 0b01110),
    "R": (0b11110, 0b10001, 0b10001, 0b11110, 0b10100, 0b10010, 0b10001),
    "S": (0b01111, 0b10000, 0b10000, 0b01110, 0b00001, 0b00001, 0b11110),
    " ": (0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b00000),
}


def scale_rgb(color: tuple[int, int, int], factor: float) -> tuple[int, int, int]:
    """Scale an RGB color tuple onto the pure #000000 OLED background."""
    clamped = max(0.0, min(1.0, factor))
    return (
        int(round(color[0] * clamped)),
        int(round(color[1] * clamped)),
        int(round(color[2] * clamped)),
    )


def build_png_chunk(chunk_type: bytes, payload: bytes) -> bytes:
    """Pack a single RFC 2083 PNG chunk with big-endian length and CRC-32."""
    crc = zlib.crc32(chunk_type)
    crc = zlib.crc32(payload, crc) & 0xFFFFFFFF
    return struct.pack(">I", len(payload)) + chunk_type + payload + struct.pack(">I", crc)


def encode_rgb_rows_to_png(width: int, height: int, rows: list[bytes | bytearray]) -> bytes:
    """Encode pre-filtered 24-bit RGB scanlines (`\\x00` + RGB*width) into a valid PNG."""
    ihdr_payload = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    raw_image = b"".join(rows)
    idat_payload = zlib.compress(raw_image, level=1)
    return (
        b"\x89PNG\r\n\x1a\n"
        + build_png_chunk(b"IHDR", ihdr_payload)
        + build_png_chunk(b"IDAT", idat_payload)
        + build_png_chunk(b"IEND", b"")
    )


def compute_delta_vertices(
    cx: float,
    cy: float,
    radius: float,
) -> list[tuple[float, float]]:
    """Compute the 6-vertex Concorde supersonic ogival delta emblem polygon."""
    return [
        (cx, cy - radius * 0.92),  # Supersonic nose apex
        (cx + radius * 0.76, cy + radius * 0.68),  # Starboard delta wingtip
        (cx + radius * 0.20, cy + radius * 0.42),  # Starboard inner exhaust notch
        (cx, cy + radius * 0.78),  # Center tail needle
        (cx - radius * 0.20, cy + radius * 0.42),  # Port inner exhaust notch
        (cx - radius * 0.76, cy + radius * 0.68),  # Port delta wingtip
    ]


class SparseRgbCanvas:
    """Ultra-fast pure-Python 24-bit RGB scanline canvas optimized for OLED #000000 scenes."""

    def __init__(self, width: int, height: int) -> None:
        self.width = width
        self.height = height
        self._blank_row = b"\x00" + (b"\x00\x00\x00" * width)
        self.rows: list[bytes | bytearray] = [self._blank_row] * height

    def _mutable_row(self, y: int) -> bytearray:
        row = self.rows[y]
        if isinstance(row, bytes):
            mutable = bytearray(row)
            self.rows[y] = mutable
            return mutable
        return row

    def fill_span(self, y: int, x0: int, x1: int, color: tuple[int, int, int]) -> None:
        """Fill horizontal pixel span `[x0, x1)` on scanline `y` using slice assignment."""
        if y < 0 or y >= self.height:
            return
        left = max(0, x0)
        right = min(self.width, x1)
        if right <= left:
            return
        row = self._mutable_row(y)
        span_len = right - left
        row[1 + left * 3 : 1 + right * 3] = bytes(color) * span_len

    def fill_rect(
        self,
        x0: int,
        y0: int,
        x1: int,
        y1: int,
        color: tuple[int, int, int],
    ) -> None:
        """Fill axis-aligned rectangle `[x0, x1) x [y0, y1)`."""
        top = max(0, y0)
        bottom = min(self.height, y1)
        for y in range(top, bottom):
            self.fill_span(y, x0, x1, color)

    def fill_polygon(
        self,
        vertices: list[tuple[float, float]],
        color: tuple[int, int, int],
    ) -> None:
        """Scanline-fill an arbitrary polygon (convex or concave)."""
        if len(vertices) < 3:
            return
        min_y = max(0, int(math.floor(min(v[1] for v in vertices))))
        max_y = min(self.height - 1, int(math.ceil(max(v[1] for v in vertices))))
        n = len(vertices)
        for y in range(min_y, max_y + 1):
            sample_y = y + 0.5
            intersections: list[float] = []
            for idx in range(n):
                x1, y1 = vertices[idx]
                x2, y2 = vertices[(idx + 1) % n]
                if (y1 <= sample_y < y2) or (y2 <= sample_y < y1):
                    ratio = (sample_y - y1) / (y2 - y1)
                    intersections.append(x1 + ratio * (x2 - x1))
            intersections.sort()
            for pair_idx in range(0, len(intersections) - 1, 2):
                x_start = int(math.floor(intersections[pair_idx]))
                x_end = int(math.ceil(intersections[pair_idx + 1]))
                self.fill_span(y, x_start, x_end, color)

    def draw_arc_ring(
        self,
        cx: float,
        cy: float,
        radius: float,
        thickness: float,
        start_deg: float,
        sweep_deg: float,
        color: tuple[int, int, int],
    ) -> None:
        """Stamp an orbiting kinetic ring arc using angular brush steps."""
        if radius <= 1.0 or sweep_deg <= 0.0:
            return
        half_t = max(1, int(round(thickness * 0.5)))
        circumference = max(32.0, 2.0 * math.pi * radius * (sweep_deg / 360.0))
        steps = max(36, int(circumference * 0.75))
        for step in range(steps + 1):
            angle_rad = math.radians(start_deg + (sweep_deg * step / steps))
            px = int(round(cx + radius * math.cos(angle_rad)))
            py = int(round(cy + radius * math.sin(angle_rad)))
            self.fill_rect(px - half_t, py - half_t, px + half_t + 1, py + half_t + 1, color)

    def draw_wordmark(
        self,
        text: str,
        cx: float,
        top_y: int,
        pixel_scale: int,
        color: tuple[int, int, int],
        highlight_first_char_color: tuple[int, int, int] | None = None,
    ) -> None:
        """Render centered 5x7 geometric uppercase wordmark."""
        scale = max(1, pixel_scale)
        char_advance = 6 * scale
        total_w = len(text) * char_advance - scale
        start_x = int(round(cx - total_w / 2.0))
        for char_idx, ch in enumerate(text.upper()):
            glyph = GLYPHS_5X7.get(ch, GLYPHS_5X7[" "])
            glyph_color = (
                highlight_first_char_color
                if (char_idx == 0 and highlight_first_char_color is not None)
                else color
            )
            gx = start_x + char_idx * char_advance
            for row_idx, row_bits in enumerate(glyph):
                if row_bits == 0:
                    continue
                y0 = top_y + row_idx * scale
                y1 = y0 + scale
                for col_idx in range(5):
                    if row_bits & (1 << (4 - col_idx)):
                        x0 = gx + col_idx * scale
                        self.fill_rect(x0, y0, x0 + scale, y1, glyph_color)

    def to_png_bytes(self) -> bytes:
        return encode_rgb_rows_to_png(self.width, self.height, self.rows)


def _draw_pillow_wordmark(
    draw: ImageDraw.ImageDraw,
    text: str,
    cx: float,
    top_y: int,
    pixel_scale: int,
    color: tuple[int, int, int],
    highlight_first_char_color: tuple[int, int, int] | None = None,
) -> None:
    scale = max(1, pixel_scale)
    char_advance = 6 * scale
    total_w = len(text) * char_advance - scale
    start_x = int(round(cx - total_w / 2.0))
    for char_idx, ch in enumerate(text.upper()):
        glyph = GLYPHS_5X7.get(ch, GLYPHS_5X7[" "])
        glyph_color = (
            highlight_first_char_color
            if (char_idx == 0 and highlight_first_char_color is not None)
            else color
        )
        gx = start_x + char_idx * char_advance
        for row_idx, row_bits in enumerate(glyph):
            if row_bits == 0:
                continue
            y0 = top_y + row_idx * scale
            y1 = y0 + scale - 1
            for col_idx in range(5):
                if row_bits & (1 << (4 - col_idx)):
                    x0 = gx + col_idx * scale
                    draw.rectangle((x0, y0, x0 + scale - 1, y1), fill=glyph_color)


def render_part0_frame(
    frame_index: int,
    total_frames: int,
    width: int,
    height: int,
    use_pillow: bool = True,
) -> bytes:
    """Render a `part0` kinetic ring convergence frame as 24-bit RGB PNG bytes."""
    t = frame_index / max(1, total_frames - 1)
    ease = 1.0 - ((1.0 - t) ** 3)  # Smooth cubic ease-out convergence

    cx = width * 0.5
    cy = height * 0.45
    min_dim = float(min(width, height))
    base_radius = max(12.0, min_dim * 0.14)
    stroke = max(2, int(round(min_dim * 0.009)))

    red_radius = base_radius * (1.95 - 0.80 * ease)
    white_radius = base_radius * (1.55 - 0.47 * ease)
    red_start = -90.0 + 300.0 * ease
    red_sweep = 210.0 + 135.0 * ease
    white_start = 90.0 - 260.0 * ease
    white_sweep = 190.0 + 140.0 * ease

    emblem_scale = 0.35 + 0.65 * ease
    emblem_intensity = 0.25 + 0.75 * ease
    outer_delta = compute_delta_vertices(cx, cy, base_radius * 0.78 * emblem_scale)
    inner_delta = compute_delta_vertices(
        cx,
        cy + base_radius * 0.08,
        base_radius * 0.36 * emblem_scale,
    )

    white_emblem = scale_rgb(CRISP_WHITE, emblem_intensity)
    red_core = scale_rgb(SIGNATURE_RED, emblem_intensity)

    if use_pillow and HAS_PILLOW:
        img = Image.new("RGB", (width, height), OLED_BLACK)
        draw = ImageDraw.Draw(img)
        draw.arc(
            (cx - red_radius, cy - red_radius, cx + red_radius, cy + red_radius),
            start=red_start,
            end=red_start + red_sweep,
            fill=SIGNATURE_RED,
            width=stroke,
        )
        draw.arc(
            (cx - white_radius, cy - white_radius, cx + white_radius, cy + white_radius),
            start=white_start,
            end=white_start + white_sweep,
            fill=CRISP_WHITE,
            width=max(1, stroke - 1),
        )
        draw.polygon(outer_delta, fill=white_emblem)
        draw.polygon(inner_delta, fill=red_core)
        buf = io.BytesIO()
        img.save(buf, format="PNG", compress_level=1)
        return buf.getvalue()

    canvas = SparseRgbCanvas(width, height)
    canvas.draw_arc_ring(cx, cy, red_radius, stroke, red_start, red_sweep, SIGNATURE_RED)
    canvas.draw_arc_ring(
        cx,
        cy,
        white_radius,
        max(1, stroke - 1),
        white_start,
        white_sweep,
        CRISP_WHITE,
    )
    canvas.fill_polygon(outer_delta, white_emblem)
    canvas.fill_polygon(inner_delta, red_core)
    return canvas.to_png_bytes()


def render_part1_frame(
    frame_index: int,
    total_frames: int,
    width: int,
    height: int,
    use_pillow: bool = True,
) -> bytes:
    """Render a `part1` luminous breathing pulse + ConcordeOS wordmark loop frame."""
    phase = (2.0 * math.pi * frame_index) / max(1, total_frames)
    pulse = 0.5 + 0.5 * math.sin(phase)  # Smooth [0, 1] cyclic breathing wave

    cx = width * 0.5
    cy = height * 0.45
    min_dim = float(min(width, height))
    base_radius = max(12.0, min_dim * 0.14)
    stroke = max(2, int(round(min_dim * 0.008)))

    halo_radius = base_radius * (1.20 + 0.12 * pulse)
    halo_color = scale_rgb(SIGNATURE_RED, 0.38 + 0.62 * pulse)
    inner_ring_radius = base_radius * 1.08

    outer_delta = compute_delta_vertices(cx, cy, base_radius * 0.78)
    inner_delta = compute_delta_vertices(cx, cy + base_radius * 0.08, base_radius * 0.36)

    title_scale = max(1, int(round(min_dim * 0.0055)))
    subtitle_scale = max(1, int(round(min_dim * 0.0036)))
    title_y = min(height - 16 * title_scale, int(round(cy + base_radius * 1.65)))
    subtitle_y = min(height - 8 * subtitle_scale, title_y + 10 * title_scale)
    subtitle_color = scale_rgb(SIGNATURE_RED, 0.72 + 0.28 * pulse)

    if use_pillow and HAS_PILLOW:
        img = Image.new("RGB", (width, height), OLED_BLACK)
        draw = ImageDraw.Draw(img)
        draw.ellipse(
            (cx - halo_radius, cy - halo_radius, cx + halo_radius, cy + halo_radius),
            outline=halo_color,
            width=stroke,
        )
        draw.ellipse(
            (
                cx - inner_ring_radius,
                cy - inner_ring_radius,
                cx + inner_ring_radius,
                cy + inner_ring_radius,
            ),
            outline=CRISP_WHITE,
            width=max(1, stroke - 1),
        )
        draw.polygon(outer_delta, fill=CRISP_WHITE)
        draw.polygon(inner_delta, fill=SIGNATURE_RED)
        _draw_pillow_wordmark(
            draw,
            "CONCORDE OS",
            cx,
            title_y,
            title_scale,
            CRISP_WHITE,
            highlight_first_char_color=SIGNATURE_RED,
        )
        _draw_pillow_wordmark(draw, "BREAK MACH", cx, subtitle_y, subtitle_scale, subtitle_color)
        buf = io.BytesIO()
        img.save(buf, format="PNG", compress_level=1)
        return buf.getvalue()

    canvas = SparseRgbCanvas(width, height)
    canvas.draw_arc_ring(cx, cy, halo_radius, stroke, 0.0, 360.0, halo_color)
    canvas.draw_arc_ring(cx, cy, inner_ring_radius, max(1, stroke - 1), 0.0, 360.0, CRISP_WHITE)
    canvas.fill_polygon(outer_delta, CRISP_WHITE)
    canvas.fill_polygon(inner_delta, SIGNATURE_RED)
    canvas.draw_wordmark(
        "CONCORDE OS",
        cx,
        title_y,
        title_scale,
        CRISP_WHITE,
        highlight_first_char_color=SIGNATURE_RED,
    )
    canvas.draw_wordmark("BREAK MACH", cx, subtitle_y, subtitle_scale, subtitle_color)
    return canvas.to_png_bytes()


def build_desc_txt(width: int, height: int, fps: int) -> bytes:
    """Format Android `bootanimation` `desc.txt` strictly with LF and trailing newline."""
    desc = f"{width} {height} {fps}\nc 1 0 part0\nc 0 0 part1\n"
    return desc.encode("ascii")


def generate_bootanimation(
    output_zip: Path,
    width: int = 1080,
    height: int = 1920,
    fps: int = 60,
    frames_part0: int = 30,
    frames_part1: int = 30,
    force_pure_python: bool = False,
) -> Path:
    """Render all frames and write `bootanimation.zip` using `zipfile.ZIP_STORED`."""
    if width <= 0 or height <= 0:
        raise ValueError(f"Dimensions must be positive, got {width}x{height}")
    if fps <= 0:
        raise ValueError(f"FPS must be positive, got {fps}")
    if frames_part0 <= 0 or frames_part1 <= 0:
        raise ValueError("Frame counts for part0 and part1 must both be >= 1")

    output_zip = output_zip.resolve()
    output_zip.parent.mkdir(parents=True, exist_ok=True)
    use_pillow = HAS_PILLOW and not force_pure_python

    deterministic_dt = (2026, 1, 1, 0, 0, 0)

    def _stored_info(arcname: str) -> zipfile.ZipInfo:
        info = zipfile.ZipInfo(filename=arcname, date_time=deterministic_dt)
        info.compress_type = zipfile.ZIP_STORED
        info.external_attr = 0o644 << 16
        return info

    with zipfile.ZipFile(output_zip, mode="w", compression=zipfile.ZIP_STORED) as zf:
        zf.writestr(_stored_info("desc.txt"), build_desc_txt(width, height, fps))

        for idx in range(frames_part0):
            png_bytes = render_part0_frame(idx, frames_part0, width, height, use_pillow=use_pillow)
            zf.writestr(_stored_info(f"part0/{idx:05d}.png"), png_bytes)

        for idx in range(frames_part1):
            png_bytes = render_part1_frame(idx, frames_part1, width, height, use_pillow=use_pillow)
            zf.writestr(_stored_info(f"part1/{idx:05d}.png"), png_bytes)

    return output_zip


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Generate OxygenOS-inspired 60fps ConcordeOS bootanimation.zip (ZIP_STORED)."
    )
    parser.add_argument(
        "--output",
        type=Path,
        default=Path("bootanimation.zip"),
        help="Destination path for bootanimation.zip (default: ./bootanimation.zip)",
    )
    parser.add_argument(
        "--width",
        type=int,
        default=1080,
        help="Frame width in pixels (default: 1080)",
    )
    parser.add_argument(
        "--height",
        type=int,
        default=1920,
        help="Frame height in pixels (default: 1920)",
    )
    parser.add_argument(
        "--fps",
        type=int,
        default=60,
        help="Playback frames per second in desc.txt (default: 60)",
    )
    parser.add_argument(
        "--frames-part0",
        type=int,
        default=30,
        help="Number of kinetic convergence intro frames in part0 (default: 30)",
    )
    parser.add_argument(
        "--frames-part1",
        type=int,
        default=30,
        help="Number of luminous pulse loop frames in part1 (default: 30)",
    )
    parser.add_argument(
        "--pure-python",
        action="store_true",
        help="Force built-in pure-Python 24-bit RGB chunked PNG encoder fallback",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    backend = "pure-python-png" if (args.pure_python or not HAS_PILLOW) else "pillow"
    out_path = generate_bootanimation(
        output_zip=args.output,
        width=args.width,
        height=args.height,
        fps=args.fps,
        frames_part0=args.frames_part0,
        frames_part1=args.frames_part1,
        force_pure_python=args.pure_python,
    )
    size_kb = out_path.stat().st_size / 1024.0
    print(
        f"[make_bootanim] Generated {out_path} "
        f"({args.width}x{args.height} @ {args.fps}fps, "
        f"part0={args.frames_part0}, part1={args.frames_part1}, "
        f"backend={backend}, size={size_kb:.1f} KiB, ZIP_STORED)"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
