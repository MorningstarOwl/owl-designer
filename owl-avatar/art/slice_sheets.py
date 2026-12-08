#!/usr/bin/env python3
"""Cuts Nyx's expression sheets (art/source/) into screen frames for the app: owl_avatar/assets/frames-<set>/.

Two sets:
  anime   art/source/expressions-animated.jpg: 12 expressions x 4 frames, cells about 241x134 on a slate background,
          each with its frame number ("1" or "F1") in the top-left corner (masked out here)
  pixel   art/source/expressions-pixel.jpg: 12 expressions x 1 frame, tiles 436x436 (a pixel-art style)

Each frame is aligned to its expression's first frame (the frames were drawn one by one and drift by a few pixels;
uncorrected, the animation jitters), scaled to the 480-wide screen and feathered into a background (bg.png, which
extends the sheet's own background to 480x640). manifest.json lists the frames and where each sits.

  slice_sheets.py [anime|pixel ...]      default: both
  slice_sheets.py --mock OUT.png         one row of screen-sized mock-ups of each set, to compare
"""
import json, os, sys

from PIL import Image, ImageFilter, ImageChops, ImageStat

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(HERE, "source")
OUT = os.path.join(HERE, "..", "owl_avatar", "assets")
W, H = 480, 640
NAMES = ["neutral", "happy", "talking", "thinking", "confused", "surprised", "smug", "wink", "sad", "excited", "shy",
         "error"]

# ------------------------------------------------------------------ the animated sheet's grid (measured)
A_LEFT, A_RIGHT = [456, 710, 965, 1218], [696, 951, 1204, 1460]
A_TOP = [228, 374, 520, 664, 811, 957, 1104, 1249, 1396, 1541, 1687, 1834]
A_BOTTOM = [361, 506, 651, 798, 945, 1091, 1236, 1382, 1529, 1675, 1822, 1966]
A_INSET = 5                        # inside the cell's border and its rounded corners
# ------------------------------------------------------------------ the pixel sheet's tiles (measured)
P_LEFT, P_TOP, P_SIZE = [50, 532, 1015], [50, 534, 1018, 1502], 436


def mask_label(cell):
    """Paint the frame number in the cell's top-left corner over with the background around it. The number is the
    first cluster of bright pixels from the left in the corner band; an effect drawn right after it (the "?") is not
    part of it (a gap of 3+ dark columns ends the cluster)."""
    g = cell.convert("L")
    px = g.load()
    y0, y1 = 3, 34
    cols = [any(px[x, y] > 140 for y in range(y0, y1)) for x in range(0, 60)]
    start = next((i for i, c in enumerate(cols) if c), None)
    if start is None:
        return cell
    end, gap = start, 0
    for x in range(start, 60):
        if cols[x]:
            end, gap = x, 0
        else:
            gap += 1
            if gap >= 3:
                break
    box = (max(0, start - 3), y0 - 2, end + 4, y1 + 1)
    # the background just below the number, column by column (it is a smooth gradient)
    out = cell.copy()
    o = out.load()
    for x in range(box[0], box[2]):
        ref = [cell.getpixel((x, y)) for y in range(y1 + 2, y1 + 8)]
        c = tuple(sorted(ch)[len(ch) // 2] for ch in zip(*ref))
        for y in range(box[1], box[3]):
            o[x, y] = c
    return out.filter(ImageFilter.SMOOTH) if False else out


def offset(ref, img, r=10):
    """The (dx, dy) that best lines img up with ref (both the same size): a coarse search on edges."""
    a = ref.convert("L").filter(ImageFilter.FIND_EDGES)
    b = img.convert("L").filter(ImageFilter.FIND_EDGES)
    w, h = a.size
    inner = (r, r, w - r, h - r)
    A = a.crop(inner)
    best = (None, 0, 0)
    for dy in range(-r, r + 1):
        for dx in range(-r, r + 1):
            B = b.crop((r + dx, r + dy, w - r + dx, h - r + dy))
            d = ImageStat.Stat(ImageChops.difference(A, B)).mean[0]
            if best[0] is None or d < best[0]:
                best = (d, dx, dy)
    return best[1], best[2]


def shift(img, dx, dy, fill):
    out = Image.new("RGB", img.size, fill)
    out.paste(img, (-dx, -dy))
    return out


def edge_color(img):
    """The background colour: the median of the image's left and right edge columns (no character there)."""
    w, h = img.size
    px = [img.getpixel((x, y)) for x in (1, 2, w - 3, w - 2) for y in range(h // 4, h * 3 // 4)]
    return tuple(sorted(c)[len(c) // 2] for c in zip(*px))


def feather(img, left, right, top, bottom=0):
    """An alpha ramp on the given edges (px), so the frame fades into the screen background."""
    w, h = img.size
    a = Image.new("L", (w, h), 255)
    ap = a.load()
    for y in range(h):
        for x in range(w):
            k = 1.0
            if left and x < left:
                k = min(k, x / left)
            if right and x >= w - right:
                k = min(k, (w - 1 - x) / right)
            if top and y < top:
                k = min(k, y / top)
            if bottom and y >= h - bottom:
                k = min(k, (h - 1 - y) / bottom)
            ap[x, y] = int(255 * k * k * (3 - 2 * k))
    out = img.convert("RGBA")
    out.putalpha(a)
    return out


def gradient_bg(top, bottom):
    bg = Image.new("RGB", (W, H))
    for y in range(H):
        t = y / (H - 1)
        c = tuple(int(top[i] * (1 - t) + bottom[i] * t) for i in range(3))
        bg.paste(c, (0, y, W, y + 1))
    return bg


# ------------------------------------------------------------------ the sets
def cells_anime():
    sheet = Image.open(os.path.join(SRC, "expressions-animated.jpg")).convert("RGB")
    out = {}
    for r, name in enumerate(NAMES):
        for c in range(4):
            box = (A_LEFT[c] + A_INSET, A_TOP[r] + A_INSET, A_RIGHT[c] - A_INSET, A_BOTTOM[r] - A_INSET)
            out[(name, c + 1)] = mask_label(sheet.crop(box))
    # every cell the same size (the measured grid is within a pixel or two)
    w = min(i.width for i in out.values())
    h = min(i.height for i in out.values())
    return {k: v.crop((0, 0, w, h)) for k, v in out.items()}


def cells_pixel():
    sheet = Image.open(os.path.join(SRC, "expressions-pixel.jpg")).convert("RGB")
    out = {}
    for i, name in enumerate(NAMES):
        x, y = P_LEFT[i % 3], P_TOP[i // 3]
        out[(name, 1)] = sheet.crop((x + 2, y + 2, x + P_SIZE - 2, y + P_SIZE - 2))
    return out


# ------------------------------------------------------------------ filling in the blanks
# The sheets show each expression, not every frame an animation needs, and each frame was drawn on its own: the hair
# differs from frame to frame, so cycling whole frames makes it shimmer. Talking and blinking are made instead from one
# base frame with only the mouth or the eye patched in from the frame that has the shape (aligned locally, blended in
# through a soft oval), and a half-closed eye is the open and closed eye blended.
REGIONS = {                    # (centre x, centre y, radius x, radius y) on the aligned source cells
    "anime": {"eye": (132, 59, 15, 10), "mouth": (113, 84, 13, 9)},
    "pixel": {"eye": (266, 210, 38, 26), "mouth": (207, 283, 32, 17)},
}
PATCHES = {                    # the frame each shape is taken from
    "anime": {"closed": "neutral-3", "talk1": "talking-1", "talk2": "talking-2", "talk3": "talking-3",
              "talk4": "talking-4"},
    "pixel": {"closed": "wink-1", "talk1": "talking-1", "talk2": "surprised-1", "talk3": "excited-1"},
}
BLINKABLE = {                  # the frames that get .closed and .half variants (an open, visible eye)
    "anime": ["neutral-1", "neutral-4", "happy-1", "thinking-1", "thinking-2", "thinking-3", "thinking-4",
              "surprised-2", "sad-1", "confused-4", "error-1", "error-4", "smug-4", "shy-4"],
    "pixel": ["neutral-1", "thinking-1", "surprised-1", "sad-1", "confused-1", "smug-1", "shy-1", "talking-1"],
}
TALK_BASE = "neutral-1"        # talking: this frame's hair and eye, the mouths patched in


IRIS_HUE = {"anime": 228, "pixel": None}     # one eye colour for every frame (the sheet's drift from 200 to 248)


def even_iris(img, region, target):
    """Turn the iris (the blue pixels inside the eye oval) to the target hue, keeping lightness and saturation."""
    import colorsys
    cx, cy, rx, ry = region
    px = img.load()
    pts = [(x, y) for x in range(cx - rx, cx + rx + 1) for y in range(cy - ry, cy + ry + 1)
           if ((x - cx) / rx) ** 2 + ((y - cy) / ry) ** 2 <= 1]
    hsv = {p: colorsys.rgb_to_hsv(*(c / 255 for c in px[p])) for p in pts}
    blue = [h for h in hsv.values() if h[1] > 0.3 and h[2] > 0.3 and 0.5 < h[0] < 0.75]
    if len(blue) < 6:
        return img                              # closed, or no iris to see
    hue = sorted(h[0] for h in blue)[len(blue) // 2]
    shift_h = target / 360 - hue
    out = img.copy()
    o = out.load()
    for p, (h, s_, v) in hsv.items():
        if s_ > 0.2 and 0.5 < h < 0.75:
            o[p] = tuple(int(c * 255) for c in colorsys.hsv_to_rgb((h + shift_h) % 1, s_, v))
    return out


def oval_mask(size, region, soft):
    cx, cy, rx, ry = region
    m = Image.new("L", size, 0)
    from PIL import ImageDraw
    ImageDraw.Draw(m).ellipse((cx - rx, cy - ry, cx + rx, cy + ry), fill=255)
    return m.filter(ImageFilter.GaussianBlur(soft))


def patch(base, src, region, soft, r=4, amount=1.0):
    """base with src's region blended in, src shifted (within r px) to best line up with base around the region."""
    cx, cy, rx, ry = region
    pad = r + 4
    box = (cx - rx - pad, cy - ry - pad, cx + rx + pad, cy + ry + pad)
    a = base.convert("L").crop(box).filter(ImageFilter.FIND_EDGES)
    best = None
    for dy in range(-r, r + 1):
        for dx in range(-r, r + 1):
            b = src.convert("L").crop((box[0] + dx, box[1] + dy, box[2] + dx, box[3] + dy)).filter(ImageFilter.FIND_EDGES)
            d = ImageStat.Stat(ImageChops.difference(a, b)).mean[0]
            if best is None or d < best[0]:
                best = (d, dx, dy)
    _, dx, dy = best
    moved = shift(src, dx, dy, edge_color(src))
    mask = oval_mask(base.size, region, soft)
    if amount < 1:
        mask = mask.point(lambda v: int(v * amount))
    return Image.composite(moved, base, mask)


def derive(set_name, frames):
    """{frame id: image} -> the derived frames: <base>.closed, <base>.half, <TALK_BASE>.talkN(.closed)."""
    reg, src = REGIONS[set_name], PATCHES[set_name]
    soft_eye = max(1.5, reg["eye"][3] / 4)
    soft_mouth = max(1.5, reg["mouth"][3] / 4)
    out = {}
    closed = frames[src["closed"]]
    for fid in BLINKABLE[set_name]:
        if fid in frames:
            out[f"{fid}.closed"] = patch(frames[fid], closed, reg["eye"], soft_eye)
            out[f"{fid}.half"] = patch(frames[fid], closed, reg["eye"], soft_eye, amount=0.55)
    base = frames[TALK_BASE]
    for key, fid in src.items():
        if key.startswith("talk") and fid in frames:
            t = patch(base, frames[fid], reg["mouth"], soft_mouth)
            out[f"{TALK_BASE}.{key}"] = t
            out[f"{TALK_BASE}.{key}.closed"] = patch(t, closed, reg["eye"], soft_eye)
    return out


def build(set_name):
    cells = cells_anime() if set_name == "anime" else cells_pixel()
    first = {}
    for (name, n), img in sorted(cells.items()):
        first.setdefault(name, img)
    ref = first["neutral"]
    fill = edge_color(ref)
    aligned, report = {}, []
    for (name, n), img in sorted(cells.items()):
        # each expression's first frame to neutral-1 (looser), the others to their expression's first frame
        base = ref if n == 1 else aligned[(name, 1)]
        dx, dy = offset(base, img, r=12 if n == 1 else 8)
        aligned[(name, n)] = shift(img, dx, dy, edge_color(img)) if (dx or dy) else img
        if dx or dy:
            report.append(f"{name}-{n} {dx:+d},{dy:+d}")
    if set_name == "anime":
        cw, ch = ref.size                   # ~231x124: the character is ~150 px wide, centred near x 130
        scale = 3.0
        crop_w = int(W / scale)             # the 160 px around the character, to the screen's 480
        cx = 132
        x0 = max(0, min(cw - crop_w, cx - crop_w // 2))
        box = (x0, 0, x0 + crop_w, ch)
        feathers = dict(left=28, right=28, top=40)
    else:
        cw, ch = ref.size                   # 432x432
        scale = W / cw
        box = (0, 0, cw, ch)
        feathers = dict(left=0, right=0, top=48)
    dst = os.path.join(OUT, f"frames-{set_name}")
    os.makedirs(dst, exist_ok=True)
    for f in os.listdir(dst):
        os.remove(os.path.join(dst, f))
    sw, sh = round((box[2] - box[0]) * scale), round((box[3] - box[1]) * scale)
    y = H - sh + 6                          # the bottom edge just off screen (it bobs with her breath)
    named = {f"{name}-{n}": img for (name, n), img in aligned.items()}
    if IRIS_HUE[set_name]:
        named = {fid: even_iris(img, REGIONS[set_name]["eye"], IRIS_HUE[set_name]) for fid, img in named.items()}
    derived = derive(set_name, named)
    named.update(derived)
    frames = {}
    for fid, img in sorted(named.items()):
        big = img.crop(box).resize((sw, sh), Image.LANCZOS)
        if scale > 1.5:
            big = big.filter(ImageFilter.UnsharpMask(radius=2, percent=70, threshold=2))
        big.save(os.path.join(dst, f"{fid}.jpg"), quality=92, optimize=True)
        frames[fid] = [(W - sw) // 2, y]
    # one soft-edge mask for every frame (they share the crop): the frame fades into the background
    feather(Image.new("RGB", (sw, sh), "white"), **feathers).save(os.path.join(dst, "alpha.png"))   # white, alpha
    # the background continues the frames' own: row by row the colour at the scaled reference frame's side edges
    # (no character there), and above the frame a gradient from that top colour to a little darker
    # (the whole cell's outer columns, which the character never reaches, scaled to the frame's height)
    big = ref.resize((round(cw * scale), sh), Image.LANCZOS)
    bw = big.width
    rows = []
    for yy in range(sh):
        px = [big.getpixel((x, yy)) for x in (2, 4, 6, bw - 7, bw - 5, bw - 3)]
        rows.append(tuple(sorted(c)[len(c) // 2] for c in zip(*px)))
    k = 9                                    # smooth over the JPEG noise
    rows = [tuple(sum(r[i] for r in rows[max(0, j - k):j + k + 1]) // len(rows[max(0, j - k):j + k + 1])
                  for i in range(3)) for j in range(sh)]
    bg = Image.new("RGB", (W, H))
    top_c = rows[0]
    dark = tuple(int(v * 0.8) for v in top_c)
    for yy in range(H):
        if yy < y:
            t = yy / max(1, y)
            c = tuple(int(dark[i] * (1 - t) + top_c[i] * t) for i in range(3))
        else:
            c = rows[min(sh - 1, yy - y)]
        bg.paste(c, (0, yy, W, yy + 1))
    bg.save(os.path.join(dst, "bg.png"))
    ex, ey = REGIONS[set_name]["eye"][:2]                  # where her face is on screen (the effects follow it)
    head = [round((ex - box[0]) * scale + (W - sw) // 2) - 30, round(ey * scale + y)]
    man = {"set": set_name, "size": [W, H], "frames": frames, "head": head, "alpha": "alpha.png", "format": "jpg",
           "source": os.path.basename({"anime": "expressions-animated.jpg", "pixel": "expressions-pixel.jpg"}[set_name])}
    with open(os.path.join(dst, "manifest.json"), "w") as f:
        json.dump(man, f, indent=1, sort_keys=True)
    print(f"{set_name}: {len(frames)} frames ({len(derived)} derived), {sw}x{sh} at y {y}; "
          f"aligned: {', '.join(report) or 'none needed'}")


def screen(set_name, fid):
    """One screen as the app shows it (no motion): the background and the frame through the shared mask."""
    d = os.path.join(OUT, f"frames-{set_name}")
    man = json.load(open(os.path.join(d, "manifest.json")))
    bg = Image.open(os.path.join(d, "bg.png")).convert("RGBA")
    fr = Image.open(os.path.join(d, f"{fid}.jpg")).convert("RGBA")
    fr.putalpha(Image.open(os.path.join(d, man["alpha"])).split()[3])
    bg.alpha_composite(fr, tuple(max(0, v) for v in man["frames"][fid]))
    return bg.convert("RGB")


def mock(out, ids=None):
    rows = ids or {"anime": ["neutral-1", "neutral-1.half", "neutral-1.closed", "neutral-1.talk1", "neutral-1.talk3",
                             "thinking-2.closed"],
                   "pixel": ["neutral-1", "neutral-1.half", "neutral-1.closed", "neutral-1.talk1", "neutral-1.talk2",
                             "thinking-1.closed"]}
    n = max(len(v) for v in rows.values())
    im = Image.new("RGB", (W // 2 * n, H // 2 * len(rows)), "white")
    for r, (s, fids) in enumerate(rows.items()):
        for c, fid in enumerate(fids):
            im.paste(screen(s, fid).resize((W // 2, H // 2), Image.LANCZOS), (c * W // 2, r * H // 2))
    im.save(out)
    print(out)


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[:1] == ["--mock"]:
        mock(a[1])
    else:
        for s in (a or ["anime", "pixel"]):
            build(s)
