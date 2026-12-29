#!/usr/bin/env python3
"""Her expressions on the phone, drawn clean (the user, 2026-12-28: as cute as can be; the brow made from the waist-up
pictures was scratchy and worried, the mouths rough, and the thinking picture looked lost). build_full.py runs this
after each set; alone it redoes only the faces:

  python3 art/faces.py [--sheet DIR]

Every part comes from a pick (full/picks) made with Gemini from the standing pick, so her head is where it is there, and
the parts fit every pose and outfit: face-ah, -ee, -oh, -mid, -grin, -oops (each its mouth; -oops also the worried
brow), face-wide (listening, her eye wide), ponder (a finger on her chin, looking up), ponder-puff (her cheek puffed),
ponder-half and ponder-shut (a blink, from a sample video). A frame keeps the name its parts give it, eye+mouth.

Thinking: thinking-1 looks up, thinking-2 too with a cheek puffed; thinking-3 and -4 have her lips apart, only for an
"Okay" said while she thinks (Director). The everyday set has the chin pose whole (ponder.webp), the others the face.
"""
import functools, json, os, sys

from PIL import Image, ImageDraw, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import build_full as F  # noqa: E402

# on the 1080x1920 pictures: x0, y0, x1, y1
BOX = (480, 284, 652, 472)                                # what a face patch covers
BROW_EYE = (528, 296, 640, 408)                           # ellipses
EYE = (532, 340, 642, 406)
PUFF = (492, 398, 590, 462)
LIPS = (490, 404, 602, 458)                               # her whole mouth, a smile's corners too
BY_FINGER = [(498, 408, 600, 436), (522, 408, 600, 454)]  # the same, but not the tip of the finger on her chin
SOFT = 4

EYES = {"calm": "stand", "wide": "face-wide", "worried": "face-oops", "weary": "ponder-half", "closed": "ponder-shut"}
LIDS = {"weary", "closed"}                                # from the video: the eye only, the brow stays the calm one
MOUTHS = {"smile": "stand", "smug": "stand", "talk": "face-ah", "o": "face-oh", "osmall": "face-mid", "open": "face-ee",
          "grin": "face-grin", "frown": "face-oops", "wavy": "face-oops", "sad": "face-oops"}


@functools.lru_cache(None)
def pick(name):
    """A pick, moved to where the standing picture has her head if it is a little off (the video, the lean)."""
    im = F.full(name)
    if name not in ("face-wide", "ponder-half", "ponder-shut"):
        return im
    face = F.full("stand").crop((380, 160, 700, 440))
    _, _, x, y = F.locate(face, im, [1.0], (340, 120, 420, 200), step=4)
    return im.transform(im.size, Image.AFFINE, (1, 0, x - 380, 0, 1, y - 160))


@functools.lru_cache(None)
def mask(kind):
    m = Image.new("L", (F.FW, F.FH), 0)
    d = ImageDraw.Draw(m)
    if kind == "finger":
        for b in BY_FINGER:
            d.rectangle(b, fill=255)
    elif kind == "lips":
        d.rounded_rectangle(LIPS, 24, fill=255)
    else:
        d.ellipse({"brow": BROW_EYE, "eye": EYE, "puff": PUFF}[kind], fill=255)
    return m.filter(ImageFilter.GaussianBlur(3 if kind == "finger" else SOFT)).crop(BOX)


def lay(face, name, kind):
    """The pick's part laid on a face (RGBA, cut to BOX); the face's own edge stays."""
    out = Image.composite(pick(name).crop(BOX), face.convert("RGB"), mask(kind))
    out.putalpha(face.getchannel("A"))
    return out


def eyes(face, eye):
    return lay(lay(face, "stand", "brow"), EYES[eye], "eye") if eye in LIDS else lay(face, EYES[eye], "brow")


def install(setname="body"):
    d = os.path.join(F.OUT, "full-body" + ("" if setname == "body" else "-" + setname))
    with open(os.path.join(d, "manifest.json")) as f:
        man = json.load(f)
    bases = {b: Image.open(os.path.join(d, b)).convert("RGBA") for b in man["bases"] if b != "ponder.webp"}
    new, frames = {}, {}

    def keep(name, face, base):
        face.save(os.path.join(d, name), "WEBP", quality=92, alpha_quality=100, method=4)
        new[name] = {"base": base, "at": list(BOX[:2])}

    for fid, was in man["frames"].items():
        if fid.startswith("thinking-"):
            continue
        base = man["patches"][was]["base"]
        parts = was.rsplit(".", 1)[0].split("+")                         # [pose-]eye, mouth[, drops]
        pose, eye = parts[0].rsplit("-", 1) if "-" in parts[0] else ("", parts[0])
        name = (pose + "-" if pose else "") + eye + "+" + parts[1] + ".webp"
        if name not in new:
            keep(name, lay(eyes(bases[base].crop(BOX), eye), MOUTHS[parts[1]], "lips"), base)
        frames[fid] = name

    if setname == "body":
        bname, base = "ponder.webp", F.cutout(F.unhooped(pick("ponder")))
        base.save(os.path.join(d, bname), "WEBP", quality=90, alpha_quality=100, method=4)
        man["heads"][bname], man["feet"][bname] = man["heads"]["stand.webp"], F.feet(base)
        up, mouth = base.crop(BOX), "finger"
    else:
        bname, mouth = new[frames["neutral-1"]]["base"], "lips"
        up = lay(lay(lay(bases[bname].crop(BOX), "ponder", "brow"), "face-mid", "lips"), "ponder", "finger")
    looks = {"thinking-1": up, "thinking-2": lay(up, "ponder-puff", "puff"),
             "thinking-3": lay(up, "face-mid", mouth), "thinking-4": lay(up, "face-ah", mouth)}
    for fid, face in looks.items():
        for ext, lid in (("", None), (".half", "ponder-half"), (".closed", "ponder-shut")):
            name = "ponder-" + fid[-1] + ext.replace(".", "-") + ".webp"
            keep(name, lay(face, lid, "eye") if lid else face, bname)
            frames[fid + ext] = name
    for name in man["patches"]:
        if name not in new and os.path.exists(os.path.join(d, name)):
            os.remove(os.path.join(d, name))
    man.update(frames=frames, patches=new, bases=sorted({p["base"] for p in new.values()}))
    with open(os.path.join(d, "manifest.json"), "w") as f:
        json.dump(man, f, indent=1, sort_keys=True)
    print(f"{os.path.basename(d)}: {len(new)} faces on {len(man['bases'])} pictures")
    return d, man


def sheet(d, man, path):
    fids = sorted(man["frames"])
    im = Image.new("RGB", (10 * 200, (len(fids) + 9) // 10 * 236), (70, 85, 100))
    dr = ImageDraw.Draw(im)
    for i, fid in enumerate(fids):
        p = man["patches"][man["frames"][fid]]
        f = Image.open(os.path.join(d, p["base"])).convert("RGBA")
        f.paste(Image.open(os.path.join(d, man["frames"][fid])).convert("RGBA"), tuple(p["at"]))
        f = f.crop((380, 200, 700, 552)).resize((200, 220), Image.LANCZOS)
        x, y = i % 10 * 200, i // 10 * 236
        im.paste(f, (x, y), f)
        dr.text((x + 4, y + 222), fid, fill="white")
    im.save(path, quality=90)


def main():
    a = sys.argv[1:]
    F.BG = F.bg_of(Image.open(os.path.join(F.PICKS, "stand.jpg")).convert("RGB"))
    for s in ["body"] + F.OUTFITS:
        d, man = install(s)
        if a[:1] == ["--sheet"]:
            sheet(d, man, os.path.join(a[1], os.path.basename(d) + ".jpg"))


if __name__ == "__main__":
    main()
