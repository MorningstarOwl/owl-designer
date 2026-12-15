#!/usr/bin/env python3
"""Nyx with her body: every frame built on ONE full-body picture, so her ears, earrings, necklace, watch and bracelets
are the same in every frame. Only her eye (with its brow) and her mouth change, each laid in from another picture.

  python3 art/build_body.py                 build owl_avatar/assets/frames-body/
  python3 art/build_body.py --sheet OUT.png  also write a contact sheet of every frame

Sources (art/source/body/, 1500x2000, the screen's 3:4):
  down-worried.jpg   THE BODY: arms down; its worried eye and frown are the "worried" eye and the "frown" mouth.
                     Its sweat drops are cut out of the body and kept as their own piece (assets: drops.png), laid
                     back in on the troubled frames.
  down-weary.jpg     the half-lidded "weary" eye
  fists-calm.jpg     the "calm" eye (looking up a little) and the "flat" mouth
  hand-on-head.jpg   the "wide" eye and the small "o" mouth
  down-wink.jpg      the "closed" eye and the "open" mouth
  (fists-wince.jpg   not used: its blank eye doesn't sit well on the body)
  ../expressions-pixel.jpg  more mouths: smile, grin, talk, smug, wavy, sad, small o

Each part is fitted with a similarity transform from two landmarks (the visible eye's centre, the mouth's centre),
its skin brought to the body's skin tone, and blended in through soft ovals. Her other eye stays under her hair.

Two poses join the body, made to wear the body's jewelry first (harmonize()):
  cheer    fists-calm.jpg: arms up. Faces are laid in as on the body (her hair covers one eye here too).
  puzzled  hand-on-head.jpg: a hand in her hair. Its own eyes (both show, so no eye is laid in; for thinking
           they look up-right or up-left: the iris moved within the eye opening), mouths laid in.
For each: the body's ear and hoop earring laid over its ear (any other earring cut out and the hair filled in), its
necklace painted out to skin and the body's chain and ring pendant laid in (placed by the pendant, hidden behind her
hair and shirt), and a brown leather watch strap turned to the body's black one.
"""
import colorsys, json, os, sys

from PIL import Image, ImageChops, ImageDraw, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import slice_sheets as S  # noqa: E402

SRC = os.path.join(HERE, "source", "body")
OUT = os.path.join(HERE, "..", "owl_avatar", "assets", "frames-body")
W, H = 480, 640
CROP = (150, 400, 1350, 2000)          # 1200x1600 of the 1500x2000 pictures, to the screen at 0.4
# Her distance: every pose is scaled to look as far away as in hand-on-head. Measured on each picture: the shirt at its
# widest (her bust line): (centre, width). Each picture is scaled so that line matches hand-on-head's, about its centre.
FIT = {"down-worried": ((694, 1420), 586), "fists-calm": ((737, 1420), 566), "hand-on-head": ((711.5, 1505), 473)}
FIT_TO = "hand-on-head"

# landmarks: (visible eye centre, mouth centre), measured on each picture (iris centroid, mouth extent)
LM = {
    "down-worried": ((817, 856), (714, 972)),
    "down-weary": ((811, 846), (723, 962)),
    "fists-calm": ((841, 880), (748, 1008)),
    "hand-on-head": ((824, 1037), (748, 1163)),
    "down-wink": ((830, 965), (738, 1077)),
    "pixel": ((266, 210), (207, 283)),     # an aligned pixel-sheet cell
}
BASE = "down-worried"
EYE_R = [(818, 852, 70, 38), (805, 792, 64, 22), (805, 745, 45, 12)]    # eye, brow, forehead crease
MOUTH_R = (714, 978, 62, 46)
MOUTH_R_PIXEL = (712, 975, 52, 34)
DROPS_BOX = (1058, 525, 1180, 765)
DROP_SEEDS = [(1095, 610), (1140, 690)]

# the poses: name -> picture
POSES = {"body": BASE, "cheer": "fists-calm", "puzzled": "hand-on-head"}
EAR_POLY = [(915, 830), (940, 805), (960, 797), (978, 806), (989, 835), (987, 880), (973, 905), (957, 926), (946, 946),
            (925, 950), (904, 937), (903, 905), (910, 880), (904, 850)]       # the body's ear and hoop
EAR_C = {"down-worried": (948, 872), "fists-calm": (962, 925), "hand-on-head": (930, 1060)}     # ear centres
EXTRA_EARRING = {"hand-on-head": [(893, 1098, 930, 1168)]}                   # a drop earring hanging below the ear
# her gold hoop (art/source/jewelry/hoop.png, cut from the phone's full-body picture): the small hoop in her earlobe
# painted out to skin, the gold one hung where it was (the sprite's pivot, the top of the ring, on HOOP_AT)
HOOP_ON = True                                       # build_outfits.py turns it off for outfits with their own
HOOP_AT = (921, 924)
HOOP_SCALE = 1.288                                   # picture pixels per sprite pixel (her distance in the pictures)
HUGGIE = (904, 905, 934, 933)                        # the small hoop (its box; the skin in it is kept)
HOOP_MASK = None                                     # where the hoop is on the body (set by rehoop(), for harmonize())
NECK_BOX = {"down-worried": (600, 1070, 900, 1280), "fists-calm": (600, 1110, 920, 1340),
            "hand-on-head": (620, 1230, 900, 1420)}
WATCH_BOX = {"fists-calm": (285, 1285, 385, 1360)}                           # a brown leather strap
EYE_BOXES = {"hand-on-head": [(630, 1015, 720, 1090), (780, 1000, 870, 1075)]}  # both eyes, for gaze()
GAZE = {"up-r": (5, -8), "up-l": (-5, -8)}                                   # eyes looking up and to a side
BODY_STRAP = (345, 1895, 400, 1935)

EYES = {"worried": None, "weary": "down-weary", "calm": "fists-calm", "wide": "hand-on-head", "closed": "down-wink"}
MOUTHS = {"frown": None, "flat": "fists-calm", "o": "hand-on-head", "open": "down-wink",
          "smile": ("pixel", "neutral"), "grin": ("pixel", "happy"), "talk": ("pixel", "talking"),
          "smug": ("pixel", "smug"), "wavy": ("pixel", "confused"), "sad": ("pixel", "sad"),
          "osmall": ("pixel", "surprised")}

# the frames: name -> (eye, mouth[, "drops"][, pose]); "own" keeps the pose's own eye/mouth. Names follow the expression sheets' (<expression>-<n>), so the
# director's sequences play them; a missing <expression>-<n> falls back to <expression>-1.
FRAMES = {
    "neutral-1": ("calm", "smile"), "neutral-2": ("weary", "smile"), "neutral-3": ("closed", "smile"),
    "happy-1": ("wide", "smile"), "happy-2": ("closed", "smile"), "happy-3": ("closed", "grin"),
    "happy-4": ("closed", "open"),
    "talking-1": ("calm", "talk"),
    "thinking-1": ("up-r", "flat", "puzzled"), "thinking-2": ("up-l", "flat", "puzzled"),
    "thinking-3": ("up-r", "wavy", "puzzled"), "thinking-4": ("up-l", "own", "puzzled"),
    "confused-1": ("own", "own", "puzzled"), "confused-2": ("own", "own", "drops", "puzzled"),
    "confused-3": ("worried", "frown", "drops"), "confused-4": ("worried", "wavy", "drops"),
    "surprised-1": ("calm", "osmall"), "surprised-2": ("own", "own", "puzzled"),
    "smug-1": ("calm", "smile"), "smug-2": ("weary", "smile"), "smug-3": ("weary", "smug"),
    "smug-4": ("weary", "smile"),
    "wink-1": ("calm", "smile"), "wink-2": ("weary", "smile"), "wink-3": ("closed", "smile"),
    "wink-4": ("closed", "grin"),
    "sad-1": ("worried", "frown"),
    "excited-1": ("wide", "o", "cheer"), "excited-2": ("wide", "open", "cheer"),
    "excited-3": ("closed", "open", "cheer"), "excited-4": ("wide", "grin", "cheer"),
    "shy-1": ("calm", "smile"), "shy-2": ("weary", "smile"), "shy-3": ("closed", "smile"), "shy-4": ("weary", "smile"),
    "error-1": ("weary", "frown", "drops"), "error-2": ("worried", "o", "drops"), "error-3": ("wide", "wavy", "drops"),
    "error-4": ("worried", "sad", "drops"),
}
TALK = {"talk1": "talk", "talk2": "o", "talk3": "osmall", "talk4": "open"}     # neutral-1.talkN: these mouths
OPEN_EYES = {"calm", "wide", "worried"}        # the frames with these eyes get .half (weary) and .closed variants


# ------------------------------------------------------------------ fitting and blending
def similarity(src_pts, dst_pts):
    """Image.transform AFFINE data mapping destination points to source points, from two point pairs."""
    (s1, s2), (d1, d2) = src_pts, dst_pts
    k = complex(s2[0] - s1[0], s2[1] - s1[1]) / complex(d2[0] - d1[0], d2[1] - d1[1])
    a, b, d, e = k.real, -k.imag, k.imag, k.real
    return (a, b, s1[0] - (a * d1[0] + b * d1[1]), d, e, s1[1] - (d * d1[0] + e * d1[1]))


def skin(p):
    r, g, b = p
    return r > 190 and g > 150 and b > 120 and r > b + 25 and r - g < 70


def ring_mean(img, cx, cy, rx, ry, w=10):
    px = img.load()
    acc, n = [0, 0, 0], 0
    for y in range(int(cy - ry - w), int(cy + ry + w)):
        for x in range(int(cx - rx - w), int(cx + rx + w)):
            outer = ((x - cx) / (rx + w)) ** 2 + ((y - cy) / (ry + w)) ** 2
            inner = ((x - cx) / rx) ** 2 + ((y - cy) / ry) ** 2
            if outer <= 1 and inner >= 0.75 and skin(px[x, y]):
                acc = [a + v for a, v in zip(acc, px[x, y])]
                n += 1
    return [a / max(1, n) for a in acc], n


def body_to(dst, region):
    """A region (cx, cy, rx, ry) on the body, moved onto the picture whose face landmarks are dst."""
    a, b, c, d, e, f = similarity(dst, LM[BASE])          # body point -> dst point
    cx, cy, rx, ry = region
    k = abs(complex(a, d))
    return (a * cx + b * cy + c, d * cx + e * cy + f, rx * k, ry * k)


def lay(base, src, src_pts, region, soft=6, dst=None):
    """base with the source, fitted onto the base's landmarks (dst; the body's by default), blended in through the
    soft oval region (given on the body; moved onto dst)."""
    dst = dst or LM[BASE]
    if dst != LM[BASE]:
        region = body_to(dst, region)
    cx, cy, rx, ry = region
    w = src.transform(base.size, Image.AFFINE, similarity(src_pts, dst), resample=Image.BICUBIC)
    mb, nb = ring_mean(base, cx, cy, rx, ry)
    mw, nw = ring_mean(w, cx, cy, rx, ry)
    if nb > 20 and nw > 20:              # the source's skin to the base's
        gains = [b / max(1, m) for b, m in zip(mb, mw)]
        w = Image.merge("RGB", [ch.point(lambda v, g=g: min(255, int(v * g))) for ch, g in zip(w.split(), gains)])
    m = Image.new("L", base.size, 0)
    ImageDraw.Draw(m).ellipse((cx - rx, cy - ry, cx + rx, cy + ry), fill=255)
    return Image.composite(w, base, m.filter(ImageFilter.GaussianBlur(soft)))


def fill_from(img, hole, known):
    """img with the hole (L, 255 = fill) filled from the known pixels (L, 255) around it (normalized convolution)."""
    from PIL import ImageMath
    known = ImageChops.multiply(known, ImageChops.invert(hole))
    out, todo = list(img.split()), hole.copy()
    for rad in (3, 6, 12, 24, 48, 96):
        den8 = known.filter(ImageFilter.GaussianBlur(rad))
        need = 4 if rad == 96 else 100        # trust an estimate only with enough known pixels behind it (8-bit)
        est = [ImageMath.lambda_eval(lambda a: a["n"] * 255.0 / (a["d"] + 0.001),
                                     n=ImageChops.multiply(c, known).filter(ImageFilter.GaussianBlur(rad)).convert("F"),
                                     d=den8.convert("F")).convert("L") for c in img.split()]
        take = ImageChops.multiply(todo, den8.point(lambda v, n=need: 255 if v > n else 0))
        out = [Image.composite(e, o, take) for e, o in zip(est, out)]
        todo = ImageChops.subtract(todo, take)
        if not todo.getbbox():
            break
    return Image.merge("RGB", out)


# ------------------------------------------------------------------ the body and its drops
def bg_color(img):
    px = [img.getpixel(p) for p in ((20, 20), (1480, 20), (20, 300), (1480, 300), (60, 1200), (1440, 1200))]
    return tuple(sorted(c)[len(c) // 2] for c in zip(*px))


def match_bg(img, to, reach=45):
    """img with its flat background (and the soft shadow around her, colours up to reach, summed RGB, from it) shifted
    wholly to colour to, feathered over a few pixels at her outline."""
    bg = bg_color(img)
    if bg == to:
        return img
    diff = ImageChops.difference(img, Image.new("RGB", img.size, bg)).split()
    dist = ImageChops.add(ImageChops.add(diff[0], diff[1]), diff[2])
    weight = dist.point(lambda d: 255 if d < reach else 0).filter(ImageFilter.MinFilter(3)).filter(
        ImageFilter.GaussianBlur(1.5))
    shifted = Image.merge("RGB", [c.point(lambda v, k=t - f: max(0, min(255, v + k)))
                                  for c, f, t in zip(img.split(), bg, to)])
    return Image.composite(shifted, img, weight)


def split_drops(body):
    """(the body without its sweat drops, the drops as an RGBA layer the size of the picture)."""
    bg = bg_color(body)
    x0, y0, x1, y1 = DROPS_BOX
    px = body.load()
    far = lambda p: sum(abs(a - b) for a, b in zip(p, bg)) > 45      # not background
    mask = Image.new("L", body.size, 0)
    mp = mask.load()
    for seed in DROP_SEEDS:                                           # flood each drop from inside it
        stack = [seed]
        while stack:
            x, y = stack.pop()
            if not (x0 <= x < x1 and y0 <= y < y1) or mp[x, y] or not far(px[x, y]):
                continue
            mp[x, y] = 255
            stack += [(x + 1, y), (x - 1, y), (x, y + 1), (x, y - 1)]
    mask = mask.filter(ImageFilter.MaxFilter(13))                     # and their dark outline (near the bg colour)
    known = Image.new("L", body.size, 0)
    kp = known.load()
    for y in range(y0 - 40, y1 + 40):
        for x in range(x0 - 40, x1 + 40):
            if not far(px[x, y]):
                kp[x, y] = 255
    clean = fill_from(body, mask, known)
    drops = body.convert("RGBA")
    drops.putalpha(mask)
    return clean, drops


# ------------------------------------------------------------------ a pose wearing the body's jewelry
def hsv(p):
    return colorsys.rgb_to_hsv(*(c / 255 for c in p))


def is_gold(p):
    h, s, v = hsv(p)
    return 0.07 < h < 0.16 and s > 0.45 and v > 0.45


def is_gold_loose(p):
    h, s, v = hsv(p)
    return 0.06 < h < 0.17 and s > 0.32 and v > 0.4 and not skin(p)


def gold_mask(img, box, test=is_gold):
    m = Image.new("L", img.size, 0)
    mp, px = m.load(), img.load()
    for y in range(box[1], box[3]):
        for x in range(box[0], box[2]):
            if test(px[x, y]):
                mp[x, y] = 255
    return m


def pendant(g):
    """The centroid of the gold within 30 px of its lowest pixel."""
    bb, gp = g.getbbox(), g.load()
    pts = [(x, y) for y in range(max(bb[1], bb[3] - 30), bb[3]) for x in range(bb[0], bb[2]) if gp[x, y]]
    return sum(p[0] for p in pts) / len(pts), sum(p[1] for p in pts) / len(pts)


def shifted(data, src_pt, dst_pt):
    """AFFINE data (dst -> src) moved so that src_pt lands on dst_pt."""
    a, b, c, d, e, f = data
    det = a * e - b * d
    qx = (e * (src_pt[0] - c) - b * (src_pt[1] - f)) / det
    qy = (-d * (src_pt[0] - c) + a * (src_pt[1] - f)) / det
    dx, dy = dst_pt[0] - qx, dst_pt[1] - qy
    return (a, b, c - a * dx - b * dy, d, e, f - d * dx - e * dy)


def hoop_sprite():
    with open(os.path.join(HERE, "source", "jewelry", "hoop.json")) as f:
        meta = json.load(f)
    return Image.open(os.path.join(HERE, "source", "jewelry", "hoop.png")).convert("RGBA"), meta["pivot"]


def rehoop(img):
    """img (a body picture) with its small hoop painted out and the gold hoop hung from her earlobe; sets HOOP_MASK."""
    global HOOP_MASK
    x0, y0, x1, y1 = HUGGIE
    hole = Image.new("L", img.size, 0)
    known = Image.new("L", img.size, 0)
    hp, kp, px = hole.load(), known.load(), img.load()
    for y in range(y0 - 30, y1 + 30):
        for x in range(x0 - 30, x1 + 30):
            if x0 <= x <= x1 and y0 <= y <= y1:        # all of it but her earlobe's outline below and left
                if not (hsv(px[x, y])[2] < 0.45 and y > y1 - 7 and x < x0 + 6):
                    hp[x, y] = 255
            elif skin(px[x, y]):
                kp[x, y] = 255
    img = fill_from(img, hole, known)
    img = Image.composite(img.filter(ImageFilter.GaussianBlur(2.5)), img, hole.filter(ImageFilter.GaussianBlur(1)))
    sp, (pvx, pvy) = hoop_sprite()
    w, h = round(sp.width * HOOP_SCALE), round(sp.height * HOOP_SCALE)
    sp = sp.resize((w, h), Image.LANCZOS)
    at = (round(HOOP_AT[0] - pvx * HOOP_SCALE), round(HOOP_AT[1] - pvy * HOOP_SCALE))
    out = img.copy()
    out.paste(sp, at, sp)
    # her earlobe stays in front: the ring goes up behind it, through the piercing
    lobe = Image.new("L", img.size, 0)
    ImageDraw.Draw(lobe).polygon(EAR_POLY, fill=255)
    lp, px = lobe.load(), img.load()
    for y in range(at[1], at[1] + h):
        for x in range(at[0], at[0] + w):
            if lp[x, y] and not (skin(px[x, y]) or hsv(px[x, y])[2] < 0.45):
                lp[x, y] = 0
    lobe = lobe.filter(ImageFilter.MinFilter(3)).filter(ImageFilter.MaxFilter(3)).filter(ImageFilter.GaussianBlur(0.7))
    out = Image.composite(img, out, lobe)
    HOOP_MASK = Image.new("L", img.size, 0)
    HOOP_MASK.paste(sp.split()[3], at)
    HOOP_MASK = ImageChops.subtract(HOOP_MASK, lobe)
    return out


def harmonize(name, body, pose):
    """The pose picture wearing the body's ear, earring, necklace and watch strap."""
    out = pose.copy()
    for box in EXTRA_EARRING.get(name, []):            # other earrings out (their pale yellow shine too), the hair
                                                       # filled in around them
        hole = Image.new("L", out.size, 0)
        hp, px = hole.load(), out.load()
        for y in range(box[1], box[3] + 1):
            for x in range(box[0], box[2] + 1):
                h, s, v = hsv(px[x, y])
                if is_gold(px[x, y]) or v < 0.4 or (0.5 < h < 0.6 and s > 0.5) or (0.1 < h < 0.2 and s > 0.15):
                    hp[x, y] = 255
        hole = hole.filter(ImageFilter.MaxFilter(5))
        out = fill_from(out, hole, ImageChops.invert(hole))
    face = similarity(LM[BASE], LM[name])              # pose point -> body point
    # the body's ear, at the face's scale and turn, centred on this pose's ear
    ear = body.convert("RGBA")
    m = Image.new("L", body.size, 0)
    ImageDraw.Draw(m).polygon(EAR_POLY, fill=255)
    if HOOP_MASK is not None:                          # and the hoop hanging from it
        m = ImageChops.lighter(m, HOOP_MASK)
    ear.putalpha(m.filter(ImageFilter.GaussianBlur(1.5)))
    ear = ear.transform(out.size, Image.AFFINE, shifted(face, EAR_C[BASE], EAR_C[name]), resample=Image.BICUBIC)
    out.paste(ear, (0, 0), ear)
    # the necklace: its own painted out to skin, the body's laid in by the pendant, behind her hair and shirt
    x0, y0, x1, y1 = NECK_BOX[name]
    g = gold_mask(out, NECK_BOX[name])
    hole = g.filter(ImageFilter.MaxFilter(13))
    known = Image.new("L", out.size, 0)
    kp, px = known.load(), out.load()
    for y in range(y0 - 30, y1 + 30):
        for x in range(x0 - 30, x1 + 30):
            if skin(px[x, y]):
                kp[x, y] = 255
    out = fill_from(out, hole, known)
    bg_ = gold_mask(body, NECK_BOX[BASE], is_gold_loose)
    near = bg_.filter(ImageFilter.MaxFilter(5))
    nm = Image.new("L", body.size, 0)
    nmp, bp, np_, gp = nm.load(), body.load(), near.load(), bg_.load()
    bx0, by0, bx1, by1 = NECK_BOX[BASE]
    for y in range(by0, by1):
        for x in range(bx0, bx1):
            if gp[x, y] or (np_[x, y] and hsv(bp[x, y])[2] < 0.6 and not skin(bp[x, y])):
                nmp[x, y] = 255
    chain = body.convert("RGBA")
    chain.putalpha(nm)
    data = shifted(face, pendant(gold_mask(body, NECK_BOX[BASE])), pendant(g))
    chain = chain.transform(out.size, Image.AFFINE, data, resample=Image.BICUBIC)
    al = chain.split()[3]
    ap, op = al.load(), out.load()
    for y in range(y0, y1):
        for x in range(x0, x1):
            if ap[x, y] and not skin(op[x, y]):
                ap[x, y] = 0
    chain.putalpha(al)
    out.paste(chain, (0, 0), chain)
    # the watch: a brown leather strap to the body's black one (shaded alike), a gold rim to silver
    if name in WATCH_BOX:
        sx0, sy0, sx1, sy1 = BODY_STRAP
        dark = sorted((bp[x, y] for y in range(sy0, sy1) for x in range(sx0, sx1) if hsv(bp[x, y])[2] < 0.35), key=sum)
        sc = dark[len(dark) // 2]
        x0, y0, x1, y1 = WATCH_BOX[name]
        op = out.load()
        strap = [(x, y, hsv(op[x, y])[2]) for y in range(y0, y1) for x in range(x0, x1)
                 if not skin(op[x, y]) and 0.02 < hsv(op[x, y])[0] < 0.14 and hsv(op[x, y])[1] > 0.12
                 and 0.12 < hsv(op[x, y])[2] < 0.66]
        mv = sorted(v for _, _, v in strap)[len(strap) // 2]
        for x, y, v in strap:
            k = max(0.55, min(1.5, v / mv))
            op[x, y] = tuple(min(255, int(c * k)) for c in sc)
        for y in range(y0, y1):
            for x in range(x0, x1):
                h, s, v = hsv(op[x, y])
                if 0.07 < h < 0.17 and s > 0.3 and v >= 0.66 and not skin(op[x, y]):
                    gr = int(v * 235)
                    op[x, y] = (gr, gr, min(255, gr + 12))
    return out


# ------------------------------------------------------------------ her eyes looking elsewhere
def gaze(img, box, dx, dy):
    """The eye in box looking (dx, dy): the iris moved within the eye opening (under the lids), eye-white behind."""
    px = img.load()
    x0, y0, x1, y1 = box
    white, iris = [], []
    for y in range(y0, y1):
        for x in range(x0, x1):
            h, s, v = hsv(px[x, y])
            if v > 0.82 and s < 0.18:
                white.append((x, y))
            elif 0.55 < h < 0.75 and s > 0.25 and v > 0.25:
                iris.append((x, y))
    xs, ys = [p[0] for p in iris], [p[1] for p in iris]
    ib = (min(xs) - 2, min(ys) - 2, max(xs) + 2, max(ys) + 2)          # the iris, with its outline ring
    op = Image.new("L", img.size, 0)
    for p in white:
        op.putpixel(p, 255)
    ImageDraw.Draw(op).ellipse(ib, fill=255)
    c = op.crop(box).filter(ImageFilter.MaxFilter(3)).filter(ImageFilter.MinFilter(3))
    opening = Image.new("L", img.size, 0)
    opening.paste(c, box[:2])
    wc = sorted((px[p] for p in white), key=sum)
    eye = Image.composite(Image.new("RGB", img.size, wc[len(wc) // 2]), img, opening)
    irisl = Image.new("L", img.size, 0)
    ImageDraw.Draw(irisl).ellipse(ib, fill=255)
    il = img.convert("RGBA")
    il.putalpha(irisl)
    moved = Image.new("RGBA", img.size, (0, 0, 0, 0))
    moved.paste(il, (dx, dy), il)
    return Image.composite(moved.convert("RGB"), eye, ImageChops.multiply(moved.split()[3], opening))


# ------------------------------------------------------------------ the thought bubble
BUBBLE_INK, BUBBLE_FILL, BUBBLE_DOT = (44, 48, 78), (248, 249, 255), (112, 122, 168)
BUBBLE = {"trail": [((350, 150), 6), ((372, 120), 10)], "cloud": (405, 70),
          "puffs": [(-38, 6, 26), (-14, -14, 30), (16, -16, 28), (38, 4, 26), (12, 16, 26), (-16, 18, 24)],
          "dots": [(-22, 2), (0, 2), (22, 2)], "dot_r": 6, "ink": 3}


def bubbles():
    """fx-think-1..6 (RGBA, screen-sized pieces): a small circle, a bigger one, the cloud, the cloud with 1..3 dots."""
    k = 4                                                     # drawn 4x, scaled down: smooth edges
    def canvas():
        return Image.new("RGBA", (W * k, 260 * k), (0, 0, 0, 0))
    def circles(d, items, grow, fill):
        for (x, y), r in items:
            d.ellipse(((x - r - grow) * k, (y - r - grow) * k, (x + r + grow) * k, (y + r + grow) * k), fill=fill)
    ink = BUBBLE["ink"]
    cx, cy = BUBBLE["cloud"]
    puffs = [((cx + dx, cy + dy), r) for dx, dy, r in BUBBLE["puffs"]]
    out = {}
    for n in range(1, 7):
        im = canvas()
        d = ImageDraw.Draw(im)
        parts = BUBBLE["trail"][:min(n, 2)] + (puffs if n >= 3 else [])
        circles(d, parts, ink, BUBBLE_INK + (255,))           # the outline: every circle a little bigger, in ink
        circles(d, parts, 0, BUBBLE_FILL + (255,))
        for dx, dy in BUBBLE["dots"][:max(0, n - 3)]:
            r = BUBBLE["dot_r"]
            d.ellipse(((cx + dx - r) * k, (cy + dy - r) * k, (cx + dx + r) * k, (cy + dy + r) * k),
                      fill=BUBBLE_DOT + (255,))
        im = im.resize((W, 260), Image.LANCZOS)
        bb = im.getbbox()
        out[f"fx-think-{n}"] = (im.crop(bb), [bb[0], bb[1]])
    return out


# ------------------------------------------------------------------ her distance
def fit(img, pic, fill):
    """The composed picture of pose picture pic, scaled and moved to stand as far away as FIT_TO."""
    if pic == FIT_TO:
        return img
    (sx, sy), sw = FIT[pic]
    (tx, ty), tw = FIT[FIT_TO]
    k = tw / sw
    ext = Image.new(img.mode, (img.width, img.height + 120))         # her jeans continued below the picture's edge
    ext.paste(img, (0, 0))
    ext.paste(img.crop((0, img.height - 1, img.width, img.height)).resize((img.width, 120)), (0, img.height))
    data = (1 / k, 0, sx - tx / k, 0, 1 / k, sy - ty / k)           # screen point -> picture point
    return ext.transform(img.size, Image.AFFINE, data, resample=Image.BICUBIC, fillcolor=fill)


def fit_point(pic, p):
    (sx, sy), sw = FIT[pic]
    (tx, ty), tw = FIT[FIT_TO]
    k = tw / sw
    return tx + k * (p[0] - sx), ty + k * (p[1] - sy)


# ------------------------------------------------------------------ building
def pixel_cells():
    cells = S.cells_pixel()
    ref = cells[("neutral", 1)]
    out = {}
    for (name, n), img in cells.items():
        dx, dy = S.offset(ref, img, r=12)
        out[name] = S.shift(img, dx, dy, S.edge_color(img)) if (dx or dy) else img
    return out


def build(sheet=None):
    pics = {n: Image.open(os.path.join(SRC, f"{n}.jpg")).convert("RGB") for n in LM if n != "pixel"}
    for n in pics:                                            # one background colour for every picture: the body's
        pics[n] = match_bg(pics[n], bg_color(pics[BASE]))
    body, drops = split_drops(pics[BASE])
    global HOOP_MASK
    HOOP_MASK = None
    if HOOP_ON:
        body = rehoop(body)
    pix = pixel_cells()
    worn = {pose: body if pic == BASE else harmonize(pic, body, pics[pic]) for pose, pic in POSES.items()}

    def compose(pose, eye, mouth, with_drops=False):
        pic = POSES[pose]
        im, dst = worn[pose], LM[pic]
        src = EYES.get(eye)
        if eye in GAZE:
            for box in EYE_BOXES[pic]:
                im = gaze(im, box, *GAZE[eye])
        elif eye != "own" and src != pic and (src or pic != BASE):
            src = src or BASE                             # the body's own (worried) eye onto a pose
            for r in EYE_R:
                im = lay(im, pics[src] if src != BASE else body, LM[src], r, dst=dst)
        src = MOUTHS.get(mouth)
        if isinstance(src, tuple):
            im = lay(im, pix[src[1]], LM["pixel"], MOUTH_R_PIXEL, dst=dst)
        elif mouth != "own" and src != pic and (src or pic != BASE):
            src = src or BASE
            im = lay(im, pics[src] if src != BASE else body, LM[src], MOUTH_R, dst=dst)
        if with_drops:
            d = drops if pic == BASE else drops.transform(im.size, Image.AFFINE, similarity(LM[BASE], dst),
                                                          resample=Image.BICUBIC)
            im = im.copy()
            im.paste(d, (0, 0), d)
        return im

    table = {}
    for fid, (eye, mouth, *rest) in FRAMES.items():
        d = "drops" in rest
        pose = next((r for r in rest if r in POSES), "body")
        table[fid] = (pose, eye, mouth, d)
        if eye in OPEN_EYES:
            table[f"{fid}.half"] = (pose, "weary", mouth, d)
            table[f"{fid}.closed"] = (pose, "closed", mouth, d)
        elif eye == "weary":
            table[f"{fid}.closed"] = (pose, "closed", mouth, d)
    for key, mouth in TALK.items():
        table[f"neutral-1.{key}"] = ("body", "calm", mouth, False)
        table[f"neutral-1.{key}.closed"] = ("body", "closed", mouth, False)

    os.makedirs(OUT, exist_ok=True)
    for f in os.listdir(OUT):
        os.remove(os.path.join(OUT, f))
    bg = bg_color(pics[BASE])
    cache, names, frames, files, shots = {}, {}, {}, {}, {}
    for fid, key in sorted(table.items()):
        if key not in cache:                 # each distinct picture once, named by its parts
            cache[key] = fit(compose(*key), POSES[key[0]], bg).crop(CROP).resize((W, H), Image.LANCZOS)
            pose, eye, mouth, d = key
            names[key] = f"{'' if pose == 'body' else pose + '-'}{eye}+{mouth}{'+drops' if d else ''}.jpg"
            cache[key].save(os.path.join(OUT, names[key]), quality=92, optimize=True)
        frames[fid] = [0, 0]
        files[fid] = names[key]
        shots[fid] = cache[key]
    # the background behind her (seen only at the edges while she breathes), an opaque mask, the drops on their own
    Image.new("RGB", (W, H), bg_color(pics[BASE])).save(os.path.join(OUT, "bg.png"))
    Image.new("RGBA", (W, H), (255, 255, 255, 255)).save(os.path.join(OUT, "alpha.png"))
    fit(drops, BASE, (0, 0, 0, 0)).crop(CROP).resize((W, H), Image.LANCZOS).save(os.path.join(OUT, "drops.png"))
    fx = {}
    for name, (img, pos) in bubbles().items():                # the set's own thought bubble (beside her head
        img.save(os.path.join(OUT, f"{name}.png"))            # in the thinking pose)
        fx[name] = {"file": f"{name}.png", "pos": pos}
    k = W / (CROP[2] - CROP[0])
    ex, ey = fit_point(BASE, LM[BASE][0])                         # her (body's) eye on the screen
    head = [round((ex - CROP[0]) * k) - 30, round((ey - CROP[1]) * k)]
    man = {"set": "body", "size": [W, H], "frames": frames, "files": files, "opaque": True, "head": head,
           "alpha": "alpha.png", "format": "jpg",
           "fx": fx, "fx_nudge": {"fx-listen": [0, -150], "fx-zzz": [0, 50]}, "source": "source/body/" + BASE + ".jpg"}
    import soft
    man["heads"] = soft.heads(OUT, files.values(), os.path.join(OUT, names[table["neutral-1"]]))
    with open(os.path.join(OUT, "manifest.json"), "w") as f:
        json.dump(man, f, indent=1, sort_keys=True)
    import cutout_frames                         # her alone, for the settings behind her (parliament's sets only:
    if os.path.realpath(OUT).startswith(os.path.realpath(cutout_frames.ASSETS)):   # the phone's cache stays JPEG)
        cutout_frames.convert(OUT)
    print(f"body: {len(frames)} frames from {len(cache)} pictures ([<pose>-]<eye>+<mouth>.jpg), head at {head}")
    if sheet:
        ids = sorted(f for f in frames if "." not in f)
        cols = 8
        im = Image.new("RGB", (cols * 160, ((len(ids) + cols - 1) // cols) * 230), "white")
        dr = ImageDraw.Draw(im)
        for i, fid in enumerate(ids):
            x, y = (i % cols) * 160, (i // cols) * 230
            im.paste(shots[fid].crop((90, 40, 390, 440)).resize((150, 200), Image.LANCZOS), (x + 5, y + 2))
            dr.text((x + 8, y + 206), fid, fill=(0, 0, 0))
        im.save(sheet)
        print(sheet)


if __name__ == "__main__":
    a = sys.argv[1:]
    build(a[1] if a[:1] == ["--sheet"] else None)
