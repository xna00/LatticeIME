import os
from PIL import Image, ImageDraw

BG = (22, 24, 29, 255)
FG = (255, 255, 255, 255)
RES = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "res")


def rect_path(x, y, w, h, r):
    return (f"M{x+r:.2f},{y:.2f} H{x+w-r:.2f} A{r:.2f},{r:.2f} 0 0 1 {x+w:.2f},{y+r:.2f} "
            f"V{y+h-r:.2f} A{r:.2f},{r:.2f} 0 0 1 {x+w-r:.2f},{y+h:.2f} H{x+r:.2f} "
            f"A{r:.2f},{r:.2f} 0 0 1 {x:.2f},{y+h-r:.2f} V{y+r:.2f} A{r:.2f},{r:.2f} 0 0 1 {x+r:.2f},{y:.2f} Z")


def jing_paths(canvas=108.0, fx=0.196, fg=0.055):
    sq = canvas * fx
    gap = canvas * fg
    total = sq * 2 + gap
    x0 = (canvas - total) / 2
    y0 = x0
    r = sq * 0.22
    top = rect_path(x0 + (total - sq) / 2, y0, sq, sq, r)
    bl = rect_path(x0, y0 + sq + gap, sq, sq, r)
    br = rect_path(x0 + sq + gap, y0 + sq + gap, sq, sq, r)
    return [top, bl, br]


def vector(path, fill, logo_size=108.0):
    paths = "\n".join(f'  <path\n      android:fillColor="{fill}"\n      android:pathData="{p}" />' for p in jing_paths(logo_size))
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!-- android/tools/gen_launcher_icons.py 生成：晶格图标几何（108dp 视口；主体 48dp 居中，落在 66dp 安全区内）。 -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp"
    android:height="108dp"
    android:viewportWidth="108"
    android:viewportHeight="108">
{paths}
</vector>
'''


def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(text)
    print("wrote", path)


# 前景 / 单色层
write(f"{RES}/drawable/ic_launcher_foreground.xml", vector("ic_launcher_foreground", "#FFFFFF"))
write(f"{RES}/drawable/ic_launcher_monochrome.xml", vector("ic_launcher_monochrome", "#FFFFFF"))

# 背景：纯色 shape（自适应图标底层，全幅 #16181D）
write(f"{RES}/drawable/ic_launcher_background.xml", '''<?xml version="1.0" encoding="utf-8"?>
<!-- 自适应图标背景：墨黑纯色（晶格品牌底）。 -->
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="rectangle">
    <solid android:color="#16181D" />
</shape>
''')

adaptive = '''<?xml version="1.0" encoding="utf-8"?>
<!-- 自适应图标：背景墨黑 + 前景白晶 + 主题图标单色层。 -->
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@drawable/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_foreground" />
    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />
</adaptive-icon>
'''
write(f"{RES}/mipmap-anydpi-v26/ic_launcher.xml", adaptive)
write(f"{RES}/mipmap-anydpi-v26/ic_launcher_round.xml", adaptive)

# 旧版位图：方形全幅 + 圆形兜底
SS = 4
DENS = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}


def bitmap(size, circular):
    S = size * SS
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    if circular:
        d.ellipse((0, 0, S, S), fill=BG)
    else:
        d.rectangle((0, 0, S, S), fill=BG)
    sq, gap = S * 0.196, S * 0.055
    total = sq * 2 + gap
    x0 = (S - total) / 2
    r = sq * 0.22
    d.rounded_rectangle((x0 + (total - sq) / 2, x0, x0 + (total + sq) / 2, x0 + sq), radius=r, fill=FG)
    d.rounded_rectangle((x0, x0 + sq + gap, x0 + sq, x0 + sq * 2 + gap), radius=r, fill=FG)
    d.rounded_rectangle((x0 + sq + gap, x0 + sq + gap, x0 + sq * 2 + gap, x0 + sq * 2 + gap), radius=r, fill=FG)
    return im.resize((size, size), Image.LANCZOS)


for dens, size in DENS.items():
    for name, circ in (("ic_launcher", False), ("ic_launcher_round", True)):
        out = f"{RES}/mipmap-{dens}/{name}.png"
        os.makedirs(os.path.dirname(out), exist_ok=True)
        bitmap(size, circ).save(out)
        print("wrote", out)
