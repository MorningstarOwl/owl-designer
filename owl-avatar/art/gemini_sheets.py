#!/usr/bin/env python3
"""Sheets of Nyx with Gemini: several full-body figures of her in one wide picture (a turnaround, a dance's poses),
so they match one another better than pictures made one at a time. The prompts are in art/sheet-prompts.json.
Same workflow as gemini_full.py: Claude makes candidates and a contact sheet, the user picks.

  python3 art/gemini_sheets.py --list [NAME...]        each sheet's references and prompt (no API call)
  python3 art/gemini_sheets.py NAME... [--n 3]         generate n candidates of each (21:9, 4K, in parallel)
  python3 art/gemini_sheets.py --sheet NAME [--out F]  a contact sheet of a sheet's candidates
  python3 art/gemini_sheets.py --pick NAME K           keep candidate K (sheets/picks/NAME.<ext>)
  python3 art/gemini_sheets.py --cut NAME PREFIX [N]   cut the picked sheet into picks/PREFIX-1..n.jpg, each figure
                                                       sized and placed like her standing pick

Folders (~/Desktop/Avatar-images/full/): sheets/<name>/<name>-<k>.<ext>. A sheet's "refs" name picks of
gemini_full.py's set (by name) or files under art/source/ (a path with a slash).
"""
import concurrent.futures, glob, json, os, re, shutil, sys

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gemini_full as F  # noqa: E402
import gemini_scenes as G  # noqa: E402

PROMPTS = os.path.join(HERE, "sheet-prompts.json")
SHEETS = os.path.join(F.HOME, "sheets")


def load():
    with open(PROMPTS) as f:
        d = json.load(f)
    return d["style"], d["sheets"]


def refs_of(name, sheets):
    out = []
    for r in sheets[name].get("refs", []):
        if "/" in r:
            out.append(os.path.join(HERE, "source", r))
        else:
            p = F.pick_of(r)
            if not p:
                raise ValueError(f"{name} needs the pick of {r} first")
            out.append(p)
    return out


def prompt_of(name, sheets, style):
    return " ".join((sheets[name]["prompt"] + " " + style).split())


def run(names, n, model, size, aspect):
    style, sheets = load()
    key = G.api_key()
    work = []
    for name in names:
        refs, prompt = refs_of(name, sheets), prompt_of(name, sheets, style)
        d = os.path.join(SHEETS, name)
        os.makedirs(d, exist_ok=True)
        have = [int(m.group(1)) for p in os.listdir(d) if (m := re.search(r"-(\d+)\.[a-z]+$", p))]
        start = max(have, default=0) + 1
        work += [(name, start + i, refs, prompt) for i in range(n)]

    def one(job):
        name, k, refs, prompt = job
        for attempt in range(3):
            try:
                data, ext, use = G.generate(key, model, refs, prompt, size, sheets[name].get("aspect", aspect))
                out = os.path.join(SHEETS, name, f"{name}-{k}{ext}")
                with open(out, "wb") as f:
                    f.write(data)
                return f"{name}-{k}: ok ({use.get('candidatesTokenCount', '?')} tokens out)"
            except Exception as e:  # noqa: BLE001
                err = e
        return f"{name}-{k}: FAILED {err}"

    with concurrent.futures.ThreadPoolExecutor(4) as ex:
        for r in ex.map(one, work):
            print(r, flush=True)


def contact(name, out):
    from PIL import Image, ImageDraw
    files = sorted(glob.glob(os.path.join(SHEETS, name, f"{name}-*.*")),
                   key=lambda p: int(re.search(r"-(\d+)\.[a-z]+$", p).group(1)))
    if not files:
        sys.exit(f"no candidates of {name}")
    W = 2400
    rows = []
    for p in files:
        im = Image.open(p).convert("RGB")
        im = im.resize((W, round(im.height * W / im.width)), Image.LANCZOS)
        d = ImageDraw.Draw(im)
        d.rectangle((0, 0, 70, 44), fill=(0, 0, 0))
        d.text((12, 8), re.search(r"-(\d+)\.[a-z]+$", p).group(1), fill=(255, 255, 255), font_size=30)
        rows.append(im)
    sheet = Image.new("RGB", (W, sum(r.height for r in rows) + 8 * (len(rows) - 1)), (20, 20, 20))
    y = 0
    for r in rows:
        sheet.paste(r, (0, y))
        y += r.height + 8
    sheet.save(out, quality=90)
    print(f"saved {out}")


def pick(name, k):
    got = glob.glob(os.path.join(SHEETS, name, f"{name}-{k}.*"))
    if not got:
        sys.exit(f"no candidate {name}-{k}")
    os.makedirs(os.path.join(SHEETS, "picks"), exist_ok=True)
    for old in glob.glob(os.path.join(SHEETS, "picks", name + ".*")):
        os.remove(old)
    dst = os.path.join(SHEETS, "picks", name + os.path.splitext(got[0])[1])
    shutil.copyfile(got[0], dst)
    print(f"picked {got[0]} -> {dst}")


# ------------------------------------------------------------------ cutting a picked sheet into pictures of her
def _bg(im):
    """The backdrop's colour: the median of the picture's top and bottom strips."""
    from PIL import ImageStat
    w, h = im.size
    strip = Image.new("RGB", (w, 40))
    strip.paste(im.crop((0, 0, w, 20)), (0, 0))
    strip.paste(im.crop((0, h - 20, w, h)), (0, 20))
    return tuple(int(v) for v in ImageStat.Stat(strip).median)


def _mask(im, bg, d=60):
    """Her (L, 255) where a pixel is more than d (summed RGB) from the backdrop."""
    from PIL import ImageChops
    diff = ImageChops.difference(im.convert("RGB"), Image.new("RGB", im.size, bg))
    r, g, b = diff.split()
    s = ImageChops.add(ImageChops.add(r, g), b)
    return s.point(lambda v: 255 if v > d else 0)


def _profile(m, axis):
    """Mask pixels per column (axis 0) or per row (axis 1)."""
    w, h = m.size
    if axis == 0:
        return [v * h // 255 for v in m.resize((w, 1), Image.BOX).tobytes()]
    return [v * w // 255 for v in m.resize((1, h), Image.BOX).tobytes()]


def _measure(m):
    """(top of her head, soles, legs' centre x) of the one figure in mask m. The head's top is that of what's left of
    her with everything thinner than her head taken away (arms, hands, a heart made with them over her head):
    the mask, an eighth the size, opened by 15 of its pixels."""
    from PIL import ImageFilter
    x0, y0, x1, y1 = m.getbbox()
    small = m.resize((max(1, m.width // 8), max(1, m.height // 8)), Image.BOX).point(lambda v: 255 if v > 127 else 0)
    core = small.filter(ImageFilter.MinFilter(15)).filter(ImageFilter.MaxFilter(15))
    top = 8 * core.getbbox()[1] if core.getbbox() else y0
    legs = m.crop((x0, int(y1 - 0.35 * (y1 - top)), x1, y1))
    cols = _profile(legs, 0)
    cx = x0 + sum(i * c for i, c in enumerate(cols)) / max(1, sum(cols))
    return top, y1, cx


def cut(name, prefix, n=None, ref="stand", face=True):
    """The picked sheet's figures, left to right, each as a picture like the picks (picks/<prefix>-<i>.jpg), standing
    where she stands in the standing pick (soles on its soles, legs on its legs). One scale for the whole sheet, so
    they stay alike: from the figures standing on the floor. A figure off the sheet's floor (a
    jump) keeps its height above it."""
    got = glob.glob(os.path.join(SHEETS, "picks", name + ".*"))
    if not got:
        sys.exit(f"no pick of {name} (--pick {name} K)")
    sheet = Image.open(got[0]).convert("RGB")
    bg = _bg(sheet)
    m = _mask(sheet, bg)
    cols = _profile(m, 0)
    runs, start = [], None
    for x, c in enumerate(cols + [0]):
        if c > 3 and start is None:
            start = x
        elif c <= 3 and start is not None:
            if x - start > 40:
                runs.append([start, x])
            start = None
    # pieces closer than a small gap are one figure (a hand apart from its arm)
    figs = []
    for r in runs:
        if figs and r[0] - figs[-1][1] < 25:
            figs[-1][1] = r[1]
        else:
            figs.append(r)
    # touching neighbours (a hand on the next one's hair): split the widest at its thinnest column, until n
    while n and len(figs) < n:
        i = max(range(len(figs)), key=lambda j: figs[j][1] - figs[j][0])
        a, b = figs[i]
        q = (b - a) // 5
        x = min(range(a + q, b - q), key=lambda x: cols[x])
        figs[i:i + 1] = [[a, x], [x, b]]
    print(f"{name}: {len(figs)} figures at {figs}")
    stand = Image.open(F.pick_of(ref)).convert("RGB")
    s_top, s_sole, s_cx = _measure(_mask(stand, _bg(stand)))
    parts = []
    for i, (a, b) in enumerate(figs):
        lo = (figs[i - 1][1] + a) // 2 if i else 0
        hi = (b + figs[i + 1][0]) // 2 if i + 1 < len(figs) else sheet.width
        cm = m.crop((lo, 0, hi, sheet.height))
        parts.append((lo, hi, cm.getbbox()[1]) + _measure(cm))
    # the sheet's floor: the middle figure's soles; a figure clearly above it (a jump) stays above it
    floor = sorted(p[4] for p in parts)[len(parts) // 2]
    tall = max(p[4] - p[3] for p in parts)
    grounded = [p for p in parts if abs(p[4] - floor) < 0.03 * tall]
    # her size: the median of the figures standing on the floor
    hs = sorted(p[4] - p[3] for p in grounded)
    print("  heights", [p[4] - p[3] for p in parts])
    scale = (s_sole - s_top) / hs[len(hs) // 2]
    import build_full as BF
    above = round(BF.TOP * stand.width / BF.FW) if prefix.startswith(BF.SOLID) else 0   # room for raised hands

    def frames(scale):
        for lo, hi, _, top, sole, cx in parts:
            base = sole if abs(sole - floor) < 0.03 * tall else floor
            crop = sheet.crop((lo, 0, hi, sheet.height))
            big = crop.resize((round(crop.width * scale), round(crop.height * scale)), Image.LANCZOS)
            out = Image.new("RGB", (stand.width, stand.height + above), bg)
            out.paste(big, (round(s_cx - cx * scale), round(above + s_sole - base * scale)))
            yield out, base != sole and round((floor - sole) * scale)

    # then her face against the standing picture's (her height changes with her pose, her face doesn't): the median
    # of the figures where it's found well
    if face:
        k = stand.width / BF.FW
        tpl = stand.crop(tuple(round(v * k) for v in (380, 160, 700, 440)))
        found = []
        for out, _ in frames(scale):
            top, _, cx = _measure(_mask(out, bg))
            d, fs, _, _ = BF.locate(tpl, out, [0.84 + 0.04 * i for i in range(9)],
                                    (max(0, int(cx) - 500), max(0, top - 150), min(out.width, int(cx) + 500), top + 500))
            if d < 30:
                found.append(fs)
        if found:
            fix = sorted(found)[len(found) // 2]
            print(f"  her face {fix:.3f} of the standing picture's (from {len(found)} figures)")
            scale /= fix
    # a size measured afterwards (a dance's sheets against each other and the video: sheets/sizes.json)
    sizes = os.path.join(SHEETS, "sizes.json")
    adjust = json.load(open(sizes)).get(name, 1.0) if os.path.exists(sizes) else 1.0
    if adjust != 1.0:
        print(f"  sized by {adjust:.3f} (sizes.json)")
        scale *= adjust
    for i, (out, up) in enumerate(frames(scale)):
        dst = os.path.join(F.PICKS, f"{prefix}-{i + 1}.jpg")
        out.save(dst, quality=95)
        print(f"  {dst}" + (f"  (off the floor by {up} px)" if up else ""))
    print(f"scale {scale:.3f}")


def main():
    a = sys.argv[1:]

    def opt(flag, dflt):
        if flag in a:
            i = a.index(flag)
            v = a[i + 1]
            del a[i:i + 2]
            return v
        return dflt

    model, size, n = opt("--model", "gemini-3-pro-image"), opt("--size", "4K"), int(opt("--n", "3"))
    aspect, out = opt("--aspect", "21:9"), opt("--out", None)
    style, sheets = load()
    if a and a[0] == "--list":
        for name in a[1:] or sheets:
            print(f"== {name}  refs: {sheets[name].get('refs')}\n{prompt_of(name, sheets, style)}\n")
    elif a and a[0] == "--pick":
        pick(a[1], a[2])
    elif a and a[0] == "--cut":
        cut(a[1], a[2], int(a[3]) if len(a) > 3 else None)
    elif a and a[0] == "--sheet":
        contact(a[1], out or os.path.join(SHEETS, f"{a[1]}-contact.jpg"))
    elif a:
        run(a, n, model, size, aspect)
    else:
        print(__doc__)


if __name__ == "__main__":
    main()
