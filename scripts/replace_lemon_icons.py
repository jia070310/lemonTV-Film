from pathlib import Path
from PIL import Image

src = Path(r"d:\xiangmu\lemon影视TV\LomenTV0")
dst = Path(r"d:\xiangmu\lemon影视TV\lemon-MarcoTV\android\src\main\res")

mobile_full = Image.open(
    src / "app-mobile/src/main/res/mipmap-xxxhdpi/ic_launcher_full.png"
).convert("RGBA")
mobile_fg = Image.open(
    src / "app-mobile/src/main/res/mipmap-xxxhdpi/ic_launcher_foreground.png"
).convert("RGBA")
mobile_bg = Image.open(
    src / "app-mobile/src/main/res/mipmap-xxxhdpi/ic_launcher_background.png"
).convert("RGBA")
tv_icon = Image.open(src / "app/src/main/res/mipmap-xxxhdpi/ic_launcher.png").convert(
    "RGBA"
)
banner = Image.open(src / "app/src/main/res/drawable/tv_banner.png").convert("RGBA")
splash = Image.open(
    src / "app-mobile/src/main/res/drawable-nodpi/splash_logo.png"
).convert("RGBA")

bg_sample = mobile_bg.getpixel((mobile_bg.width // 2, mobile_bg.height // 2))
print("bg_sample", bg_sample)

sizes = {
    "mdpi": {"launcher": 48, "tv_launcher": 80, "banner": (160, 90), "fg": 108},
    "hdpi": {"launcher": 72, "tv_launcher": 120, "banner": (240, 135), "fg": 162},
    "xhdpi": {"launcher": 96, "tv_launcher": 160, "banner": (320, 180), "fg": 216},
    "xxhdpi": {"launcher": 144, "tv_launcher": 240, "banner": (480, 270), "fg": 324},
    "xxxhdpi": {"launcher": 192, "tv_launcher": 320, "banner": (640, 360), "fg": 432},
}


def resize(img, size):
    if isinstance(size, int):
        size = (size, size)
    return img.resize(size, Image.Resampling.LANCZOS)


for dens, s in sizes.items():
    mip = dst / f"mipmap-{dens}"
    draw = dst / f"drawable-{dens}"
    mip.mkdir(parents=True, exist_ok=True)
    draw.mkdir(parents=True, exist_ok=True)

    resize(mobile_full, s["launcher"]).save(mip / "mm_launcher.png", optimize=True)
    resize(mobile_full, s["launcher"]).save(mip / "ic_launcher.png", optimize=True)
    resize(tv_icon, s["tv_launcher"]).save(mip / "mm_tv_launcher.png", optimize=True)
    resize(banner, s["banner"]).save(mip / "mm_tv_banner.png", optimize=True)
    resize(mobile_fg, s["fg"]).save(draw / "mm_foreground.png", optimize=True)
    print("wrote", dens)

(dst / "drawable-nodpi").mkdir(parents=True, exist_ok=True)
resize(splash, 1024).save(dst / "drawable-nodpi" / "logo_mark.png", optimize=True)
print("done")
