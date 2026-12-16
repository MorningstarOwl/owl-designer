#!/usr/bin/env python3
"""Her conversation frames in an outfit: owl_avatar/assets/frames-body-<outfit>/ from art/source/outfits/<outfit>-stand.jpg.

  python3 art/build_outfits.py                       every outfit with a standing picture
  python3 art/build_outfits.py bathrobe [--sheet OUT.png]

An outfit's standing picture is Gemini's edit of art/source/body/down-worried.jpg with only the clothes changed
(art/scene-prompts.md), so her face, the sweat drops and her pose are where they are in that picture. It's checked to
line up with it, then build_body.py builds every frame on it exactly as it does on the everyday body: her other eyes
and mouths laid in, the drops cut out and laid back where a frame has them.

She has no cheer (fists up) or hand-on-head pose in an outfit, so those frames use the standing pose: the excited
ending keeps its faces, and the thinking frames turn her visible eye up to the side (the iris moved, as in the
hand-on-head pose) with the thought bubble beside her.
"""
import glob, os, shutil, sys, tempfile

from PIL import Image, ImageChops, ImageStat

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import build_body as B  # noqa: E402

SRC = os.path.join(HERE, "source", "outfits")
ASSETS = os.path.join(HERE, "..", "owl_avatar", "assets")

# the frames that used the cheer or hand-on-head pose, on the standing pose instead
STANDING = {
    "thinking-1": ("up-r", "flat"), "thinking-2": ("up-l", "flat"),
    "thinking-3": ("up-r", "wavy"), "thinking-4": ("up-l", "osmall"),
    "confused-1": ("worried", "wavy"), "confused-2": ("worried", "wavy", "drops"),
    "surprised-2": ("wide", "osmall"),
    "excited-1": ("wide", "o"), "excited-2": ("wide", "open"), "excited-3": ("closed", "open"),
    "excited-4": ("wide", "grin"),
}
BODY_EYE_BOX = (770, 822, 866, 888)          # her visible eye on the body picture, for gaze()
NO_HOOP = {"snowcoat": "earmuffs over her ears", "workout": "her own gold hoop already"}   # no gold hoop laid on


def lined_up(pic, body):
    """How far her head is from the body picture's (mean grey difference over the head; under ~20 is the same place)."""
    a = body.convert("L").crop((500, 550, 1100, 1150))
    return ImageStat.Stat(ImageChops.difference(a, pic.convert("L").crop((500, 550, 1100, 1150)))).mean[0]


def has_drops(pic, body):
    """Whether Gemini kept the sweat drops beside her head (where they are in the body picture)."""
    _, drops = B.split_drops(body)
    mask = drops.split()[3]
    d = ImageStat.Stat(ImageChops.difference(pic, body).convert("L"), mask).mean[0]
    return d < 30


def build_outfit(outfit, path, sheet=None):
    body = Image.open(os.path.join(B.SRC, B.BASE + ".jpg")).convert("RGB")
    pic = Image.open(path).convert("RGB").resize(body.size, Image.LANCZOS)
    pic = B.match_bg(pic, B.bg_color(body))
    d = lined_up(pic, body)
    if d > 20:
        print(f"{outfit}: her head isn't where it is in {B.BASE}.jpg (difference {d:.0f}); building anyway, check it")
    with tempfile.TemporaryDirectory() as tmp:
        for f in glob.glob(os.path.join(B.SRC, "*.jpg")):          # the body pictures, the outfit as THE body
            os.symlink(f, os.path.join(tmp, os.path.basename(f)))
        os.remove(os.path.join(tmp, B.BASE + ".jpg"))
        pic.save(os.path.join(tmp, B.BASE + ".jpg"), quality=97)
        saved = (B.SRC, B.OUT, B.POSES, B.FRAMES, dict(B.EYE_BOXES), B.split_drops, B.HOOP_ON)
        B.HOOP_ON = outfit not in NO_HOOP
        if not has_drops(pic, body):
            # nothing to cut out (it would take a piece of her hair): the picture as it is, and the body picture's
            # drops laid on where a frame has them
            _, body_drops = B.split_drops(body)
            B.split_drops = lambda _pic: (_pic, body_drops)
            print(f"{outfit}: no sweat drops in the picture; using the body picture's")
        try:
            B.SRC, B.OUT = tmp, os.path.join(ASSETS, f"frames-body-{outfit}")
            B.POSES = {"body": B.BASE}
            B.FRAMES = {fid: (STANDING[fid] if fid in STANDING else spec) for fid, spec in saved[3].items()}
            B.EYE_BOXES[B.BASE] = [BODY_EYE_BOX]
            B.build(sheet)
        finally:
            B.SRC, B.OUT, B.POSES, B.FRAMES = saved[:4]
            B.split_drops, B.HOOP_ON = saved[5], saved[6]
            B.EYE_BOXES.clear()
            B.EYE_BOXES.update(saved[4])
    print(f"{outfit}: built frames-body-{outfit}")


def main():
    a = sys.argv[1:]
    sheet = a[a.index("--sheet") + 1] if "--sheet" in a else None
    wanted = [x for x in a if not x.startswith("--") and x != sheet]
    found = {}
    for p in sorted(glob.glob(os.path.join(SRC, "*-stand.*"))):
        found[os.path.basename(p).split("-stand.")[0]] = p
    for outfit in wanted or sorted(found):
        if outfit not in found:
            print(f"{outfit}: no art/source/outfits/{outfit}-stand.jpg")
            continue
        build_outfit(outfit, found[outfit], sheet)


if __name__ == "__main__":
    main()
