#!/usr/bin/env python3
"""
Validates captured Even Hub simulator screenshots and generates:
1. Dark-lens composite previews (`store-assets/evenhub/previews/`)
2. Strict monochrome/greyscale Even Hub store background (`store-assets/evenhub/background/interface-link-background.png`, mode 'L')
3. Convenience copy of the validated 24x24 `#F4F4F4` icon (`store-assets/evenhub/icon/interface-link-icon-24x24.png`)
"""
import shutil
from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
RAW_DIR = ROOT / "store-assets" / "evenhub" / "raw"
PREVIEW_DIR = ROOT / "store-assets" / "evenhub" / "previews"
BG_DIR = ROOT / "store-assets" / "evenhub" / "background"
ICON_DIR = ROOT / "store-assets" / "evenhub" / "icon"

PREVIEW_DIR.mkdir(parents=True, exist_ok=True)
BG_DIR.mkdir(parents=True, exist_ok=True)
ICON_DIR.mkdir(parents=True, exist_ok=True)

raw_files = sorted(RAW_DIR.glob("*.png"))
assert raw_files, f"No raw screenshots found in {RAW_DIR}"

for raw_path in raw_files:
    im = Image.open(raw_path).convert("RGBA")
    assert im.size == (576, 288), f"{raw_path.name}: expected 576x288, got {im.size}"
    lit_px = sum(1 for (_, _, _, a) in im.getdata() if a > 0)
    assert lit_px > 100, f"{raw_path.name}: too few lit pixels ({lit_px})"
    print(f"Verified {raw_path.name}: {im.size[0]}x{im.size[1]} RGBA, {lit_px} lit pixels")

    # Composite onto dark glasses lens surface (1152x576 @2x crisp nearest-neighbor)
    lens_bg = Image.new("RGBA", (576, 288), (11, 15, 12, 255))
    composited = Image.alpha_composite(lens_bg, im)
    scaled = composited.resize((1152, 576), Image.Resampling.NEAREST).convert("RGB")
    preview_path = PREVIEW_DIR / raw_path.name
    scaled.save(preview_path, format="PNG", optimize=True)
    print(f"Saved preview {preview_path.relative_to(ROOT)}")

# Generate strict greyscale (mode 'L', 0 color channels) 1080x1080 store background
bg_size = 1080
bg = Image.new("L", (bg_size, bg_size), 14)
draw = ImageDraw.Draw(bg)

# Subtle dark monochrome vignette + fine technical grid
for y in range(bg_size):
    shade = 12 + int(10 * (1.0 - abs(y - bg_size / 2) / (bg_size / 2)))
    draw.line([(0, y), (bg_size, y)], fill=shade)

for x in range(0, bg_size, 72):
    draw.line([(x, 0), (x, bg_size)], fill=28, width=1)
for y in range(0, bg_size, 72):
    draw.line([(0, y), (bg_size, y)], fill=28, width=1)

# Minimalist monochrome dual-lens frame motif
draw.rounded_rectangle([240, 410, 492, 650], radius=28, outline=96, width=4)
draw.rounded_rectangle([588, 410, 840, 650], radius=28, outline=96, width=4)
draw.line([(492, 515), (588, 515)], fill=120, width=6)

bg_out = BG_DIR / "interface-link-background.png"
bg.save(bg_out, format="PNG", optimize=True)
assert Image.open(bg_out).mode == "L", "Background must remain strictly monochrome/greyscale"
print(f"Generated monochrome background {bg_out.relative_to(ROOT)} (mode=L, {bg_size}x{bg_size})")

src_icon = ROOT / "link" / "icon.png"
dst_icon = ICON_DIR / "interface-link-icon-24x24.png"
shutil.copy2(src_icon, dst_icon)
print(f"Copied icon to {dst_icon.relative_to(ROOT)}")
