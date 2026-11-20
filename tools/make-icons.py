#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Nezo 启动图标生成器（Pillow + numpy）—— 替代早期 ClipNest 粉蓝版。

视觉：深色 #272C32 底 + 白色 Z∞ logo。

产物（默认写 app/src/main/res + docs/ + tools/）：

  mipmap-{m,h,x,xx,xxx}hdpi/ic_launcher.png          48/72/96/144/192
      全出血、不透明方形（深色底铺满画布，不烘焙圆角）。
      → 四角不再透明，任何 launcher 底板/遮罩下都不会露白；形状交给系统裁。
  mipmap-{m,h,x,xx,xxx}hdpi/ic_launcher_round.png    同上（全出血；系统会自己裁圆）
  mipmap-{m,h,x,xx,xxx}hdpi/ic_launcher_foreground.png
      108/162/216/324/432 —— 自适应图标前景：透明画布 + 纯白 logo。
      旧版这张图里混进了四个白色角块（在真机上就是「四角小白边」的来源），
      这里改为只保留 logo，并把 logo 放大到不碰圆形遮罩安全区的上限。
  docs/icon-preview.png                              512 圆角方块展示图（README 用）
  tools/icon-preview.png                             多尺寸 / 遮罩 / 极小尺寸对照图
  tools/logo-mask.png                                从图标里抠出的白色 logo 蒙版（可复用）

logo 来源优先级：
  --logo <png>  >  tools/logo-mask.png  >  docs/icon-preview.png
  >  mipmap-xxxhdpi/ic_launcher_foreground.png
（每次运行会把抠好的 logo 存到 tools/logo-mask.png，下次直接复用。）

用法：
  python tools/make-icons.py                    # 生成全部图标 + 两张预览图
  python tools/make-icons.py --preview-only     # 只出预览
  python tools/make-icons.py --fg-scale 0.55    # 调整自适应前景 logo 宽度占比
"""

from __future__ import annotations

import argparse
import os
import sys

import numpy as np
from PIL import Image, ImageChops, ImageDraw, ImageFilter

# ---------------------------------------------------------------- 品牌参数
BG_HEX = "#272C32"          # 品牌深色底
LOGO_RGB = (255, 255, 255)  # logo 纯白

# legacy / 展示图里 logo 的宽度占比（沿用设计稿，与 docs/icon-preview.png 一致）
LEGACY_LOGO_WIDTH = 0.779
# 自适应前景：logo 宽度占比。按「最远像素半径 ≤ 33dp 安全圈」反推：
#   logo 最远半径 ≈ 0.529 × logo 宽度；0.303 / 0.529 ≈ 0.573 为上限，取 0.567 留一点余量。
# 相对旧版前景（47.9%）放大约 +18%，视觉更满，且圆遮罩不会裁到 logo。
FG_LOGO_WIDTH = 0.567
FG_LOGO_WIDTH_MIN = 0.40
FG_LOGO_WIDTH_MAX = 0.60

LEGACY_SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
FOREGROUND_SIZES = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}

MASTER = 1024               # 母版渲染尺寸（再 Lanczos 降到各档）
SUPER_N = 4.2               # squircle 超椭圆指数（展示图用）
SQUIRCLE_SOFT = 0.004       # 展示图圆角边缘柔和度

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DEFAULT_RES = os.path.join(ROOT, "app", "src", "main", "res")
DEFAULT_DOCS = os.path.join(ROOT, "docs", "icon-preview.png")
DEFAULT_PREVIEW = os.path.join(ROOT, "tools", "icon-preview.png")
DEFAULT_LOGO_MASK = os.path.join(ROOT, "tools", "logo-mask.png")


def bg_rgb() -> tuple[int, int, int]:
    h = BG_HEX.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16))


# ---------------------------------------------------------------- logo
def extract_logo(path: str) -> Image.Image:
    """从图标/展示图里抠出白色 logo，返回裁到 bbox 的 L 蒙版。

    只保留**最大连通块**：品牌图里可能带着细微的浅色描边/角块（旧版自适应前景
    就混进了四个白色角块），不剔除的话 bbox 会被撑大、logo 被缩得过小。
    """
    im = Image.open(path).convert("RGBA")
    a = np.array(im).astype(np.float32)
    alpha = a[:, :, 3] / 255.0
    lum = a[:, :, :3].max(axis=2)
    # 白 logo：亮度高；用亮度做抗锯齿过渡（深色底 ≈50，白色 logo ≈255）
    m = np.clip((lum - 110.0) / (255.0 - 110.0), 0.0, 1.0) * alpha
    m8 = np.clip(m * 255.0, 0.0, 255.0).astype(np.uint8)

    solid = m8 > 40
    if solid.any():
        try:
            from scipy import ndimage
            labels, count = ndimage.label(solid)
            if count > 1:
                sizes = ndimage.sum(solid, labels, range(1, count + 1))
                keep = int(np.argmax(sizes)) + 1
                # 保留最大连通块 + 它附近 2px 的抗锯齿过渡（避免边缘被切硬）
                keep_mask = ndimage.binary_dilation(labels == keep, iterations=2)
                m8[~keep_mask] = 0
        except Exception:
            pass

    mask = Image.fromarray(m8, "L")
    bbox = mask.getbbox()
    if bbox is None:
        raise SystemExit("make-icons: 没在 %s 里找到白色 logo" % path)
    return mask.crop(bbox)


def load_logo_mask(explicit: str) -> tuple[Image.Image, str]:
    """按优先级找 logo：显式参数 > tools/logo-mask.png > docs 展示图 > 旧前景图。"""
    candidates = []
    if explicit:
        candidates.append(explicit)
    candidates += [DEFAULT_LOGO_MASK, DEFAULT_DOCS,
                   os.path.join(DEFAULT_RES, "mipmap-xxxhdpi", "ic_launcher_foreground.png")]
    for path in candidates:
        if path and os.path.isfile(path):
            try:
                mask = extract_logo(path)
                if path != DEFAULT_LOGO_MASK:
                    mask.save(DEFAULT_LOGO_MASK)
                return mask, path
            except SystemExit:
                continue
    raise SystemExit("make-icons: 找不到可用的 logo 源（试过：%s）" % ", ".join(candidates))


def logo_layer(mask: Image.Image, size: int, width_frac: float) -> Image.Image:
    """把 logo 蒙版缩放并居中到 size×size 透明画布上（纯白）。"""
    target_w = max(1, int(round(size * width_frac)))
    ratio = mask.height / float(mask.width)
    target_h = max(1, int(round(target_w * ratio)))
    resized = mask.resize((target_w, target_h), Image.LANCZOS)
    solid = Image.new("RGBA", (target_w, target_h), LOGO_RGB + (255,))
    solid.putalpha(resized)
    layer = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    layer.alpha_composite(solid, ((size - target_w) // 2, (size - target_h) // 2))
    return layer


def logo_metrics(mask: Image.Image, size: int, width_frac: float) -> tuple[float, float]:
    """返回 (最远像素半径 / 画布, 宽度占比)，用于自检安全区。"""
    target_w = size * width_frac
    target_h = target_w * mask.height / float(mask.width)
    half_diag = 0.5 * (target_w ** 2 + target_h ** 2) ** 0.5
    return half_diag / size, width_frac


# ---------------------------------------------------------------- compose
def render_legacy(size: int, mask: Image.Image, width_frac: float = LEGACY_LOGO_WIDTH) -> Image.Image:
    """legacy 图标：深色底铺满整张画布（不透明、不烘焙圆角）+ 居中 logo。"""
    img = Image.new("RGBA", (size, size), bg_rgb() + (255,))
    img.alpha_composite(logo_layer(mask, size, width_frac))
    return img


def render_round(size: int, mask: Image.Image) -> Image.Image:
    """legacy 圆形位图：按 launcher 惯例做成全出血不透明，形状交给系统遮罩。"""
    return render_legacy(size, mask)


def render_foreground(size: int, mask: Image.Image, width_frac: float = FG_LOGO_WIDTH) -> Image.Image:
    """自适应图标前景：透明底 + 纯白 logo（不再带四角白块）。"""
    return logo_layer(mask, size, width_frac)


def render_showcase(size: int, mask: Image.Image) -> Image.Image:
    """docs 展示图：圆角方块（squircle）+ 深色底 + logo，四角透明（仅用于展示）。"""
    half = size / 2.0
    yy, xx = np.mgrid[0:size, 0:size]
    x = (xx.astype(np.float32) + 0.5 - half) / half
    y = (yy.astype(np.float32) + 0.5 - half) / half
    f = np.abs(x) ** SUPER_N + np.abs(y) ** SUPER_N
    m = np.clip((1.0 + SQUIRCLE_SOFT - f) / (2.0 * SQUIRCLE_SOFT), 0.0, 1.0)
    alpha = Image.fromarray((m * 255.0).astype(np.uint8), "L")

    img = Image.new("RGBA", (size, size), bg_rgb() + (255,))
    img.alpha_composite(logo_layer(mask, size, LEGACY_LOGO_WIDTH))
    img.putalpha(alpha)
    return img


# ---------------------------------------------------------------- preview
def _mask_circle(size: int) -> Image.Image:
    m = Image.new("L", (size, size), 0)
    ImageDraw.Draw(m).ellipse([0, 0, size - 1, size - 1], fill=255)
    return m


def _mask_squircle(size: int, n: float = SUPER_N, ss: int = 4) -> Image.Image:
    big = size * ss
    yy, xx = np.mgrid[0:big, 0:big]
    x = (xx.astype(np.float32) + 0.5 - big / 2) / (big / 2)
    y = (yy.astype(np.float32) + 0.5 - big / 2) / (big / 2)
    f = np.abs(x) ** n + np.abs(y) ** n
    m = np.where(f <= 1.0, 255, 0).astype(np.uint8)
    return Image.fromarray(m, "L").resize((size, size), Image.LANCZOS)


def _mask_rounded(size: int, radius_frac: float = 0.26, ss: int = 4) -> Image.Image:
    big = size * ss
    m = Image.new("L", (big, big), 0)
    ImageDraw.Draw(m).rounded_rectangle([0, 0, big - 1, big - 1], radius=int(big * radius_frac), fill=255)
    return m.resize((size, size), Image.LANCZOS)


def composite_adaptive(size: int, mask_kind: str, mask: Image.Image, fg_frac: float) -> Image.Image:
    """预览：launcher 真正看到的自适应图标（108dp 层只显示中央 72dp，再套遮罩）。"""
    full = int(round(size * 108.0 / 72.0))
    out = Image.new("RGBA", (full, full), bg_rgb() + (255,))
    out.alpha_composite(render_foreground(full, mask, fg_frac))
    off = int(round((full - size) / 2.0))
    out = out.crop((off, off, off + size, off + size))
    if mask_kind == "circle":
        m = _mask_circle(size)
    elif mask_kind == "squircle":
        m = _mask_squircle(size)
    else:
        m = _mask_rounded(size)
    out.putalpha(ImageChops.multiply(out.getchannel("A"), m))
    return out


def write_preview(path: str, mask: Image.Image, fg_frac: float) -> str:
    """对照图：legacy 全出血、遮罩后的样子、自适应三种遮罩、极小尺寸。"""
    from PIL import ImageFont

    W, H = 1560, 1120
    sheet = Image.new("RGBA", (W, H), (233, 234, 237, 255))
    sheet.alpha_composite(Image.new("RGBA", (W, 260), (255, 255, 255, 255)), (0, 250))
    sheet.alpha_composite(Image.new("RGBA", (W, 300), (244, 245, 247, 255)), (0, 510))
    sheet.alpha_composite(Image.new("RGBA", (W, 300), (255, 255, 255, 255)), (0, 810))
    draw = ImageDraw.Draw(sheet)
    try:
        font = ImageFont.load_default(20)
        small = ImageFont.load_default(16)
    except Exception:
        font = ImageFont.load_default()
        small = font
    dark = (72, 78, 90)
    grey = (120, 126, 138)

    def paste(img, x, y, text=""):
        sheet.alpha_composite(img, (int(x), int(y)))
        if text:
            draw.text((int(x), int(y) + img.height + 8), text, fill=grey, font=small)

    def section(x, y, text):
        draw.text((x, y), text, fill=dark, font=font)

    # ---- 1) legacy 原始位图（全出血、不透明方形）
    section(40, 20, "1) legacy ic_launcher.png = full-bleed opaque square (no baked rounding)")
    baseline = 200
    x = 40
    for s in (192, 144, 96, 72, 48):
        paste(render_legacy(s, mask), x, baseline - s, "%dpx" % s)
        x += max(s, 110) + 44
    # 四角放大 x3：应当整块不透明（不该出现白/透明）
    tile = render_legacy(192, mask)
    crop = tile.crop((0, 0, 44, 44)).resize((132, 132), Image.NEAREST)
    paste(crop, x + 20, baseline - 192, "corner x3 (opaque)")

    # ---- 2) legacy 被 launcher 遮罩之后真正看到的样子
    section(40, 268, "2) same legacy png after launcher mask (white corners gone)")
    x = 40
    for kind, text in (("circle", "circle"), ("rounded", "rounded square"), ("squircle", "squircle")):
        img = render_legacy(256, mask)
        if kind == "circle":
            img.putalpha(_mask_circle(256))
        elif kind == "rounded":
            img.putalpha(_mask_rounded(256))
        else:
            img.putalpha(_mask_squircle(256))
        onplate = Image.new("RGBA", (256, 256), (255, 255, 255, 255))
        onplate.alpha_composite(img, (0, 0))
        paste(onplate, x, 300, text)
        x += 300

    # ---- 3) 自适应图标（launcher 视角 = 裁 72dp + 遮罩）
    section(40, 528, "3) adaptive icon (visible 72dp, bg=%s, logo width %.1f%%)" % (BG_HEX, fg_frac * 100))
    x = 40
    for kind, text in (("circle", "circle"), ("rounded", "rounded square"), ("squircle", "squircle")):
        paste(composite_adaptive(220, kind, mask, fg_frac), x, 560, text)
        x += 250
    # 旧前景（带白色角块）对照：直观说明「白边」从哪来
    paste(render_foreground(200, mask, fg_frac), x + 20, 560, "foreground layer (logo only)")

    # ---- 4) 极小尺寸
    section(40, 828, "4) small sizes (real pixels + nearest-neighbour x5)")
    x = 40
    for s in (16, 24, 32, 48):
        tiny = render_legacy(s, mask)
        paste(tiny, x, 862, "%dpx" % s)
        up = tiny.resize((s * 5, s * 5), Image.NEAREST)
        sheet.alpha_composite(up, (x, 930))
        x += max(s * 5, 120) + 44

    sheet.save(path)
    return path

# ---------------------------------------------------------------- self-check
def verify(legacy: Image.Image, fg: Image.Image, fg_frac: float) -> None:
    """生成后自检：legacy 四角必须不透明；前景不应有贴角白块。"""
    la = np.array(legacy.convert("RGBA"))[:, :, 3]
    edges = [(0, 0), (0, -1), (-1, 0), (-1, -1)]
    corners = [int(la[y, x]) for y, x in edges]
    print("  legacy corners alpha = %s  (should all be 255)" % corners)
    if min(corners) < 255:
        print("  !! legacy 四角仍有透明，白边风险", file=sys.stderr)

    fa = np.array(fg.convert("RGBA"))[:, :, 3]
    h, w = fa.shape
    # 前景四角 20x20 必须全透明（旧版这里混进了白块）
    bad = 0
    for y0, x0 in ((0, 0), (0, w - 20), (h - 20, 0), (h - 20, w - 20)):
        bad += int((fa[y0:y0 + 20, x0:x0 + 20] > 8).sum())

    # logo 最远像素到画布中心的距离（占画布比例）
    ys, xs = np.where(fa > 8)
    if len(xs) == 0:
        radius_ratio = 0.0
    else:
        cx = (xs.min() + xs.max()) / 2.0
        cy = (ys.min() + ys.max()) / 2.0
        radius_ratio = float(np.sqrt((xs - cx) ** 2 + (ys - cy) ** 2).max()) / w
    print("  foreground corner blobs = %d px (should be 0);  logo max radius = %.3f canvas "
          "(safe 0.306, circle-crop 0.333)" % (bad, radius_ratio))
    if bad > 0:
        print("  !! 前景四角还有白色像素", file=sys.stderr)
    if radius_ratio > 0.333:
        print("  !! logo 超出圆形遮罩裁切圈", file=sys.stderr)


def extract_logo_from_mask(fg: Image.Image) -> Image.Image:
    """从前景层（白 logo 透明底）取 bbox 蒙版，仅用于量半径。"""
    a = np.array(fg.convert("RGBA"))
    mask = Image.fromarray(a[:, :, 3], "L")
    bbox = mask.getbbox()
    return mask.crop(bbox) if bbox else mask


# ---------------------------------------------------------------- main
def main(argv):
    ap = argparse.ArgumentParser()
    ap.add_argument("--res-dir", default=DEFAULT_RES)
    ap.add_argument("--docs", default=DEFAULT_DOCS, help="docs/icon-preview.png 输出路径")
    ap.add_argument("--preview", default=DEFAULT_PREVIEW, help="tools/icon-preview.png 输出路径")
    ap.add_argument("--logo", default="", help="手工指定 logo 源图（可选）")
    ap.add_argument("--fg-scale", type=float, default=FG_LOGO_WIDTH,
                    help="自适应前景 logo 宽度占比（%.2f~%.2f，默认 %.3f）"
                         % (FG_LOGO_WIDTH_MIN, FG_LOGO_WIDTH_MAX, FG_LOGO_WIDTH))
    ap.add_argument("--preview-only", action="store_true")
    args = ap.parse_args(argv)

    fg_frac = max(FG_LOGO_WIDTH_MIN, min(FG_LOGO_WIDTH_MAX, args.fg_scale))
    res = args.res_dir
    if not args.preview_only and not os.path.isdir(res):
        print("make-icons: res dir not found: %s" % res, file=sys.stderr)
        return 2

    mask, src = load_logo_mask(args.logo)
    print("logo   source = %s  (%dx%d)" % (src, mask.width, mask.height))

    legacy_master = render_legacy(MASTER, mask)
    round_master = render_round(MASTER, mask)
    fg_master = render_foreground(MASTER, mask, fg_frac)

    if not args.preview_only:
        for dpi, s in LEGACY_SIZES.items():
            folder = os.path.join(res, "mipmap-" + dpi)
            os.makedirs(folder, exist_ok=True)
            legacy_master.resize((s, s), Image.LANCZOS).save(
                os.path.join(folder, "ic_launcher.png"), "PNG", optimize=True)
            round_master.resize((s, s), Image.LANCZOS).save(
                os.path.join(folder, "ic_launcher_round.png"), "PNG", optimize=True)
            fs = FOREGROUND_SIZES[dpi]
            fg_master.resize((fs, fs), Image.LANCZOS).save(
                os.path.join(folder, "ic_launcher_foreground.png"), "PNG", optimize=True)
            print("  %-13s ic_launcher %3dpx  round %3dpx  foreground %3dpx" % (dpi, s, s, fs))

        # docs 展示图（README 用；四角透明是展示需要，不参与打包）
        os.makedirs(os.path.dirname(args.docs), exist_ok=True)
        render_showcase(512, mask).save(args.docs, "PNG", optimize=True)
        print("  showcase  %s" % args.docs)

    # 自检 + 对照图
    verify(legacy_master.resize((192, 192), Image.LANCZOS),
           fg_master.resize((FOREGROUND_SIZES["xxxhdpi"], FOREGROUND_SIZES["xxxhdpi"]), Image.LANCZOS),
           fg_frac)
    write_preview(args.preview, mask, fg_frac)
    print("  preview   %s" % args.preview)
    print("  logo mask %s" % DEFAULT_LOGO_MASK)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))