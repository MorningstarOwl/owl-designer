#!/usr/bin/env python3
"""The phone's frames of her conversation moves, from the videos of gemini_motion.py.

  ~/genai/venv/bin/python owl-avatar/art/motion_frames.py [NAME...] [--force] [--check]

NAME as in gemini_motion.py (body-think, or a start: "turn-"). Frames go to ~/Desktop/Avatar-images/animation/devices/
phone/<set>/<move>/NNNN.webp (turns: turn/<scene>), 24 fps, in the 1080x1920 picture space, cut to the box she moves in,
like clip_frames.py's; manifest.json beside them says for each its frames, box, how it was laid, and what measure() finds.
Then: nyx-phone/tools/nyx moves push (into files/clips/moves).

A video comes back up to 2 % smaller than the pictures it was made from and a few pixels off, a little differently each
time, so each is laid on its own pictures again by her head and her shoes. One that can't be laid did not start from its
picture, and says so. The flat backdrop goes clear, and its colour is taken out
of her edge. What can still be wrong is printed: how far the first and last frame are from their pictures, and frames
whose outline jumps (a hole in her, or something that came loose).
"""
import concurrent.futures, json, os, shutil, subprocess, sys

import numpy as np
from PIL import Image
from scipy import ndimage as nd

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import build_full as F  # noqa: E402
import gemini_motion as M  # noqa: E402

W, H, VW, VH = 1080, 1920, 720, 1280
OUT = os.path.join(M.HOME, "devices", "phone")
CLIPS = os.path.expanduser("~/Desktop/Avatar-images/nyx-video/devices/phone")       # the scenes, with clip_frames.py's
HEAD, SHOES = (380, 160, 700, 440), (380, 1640, 720, 1860)      # pieces that find her, on the 1080x1920 pictures
NEAR, SURE, FAR = 42, 16, 100       # summed distance from the backdrop: may be it, is it, is surely her (as F.cutout)
GAP = 34                            # ... and is it, in a gap in her hair (her outlines there lie at 70 and up)
GAPS_TO = round(H * 0.46)           # backdrop seen through her hair or arms is looked for above her (dark) jeans only


def still(path):
    im = Image.open(path).convert("RGB")
    h = round(im.height * W / im.width)
    im = im.resize((W, max(h, H)), Image.LANCZOS)
    return im.crop((0, im.height - H, W, im.height))


def frames(path):
    p = subprocess.Popen(["ffmpeg", "-v", "error", "-i", path, "-f", "rawvideo", "-pix_fmt", "rgb24", "-"], stdout=subprocess.PIPE)
    while len(b := p.stdout.read(VW * VH * 3)) == VW * VH * 3:
        yield Image.frombytes("RGB", (VW, VH), b)
    p.wait()


def fit(pic, frame):
    """(s, dx, dy): frame (at 1080x1920) = s * picture + (dx, dy), by her head and her shoes."""
    big = frame.resize((W, H), Image.LANCZOS)
    at = []
    for x0, y0, x1, y1 in (HEAD, SHOES):
        d, s, x, y = F.locate(pic.crop((x0, y0, x1, y1)), big, [0.93, 0.96, 0.98, 1.0, 1.03], (x0 - 72, y0 - 72, x0 + 72, min(y0 + 72, H - (y1 - y0))), step=6)
        at.append((x + s * (x1 - x0) / 2, y + s * (y1 - y0) / 2, (x0 + x1) / 2, (y0 + y1) / 2, d))
    (ax, ay, px, py, d1), (bx, by, qx, qy, d2) = at
    s = (by - ay) / (qy - py)
    return s, ((ax - s * px) + (bx - s * qx)) / 2, ay - s * py, max(d1, d2)


def laid(frame, s, dx, dy, bg):
    k = VW / W
    return frame.transform((W, H), Image.AFFINE, (s * k, 0, dx * k, 0, s * k, dy * k), Image.BICUBIC, fillcolor=bg)


VEILS = {"turn/goth-rain", "turn/goth-snow", "turn/goth-sleep"}      # smoke or silk takes something away: black, half seen through


def grey(c):
    """What is half seen through, in patches (not her outline), without the backdrop's tint: it is all black cloth and smoke."""
    c[..., 1] = np.minimum(c[..., 1], np.maximum(c[..., 0], c[..., 2]))
    half = nd.binary_opening((c[..., 3] > 0) & (c[..., 3] < 252), iterations=3)
    half = nd.binary_dilation(half, iterations=4) & (c[..., 3] < 252)
    r, g, b = (c[..., i].astype(int) for i in range(3))
    half |= (g > r + 4) & (g >= b - 6) & (c[..., :3].max(2) < 130)             # and what is all but solid, but greenish: nothing of hers is
    low = c[..., :3].min(2, keepdims=True)
    c[..., :3] = np.where(half[..., None], low + (c[..., :3] - low) // 6, c[..., :3])
    return c


EDGE = 60                             # px of the 1080


def tidy(rgba):
    """Without the specks that came loose from the backdrop."""
    lab, n = nd.label(rgba[..., 3] > 20)
    if n > 1:
        size = nd.sum_labels(np.ones_like(lab), lab, np.arange(1, n + 1))
        rgba[~nd.binary_dilation(np.isin(lab, 1 + np.where(size > 400)[0]), iterations=2), 3] = 0
    return rgba


def cut(rgb, bg, gaps):
    """RGBA of her alone. rgb: h x w x 3 float, bg: h x 3 (the backdrop, row by row), gaps: look for it inside her down
    to this row."""
    diff = rgb - bg[:, None, :]
    dist = np.abs(diff).sum(2)
    near = nd.uniform_filter(dist, 3) < NEAR
    core = nd.binary_erosion(near, iterations=2, border_value=1)              # (a thin way in through her outline is none)
    lab, n = nd.label(core)
    edge = np.unique(np.concatenate([lab[0], lab[-1], lab[:, 0], lab[:, -1]]))
    back = np.isin(lab, edge[edge > 0])
    calm = nd.uniform_filter(dist[:gaps], 3)
    lab2, n2 = nd.label((calm < GAP) & (nd.uniform_filter(rgb[:gaps, :, 2] - rgb[:gaps, :, 0], 5) > 15))      # bluish: her black strap is not
    if n2:
        size = nd.sum_labels(np.ones_like(lab2), lab2, np.arange(1, n2 + 1))
        back[:gaps] |= np.isin(lab2, 1 + np.where(size > 40)[0])
    back = nd.binary_dilation(back, iterations=3, mask=near)
    her = ~back
    lab3, n3 = nd.label(her)                                                  # specks of noise in the backdrop
    if n3 > 1:
        size = nd.sum_labels(her, lab3, np.arange(1, n3 + 1))
        her = np.isin(lab3, 1 + np.where(size > 400)[0])
    band = her & nd.binary_dilation(~her, iterations=3)
    a = her.astype(np.float32)
    a[band] = np.clip((dist[band] - SURE) / (FAR - SURE), 0, 1)
    a[band] = np.minimum(a, nd.gaussian_filter(a, 1.0) * 1.15)[band]                                # no stair steps
    k = np.maximum(a, 0.05)[..., None]
    out = np.where(band[..., None], (rgb - (1 - k) * bg[:, None, :]) / k, rgb)
    return np.dstack([np.clip(out, 0, 255), a * 255]).round().astype(np.uint8)


def backdrop(im):
    """The backdrop's colour in each row (h x 3), from the margins; where she reaches into them, from the rows around."""
    a = np.asarray(im, np.float32)
    m = np.concatenate([a[:, 8:40], a[:, -40:-8]], 1)
    main = np.median(m.reshape(-1, 3), 0)
    good = np.abs(m - main).sum(2) < 60                                        # (it varies a little from top to bottom)
    rows = np.where(good.sum(1) >= 8)[0]
    if not len(rows):
        return np.repeat(main[None], len(a), 0)
    v = np.array([np.median(m[r][good[r]], 0) for r in rows])
    out = np.stack([np.interp(np.arange(len(a)), rows, v[:, k]) for k in range(3)], 1).astype(np.float32)
    return nd.uniform_filter1d(out, 31, axis=0, mode="nearest")


def off(rgba, pic):
    """How far a frame is from the picture it should be, on her (0..255, summed over the colours / 3)."""
    m = rgba[..., 3] > 250
    return float(np.abs(rgba[..., :3].astype(np.float32) - np.asarray(pic, np.float32))[m].mean())


def clip(rel):
    """A gothic scene's loop or action: it goes with the other scenes' clips."""
    return rel.endswith(("/loop", "/action"))


def place_of(name):
    """body-think -> body/think, turn-reading -> turn/reading, goth-reading-loop -> goth-reading/loop, goth-reading-turn -> turn/goth-reading"""
    if name.startswith("turn-"):
        return "turn/" + name[5:]
    if name.startswith("goth-") and name.endswith("-turn"):
        return "turn/" + name[:-5]
    if name.startswith("goth-") and name.endswith(("-loop", "-action")):
        return "/".join(name.rsplit("-", 1))
    return name.replace("-", "/", 1)


def build(name, job):
    _, (first, last), _, _, video = job
    rel = place_of(name)
    turn = rel.startswith("turn/")
    home = CLIPS if clip(rel) else OUT
    pics = still(first), still(last)
    fr = list(frames(video))
    s, dx, dy, d = fit(pics[1], fr[-1]) if turn else fit(pics[0], fr[0])
    bg0 = tuple(int(v) for v in np.median(backdrop(fr[0]), 0))
    green = bg0[1] > 180 and max(bg0[0], bg0[2]) < 90              # (her gothic look, whose clothes are too dark for the usual backdrop)
    bg = backdrop(laid(fr[-1] if turn else fr[0], s, dx, dy, bg0))
    # the video's colours are a shade off too: evened out by what differs on her in the frame that must match
    end = np.asarray(laid(fr[-1] if turn else fr[0], s, dx, dy, bg0), np.float32)
    want = np.asarray(pics[1] if turn else pics[0], np.float32)
    on = nd.binary_erosion(np.abs(end - bg[:, None, :]).sum(2) > FAR, iterations=4) & (np.abs(end - want).sum(2) < 60)
    tint = np.median((want - end)[on], 0) if on.sum() > 5000 else np.zeros(3)
    tint = np.clip(tint, -8, 8)
    tmp = os.path.join(home, rel + ".new")
    shutil.rmtree(tmp, ignore_errors=True)
    os.makedirs(tmp)
    cuts, ends, box, area = [], [], [W, H, 0, 0], []
    # the part of the picture she is ever in, with room around it: the rest needs no work
    ever = np.zeros((VH, VW), bool)
    for f in fr:
        v = np.asarray(f, np.float32)
        ever |= nd.uniform_filter(np.abs(v - np.asarray(bg0)).sum(2), 5) > NEAR * 1.5
    ever = nd.binary_opening(ever, iterations=2)
    r, q = np.where(ever.any(1))[0], np.where(ever.any(0))[0]
    k = W / VW
    px0, px1 = max(0, int((q[0] * k - dx) / s) - 24), min(W, int((q[-1] * k - dx) / s) + 26)
    py0, py1 = max(0, int((r[0] * k - dy) / s) - 24), min(H, int((r[-1] * k - dy) / s) + 26)
    for f in fr:
        im = laid(f, s, dx, dy, bg0)
        rgb = np.asarray(im, np.float32)[py0:py1, px0:px1]
        c = tidy(M.ungreen(rgb)) if green else cut(rgb, backdrop(im)[py0:py1], max(1, GAPS_TO - py0))
        c[..., :3] = np.clip(c[..., :3] + tint, 0, 255).round().astype(np.uint8)
        if rel in VEILS:
            c = grey(c)
        if green:                                              # what leaves the picture at its side (the cat) fades out there: no hard line
            x = np.arange(px0, px1)
            c[..., 3] = (c[..., 3] * np.clip(np.minimum(x, W - 1 - x) / EDGE, 0, 1)).round().astype(np.uint8)
        m = c[..., 3] > 40
        r, q = np.where(m.any(1))[0], np.where(m.any(0))[0]
        box = [min(box[0], px0 + q[0]), min(box[1], py0 + r[0]), max(box[2], px0 + q[-1] + 1), max(box[3], py0 + r[-1] + 1)]
        area.append(int(m.sum()))
        cuts.append((int(px0 + q[0]), int(py0 + r[0]), c[r[0]:r[-1] + 1, q[0]:q[-1] + 1].copy()))        # (only her: it all stays in memory)
        if len(cuts) in (1, len(fr)):
            ends.append(round(off(c, pics[len(cuts) > 1].crop((px0, py0, px1, py1))), 1))
    x0, y0 = max(0, box[0] - 8) // 2 * 2, max(0, box[1] - 8) // 2 * 2
    x1, y1 = min(W, (box[2] + 9) // 2 * 2), min(H, (box[3] + 9) // 2 * 2)
    for i, (x, y, c) in enumerate(cuts):
        im = Image.new("RGBA", (int(x1 - x0), int(y1 - y0)))
        im.paste(Image.fromarray(c, "RGBA"), (int(x - x0), int(y - y0)))
        im.save(os.path.join(tmp, f"{i + 1:04d}.webp"), quality=82, method=4)
    dst = os.path.join(home, rel)
    shutil.rmtree(dst, ignore_errors=True)
    os.rename(tmp, dst)
    a = np.array(area, float)
    jumps = [int(i) + 1 for i in np.where(np.abs(np.diff(a)) > 0.03 * a[:-1])[0]]
    return rel, {"frames": len(fr), "fps": 24, "box": [int(v) for v in (x0, y0, x1 - x0, y1 - y0)], "video": os.path.basename(video),
                 "laid": [round(float(v), 4) for v in (1 / s, -dx / s, -dy / s)], "fit": round(float(d), 1),
                 "off": ends, "jumps": jumps}


def _whole(rel, i, e, size, box=None):
    c = Image.new("RGBA", (W, H), (90, 90, 120, 255))
    c.alpha_composite(Image.open(os.path.join(OUT, rel, f"{i:04d}.webp")).convert("RGBA"), tuple(e["box"][:2]))
    return np.asarray(c.convert("RGB").resize(size, Image.BILINEAR, box), np.float32)


FACE = (470, 300, 660, 480)          # her cheek and nose on the standing pictures: found again in each talking frame


# where a gothic turn begins (her eyes come up) and ends (what she held is gone, her arms are down): picked by eye
USE = {"turn/goth-" + k: v for k, v in dict(coffee=[7, 70], reading=[17, 54], wine=[11, 68], tarot=[8, 66], journal=[21, 64], cat=[18, 62], music=[19, 68], rain=[17, 57],
                                            snow=[21, 55], fan=[11, 52], sleep=[7, 54]).items()}
ONE_WAY = {"turn/goth-cat"}           # not to be played backwards to get into the scene: the cat would come walking in tail first
ENDS = {"goth/listen-in": 42}         # her hand is on her hip by then; what is left is a slow tilt of her head, and the dissolve does that


def measure(rel, e):
    """What the app needs to play a move: "use", its frames from where she starts moving to where she has arrived
    (the videos wait at both ends), and for talking "head", how far her head is from the picture's in each frame, so
    the mouth rides on it."""
    n, out = e["frames"], {}
    if not rel.endswith(("/listen", "/think", "/think-long", "/idle", "/talk", "/talk-more")):
        f = [_whole(rel, i + 1, e, (135, 240)) for i in range(n)]
        d = lambda a, b: float(np.sort(np.abs(a - b).sum(2).ravel())[-600:].mean())     # the part of her that moved most
        go = [i for i in range(n) if d(f[i], f[0]) > 40]
        there = [i for i in range(n) if d(f[i], f[-1]) > 75]
        out["use"] = [max(1, go[0]) if go else 1, min(n, there[-1] + 3) if there else n]
        out["use"] = USE.get(rel, out["use"])
        if rel in ONE_WAY:
            out["one_way"] = True
        if rel in ENDS:
            out["use"][1] = min(out["use"][1], ENDS[rel])
    if rel.endswith(("/talk", "/talk-more")):
        x0, y0, x1, y1 = (v // 2 for v in FACE)
        ref, at, last = _whole(rel, 1, e, (W // 2, H // 2)).mean(2)[y0:y1, x0:x1], [], (0, 0)
        for i in range(n):
            g, best = _whole(rel, i + 1, e, (W // 2, H // 2)).mean(2), (1e9, 0, 0)
            for dy in range(last[1] - 6, last[1] + 7):
                for dx in range(last[0] - 6, last[0] + 7):
                    v = np.abs(g[y0 + dy:y1 + dy, x0 + dx:x1 + dx] - ref).mean()
                    if v < best[0]:
                        best = (v, dx, dy)
            last = best[1:]
            at.append((best[1] * 2, best[2] * 2))
        k = np.ones(5) / 5                                                   # (steadier than its 2 px steps)
        at = np.array(at, float)
        out["head"] = [[int(round(v)) for v in np.convolve(np.pad(at[:, j], 2, "edge"), k, "valid")] for j in (0, 1)]
    return rel, out


def main():
    a = sys.argv[1:]
    names, all_ = [x for x in a if not x.startswith("--")], M.jobs()
    path = os.path.join(OUT, "manifest.json")
    os.makedirs(OUT, exist_ok=True)
    man = json.load(open(path)) if os.path.exists(path) else {}
    F.BG = F.bg_of(still(M.F.pick_of("stand")))
    cpath = os.path.join(CLIPS, "manifest.json")
    clips = json.load(open(cpath))
    todo = []
    for n, j in all_.items():
        if j[0] != "video" or not os.path.exists(j[4]) or names and not any(n == x or x.endswith("-") and n.startswith(x) for x in names):
            continue
        rel = place_of(n)
        if clip(rel):
            d = os.path.join(CLIPS, rel)
            s, k = rel.split("/")
            if "--force" in a or k not in clips["scenes"].get(s, {}) or not os.path.isdir(d) or os.path.getmtime(j[4]) > os.path.getmtime(d):
                todo.append((n, j))
            continue
        d = os.path.join(OUT, rel)
        if "--force" in a or rel not in man or not os.path.isdir(d) or os.path.getmtime(j[4]) > os.path.getmtime(d):
            todo.append((n, j))
    with concurrent.futures.ProcessPoolExecutor(4) as ex:       # (each holds a whole video's frames: about 1 GB)
        for f in concurrent.futures.as_completed([ex.submit(build, n, j) for n, j in todo]):
            rel, e = f.result()
            if clip(rel):
                s, k = rel.split("/")
                clips["scenes"].setdefault(s, {})[k] = {"box": e["box"], "fps": 24, "frames": e["frames"], "pingpong": False}
                with open(cpath, "w") as o:
                    json.dump(clips, o, indent=1, sort_keys=True)
            else:
                man[rel] = e
            print(f"{rel}: {e['frames']} frames, box {e['box']}, off {e['off']}, fit {e['fit']}"
                  + (" -> does not start (a turn: end) in its picture: make it again" if max(e["fit"], min(e["off"])) > 20 else "")
                  + (f", outline jumps at {e['jumps']}" if e["jumps"] else ""), flush=True)
            with open(path, "w") as o:
                json.dump(man, o, indent=1, sort_keys=True)
        new = [r for r, e in man.items() if "use" not in e and "head" not in e and not r.endswith(("/listen", "/think", "/think-long", "/idle"))]
        for f in concurrent.futures.as_completed([ex.submit(measure, r, man[r]) for r in new]):
            rel, m = f.result()
            man[rel].update(m)
            if "use" in m:
                print(f"{rel}: moves from frame {m['use'][0]} to {m['use'][1]}")
            else:
                print(f"{rel}: her head moves {min(m['head'][0])}..{max(m['head'][0])} across, {min(m['head'][1])}..{max(m['head'][1])} down")
        with open(path, "w") as o:
            json.dump(man, o, indent=1, sort_keys=True)


if __name__ == "__main__":
    main()
