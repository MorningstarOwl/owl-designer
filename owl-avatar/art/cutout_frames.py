#!/usr/bin/env python3
"""Parliament's pictures of her as cutouts, for a painted setting behind her (owl_avatar/assets/settings/).

  python3 art/cutout_frames.py              every frames-body*, frames-scenes set still in JPEG
  python3 art/cutout_frames.py DIR...       those sets

build_body.py (so build_outfits.py too) and build_scenes.py write each set's pictures as JPEGs on her flat backdrop and
then call convert() on it: each picture becomes a WebP with alpha (build_full.cutout: the backdrop clear, her edge part
clear with the backdrop's colour taken out; not from the bottom edge, which cuts through her), the JPEG goes, and the manifest says "cutout": true. A set already
converted is left alone.
"""
import glob, json, os, sys

from PIL import Image, ImageStat

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
ASSETS = os.path.join(HERE, "..", "owl_avatar", "assets")
PARL_POCKETS = 470          # backdrop trapped in her hair is looked for above this (her jeans start lower)


def backdrop(img):
    """The flat backdrop's colour: the median of the picture's top corners."""
    w = img.width
    px = [img.getpixel((x, y)) for x in list(range(2, 14)) + list(range(w - 14, w - 2)) for y in range(2, 14)]
    return tuple(sorted(p[i] for p in px)[len(px) // 2] for i in range(3))


def convert(d):
    import build_full as F
    mp = os.path.join(d, "manifest.json")
    with open(mp) as f:
        m = json.load(f)
    if m.get("cutout"):
        return 0
    fmt = m.get("format", "png")
    files = m.get("files", {})
    names = {files.get(fid, f"{fid}.{fmt}") for fid in m["frames"]}
    for fn in sorted(names):
        p = os.path.join(d, fn)
        img = Image.open(p).convert("RGB")
        F.cutout(img, backdrop(img), bottom=False, pockets_to=PARL_POCKETS).save(os.path.splitext(p)[0] + ".webp", "WEBP", quality=90, alpha_quality=100,
                                          method=4)
        os.remove(p)

    def web(fn):
        return os.path.splitext(fn)[0] + ".webp"
    m["files"] = {k: web(v) for k, v in files.items()}
    if "heads" in m:
        m["heads"] = {web(k): v for k, v in m["heads"].items()}
    m["format"], m["cutout"] = "webp", True
    m.pop("opaque", None)
    with open(mp, "w") as f:
        json.dump(m, f, indent=1, sort_keys=True)
    return len(names)


def main():
    dirs = sys.argv[1:] or sorted(glob.glob(os.path.join(ASSETS, "frames-body*")) +
                                  [os.path.join(ASSETS, "frames-scenes")])
    for d in dirs:
        n = convert(d)
        print(f"{os.path.basename(os.path.normpath(d))}: {n} pictures cut out" if n else
              f"{os.path.basename(os.path.normpath(d))}: already cut out")


if __name__ == "__main__":
    main()
