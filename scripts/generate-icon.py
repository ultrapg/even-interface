#!/usr/bin/env python3
"""
Generates link/icon.png conforming strictly to Even Hub icon rules:
- 24x24 RGBA PNG, <= 1 MB
- Every pixel is either fully transparent (0,0,0,0) or opaque #F4F4F4 (244,244,244,255)
- Every lit pixel belongs to a raster-aligned 2x2 block
"""
import struct
import zlib
from pathlib import Path

# 12x12 coarse grid scaled 2x2 -> 24x24 raster-aligned blocks
# Design: minimalist G2 glasses / link silhouette
GRID = [
    "............",
    "............",
    ".##########.",
    ".#........#.",
    ".#.##..##.#.",
    ".#.##..##.#.",
    ".#........#.",
    ".####..####.",
    "....#..#....",
    "...######...",
    "............",
    "............",
]

assert len(GRID) == 12 and all(len(row) == 12 for row in GRID)

WIDTH = 24
HEIGHT = 24
LIT = (244, 244, 244, 255)
OFF = (0, 0, 0, 0)

rows = []
for y in range(HEIGHT):
    row_bytes = bytearray([0])  # PNG filter type 0
    gy = y // 2
    for x in range(WIDTH):
        gx = x // 2
        px = LIT if GRID[gy][gx] == "#" else OFF
        row_bytes.extend(px)
    rows.append(bytes(row_bytes))

raw = b"".join(rows)

def chunk(tag: bytes, data: bytes) -> bytes:
    return (
        struct.pack(">I", len(data))
        + tag
        + data
        + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)
    )

ihdr = struct.pack(">IIBBBBB", WIDTH, HEIGHT, 8, 6, 0, 0, 0)
png = (
    b"\x89PNG\r\n\x1a\n"
    + chunk(b"IHDR", ihdr)
    + chunk(b"IDAT", zlib.compress(raw, level=9))
    + chunk(b"IEND", b"")
)

out_path = Path(__file__).resolve().parent.parent / "link" / "icon.png"
out_path.write_bytes(png)
print(f"Wrote {out_path} ({len(png)} bytes)")
