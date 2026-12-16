#!/usr/bin/env python3
"""Nyx's idle-scene pictures -> owl_avatar/assets/frames-scenes/ (docs/idle-scenes.md, art/scene-prompts.md).

  python3 art/build_scenes.py                    build the frames from art/source/scenes/
  python3 art/build_scenes.py --sheet OUT.png    also a check sheet: each frame, and over her standing frame
  python3 art/build_scenes.py --import DIR       first copy DIR's pictures in (scene names only; e.g.
                                                 ~/Desktop/Avatar-images/scenes)

Sources: art/source/scenes/<frame>.jpg (or .jpeg/.png/.webp, in any subfolder), named after the frames in
owl_avatar/scenes.py (coffee-hold, coffee-sip, ...). Any 3:4 size: Gemini's 1728x2304 is fine.

Each picture is put at her usual distance automatically, against her standing frame (neutral-1 of frames-body): a
first guess from the top of her head and the width of her hair, then a search over sizes and positions for the one
where her head and hair best match that frame (refine()). Its backdrop is shifted to the
body's colour, and it's cut to the screen like the body pictures (build_body.CROP). When the measure goes wrong (a hand
or a prop above her head), art/source/scenes/fit.json corrects it, per frame:
  {"dance-3": {"scale": 1.04, "dx": 0, "dy": -6}}     scale on top of the automatic one; dx, dy in screen pixels
  {"dance-3": {"manual": true, "scale": 0.9}}         skip the search: the first guess, then these
  {"doze-deep": {"body": true}}                      her head tilts or sinks, so its match misleads: the body
                                                     picture's own fit (Gemini keeps its framing), then these
"""
import glob, json, os, re, shutil, statistics, sys

from PIL import Image, ImageChops, ImageDraw, ImageStat

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, ".."))
import build_body as B  # noqa: E402
from owl_avatar.scenes import SCENES, SLEEP  # noqa: E402

SRC = os.path.join(HERE, "source", "scenes")
ASSETS = os.path.join(HERE, "..", "owl_avatar", "assets")
OUT = os.path.join(ASSETS, "frames-scenes")
REF = os.path.join(ASSETS, "frames-body")
W, H = B.W, B.H
K = W / (B.CROP[2] - B.CROP[0])                 # picture (1500x2000) -> screen
# (not the dance's in-betweens: art/inbetween.py, phone only)
NAMES = sorted({f for sc in SCENES + [SLEEP] for f in sc.frames if not re.search(r"-i\d+$", f)})
EXTS = (".jpg", ".jpeg", ".png", ".webp")


def her_mask(img, bg, reach=60):
    """Where she is (not the flat backdrop), as an L image."""
    d = ImageChops.difference(img, Image.new("RGB", img.size, bg)).split()
    s = ImageChops.add(ImageChops.add(d[0], d[1]), d[2])
    return s.point(lambda v: 255 if v > reach else 0)


def measure(img, bg):
    """(head top y, hair centre x, hair width) on a 480x640 frame: the first row with her in it (in the middle of the
    screen), then the median width of her head over the 80 rows from 25 below it. Only the run of her pixels through
    the head's middle counts (gaps up to 4 px bridged), so sweat drops or effects beside her don't."""
    m = her_mask(img, bg).load()
    top = None
    for y in range(img.height):
        if sum(1 for x in range(60, img.width - 60, 2) if m[x, y]) >= 4:
            top = y
            break
    if top is None:
        return None
    xs = [x for x in range(60, img.width - 60) for y in range(top, min(img.height, top + 15)) if m[x, y]]
    x0 = round(statistics.median(xs))
    widths, centres = [], []
    for y in range(top + 25, min(img.height, top + 105)):
        if not any(m[x, y] for x in range(max(0, x0 - 3), min(img.width, x0 + 4))):
            continue
        ends = []
        for step in (-1, 1):
            x, gap = x0, 0
            while 0 <= x + step < img.width and gap <= 4:
                x += step
                gap = 0 if m[x, y] else gap + 1
            ends.append(x - step * gap)
        widths.append(ends[1] - ends[0])
        centres.append((ends[0] + ends[1]) / 2)
    if not widths:
        return None
    return top, statistics.median(centres), statistics.median(widths)


def to_frame(pic, scale=1.0, anchor_pic=None, anchor_scr=None, bg=(0, 0, 0)):
    """pic (1500x2000) on the screen: at the body pictures' crop, times scale about anchor_pic, which lands on
    anchor_scr. Below the picture's edge her jeans are continued (its last row stretched)."""
    ext = Image.new("RGB", (pic.width, pic.height + 400))
    ext.paste(pic, (0, 0))
    ext.paste(pic.crop((0, pic.height - 1, pic.width, pic.height)).resize((pic.width, 400)), (0, pic.height))
    k = K * scale
    if anchor_pic is None:
        anchor_pic, anchor_scr = (B.CROP[0], B.CROP[1]), (0, 0)
    ax, ay = anchor_pic
    sx, sy = anchor_scr
    data = (1 / k, 0, ax - sx / k, 0, 1 / k, ay - sy / k)          # screen point -> picture point
    return ext.transform((W, H), Image.AFFINE, data, resample=Image.BICUBIC, fillcolor=bg)


HEAD_BOX = (60, 55, 190, 175)        # her head and hair on a half-size (240x320) frame: what refine() compares


def refine(pic, s0, anchor_pic, anchor_scr, ref_small, bg):
    """The size and place (scale, screen anchor) where her head best matches the standing frame's: sizes within 12% of
    s0, positions within 20 px, compared in grey at half size."""
    ref = ref_small.crop(HEAD_BOX)
    best = (1e9, s0, anchor_scr)
    for i in range(-12, 13):
        s = s0 * (1 + i / 100)
        cand = to_frame(pic, s, anchor_pic, anchor_scr, bg).convert("L").resize((W // 2, H // 2), Image.BILINEAR)
        for dy in range(-10, 11):
            for dx in range(-10, 11):
                box = (HEAD_BOX[0] - dx, HEAD_BOX[1] - dy, HEAD_BOX[2] - dx, HEAD_BOX[3] - dy)
                d = ImageStat.Stat(ImageChops.difference(ref, cand.crop(box))).mean[0]
                if d < best[0]:
                    best = (d, s, (anchor_scr[0] + 2 * dx, anchor_scr[1] + 2 * dy))
    return best


def normalize(path, bg):
    """The picture as 1500x2000 (cut or padded to 3:4 about its middle), its backdrop shifted to bg."""
    im = Image.open(path).convert("RGB")
    w, h = im.size
    if abs(w / h - 0.75) > 0.01:
        if w / h > 0.75:                                           # too wide: cut the sides
            nw = round(h * 0.75)
            im = im.crop(((w - nw) // 2, 0, (w - nw) // 2 + nw, h))
        else:                                                      # too tall: pad the sides with its backdrop
            nw = round(h * 0.75)
            pad = Image.new("RGB", (nw, h), im.getpixel((5, 5)))
            pad.paste(im, ((nw - w) // 2, 0))
            im = pad
    im = im.resize((1500, 2000), Image.LANCZOS)
    return B.match_bg(im, bg)


def sources():
    found = {}
    for p in sorted(glob.glob(os.path.join(SRC, "**", "*"), recursive=True)):
        name, ext = os.path.splitext(os.path.basename(p))
        if ext.lower() in EXTS:
            if name in NAMES:
                found[name] = p
            else:
                print(f"  skipped {os.path.relpath(p, SRC)}: not a scene frame name")
    return found


def import_from(d):
    os.makedirs(SRC, exist_ok=True)
    n = 0
    for p in sorted(glob.glob(os.path.join(os.path.expanduser(d), "*"))):
        name, ext = os.path.splitext(os.path.basename(p))
        if ext.lower() in EXTS and name in NAMES:
            for old in glob.glob(os.path.join(SRC, "**", name + ".*"), recursive=True):
                os.remove(old)                                   # a newer take replaces the old one
            shutil.copy2(p, os.path.join(SRC, name + ext.lower()))
            n += 1
        elif ext.lower() in EXTS:
            print(f"  not imported: {os.path.basename(p)} (not a scene frame name)")
    print(f"imported {n} pictures from {d}")


def build(sheet=None):
    bg = Image.open(os.path.join(REF, "bg.png")).convert("RGB").getpixel((5, 5))
    ref = next(Image.open(p) for p in (os.path.join(REF, "calm+smile." + e) for e in ("webp", "jpg")) if os.path.exists(p))
    if ref.mode == "RGBA":                           # a cutout (cutout_frames.py): back on her backdrop to match against
        ref = Image.alpha_composite(Image.new("RGBA", ref.size, bg + (255,)), ref)
    ref = ref.convert("RGB")
    rtop, rcx, rw = measure(ref, bg)
    ref_small = ref.convert("L").resize((W // 2, H // 2), Image.BILINEAR)
    try:
        with open(os.path.join(SRC, "fit.json")) as f:
            fixes = json.load(f)
    except FileNotFoundError:
        fixes = {}
    # Gemini's pictures keep the body picture's framing, so her head is where it is in down-worried.jpg: a second
    # starting guess for when something above her head (an umbrella, a parasol) fools measure()
    body = measure(to_frame(normalize(os.path.join(B.SRC, B.BASE + ".jpg"), bg), bg=bg), bg)
    canon = None
    found = sources()
    os.makedirs(OUT, exist_ok=True)
    for f in os.listdir(OUT):
        os.remove(os.path.join(OUT, f))
    frames, shots = {}, {}
    for name, path in found.items():
        pic = normalize(path, bg)
        plain = to_frame(pic, bg=bg)
        m = measure(plain, bg)
        if m is None:
            print(f"  {name}: she isn't in the picture?")
            continue
        top, cx, w = m
        s = rw / w
        note = ""
        if not 0.6 <= s <= 1.6:
            note = f" (measured {s:.2f}: kept 1.00; check it, or set fit.json)"
            s = 1.0
        elif not 0.75 <= s <= 1.3:
            note = "  <- far from her usual distance: check it on the sheet"
        fx = fixes.get(name, {})
        anchor_pic = (B.CROP[0] + cx / K, B.CROP[1] + top / K)      # her head top, in the picture
        anchor_scr = (rcx, rtop)
        if fx.get("body") and body:                  # her head moved (a tilt) and fools the head match: the body
            if canon is None:                       # picture's own fit, which Gemini's framing keeps
                btop, bcx, bw = body
                bpic = normalize(os.path.join(B.SRC, B.BASE + ".jpg"), bg)
                canon_pic = (B.CROP[0] + bcx / K, B.CROP[1] + btop / K)
                _, cs, cscr = refine(bpic, rw / bw, canon_pic, (rcx, rtop), ref_small, bg)
                canon = (cs, canon_pic, cscr)
            s, anchor_pic, anchor_scr = canon
            note = "  (the body picture's framing, fit.json)"
        elif not fx.get("manual"):
            best = refine(pic, s, anchor_pic, anchor_scr, ref_small, bg)
            if body and best[0] > 20:
                btop, bcx, bw = body
                alt = refine(pic, rw / bw, (B.CROP[0] + bcx / K, B.CROP[1] + btop / K), anchor_scr, ref_small, bg)
                if alt[0] < best[0]:
                    best, note = alt, "  (fitted as the body picture's framing)"
                    anchor_pic = (B.CROP[0] + bcx / K, B.CROP[1] + btop / K)
            diff, s, anchor_scr = best
            if diff > 40:
                note += f"  <- her head doesn't match the standing frame well ({diff:.0f}): check it on the sheet"
        s *= fx.get("scale", 1.0)
        anchor_scr = (anchor_scr[0] + fx.get("dx", 0), anchor_scr[1] + fx.get("dy", 0))
        out = to_frame(pic, s, anchor_pic, anchor_scr, bg)
        out.save(os.path.join(OUT, name + ".jpg"), quality=92, optimize=True)
        frames[name] = [0, 0]
        shots[name] = out
        print(f"  {name}: scale {s:.3f}, head top at {anchor_scr[1]:.0f}{note}")
    Image.new("RGB", (W, H), bg).save(os.path.join(OUT, "bg.png"))
    man = {"set": "scenes", "size": [W, H], "frames": frames, "opaque": True, "format": "jpg", "source": "source/scenes"}
    import soft
    man["heads"] = soft.heads(OUT, [n + ".jpg" for n in frames])
    with open(os.path.join(OUT, "manifest.json"), "w") as f:
        json.dump(man, f, indent=1, sort_keys=True)
    import cutout_frames                         # her alone, for the settings behind her
    cutout_frames.convert(OUT)
    missing = [n for n in NAMES if n not in frames]
    print(f"scenes: {len(frames)} of {len(NAMES)} frames built; still to draw: {', '.join(missing) or 'none'}")
    for sc in SCENES + [SLEEP]:
        if all(f in frames for f in sc.frames):
            print(f"  scene ready: {sc.name}")
    if sheet and shots:
        cols, tw, th = 4, 240, 320
        rows = (len(shots) + cols // 2 - 1) // (cols // 2)
        im = Image.new("RGB", (cols * tw, rows * (th + 18)), "white")
        dr = ImageDraw.Draw(im)
        for i, (name, fr) in enumerate(sorted(shots.items())):
            x, y = (i % (cols // 2)) * 2 * tw, (i // (cols // 2)) * (th + 18)
            im.paste(fr.resize((tw, th), Image.LANCZOS), (x, y))
            im.paste(Image.blend(fr, ref, 0.5).resize((tw, th), Image.LANCZOS), (x + tw, y))
            dr.text((x + 4, y + th + 3), f"{name}   (right: over her standing frame)", fill=(0, 0, 0))
        im.save(sheet)
        print(sheet)


if __name__ == "__main__":
    a = sys.argv[1:]
    if "--import" in a:
        import_from(a[a.index("--import") + 1])
    build(a[a.index("--sheet") + 1] if "--sheet" in a else None)
