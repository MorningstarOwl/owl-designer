#!/usr/bin/env python3
"""Her thinking face on the phone: thoughtful, not confused (the user, 2026-12-28: the hand in her hair and the worried
brow looked lost). build_full.py runs this after each set; alone it redoes only the thinking frames:

  python3 art/ponder.py [--sheet FILE]

From picks (full/picks) made with Gemini from the standing pick, so her head is where it is there and their faces fit
every outfit: ponder.jpg (a finger on her chin, looking up), ponder-puff.jpg (her cheek puffed), and a blink from a
sample video of her (ponder-half.png, ponder-shut.png). The everyday set
gets the chin pose whole (ponder.webp); the other outfits have no such picture yet and get the face alone.

  thinking-1   looking up            thinking-2   the same, a cheek puffed
  thinking-3, thinking-4   lips a little and wide apart: only for an "Okay" said while she thinks (Director)
"""
import functools, json, os, sys

from PIL import Image, ImageDraw, ImageFilter

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import build_full as F  # noqa: E402

# on the 1080x1920 pictures: x0, y0, x1, y1 of an ellipse, and its feather
BROW_EYE = (528, 296, 640, 408)
EYE = (532, 340, 642, 406)
MOUTH = (498, 408, 556, 452)
PUFF = (492, 398, 590, 462)
SMILE = [(498, 408, 600, 436), (522, 408, 600, 454)]      # her smile's corners, but not the finger's tip
SOFT = 4


def spot(box, soft=SOFT):
    m = Image.new("L", (F.FW, F.FH), 0)
    ImageDraw.Draw(m).ellipse(box, fill=255)
    return m.filter(ImageFilter.GaussianBlur(soft))


@functools.lru_cache(None)
def still(name):
    """A frame of the video, moved to where the standing picture has her head (it is drawn a pixel or two off)."""
    im = F.full(name)
    face = F.full("stand").crop((380, 160, 700, 440))
    _, _, x, y = F.locate(face, im, [1.0], (350, 130, 410, 190), step=2)
    return im.transform(im.size, Image.AFFINE, (1, 0, x - 380, 0, 1, y - 160))


def lay(img, src, *boxes):
    """src's face laid on img (RGBA) inside boxes; img's own edge stays."""
    a = img.getchannel("A")
    out = img.convert("RGB")
    for b in boxes:
        out = Image.composite(src.convert("RGB"), out, spot(b))
    out.putalpha(a)
    return out


def install(setname="body"):
    d = os.path.join(F.OUT, "full-body" + ("" if setname == "body" else "-" + setname))
    with open(os.path.join(d, "manifest.json")) as f:
        man = json.load(f)
    chin, puff = F.full("ponder"), F.full("ponder-puff")

    def was(fid):                                  # one of the set's own expressions, whole
        p = man["patches"][man["frames"][fid]]
        im = Image.open(os.path.join(d, p["base"])).convert("RGBA")
        im.paste(Image.open(os.path.join(d, man["frames"][fid])).convert("RGBA"), tuple(p["at"]))
        return im

    shut, half = still("ponder-shut"), still("ponder-half")
    small, wide = was("neutral-1.talk2"), was("neutral-1.talk1")
    if setname == "body":
        base, bname = F.cutout(F.unhooped(chin)), "ponder.webp"
        base.save(os.path.join(d, bname), "WEBP", quality=90, alpha_quality=100, method=4)
        man["heads"][bname], man["feet"][bname] = man["heads"]["stand.webp"], F.feet(base)
        up = base
    else:
        bname = man["patches"][man["frames"]["neutral-1"]]["base"]
        up = lay(Image.open(os.path.join(d, bname)).convert("RGBA"), chin, BROW_EYE)
        clean = Image.new("L", (F.FW, F.FH), 0)
        for b in SMILE:
            clean.paste(255, b)
        a = up.getchannel("A")
        up = Image.composite(chin, up.convert("RGB"), clean.filter(ImageFilter.GaussianBlur(3)))
        up.putalpha(a)
    looks = {"thinking-1": up, "thinking-2": lay(up, puff, PUFF),
             "thinking-3": lay(up, small, MOUTH), "thinking-4": lay(up, wide, MOUTH)}
    box = (484, 288, 648, 470)
    for fid, im in looks.items():
        for ext, eyes in (("", None), (".half", half), (".closed", shut)):
            name = "ponder-" + fid[-1] + ext.replace(".", "-") + ".webp"
            (lay(im, eyes, EYE) if eyes else im).crop(box).save(os.path.join(d, name), "WEBP", quality=92,
                                                                alpha_quality=100, method=4)
            man["frames"][fid + ext] = name
            man["patches"][name] = {"base": bname, "at": list(box[:2])}
    used = set(man["frames"].values())
    for name in [n for n in man["patches"] if n not in used]:             # the confused ones
        del man["patches"][name]
        if os.path.exists(os.path.join(d, name)):
            os.remove(os.path.join(d, name))
    man["bases"] = sorted({p["base"] for p in man["patches"].values()})
    with open(os.path.join(d, "manifest.json"), "w") as f:
        json.dump(man, f, indent=1, sort_keys=True)
    print(f"{os.path.basename(d)}: thinking on {bname}")
    return d, man


def main():
    a = sys.argv[1:]
    F.BG = F.bg_of(Image.open(os.path.join(F.PICKS, "stand.jpg")).convert("RGB"))
    done = [install(s) for s in ["body"] + F.OUTFITS]
    if a[:1] == ["--sheet"]:
        fids = [f"thinking-{i}" for i in (1, 2, 3, 4)] + ["thinking-1.half", "thinking-1.closed"]
        im = Image.new("RGB", (len(fids) * 250, len(done) * 270), (70, 85, 100))
        for r, (d, man) in enumerate(done):
            for c, fid in enumerate(fids):
                p = man["patches"][man["frames"][fid]]
                f = Image.open(os.path.join(d, p["base"])).convert("RGBA")
                f.paste(Image.open(os.path.join(d, man["frames"][fid])).convert("RGBA"), tuple(p["at"]))
                f = f.crop((290, 90, 790, 630)).resize((250, 270), Image.LANCZOS)
                im.paste(f, (c * 250, r * 270), f)
        im.save(a[1])


if __name__ == "__main__":
    main()
