#!/usr/bin/env python3
"""Her gothic look for the phone that stays: nyx-phone/app/art-full/full-body-goth, laid out like build_full.py's outfits.

  ~/genai/venv/bin/python owl-avatar/art/goth_set.py [--sheet FILE.png]

The standing picture is gemini_motion.py's goth-stand; her eyes and mouths are those of the small gothic Nyx (nyx-personal/art), laid on
that face, so both phones have the same expressions. She has fewer than the colorful one: every frame name is there, many share a face.
"""
import glob, importlib.util, json, os, shutil, sys

import cv2
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import build_full as F  # noqa: E402
import gemini_motion as M  # noqa: E402

spec = importlib.util.spec_from_file_location("small", os.path.join(HERE, "../../nyx-personal/art/build.py"))
P = importlib.util.module_from_spec(spec)
spec.loader.exec_module(P)

W, H = 1080, 1920
OUT, LIKE = os.path.join(F.OUT, "full-body-goth"), os.path.join(F.OUT, "full-body-workout")
FACE = (290, 260, 706, 700)                    # her face in the 1024 px portraits
# which small picture has the eyes and the mouth (None: as she stands)
EYES = {"calm": None, "half": "half", "closed": "closed", "wink": "idea"}             # and "aside": as in her thinking pose
MOUTHS = {"smile": None, "talk": "talk1", "o": "talk2", "osmall": "talk3", "open": "talk4", "laugh": "happy"}
# the colorful look's names for a face -> hers: never worried, never wide-eyed
EYE_OF = {"calm": "calm", "wide": "calm", "worried": "half", "weary": "half", "closed": "closed"}
MOUTH_OF = {"smile": "smile", "smug": "smile", "frown": "smile", "sad": "smile", "wavy": "smile", "grin": "open", "open": "open", "o": "o",
            "osmall": "osmall", "talk": "talk"}


def small():
    """The portraits, each laid on the first one's hair: {name: 1024 px picture}, as the personal app's build does it."""
    base = P.load(glob.glob(os.path.join(P.HOME, "refs", "goth-base.*"))[0])
    out = {}
    for n in {"rest"} | {v for v in list(EYES.values()) + list(MOUTHS.values()) if v}:
        path = glob.glob(os.path.join(P.HOME, "goth", f"{n}-{P.PICKS['goth'][n]}.*"))[0]
        im = P.load(path)
        out[n] = P.moved(im, *P.placed(path, im, base, "base")[1:])
    return out


def grey(im):
    return cv2.cvtColor(np.asarray(im), cv2.COLOR_RGB2GRAY).astype(np.float32) / 255


def place(rest, stand):
    """The 2x3 map from the standing picture to the portrait, by her face."""
    x0, y0, x1, y1 = FACE
    tpl = rest.crop(FACE)
    d, s, x, y = F.locate(tpl, stand, [.40 + .02 * i for i in range(12)], (330, 180, 560, 400), step=4)
    x, y = x + 12, y + 12
    part = stand.crop((x, y, round(x + (x1 - x0) * s) - 18, round(y + (y1 - y0) * s) - 18))
    m = np.array([[1 / s, 0, x0 + 12 / s], [0, 1 / s, y0 + 12 / s]], np.float32)
    cc, m = cv2.findTransformECC(grey(part), grey(rest), m, cv2.MOTION_AFFINE, (cv2.TERM_CRITERIA_EPS | cv2.TERM_CRITERIA_COUNT, 200, 1e-6), None, 5)
    m[:, 2] -= m[:, :2] @ np.array([x, y], np.float32)
    print(f"her face: scale {s:.3f} at ({x}, {y}), difference {d:.1f}, alike {cc:.3f}")
    return m


def warp(im, m):
    return Image.fromarray(cv2.warpAffine(np.asarray(im), m, (W, H), flags=cv2.INTER_AREA | cv2.WARP_INVERSE_MAP, borderMode=cv2.BORDER_REPLICATE))


def where(m, shape):
    """A shape drawn on the portrait (L), on the standing picture."""
    return Image.fromarray(cv2.warpAffine(np.asarray(shape), m, (W, H), flags=cv2.INTER_LINEAR | cv2.WARP_INVERSE_MAP))


def skin_to(im, to, shape):
    """im in to's skin colour, by the skin in both around the edge of shape."""
    a, b = np.asarray(im, np.float32), np.asarray(to, np.float32)
    w = np.asarray(shape)
    calm = (w > 8) & (w < 200) & (a.min(-1) > 150) & (b.min(-1) > 150)
    if calm.sum() < 30:
        calm = (w > 8) & (a.min(-1) > 150) & (b.min(-1) > 150)
    return Image.fromarray(np.clip(a + np.median((b - a)[calm], 0), 0, 255).round().astype(np.uint8))


def green_off(im):
    """Her alone: off the flat green, wherever it shows, with the green taken out of her edge."""
    return M.ungreen(np.asarray(im.convert("RGB"), np.float32))


def standing(pose="stand"):
    im = Image.open(M.goth_still(pose)).convert("RGB")
    h = round(im.height * W / im.width)
    return im.resize((W, h), Image.LANCZOS).crop((0, h - H, W, h))


def main():
    a = sys.argv[1:]
    S, got = standing(), small()
    m = place(got["rest"], S)
    cut = Image.fromarray(green_off(S), "RGBA")
    shutil.rmtree(OUT, ignore_errors=True)
    os.makedirs(OUT)
    cut.save(os.path.join(OUT, "goth.webp"), "WEBP", quality=90, alpha_quality=100, method=4)
    size = got["rest"].size
    eyes, mouths = {}, {}
    for k, n in EYES.items():
        # with her brows; not the small one's blush under a wink
        shape = where(m, P.soft(size, (300, 330, 690, 474 if k == "wink" else 508)))
        eyes[k] = (skin_to(warp(got[n], m), S, shape), shape) if n else None
    chin = standing("chin")
    d, _, x, y = F.locate(S.crop((440, 300, 620, 470)), chin, [1.0], (400, 260, 480, 340), step=4)
    print(f"her thinking pose: head moved ({x - 440}, {y - 300}), difference {d:.1f}")
    shape = where(m, P.soft(size, (300, 330, 690, 508)))
    eyes["aside"] = skin_to(chin.transform((W, H), Image.AFFINE, (1, 0, x - 440, 0, 1, y - 300), Image.BICUBIC), S, shape), shape
    for k, n in MOUTHS.items():
        if n:
            im, shape = P.lips(got[n], got["rest"], (404, 548, 590, 676) if n == "happy" else P.LIPS["goth"])
            shape = where(m, shape)
            mouths[k] = skin_to(warp(im.convert("RGB"), m), S, shape), shape
        else:
            mouths[k] = None
    inv = cv2.invertAffineTransform(m)
    c = inv @ np.array([[290, 706, 290, 706], [320, 320, 690, 690], [1, 1, 1, 1]], np.float32)
    box = [int(c[0].min()) // 2 * 2, int(c[1].min()) // 2 * 2, int(c[0].max()) // 2 * 2 + 2, int(c[1].max()) // 2 * 2 + 2]
    l, t, r, b = P.LIPS["goth"]
    mouth = [round(float(v)) for v in (inv @ np.array([[l, r], [t, b], [1, 1]], np.float32) - np.array([[box[0]], [box[1]]])).T.ravel()]
    old = json.load(open(os.path.join(LIKE, "manifest.json")))
    frames, patches = {}, {}

    def face(e, mo):
        name = f"{e}+{mo}.webp"
        if name not in patches:
            im = S
            for part in (eyes[e], mouths[mo]):
                if part:
                    im = Image.composite(part[0], im, part[1])
            q = im.crop(box).convert("RGBA")
            q.putalpha(cut.getchannel("A").crop(box))
            q.save(os.path.join(OUT, name), "WEBP", quality=92, alpha_quality=100, method=4)
            patches[name] = {"at": box[:2], "base": "goth.webp"}
        return name

    for fid, f in old["frames"].items():
        k = f[:-5]
        head, _, part = fid.partition(".")
        if k.startswith("ponder"):                                    # thinking without a hand: a glance aside, or eyes shut
            e, mo = "closed" if "closed" in k or "ponder-3" in k else "half" if "half" in k else "aside", "smile"
        else:
            e, mo = EYE_OF[k.split("+")[0]], MOUTH_OF[k.split("+")[1]]
        if head.startswith("wink") and not part:
            e = "wink"
        if head in ("happy-3", "happy-4", "excited-3") and not part:
            e, mo = "closed", "laugh"
        frames[fid] = face(e, mo)
    # (no hoop: her ear has a cuff, a stud and a chain, drawn. No think bubbles: too cute for her)
    man = {**{k: old[k] for k in ("full", "size", "map", "fx_nudge", "head", "format")}, "set": "goth", "chest": False, "mouth": mouth, "bg": old["bg"], "hoop": None, "fx": {},
           "heads": {"goth.webp": list(F.HEAD)}, "bases": ["goth.webp"], "frames": frames, "patches": patches, "feet": {"goth.webp": F.feet(cut)}}
    with open(os.path.join(OUT, "manifest.json"), "w") as f:
        json.dump(man, f, indent=1, sort_keys=True)
    kb = sum(os.path.getsize(os.path.join(OUT, f)) for f in os.listdir(OUT)) // 1024
    print(f"full-body-goth: {len(frames)} frames, {len(patches)} faces at {box}, feet {man['feet']['goth.webp']}, {kb} KB")
    if "--sheet" in a:
        names = sorted(patches)
        o = Image.new("RGB", (6 * 300, (len(names) + 5) // 6 * 330), (70, 74, 110))
        d = ImageDraw.Draw(o)
        for i, n in enumerate(names):
            whole = cut.copy()
            whole.paste(Image.open(os.path.join(OUT, n)), tuple(box[:2]))
            q = whole.crop((390, 180, 690, 480))
            o.paste(q, (i % 6 * 300, i // 6 * 330), q)
            d.text((i % 6 * 300 + 4, i // 6 * 330 + 304), n, fill="white")
        o.save(a[a.index("--sheet") + 1])


if __name__ == "__main__":
    main()
