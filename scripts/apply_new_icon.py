"""Generate launcher / banner / foreground assets from the new lemon film icon."""

from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "android" / "src" / "main" / "res"
BRAND = ROOT / "android" / "branding"
LITE = ROOT / "lite" / "src" / "main" / "res"

# Prefer checked-in branding master; fall back to the original Cursor asset.
CANDIDATES = [
    BRAND / "lemon_icon_source.png",
    Path(
        r"C:\Users\feige\.cursor\projects\d-xiangmu-lemon-TV-lemon-MarcoTV\assets"
        r"\c__Users_feige_AppData_Roaming_Cursor_User_workspaceStorage_"
        r"0d2117b5d581775e9203f675e9fc4e94_images_image-1f6cdb5d-7432-4bd6-83e1-c2cf24c7dbb7.png"
    ),
]

# Keep clear margin inside OEM rounded-square masks (launcher + TV).
CONTENT_SCALE = 0.58
# Nudge slightly up so the bottom film strip isn't clipped by rounded corners.
CONTENT_NUDGE_Y = -0.015

SIZES = {
    "mdpi": {"launcher": 48, "tv_launcher": 80, "banner": (160, 90), "fg": 108},
    "hdpi": {"launcher": 72, "tv_launcher": 120, "banner": (240, 135), "fg": 162},
    "xhdpi": {"launcher": 96, "tv_launcher": 160, "banner": (320, 180), "fg": 216},
    "xxhdpi": {"launcher": 144, "tv_launcher": 240, "banner": (480, 270), "fg": 324},
    "xxxhdpi": {"launcher": 192, "tv_launcher": 320, "banner": (640, 360), "fg": 432},
}


def resize(im, size):
    if isinstance(size, int):
        size = (size, size)
    return im.resize(size, Image.Resampling.LANCZOS)


def fit_content(img, canvas_size, bg, scale=CONTENT_SCALE, nudge_y=CONTENT_NUDGE_Y):
    """Place artwork centered on a solid yellow canvas with safe padding."""
    canvas = Image.new("RGBA", (canvas_size, canvas_size), (*bg, 255))
    side = max(1, int(round(canvas_size * scale)))
    art = resize(img, side)
    x = (canvas_size - art.width) // 2
    y = (canvas_size - art.height) // 2 + int(round(canvas_size * nudge_y))
    canvas.paste(art, (x, y), art)
    return canvas


def make_banner(icon, size, bg):
    """TV leanback banner: fill most of the 16:9 height with the graphic."""
    w, h = size
    canvas = Image.new("RGBA", (w, h), (*bg, 255))
    # Use nearly full height; left/right yellow margins are expected on banners.
    icon_h = max(1, int(round(h * 0.92)))
    ico = resize(icon, icon_h)
    canvas.paste(ico, ((w - ico.width) // 2, (h - ico.height) // 2), ico)
    return canvas


def load_source():
    for path in CANDIDATES:
        if path.exists():
            return path, Image.open(path).convert("RGBA")
    raise FileNotFoundError("No lemon icon source found")


def main():
    BRAND.mkdir(parents=True, exist_ok=True)
    src_path, img = load_source()
    print("source", src_path)

    # If the branding master already has padding from a previous run, prefer the
    # original Cursor asset so we don't shrink twice.
    original = CANDIDATES[-1]
    if src_path == BRAND / "lemon_icon_source.png" and original.exists():
        img = Image.open(original).convert("RGBA")
        print("using original artwork to avoid double padding")

    side = max(img.size)
    square = Image.new("RGBA", (side, side), (255, 211, 1, 255))
    square.paste(img, ((side - img.width) // 2, (side - img.height) // 2), img)
    square_hi = square.resize((1024, 1024), Image.Resampling.LANCZOS)

    bg = square_hi.getpixel((8, 8))[:3]
    bg_hex = "#{:02X}{:02X}{:02X}".format(*bg)
    print("bg", bg_hex, "content_scale", CONTENT_SCALE)

    # Full-bleed reference (no padding) kept for future edits.
    square_hi.save(BRAND / "lemon_icon_full.png", optimize=True)
    master = fit_content(square_hi, 1024, bg)
    master.save(BRAND / "lemon_icon_source.png", optimize=True)

    for dens, s in SIZES.items():
        mip = RES / f"mipmap-{dens}"
        draw = RES / f"drawable-{dens}"
        mip.mkdir(parents=True, exist_ok=True)
        draw.mkdir(parents=True, exist_ok=True)

        launcher = fit_content(square_hi, s["launcher"], bg)
        launcher.save(mip / "mm_launcher.png", optimize=True)
        launcher.save(mip / "ic_launcher.png", optimize=True)
        fit_content(square_hi, s["tv_launcher"], bg).save(
            mip / "mm_tv_launcher.png", optimize=True
        )
        # Banner uses full-bleed art (not the padded launcher master) so it reads large on TV.
        make_banner(square_hi, s["banner"], bg).save(mip / "mm_tv_banner.png", optimize=True)
        # Adaptive foreground: match the smaller launcher content scale.
        fit_content(square_hi, s["fg"], bg, scale=0.56, nudge_y=-0.012).save(
            draw / "mm_foreground.png", optimize=True
        )
        print("wrote", dens)

        lite_mip = LITE / f"mipmap-{dens}"
        if lite_mip.exists():
            launcher.save(lite_mip / "ic_launcher.png", optimize=True)

    (RES / "drawable-nodpi").mkdir(parents=True, exist_ok=True)
    master.save(RES / "drawable-nodpi" / "logo_mark.png", optimize=True)

    (RES / "values" / "mm_colors.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<resources>\n"
        f'    <color name="mm_background">{bg_hex}</color>\n'
        "</resources>\n",
        encoding="utf-8",
    )
    (RES / "values" / "mm_tv_colors.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        "<resources>\n"
        f'    <color name="mm_tv_background">{bg_hex}</color>\n'
        "</resources>\n",
        encoding="utf-8",
    )
    print("done")


if __name__ == "__main__":
    main()
