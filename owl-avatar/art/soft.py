"""Her face's centre on each waist-up picture (480x640): where the avatar hangs her soft parts (hair, chest, earring:
owl_avatar/soft.py). Found by matching her face from the everyday set's calm+smile.jpg.

    import soft; man["heads"] = soft.heads(out_dir, files)
"""
import os

from PIL import Image, ImageChops, ImageStat

HERE = os.path.dirname(os.path.abspath(__file__))
FACE_BOX = (178, 170, 298, 300)              # her face on frames-body/calm+smile.jpg
CENTRE = (238, 235)                           # the point the soft parts hang off, on that picture


def _diff(a, b):
    return ImageStat.Stat(ImageChops.difference(a, b)).mean[0]


def _locate(tpl, img, scales, step=4):
    best = (1e9, 1, 0, 0)
    small = img.resize((img.width // step, img.height // step), Image.BILINEAR)
    for s in scales:
        t = tpl.resize((round(tpl.width * s / step), round(tpl.height * s / step)), Image.BILINEAR)
        for y in range(60 // step, min(small.height - t.height, 420 // step)):     # her face is up there, roughly
            for x in range(80 // step, min(small.width - t.width, 400 // step)):
                d = _diff(t, small.crop((x, y, x + t.width, y + t.height)))
                if d < best[0]:
                    best = (d, s, x * step, y * step)
    _, s, bx, by = best
    t = tpl.resize((round(tpl.width * s), round(tpl.height * s)), Image.BILINEAR)
    for dy in range(-step, step + 1):
        for dx in range(-step, step + 1):
            x, y = bx + dx, by + dy
            if 0 <= x <= img.width - t.width and 0 <= y <= img.height - t.height:
                d = _diff(t, img.crop((x, y, x + t.width, y + t.height)))
                if d < best[0]:
                    best = (d, s, x, y)
    return best


def heads(d, files, template=None):
    """{file: [x, y]} for the pictures in d (files: their names); where the match is poor, the everyday place."""
    if template is None:                        # the standing frame (a cutout now: its face is opaque all the same)
        base = os.path.join(HERE, "..", "owl_avatar", "assets", "frames-body", "calm+smile")
        template = next(base + e for e in (".webp", ".jpg") if os.path.exists(base + e))
    tpl = Image.open(template).convert("L").crop(FACE_BOX)
    out = {}
    for fn in sorted(set(files)):
        img = Image.open(os.path.join(d, fn)).convert("L")
        score, s, x, y = _locate(tpl, img, (0.94, 1.0, 1.06))
        if score < 30:
            out[fn] = [round(x + (CENTRE[0] - FACE_BOX[0]) * s), round(y + (CENTRE[1] - FACE_BOX[1]) * s)]
        else:
            out[fn] = list(CENTRE)
    return out
