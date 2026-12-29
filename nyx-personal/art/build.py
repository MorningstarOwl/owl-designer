#!/usr/bin/env python3
"""The app's pictures, app/faces/SET/NAME.webp (560x560, cut out), from the picks below. build.py [SET...]
Needs numpy and Pillow."""
import glob, json, os, sys

import numpy as np
from PIL import Image, ImageChops, ImageDraw, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
HOME = os.path.expanduser("~/Desktop/Avatar-images/nyx-phone-faces")
OUT = os.path.join(HERE, "../app/faces")
SIDE = 560
PICKS = json.load(open(os.path.join(HERE, "picks.json")))
# in the 1024x1024 portraits: the face (listen and happy are the resting picture with another face), and the eyes and mouth, which are
# patches the app lays on any face, so nothing else of her can jump when she blinks or talks
FACE = {"nyx": (370, 330, 705, 715), "goth": (296, 268, 700, 692)}
EYES = {"nyx": (520, 400, 705, 590), "goth": (312, 375, 672, 505)}
MOUTH = {"nyx": (430, 575, 610, 700), "goth": (395, 525, 605, 670)}
# of that box only the mouth itself, open or shut: with her cheeks or jaw on it, a patch shows as soon as she tilts her head (Film)
LIPS = {"nyx": (444, 594, 588, 692), "goth": (416, 556, 578, 656)}


def key(im):
    """Off the flat green, with the green taken out of the soft edges."""
    a = np.asarray(im.convert("RGB")).astype(np.float32)
    d = a[..., 1] - np.maximum(a[..., 0], a[..., 2])
    alpha = 1 - np.clip((d - 25) / 170, 0, 1)
    alpha[alpha < .06] = 0
    c = np.where(alpha[..., None] > .06, (a - (1 - alpha[..., None]) * np.array([0, 255, 0], np.float32)) / np.maximum(alpha[..., None], .06), 0)
    c[..., 1] = np.minimum(c[..., 1], np.maximum(c[..., 0], c[..., 2]) + 4)
    return Image.fromarray(np.dstack([np.clip(c, 0, 255), alpha * 255]).round().astype(np.uint8), "RGBA")


def load(p):
    return Image.open(p).convert("RGB").resize((1024, 1024), Image.LANCZOS)


def placed(path, im, base, to):
    """align(), remembered next to the pictures: it takes seconds and a picture's place doesn't change."""
    book = os.path.join(HOME, "places.json")
    known = json.load(open(book)) if os.path.exists(book) else {}
    k = f"{os.path.relpath(path, HOME)} {os.path.getsize(path)} on {to}"
    if k not in known:
        known[k] = align(im, base)
        with open(book, "w") as f:
            json.dump(known, f, indent=0)
    return known[k]


def align(im, base):
    """Gemini moves and scales a picture by a few pixels: put her hair back where the base has it (the top half, without the face)."""
    b = shifted(base, 1, 0, 0)
    mask = np.zeros((512, 512), bool)
    mask[20:330] = True
    mask[150:, 160:370] = False
    best = None
    _small.clear()
    steps = [(s, x, y) for s in (.98, .99, 1, 1.01, 1.02) for x in range(-12, 13, 3) for y in range(-12, 13, 3)]
    for _round in range(3):
        for s, x, y in steps:
            g = shifted(im, s, x, y)
            e = float(np.abs(g - b)[mask].mean())
            if best is None or e < best[0]:
                best = (e, s, x, y)
        _, s, x, y = best
        steps = [(s + i * .0025, x + dx * .5, y + dy * .5) for i in (-1, 0, 1) for dx in (-2, -1, 0, 1, 2) for dy in (-2, -1, 0, 1, 2)]
    return best


_small = {}


def shifted(im, s, x, y):
    k = id(im)
    if k not in _small:
        _small[k] = im.convert("L").resize((512, 512), Image.LANCZOS)
    m = (1 / s, 0, 256 - 256 / s - x / s, 0, 1 / s, 256 - 256 / s - y / s)
    return np.asarray(_small[k].transform((512, 512), Image.AFFINE, m, Image.BILINEAR, fillcolor=150)).astype(np.float32)


def moved(im, s, x, y):
    m = (1 / s, 0, 512 - 512 / s - 2 * x / s, 0, 1 / s, 512 - 512 / s - 2 * y / s)
    return im.transform((1024, 1024), Image.AFFINE, m, Image.BICUBIC, fillcolor=(0, 255, 0))


def save(s, n, im):
    d = os.path.join(OUT, s)
    os.makedirs(d, exist_ok=True)
    im.resize((SIDE, SIDE), Image.LANCZOS).save(os.path.join(d, n + ".webp"), "WEBP", quality=88, alpha_quality=95, method=6)


# Gemini draws a new earring in every picture: hers comes off, with the bare earlobe of the first portrait, and the app hangs one of its own
# there. `lobe`: what is replaced (1024 px); `at`: the hook, in the app's pictures; `hand`: what lies in front of it in one pose
JEWEL = {"nyx": {"lobe": (668, 540, 762, 668), "file": os.path.join(HERE, "../../nyx-phone/app/art-full/full-body/hoop.png"), "hook": (24.07, 6.39), "at": (389.1, 325.4),
                 "hand": ("dream", [(330, 283), (385, 283), (391, 290), (396, 316), (399, 334), (397, 350), (391, 362), (381, 373), (366, 393), (330, 393)])},
         # hers: the ear with its cuff and stud (nochain) and the garnet brooch (jewel-garnet) are laid into every picture, and only the
         # chain between cuff and stud is a sprite, for only that sways
         "goth": {"ear": (655, 402, 778, 690), "brooch": (452, 690, 566, 882), "chain": (672, 442, 758, 606), "ends": ((686, 536), (744, 449)),
                  "hand": ("dream", [(355, 250), (363.5, 260), (367, 265), (369, 278), (372.5, 297), (375, 316), (373, 336), (368, 355), (361, 375), (330, 375)])}}


def skin(im):
    """Her hand, with its outline: what the brooch goes behind."""
    a = np.asarray(im).astype(np.int16)
    m = Image.fromarray((((a[..., 0] > 205) & (a[..., 1] > 150) & (a[..., 0] - a[..., 2] > 20)) * 255).astype(np.uint8))
    # off with the specks of skin between the lace, then the lines between the fingers and around them
    m = m.filter(ImageFilter.MinFilter(9)).filter(ImageFilter.MaxFilter(9))
    return m.filter(ImageFilter.MaxFilter(15)).filter(ImageFilter.MinFilter(5)).filter(ImageFilter.GaussianBlur(.8))


def chain(with_, without, j):
    """The chain alone: what is lighter with it than without it."""
    a, b = (np.asarray(i).astype(np.float32) for i in (with_, without))
    alpha = np.clip((a.mean(-1) - b.mean(-1) - 14) / 60, 0, 1)
    region = Image.new("L", with_.size, 0)
    ImageDraw.Draw(region).polygon([(679, 533), (690, 533), (712, 556), (731, 520), (738, 445), (751, 445), (751, 500), (742, 560), (722, 600), (700, 600), (684, 575)], fill=255)
    alpha *= np.asarray(region) / 255
    c = np.where(alpha[..., None] > .02, (a - (1 - alpha[..., None]) * b) / np.maximum(alpha[..., None], .02), 0)
    return Image.fromarray(np.dstack([np.clip(c, 0, 255), alpha * 255]).round().astype(np.uint8), "RGBA")


def soft(size, box, round_=False):
    m = Image.new("L", size, 0)
    d = ImageDraw.Draw(m)
    b = [box[0] + 12, box[1] + 12, box[2] - 12, box[3] - 12]
    d.ellipse(b, fill=255) if round_ else d.rounded_rectangle(b, 40, fill=255)
    return m.filter(ImageFilter.GaussianBlur(6))


def lips(im, rest, box):
    """A mouth in the resting picture's skin colour, and the shape to cut it out by: an oval as large as an open mouth or the closed one."""
    oval = Image.new("L", im.size, 0)
    ImageDraw.Draw(oval).ellipse(box, fill=255)
    x0, y0, x1, y1 = box
    ImageDraw.Draw(oval).rounded_rectangle((x0, y0, x1, y0 + (y1 - y0) * .45), 14, fill=255)       # the corners of a smile are high up
    m = np.asarray(oval) > 0
    ring = m & ~(np.asarray(oval.filter(ImageFilter.MinFilter(15))) > 0)
    a, b = np.asarray(im.convert("RGB"), np.float32), np.asarray(rest.convert("RGB"), np.float32)
    calm = ring & (a.min(-1) > 150) & (b.min(-1) > 150)                      # skin in both
    a = np.clip(a + np.median((b - a)[calm], 0), 0, 255).round().astype(np.uint8)
    return Image.fromarray(a).convert("RGBA"), oval.filter(ImageFilter.MinFilter(9)).filter(ImageFilter.GaussianBlur(4))


def build(s):
    p = PICKS[s]
    base = load(glob.glob(os.path.join(HOME, "refs", s + "-base.*"))[0])
    got = {}
    for name, k in p.items():
        path = glob.glob(os.path.join(HOME, s, f"{name}-{k}.*"))[0]
        im = load(path)
        e, sc, x, y = placed(path, im, base, "base")
        got[name] = moved(im, sc, x, y)
        print(f"{s} {name}-{k}: off by {2 * x:+.0f},{2 * y:+.0f} px, scale {sc:.3f}, difference {e:.1f}")
    j = JEWEL.get(s)
    if s == "goth":
        def ref(name):
            path = glob.glob(os.path.join(HOME, s, name + ".*"))[0]
            im = load(path)
            return moved(im, *placed(path, im, got["rest"], "rest")[1:])
        bare, garnet = ref("nochain-1"), ref("jewel-garnet-1")
        links = chain(ref("jewel-chains-1"), bare, j)
        ear, brooch = soft(base.size, j["ear"]), soft(base.size, j["brooch"])
        hand = Image.new("L", (4096, 4096), 0)
        ImageDraw.Draw(hand).polygon([(v[0] * 4096 / SIDE, v[1] * 4096 / SIDE) for v in j["hand"][1]], fill=255)
        hand = hand.resize(base.size, Image.LANCZOS)
        for name, im in got.items():
            over = ImageChops.subtract(ear, hand) if name == j["hand"][0] else ear
            behind = ImageChops.subtract(brooch, skin(im)) if name in ("chin", "hum", "ooh", "dream") else brooch
            got[name] = Image.composite(garnet, Image.composite(bare, im, over), behind)
    elif j:
        m = soft(base.size, j["lobe"])
        for name in got:
            if name != j["hand"][0]:
                got[name] = Image.composite(base, got[name], m)
    rest, at = got["rest"], {}
    for name, im in got.items():
        part = "eyes" if name in ("closed", "half") else "mouth" if name.startswith("talk") else None
        if part:
            box = (EYES if part == "eyes" else MOUTH)[s]
            b = [round(v * SIDE / 1024) for v in box]
            cut = im.convert("RGBA")
            if part == "mouth":
                cut, shape = lips(im, rest, LIPS[s])
                cut.putalpha(shape)
            else:
                cut.putalpha(soft(im.size, box))
            cut = cut.resize((SIDE, SIDE), Image.LANCZOS).crop(b)
            cut.save(os.path.join(OUT, s, name + ".webp"), "WEBP", quality=90, alpha_quality=100, method=6)
            at[part] = b[:2]
        else:
            save(s, name, key(Image.composite(im, rest, soft(im.size, FACE[s], s == "nyx")) if name in ("listen", "happy") else im))
    if j:
        if s == "goth":
            b = [round(v * SIDE / 1024) for v in j["chain"]]
            sprite = links.resize((SIDE, SIDE), Image.LANCZOS).crop(b)
            e, f = ([round(v * SIDE / 1024, 1) for v in p] for p in j["ends"])
            j |= {"at": e, "hook": (round(e[0] - b[0], 1), round(e[1] - b[1], 1))}
            at["chain"] = e + f
        else:
            sprite = Image.open(j["file"]).convert("RGBA")
        sprite.save(os.path.join(OUT, s, "earring.webp"), "WEBP", quality=95, alpha_quality=100, method=6)
        at |= {"hook": j["hook"], "ear": j["at"], "hand": j["hand"][0]}
        pic = Image.open(os.path.join(OUT, s, j["hand"][0] + ".webp")).convert("RGBA")
        m = Image.new("L", (SIDE * 4, SIDE * 4), 0)
        ImageDraw.Draw(m).polygon([(4 * x, 4 * y) for x, y in j["hand"][1]], fill=255)
        pic.putalpha(m.resize((SIDE, SIDE), Image.LANCZOS))
        box = (320, 245, 410, 400)
        pic.crop(box).save(os.path.join(OUT, s, "hand.webp"), "WEBP", quality=95, alpha_quality=100, method=6)
        at["front"] = box[:2]
    # for the picker and the widget, which don't draw her earring themselves
    pic = Image.open(os.path.join(OUT, s, "listen.webp")).convert("RGBA")
    if j:
        pic.alpha_composite(Image.open(os.path.join(OUT, s, "earring.webp")).convert("RGBA"), tuple(round(a - h) for a, h in zip(j["at"], j["hook"])))
    pic.save(os.path.join(OUT, s, "portrait.webp"), "WEBP", quality=90, alpha_quality=95, method=6)
    pic.save(os.path.join(HERE, f"../app/res/drawable-nodpi/widget_{s}.webp"), "WEBP", quality=90, alpha_quality=95, method=6)
    head(s, pic)
    with open(os.path.join(OUT, s, "at.json"), "w") as f:
        json.dump(at, f)


def head(s, pic):
    """Her head and shoulders for the home screen bar: 72 dp high on a 56 dp pill (28 dp corners) that starts 16 dp further left."""
    l, t, r, b = pic.getbbox()
    side = round((b - t) * 0.92)
    x = (l + r - side) // 2
    d = 4                                                  # pixels for a dp
    i = pic.crop((x, t, x + side, t + side)).resize((72 * d, 72 * d), Image.LANCZOS)
    k = 4
    m = Image.new("L", (72 * d * k, 72 * d * k), 0)
    q = ImageDraw.Draw(m)
    q.rectangle((0, 0, 72 * d * k, 44 * d * k), fill=255)
    q.rounded_rectangle((-16 * d * k, 16 * d * k, 300 * d * k, 72 * d * k - 1 * d * k), 28 * d * k, fill=255)       # inside the bar's edge
    i.putalpha(ImageChops.multiply(i.getchannel("A"), m.resize(i.size, Image.LANCZOS)))
    i.save(os.path.join(HERE, f"../app/res/drawable-nodpi/bar_{s}.webp"), "WEBP", quality=90, alpha_quality=95, method=6)


if __name__ == "__main__":
    for s in sys.argv[1:] or PICKS:
        build(s)
