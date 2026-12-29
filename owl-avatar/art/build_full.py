#!/usr/bin/env python3
"""Nyx head to toe for the phone's tall screen: nyx-phone/app/art-full/ from the full-body picks
(~/Desktop/Avatar-images/full/picks, made with art/gemini_full.py and picked by the user).

  python3 art/build_full.py [--sheet DIR] [SET..] [--pictures PREFIX,..]   (--pictures: only those scene pictures again)

Every picture is 1080x1920 (the phone's width; the picks are 1536x2752, scaled and 15 px cut from the top).

  full-body/, full-body-<outfit>/   her conversation frames. The pose pictures (stand, cheer, puzzled; one per outfit)
                                     whole, and each expression as a small face patch laid on its pose picture: the
                                     same expressions build_body.py / build_outfits.py compose for parliament (run at
                                     full size, 1200x1600), their eyes, brows, mouth and sweat drops moved onto the
                                     full-body face (her head found by matching), feathered in, colour-matched.
  full-scenes/                       the scene pictures, whole (and the dance's in-betweens: art/inbetween.py).

Her gold hoop swings, so the pose pictures are saved without it: inside the hoop's footprint the earring-free
standing picture (picks/stand-bare.jpg, the pick with the hoop taken off by Gemini) is laid in, and the hoop itself
(art/source/jewelry/hoop.png, cut from the standing pick) goes in each set as hoop.png, with "hoop": {"file", "at"
(its top-left on the pictures), "pivot" (the top of the ring, in its pixels)}: the app hangs it there and swings it.
The poses all line up with the standing picture at her ear. An outfit in NO_HOOP keeps its pictures as they are.
Every manifest also has "heads": each picture's face centre, where the app hangs her hair, chest and earring regions
(the physics: nyx-phone Physics.java).

Each manifest carries "map": [s, tx, ty], from the waist-up 480x640 frames' space (where every effect position in
scenes.py and the director lives) to this set's 480-wide space (one picture pixel = 480/1080), so the app draws the
effects where they belong on her; the scenes' "shift" moves a frame's effects with her head when it isn't where
the standing picture has it (a squat).
"""
import glob, json, os, shutil, sys, tempfile

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageStat

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import build_body as B  # noqa: E402
import build_outfits as O  # noqa: E402

PICKS = os.path.expanduser("~/Desktop/Avatar-images/full/picks")
CACHE = os.path.expanduser("~/.cache/nyx-full")
OUT = os.path.join(HERE, "..", "..", "nyx-phone", "app", "art-full")
FW, FH = 1080, 1920
LK = 480 / FW                                   # logical units per full picture pixel
WK = 0.4                                        # logical units per waist-up (1200x1600) pixel
OUTFITS = ["bathrobe", "bikini", "nightgown", "snowcoat", "workout"]
POSE_PIC = {"body": "stand", "cheer": "cheer", "puzzled": "puzzled"}
HEAD = (540, 330)                               # her face's centre on the standing picture (the soft parts hang off it)
NO_HOOP = {"snowcoat"}                          # earmuffs over her ears
BG = None


def hoop():
    """The hoop sprite at the pictures' scale, its top-left on them, its pivot; and its footprint (L, full size)."""
    with open(os.path.join(HERE, "source", "jewelry", "hoop.json")) as f:
        meta = json.load(f)
    sp = Image.open(os.path.join(HERE, "source", "jewelry", "hoop.png")).convert("RGBA")
    k = FW / meta["pick_width"]                     # pick pixels -> picture pixels (and the top 15 cut, as in full())
    top = 15
    x, y = meta["pick_box"][0] * k, meta["pick_box"][1] * k - top
    ix, iy = int(x), int(y)
    w, h = round(sp.width * k), round(sp.height * k)
    sp = sp.resize((w, h), Image.LANCZOS)
    big = Image.new("RGBA", (w + 2, h + 2), (0, 0, 0, 0))   # the fraction of a pixel kept by drawing it 1 px off
    big.paste(sp, (0, 0))
    big = big.transform(big.size, Image.AFFINE, (1, 0, -(x - ix), 0, 1, -(y - iy)), resample=Image.BICUBIC)
    foot = Image.new("L", (FW, FH), 0)
    foot.paste(big.split()[3], (ix, iy))
    foot = foot.point(lambda v: 255 if v > 8 else 0).filter(ImageFilter.MaxFilter(7)).filter(ImageFilter.GaussianBlur(1.5))
    pivot = [round(meta["pivot"][0] * k + (x - ix), 2), round(meta["pivot"][1] * k + (y - iy), 2)]
    return big, [ix, iy], pivot, foot


def unhooped(img):
    """img (a pose picture lined up with the standing one) without the gold hoop."""
    return Image.composite(full("stand-bare"), img, hoop()[3])


def bg_of(img):
    w, h = img.size
    px = [img.getpixel((round(x * w), round(y * h))) for x, y in ((.02, .01), (.98, .01), (.02, .3), (.98, .3),
                                                                     (.03, .6), (.97, .6))]
    return tuple(sorted(c)[len(c) // 2] for c in zip(*px))


TIGHT = 16      # this close to the backdrop's colour (summed RGB) is backdrop wherever it is; up to reach, only where
                # it reaches the edge (her dark jeans' shading lies at 26..45 and must keep its colour)


def shift_bg(img, to, reach=45):
    """img's flat backdrop shifted to colour to (build_body.match_bg, sampled anywhere)."""
    bg = bg_of(img)
    if bg == to:
        return img
    diff = ImageChops.difference(img, Image.new("RGB", img.size, bg)).split()
    dist = ImageChops.add(ImageChops.add(diff[0], diff[1]), diff[2])
    near = ImageChops.lighter(edge_connected(dist.point(lambda d: 255 if d < reach else 0)),
                              dist.point(lambda d: 255 if d < TIGHT else 0))     # + the backdrop in gaps in her hair
    weight = near.filter(ImageFilter.MinFilter(3)).filter(ImageFilter.GaussianBlur(1.5))
    shifted = Image.merge("RGB", [c.point(lambda v, k=t - f: max(0, min(255, v + k)))
                                  for c, f, t in zip(img.split(), bg, to)])
    return Image.composite(shifted, img, weight)


def edge_connected(mask, bottom=True):
    """The parts of mask (255 = backdrop-coloured) that reach the picture's edge: the backdrop itself, not the dark
    shading inside her (her jeans) that happens to be near its colour. bottom=False: not from the bottom edge (a
    waist-up picture, cut through her jeans there)."""
    m = mask.copy()
    w, h = m.size
    px = m.load()
    edge = [(x, y) for x in range(w) for y in ((0, h - 1) if bottom else (0,))] + \
           [(x, y) for y in range(h) for x in (0, w - 1)]
    for xy in edge:
        if px[xy] == 255:
            ImageDraw.floodfill(m, xy, 128)
    return m.point(lambda v: 255 if v == 128 else 0)


def full(name, top=0):
    """name's pick at the phone's size: FW x FH (top: that many pixels more above, for a picture taller than the
    frame)."""
    p = glob.glob(os.path.join(PICKS, name + ".*"))
    if not p:
        raise SystemExit(f"no pick for {name} in {PICKS}")
    im = Image.open(p[0]).convert("RGB")
    h = round(im.height * FW / im.width)
    im = im.resize((FW, h), Image.LANCZOS).crop((0, h - FH - top, FW, h)) if h >= FH + top else \
        im.resize((FW, h), Image.LANCZOS)
    return shift_bg(im, BG)


# ------------------------------------------------------------------ the waist-up expressions at full size
def waist(setname):
    """{fid: file}, dir: every expression composed on her standing face at full size (1200x1600) into the cache, the
    way build_outfits.py does it (the frames that use the fists-up or hand-in-hair pose get the standing face's
    eyes and mouth: on the phone her full-body pose pictures all have the standing head). Kept while it exists."""
    name = "everyday" if setname == "body" else setname
    d = os.path.join(CACHE, "frames-body-" + name)
    man = os.path.join(d, "manifest.json")
    if not os.path.exists(man):
        saved = (B.W, B.H, O.ASSETS)
        try:
            B.W, B.H = B.CROP[2] - B.CROP[0], B.CROP[3] - B.CROP[1]
            O.ASSETS = CACHE
            src = os.path.join(B.SRC, B.BASE + ".jpg") if name == "everyday" else os.path.join(O.SRC, f"{name}-stand.jpg")
            O.build_outfit(name, src)
        finally:
            B.W, B.H, O.ASSETS = saved
    with open(man) as f:
        m = json.load(f)
    return m["files"], d


def poses(setname, fids):
    """{fid: the full-body pose picture it stands in}: the everyday set keeps its fists-up and hand-in-hair poses."""
    out = {}
    for fid in fids:
        spec = B.FRAMES.get(fid.split(".")[0], ())
        pose = next((r for r in spec[2:] if r in B.POSES), "body") if setname == "body" else "body"
        out[fid] = pose
    return out


# ------------------------------------------------------------------ finding her head
def diff(a, b):
    return sum(ImageStat.Stat(ImageChops.difference(a, b)).mean) / 3


def locate(tpl, img, s_range, region, step=8):
    """Best (score, s, x, y): tpl scaled by s, its top-left at (x, y) in img, searched coarse (1/step) then fine."""
    best = (1e9, 0, 0, 0)
    small = img.resize((img.width // step, img.height // step), Image.BILINEAR)
    x0, y0, x1, y1 = region
    for s in s_range:
        t = tpl.resize((max(1, round(tpl.width * s / step)), max(1, round(tpl.height * s / step))), Image.BILINEAR)
        for y in range(y0 // step, y1 // step):
            for x in range(x0 // step, x1 // step):
                if x + t.width > small.width or y + t.height > small.height:
                    continue
                d = diff(t, small.crop((x, y, x + t.width, y + t.height)))
                if d < best[0]:
                    best = (d, s, x * step, y * step)
    _, s0, bx, by = best
    best = (1e9, s0, bx, by)
    half = img.resize((img.width // 2, img.height // 2), Image.BILINEAR)
    for i in range(-6, 7):
        s = s0 * (1 + i / 200)
        t = tpl.resize((round(tpl.width * s / 2), round(tpl.height * s / 2)), Image.BILINEAR)
        for dy in range(-step, step + 1, 1):
            for dx in range(-step, step + 1, 1):
                x, y = (bx // 2) + dx, (by // 2) + dy
                d = diff(t, half.crop((x, y, x + t.width, y + t.height)))
                if d < best[0]:
                    best = (d, s, x * 2, y * 2)
    return best


def head_box(w):
    """Her head (hair and face) in a waist-up 1200x1600 frame: from the first row she's in, 560 px down."""
    m = ImageChops.difference(w, Image.new("RGB", w.size, bg_of(w))).convert("L").point(lambda v: 255 if v > 40 else 0)
    top = next(y for y in range(w.height) if m.crop((300, y, 900, y + 1)).getbbox())
    bb = m.crop((0, top, w.width, top + 380)).getbbox()
    return (bb[0], top, bb[2], top + 560)


def colour_shift(a, b, where, cap=10):
    """Per channel, the median of b - a over the pixels of where in which a and b are the same stuff (within 40 summed),
    capped: her skin tone on the waist-up picture moved to the full one's, never hair against background."""
    ds = [[], [], []]
    for pa, pb, w in zip(a.getdata(), b.getdata(), where.getdata()):
        if w and sum(abs(x - y) for x, y in zip(pa, pb)) < 40:
            for i in range(3):
                ds[i].append(pb[i] - pa[i])
    if len(ds[0]) < 200:
        return (0, 0, 0)
    return tuple(max(-cap, min(cap, sorted(d)[len(d) // 2])) for d in ds)


# ------------------------------------------------------------------ one frame set
def build_set(setname, sheet_dir=None):
    files, wdir = waist(setname)
    out = os.path.join(OUT, "full-body" + ("" if setname == "body" else "-" + setname))
    if os.path.isdir(out):
        shutil.rmtree(out)
    os.makedirs(out)
    pose_of_fid = poses(setname, files)
    patches, frames = {}, {}
    W = {fn: Image.open(os.path.join(wdir, fn)).convert("RGB") for fn in sorted(set(files.values()))}
    ref = W[sorted(W)[0]]
    # where the expressions differ: the face patch (eyes, brows, mouth: grown, feathered), and each frame's sweat
    # drops on their own (only their pixels: beside her head the waist-up picture's hair isn't where the full one's is)
    face_changed = Image.new("L", ref.size, 0)
    for fn, im in W.items():
        if "+drops" not in fn:
            d = ImageChops.difference(im, ref).convert("L").point(lambda v: 255 if v > 18 else 0)
            face_changed = ImageChops.lighter(face_changed, d)
    changed = face_changed.filter(ImageFilter.MinFilter(3)).filter(ImageFilter.MaxFilter(41))
    face_mask = changed.filter(ImageFilter.GaussianBlur(10))
    masks = {}
    for fn, im in W.items():
        if "+drops" not in fn:
            masks[fn] = face_mask
            continue
        d = ImageChops.difference(im, ref).convert("L").point(lambda v: 255 if v > 24 else 0)
        d = ImageChops.subtract(d.filter(ImageFilter.MinFilter(3)), changed).filter(ImageFilter.MaxFilter(5))
        masks[fn] = ImageChops.lighter(face_mask, d.filter(ImageFilter.GaussianBlur(1.5)))
    ring = ImageChops.subtract(changed.filter(ImageFilter.MaxFilter(21)), changed)
    # her head on the standing full picture
    stand_name = "stand" if setname == "body" else setname
    S = full(stand_name)
    hb = head_box(ref)
    score, s, x, y = locate(ref.crop(hb), S, [0.45 + i * 0.01 for i in range(36)], (150, 0, 900, 700))
    tx, ty = x - hb[0] * s, y - hb[1] * s                        # full = s * waist + t
    print(f"  {setname}: head matched at scale {s:.3f}, ({tx:.0f}, {ty:.0f}), difference {score:.1f}")
    face = S.crop((380, 160, 700, 440))
    heads, feet_of = {}, {}
    for pose in sorted(set(pose_of_fid.values())):
        pic = stand_name if pose == "body" else POSE_PIC[pose]
        F = S if pose == "body" else full(pic)
        if setname not in NO_HOOP:
            F = unhooped(F)
        cut = cutout(F)
        cut.save(os.path.join(out, pic + ".webp"), "WEBP", quality=90, alpha_quality=100, method=4)
        feet_of[pic + ".webp"] = feet(cut)
        dx = dy = 0
        if pose != "body":                                     # the same head, maybe a little moved
            sc, _, fx_, fy_ = locate(face, F, [1.0], (300, 80, 460, 240), step=4)
            dx, dy = fx_ - 380, fy_ - 160
            print(f"    {pose}: head moved ({dx}, {dy}) from the standing picture, difference {sc:.1f}")
        heads[pic + ".webp"] = [HEAD[0] + dx, HEAD[1] + dy]
        aff = (1 / s, 0, -(tx + dx) / s, 0, 1 / s, -(ty + dy) / s)    # full point -> waist point
        union = Image.new("L", ref.size, 0)
        for fn in {fn for fid, fn in files.items() if pose_of_fid[fid] == pose}:
            union = ImageChops.lighter(union, masks[fn])
        fu = union.transform((FW, FH), Image.AFFINE, aff, resample=Image.BILINEAR, fillcolor=0)
        box = fu.point(lambda v: 255 if v > 2 else 0).getbbox()
        box = (box[0] - 2, box[1] - 2, box[2] + 2, box[3] + 2)
        fring = ring.transform((FW, FH), Image.AFFINE, aff, resample=Image.NEAREST, fillcolor=0)
        for fn in sorted({fn for fid, fn in files.items() if pose_of_fid[fid] == pose}):
            im = W[fn]
            placed = im.transform((FW, FH), Image.AFFINE, aff, resample=Image.BICUBIC, fillcolor=BG)
            k = colour_shift(placed, F, fring)
            placed = Image.merge("RGB", [c.point(lambda v, k=k: max(0, min(255, round(v + k))))
                                         for c, k in zip(placed.split(), k)])
            fm = masks[fn].transform((FW, FH), Image.AFFINE, aff, resample=Image.BILINEAR, fillcolor=0)
            pname = ("" if pose == "body" else pose + "-") + fn.rsplit(".", 1)[0] + ".webp"
            pc = Image.composite(placed, F, fm).crop(box)
            pcut = Image.composite(cutout(pc), cut.crop(box), fm.crop(box))   # its own edge where the face changed
            pcut.save(os.path.join(out, pname), "WEBP", quality=90, alpha_quality=100, method=4)
            patches[pname] = {"base": pic + ".webp", "at": [box[0], box[1]]}
    bases = {p["base"] for p in patches.values()}
    for fid, fn in files.items():
        pose = pose_of_fid[fid]
        frames[fid] = ("" if pose == "body" else pose + "-") + fn.rsplit(".", 1)[0] + ".webp"
    # effects: the waist-up set's own think bubbles etc. stay in its 480x640 space, drawn through the map
    lmap = [round(s * WK ** -1 * LK, 5), round(tx * LK, 2), round(ty * LK, 2)]   # waist logical -> full logical
    src = os.path.join(HERE, "..", "owl_avatar", "assets", "frames-body" + ("" if setname == "body" else "-" + setname))
    with open(os.path.join(src, "manifest.json")) as f:
        wm = json.load(f)
    for k, v in wm.get("fx", {}).items():
        shutil.copy(os.path.join(src, v["file"]), os.path.join(out, v["file"]))
    if setname not in NO_HOOP:
        sp, at, pivot, _ = hoop()
        sp.save(os.path.join(out, "hoop.png"))
    man = {"set": setname, "full": True, "size": [FW, FH], "frames": frames, "patches": patches,
           "hoop": {"file": "hoop.png", "at": at, "pivot": pivot} if setname not in NO_HOOP else None,
           "heads": heads,
           "bases": sorted({p["base"] for p in patches.values()}), "map": lmap, "fx": wm.get("fx", {}),
           "fx_nudge": wm.get("fx_nudge", {}), "head": wm.get("head"), "bg": list(BG), "format": "webp",
           "feet": feet_of}
    with open(os.path.join(out, "manifest.json"), "w") as f:
        json.dump(man, f, indent=1, sort_keys=True)
    print(f"{os.path.basename(out)}: {len(frames)} frames, {len(patches)} patches on {len(bases)} pictures, map {lmap}")
    if sheet_dir:
        sheet(out, man, os.path.join(sheet_dir, os.path.basename(out) + ".jpg"))


def frame_image(d, man, fid):
    p = man["patches"][man["frames"][fid]]
    im = Image.open(os.path.join(d, p["base"])).convert("RGB")
    im.paste(Image.open(os.path.join(d, man["frames"][fid])), tuple(p["at"]))
    return im


def sheet(d, man, path):
    from PIL import ImageFont
    font = ImageFont.load_default(size=18)
    ids = sorted(f for f in man["frames"] if "." not in f)
    cols, tw, th = 10, 200, 260
    im = Image.new("RGB", (cols * tw, ((len(ids) + cols - 1) // cols) * (th + 24)), "white")
    dr = ImageDraw.Draw(im)
    for i, fid in enumerate(ids):
        fr = frame_image(d, man, fid)
        p = man["patches"][man["frames"][fid]]
        cx = p["at"][0] + 150
        head = fr.crop((cx - 200, 60, cx + 200, 580)).resize((tw, th), Image.LANCZOS)
        x, y = (i % cols) * tw, (i // cols) * (th + 24)
        im.paste(head, (x, y))
        dr.text((x + 4, y + th + 2), fid, fill=(0, 0, 0), font=font)
    im.save(path, quality=88)
    print(path)


# ------------------------------------------------------------------ scenes
def build_scenes(pictures=None):
    """full-scenes from the picks; pictures (name prefixes): only those again, the rest as they are."""
    sys.path.insert(0, os.path.join(HERE, ".."))
    from owl_avatar.scenes import SCENES, SLEEP
    out = os.path.join(OUT, "full-scenes")
    if pictures:
        with open(os.path.join(out, "manifest.json")) as f:
            old = json.load(f)
    elif os.path.isdir(out):
        shutil.rmtree(out)
    os.makedirs(out, exist_ok=True)
    stand = full("stand")
    face = stand.crop((380, 160, 700, 440))                   # her face and the hair around it on the standing picture
    import inbetween as IB                                    # the dance's in-betweens: made from these, put in after
    names = sorted({f for sc in SCENES + [SLEEP] for f in sc.frames if not IB.IB.search(f)})
    frames, shift, missing, heads, feet_of = {}, {}, [], {}, {}
    tops = {}
    if pictures:                                             # the others' entries as they were
        keep_ = [n for n in old["frames"] if not IB.IB.search(n) and not n.startswith(tuple(pictures))]
        frames, shift, heads, feet_of, tops = ({n: old[k][n] for n in keep_ if n in old[k]}
                                               for k in ("frames", "shift", "heads", "feet", "top"))
        names = [n for n in names if n.startswith(tuple(pictures))]
    for n in names:
        if not glob.glob(os.path.join(PICKS, n + ".*")):
            missing.append(n)
            continue
        top = TOP if n.startswith(SOLID) else 0
        im = full(n, top)
        if top:
            tops[n] = top
        score, s, x, y = locate(face, im, [0.97, 1.0, 1.03], (180, top, 900, 700 + top))
        # backdrop trapped in her hair: looked for down to her chest (a dancing picture's jeans can be anywhere below,
        # and their seams are the backdrop's colour too)
        to = y + 520 if top and score < 40 else top + round(FH * 0.46)
        cut = cutout(im, keep=n.startswith(SOLID + KEEP) or None, pockets_to=to)
        cut.save(os.path.join(out, n + ".webp"), "WEBP", quality=90, alpha_quality=100, method=4)
        feet_of[n] = feet(cut)
        frames[n] = [0, 0]
        dx, dy = round((x - 380) * LK), round((y - top - 160) * LK)
        if score < 40 and (abs(dx) > 3 or abs(dy) > 3):
            shift[n] = [dx, dy]
        # (a taller picture's heads and feet in its own pixels)
        heads[n] = [HEAD[0] + x - 380, HEAD[1] + y - 160] if score < 40 else [HEAD[0], HEAD[1] + top]
    with open(os.path.join(OUT, "full-body", "manifest.json")) as f:
        lmap = json.load(f)["map"]
    man = {"set": "scenes", "full": True, "size": [FW, FH], "frames": frames, "shift": shift, "map": lmap, "heads": heads,
           "format": "webp", "feet": feet_of, "top": tops}
    with open(os.path.join(out, "manifest.json"), "w") as f:
        json.dump(man, f, indent=1, sort_keys=True)
    print(f"full-scenes: {len(frames)} pictures; effects shifted for {shift}; still to draw: {missing or 'none'}")
    IB.install()


EDGE_D = 110    # summed-RGB distance from the backdrop of her dark outline: an edge pixel this far is wholly her


def pockets(dist, back, to, near=30, least=25):
    """The backdrop trapped between strands of her hair: enclosed patches (not in back) within near of its colour,
    of least pixels or more, above y=to (her dark jeans' highlights are that colour too: below her hair, left be).
    The backdrop is a shade bluer in there than elsewhere, so the TIGHT rule misses them."""
    cand = ImageChops.multiply(dist.point(lambda d: 255 if d < near else 0), ImageChops.invert(back))
    cand = cand.crop((0, 0, cand.width, to))
    out = Image.new("L", dist.size, 0)
    bb = cand.getbbox()
    if not bb:
        return out
    px = cand.load()
    for y in range(bb[1], bb[3]):
        for x in range(bb[0], bb[2]):
            if px[x, y] == 255:
                ImageDraw.floodfill(cand, (x, y), 100)               # this patch: 100
                one = cand.point(lambda v: 255 if v == 100 else 0)
                n = one.histogram()[255]
                if n >= least:
                    out.paste(255, (0, 0), one)
                cand.paste(50, (0, 0), one)                        # done: 50
    return out


SOLID = ("bestie-",)     # pictures cut from a sheet whose shading can match the backdrop: see solid()
KEEP = ("phones-",)      # and others whose jeans' shading can (phones-4's kicked leg went see-through): solid() too
TOP = 480                # and taller than the frame by this (their hands raised high): the phone draws them higher


def solid(dist, far=20, close=15):
    """Her whole silhouette (255) on a picture: what's far from the backdrop, its gaps closed (close px), its holes
    filled. For pictures whose shading (blue-grey jeans) comes as near the backdrop as the edge flood's reach, where a
    gap in her outline lets the flood into her: the flood stays outside this (an enclosed hole of exact backdrop
    colour, between an arm and her side, still goes clear by the TIGHT rule)."""
    # (the backdrop's speckle filtered out first: it is then within ~10 of its colour, her greyest jeans ~30)
    m = dist.filter(ImageFilter.MedianFilter(5)).point(lambda d: 255 if d > far else 0)
    m = m.filter(ImageFilter.MaxFilter(close)).filter(ImageFilter.MinFilter(close))
    w, h = m.size
    pad = Image.new("L", (w + 2, h + 2), 0)
    pad.paste(m, (1, 1))
    ImageDraw.floodfill(pad, (0, 0), 128)
    return pad.crop((1, 1, w + 1, h + 1)).point(lambda v: 0 if v == 128 else 255)


def cutout(img, bg=None, bottom=True, pockets_to=None, keep=None):
    """img (RGB, on the flat backdrop bg) as RGBA: her alone, for a painted setting behind her. The backdrop (joined to
    the edge, or near-exactly its colour in gaps in her hair: as in shift_bg) goes clear; the pixels at her edge, half
    outline half backdrop, go part clear by how far they are from the backdrop, with the backdrop's colour taken out
    of them (so no slate fringe on a bright setting). pockets_to: how far down to look for backdrop trapped in her
    hair (pockets()); by default a full-length picture's 46%, above her jeans. keep: her silhouette (solid(); True:
    found here), which the edge flood never enters."""
    bg = bg or BG
    diff = ImageChops.difference(img, Image.new("RGB", img.size, bg)).split()
    dist = ImageChops.add(ImageChops.add(diff[0], diff[1]), diff[2])
    near = dist.point(lambda d: 255 if d < 45 else 0)
    if keep is True:
        keep = solid(dist)
    if keep is not None:
        near = ImageChops.subtract(near, keep)
    back = ImageChops.lighter(edge_connected(near, bottom),
                              dist.point(lambda d: 255 if d < TIGHT else 0))
    back = ImageChops.lighter(back, pockets(dist, back, pockets_to or round(img.height * 0.46)))
    band = ImageChops.subtract(back.filter(ImageFilter.MaxFilter(5)), back)          # her edge, 2 px in
    ramp = dist.point(lambda d: max(0, min(255, round(255 * (d - TIGHT) / (EDGE_D - TIGHT)))))
    noise = dist.point(lambda d: 255 if d < 32 else 0)                 # the backdrop's JPEG speckle: clear too
    ramp = Image.composite(Image.new("L", img.size, 0), ramp, ImageChops.multiply(back, noise))
    alpha = Image.composite(ramp, Image.new("L", img.size, 255), ImageChops.lighter(back, band))
    # take the backdrop out of the part-clear pixels: c = a f + (1 - a) bg  ->  f = (c - (1 - a) bg) / a
    w, h = img.size
    a_px, c_px = alpha.load(), img.load()
    out = img.copy()
    o_px = out.load()
    bbox = ImageChops.lighter(back, band).getbbox()
    if bbox:
        mask = ImageChops.lighter(back, band).load()
        for y in range(bbox[1], bbox[3]):
            for x in range(bbox[0], bbox[2]):
                a = a_px[x, y]
                if 0 < a < 255 and mask[x, y]:
                    k = a / 255
                    c = c_px[x, y]
                    o_px[x, y] = tuple(max(0, min(255, round((c[i] - (1 - k) * bg[i]) / k))) for i in range(3))
    out.putalpha(alpha)
    return out


def feet(rgba):
    """Her feet that touch the floor on a cutout, flat: [x0, x1, y, x0, x1, y...] (picture pixels), each the columns
    of one foot and its sole's lowest point. Each column's lowest pixel of her: a run of columns whose lowest pixel is
    near the bottom of her is a foot on the floor (a foot held up, its lowest pixel higher, isn't). Her shadows hug
    these."""
    a = rgba.getchannel("A").point(lambda v: 255 if v > 128 else 0)
    bb = a.getbbox()
    if not bb:
        return None
    y1 = bb[3]
    reach = 70
    px = a.load()
    low = []
    for x in range(bb[0], bb[2]):
        y = y1 - 1
        while y >= y1 - reach and not px[x, y]:
            y -= 1
        low.append(y if y >= y1 - reach else None)
    out, run = [], []
    for i, y in enumerate(low + [None]):
        if y is not None:
            run.append((bb[0] + i, y))
            continue
        if len(run) >= 18:
            out += [run[0][0], run[-1][0] + 1, max(v for _, v in run) + 1]
        run = []
    return out or [bb[0], bb[2], y1]


# ------------------------------------------------------------------ settings (the places behind her)
SETTINGS_HOME = os.path.expanduser("~/Desktop/Avatar-images/settings/picks")
SW, SH = 1080, 2340             # the phone's screen: a setting covers it all (she stands on its floor)
# where each setting's ground starts (its far edge, y on the 1080x2340 picture), and what it is: the weather lands on it
SETTINGS = {"room": (1480, "floor"), "bedroom": (1480, "floor"), "rain": (1250, "wet"), "snow": (1250, "snow"),
            "beach": (1500, "sand"), "kitchen": (1820, "floor"), "living": (1700, "floor"), "gym": (1580, "floor"),
            "kitchen-night": (1820, "floor"), "living-night": (1700, "floor")}


PARL = os.path.join(HERE, "..", "owl_avatar", "assets", "settings")
PARL_VIEW = (150, 370, 933, 1415)     # parliament's waist-up screen within the phone's (her face matched on both)


def build_settings():
    """The settings for the phone (the whole screen, 1080x2340, with its ground) and for parliament (its waist-up view
    of the same place, 480x640)."""
    out = os.path.join(OUT, "settings")
    for d in (out, PARL):
        if os.path.isdir(d):
            shutil.rmtree(d)
        os.makedirs(d)
    man, parl = {}, {}
    for name, (far, ground) in SETTINGS.items():
        p = glob.glob(os.path.join(SETTINGS_HOME, name + ".*"))
        if not p:
            print(f"settings: no pick for {name}")
            continue
        im = Image.open(p[0]).convert("RGB")
        k = max(SW / im.width, SH / im.height)
        im = im.resize((round(im.width * k), round(im.height * k)), Image.LANCZOS)
        x, y = (im.width - SW) // 2, (im.height - SH) // 2
        im = im.crop((x, y, x + SW, y + SH))
        im.save(os.path.join(out, name + ".webp"), "WEBP", quality=88, method=4)
        man[name] = {"file": name + ".webp", "far": far, "ground": ground}
        im.crop(PARL_VIEW).resize((480, 640), Image.LANCZOS).save(os.path.join(PARL, name + ".jpg"), quality=90)
        # its ground's far edge on parliament's screen (the weather lands on it; it is all behind her there)
        parl[name] = {"file": name + ".jpg", "ground": ground,
                      "far": round((far - PARL_VIEW[1]) * 640 / (PARL_VIEW[3] - PARL_VIEW[1]))}
    for d, m in ((out, man), (PARL, parl)):
        with open(os.path.join(d, "manifest.json"), "w") as f:
            json.dump(m, f, indent=1, sort_keys=True)
    print(f"settings: {sorted(man)}")


def main():
    global BG
    a = sys.argv[1:]
    sheet_dir = a[a.index("--sheet") + 1] if "--sheet" in a else None
    pictures = a[a.index("--pictures") + 1].split(",") if "--pictures" in a else None
    only = [x for x in a if not x.startswith("--") and x not in (sheet_dir, ",".join(pictures or []))]
    BG = B.bg_color(Image.open(os.path.join(B.SRC, B.BASE + ".jpg")).convert("RGB"))
    os.makedirs(OUT, exist_ok=True)
    for s in only or ["body"] + OUTFITS + ["scenes", "settings"]:
        if s == "settings":
            build_settings()
        elif s == "scenes":
            build_scenes(pictures)
        else:
            build_set(s, sheet_dir)
            import faces                                     # her expressions, clean, over the ones made here
            faces.F = sys.modules[__name__]
            faces.install(s)


if __name__ == "__main__":
    main()
