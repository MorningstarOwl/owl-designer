#!/usr/bin/env python3
"""The animated scenes' frames for both Nyxes, from the generated clips (~/Desktop/Avatar-images/nyx-video).

    ~/genai/venv/bin/python owl-avatar/art/clip_frames.py              every clip, both devices
    ~/genai/venv/bin/python owl-avatar/art/clip_frames.py coffee rain  those scenes
    ... --device phone|parliament    one device only;  --force   redo frames already built

Needs numpy, scipy and Pillow (the genai venv has them) and ffmpeg. The masters are only read:
final/<NN-scene>/<kind>-1080x2400.mp4, her on a flat backdrop. She is cut out by motion_frames.py's cut(), as her
conversation moves are (since 2026-12-28; the mattes in alpha/ used before left her dark jeans half see-through).

Where she goes. The clips were made from the scenes' pictures, but each one is framed its own way (the jumping jacks
put her at 61 % of the canvas, most at 89 %), so the frames are not used as they come: each scene's clips are laid
onto that scene's own picture. Its loop's first frame is fitted (scale and place, by the overlap of her silhouettes) to
the picture its loop starts with (scenes.py: coffee -> coffee-hold), in the phone's 1080x1920 picture space
(nyx-phone/app/art-full/full-scenes). So a clip takes over from a still without her changing size or jumping, and the
scene's effects (steam, notes, the weather) stay where they were drawn for. All of a scene's clips share its fit (an
action or a wake reaction starts from the loop's pose).

Parliament's 480x640 pictures are a fixed piece of the phone's picture space (full-scenes' manifest "map": its
waist-up frame, scaled 0.72233 and placed at 68.17, -22.86 in the phone's 480-wide space), so its frames are the same
fit, cut to that piece.

    phone        OUT/phone/<scene>/<kind>/NNNN.webp       24 fps, the picture space, cut to the box she moves in
    parliament   OUT/parliament/<scene>/<kind>/NNNN.webp  12 fps (the hub's CPU), whole 480x640 frames
    OUT/<device>/manifest.json                            per scene: per kind its frames, fps, box, and "pingpong"
                                                          (a loop or action whose ends don't meet plays forward,
                                                          then back)

Then: owl-avatar/tools/clips-to-parliament.sh, nyx-phone/tools/nyx clips push.
"""
import argparse, concurrent.futures, json, pathlib, shutil, subprocess, sys

import numpy as np
from PIL import Image

HERE = pathlib.Path(__file__).resolve().parent
REPO = HERE.parents[1]
SRC = pathlib.Path.home() / "Desktop/Avatar-images/nyx-video"
OUT = SRC / "devices"
STILLS = REPO / "nyx-phone/app/art-full/full-scenes"
CW, CH = 1080, 2400                   # the clips
PW, PH = 1080, 1920                   # the phone's picture space
SRC_FPS = 24
FPS = {"phone": 24, "parliament": 12}
K = 480 / PW
MAP = (0.72233, 68.17, -22.86)        # parliament's 480x640 frame in the phone's 480-wide space
PARL = (MAP[1] / K, MAP[2] / K, MAP[0] * 480 / K)          # its left, top and width in picture pixels
PINGPONG_PSNR = 28.0                  # a loop whose last frame is further than this from its first plays back too
# a wake reaction plays at most 4 s (scenes.CLIP_WAKE_MAX): a longer clip's part to use, seconds (from, to). The gum's
# is 10 s (blow, the bubble bursts at 5 s, gum all over her face, a sparkly clean-up): from her starting to blow to the
# gum on her face
TRIM = {("gum", "wake"): (2.3, 6.3)}

sys.path.insert(0, str(REPO / "owl-avatar"))
sys.path.insert(0, str(HERE))
from owl_avatar.scenes import BY_NAME, SLEEP  # noqa: E402
import motion_frames as X  # noqa: E402


def scene_name(d):
    return d.name.split("-", 1)[1]


def stills(name):
    """The scene's pictures, its loop's first first: a clip's first frame is fitted to the one it's most like (the
    jumping jacks' clip starts with her arms down, the loop's first picture has them up)."""
    sc = SLEEP if name == "sleep" else BY_NAME[name]
    out = []
    for f, _ in sc.loop + sc.wake + sc.action:
        if f not in out and (STILLS / f"{f}.webp").exists():
            out.append(f)
    return out


def frames_of(path, w, h, fmt="gray", count=None):
    cmd = ["ffmpeg", "-v", "error", "-i", str(path)]
    if count:
        cmd += ["-frames:v", str(count)]
    cmd += ["-vf", f"scale={w}:{h}", "-f", "rawvideo", "-pix_fmt", fmt, "-"]
    raw = subprocess.run(cmd, capture_output=True, check=True).stdout
    ch = {"gray": 1, "rgb24": 3}[fmt]
    n = len(raw) // (w * h * ch)
    a = np.frombuffer(raw[: n * w * h * ch], np.uint8)
    return a.reshape(n, h, w, ch) if ch > 1 else a.reshape(n, h, w)


def alone(rgb):
    """Her alone in a clip's frame (h x w x 3): RGBA."""
    a = np.asarray(rgb, np.float32)
    return X.cut(a, X.backdrop(a), len(a))


def fit(clip, still, q=4):
    """(s, dx, dy): her in the clip (the first frame, cut out) laid on her in the still (its alpha), picture =
    s * clip + (dx, dy), by the overlap (IoU) of the two silhouettes; worked out at 1/q size, coarse then fine."""
    a = np.asarray(Image.open(still).convert("RGBA").split()[-1].resize((PW // q, PH // q), Image.BILINEAR)) > 127
    m = Image.fromarray(alone(frames_of(clip, CW, CH, "rgb24", count=1)[0])[..., 3]).resize((CW // q, CH // q), Image.BILINEAR)
    ah, aw = a.shape
    rows, cols = np.where(a.any(1))[0], np.where(a.any(0))[0]
    a_top, a_cx = rows[0], (cols[0] + cols[-1]) / 2

    def score(s, dx, dy):
        w, h = max(1, round(CW / q * s)), max(1, round(CH / q * s))
        mm = np.asarray(m.resize((w, h), Image.BILINEAR)) > 127
        canvas = np.zeros_like(a)
        x0, y0 = round(dx), round(dy)
        sx0, sy0 = max(0, -x0), max(0, -y0)
        tx0, ty0 = max(0, x0), max(0, y0)
        cw, chh = min(w - sx0, aw - tx0), min(h - sy0, ah - ty0)
        if cw <= 0 or chh <= 0:
            return 0.0
        canvas[ty0:ty0 + chh, tx0:tx0 + cw] = mm[sy0:sy0 + chh, sx0:sx0 + cw]
        inter = np.logical_and(canvas, a).sum()
        return inter / max(1, np.logical_or(canvas, a).sum())

    def seed(s):
        w, h = round(CW / q * s), round(CH / q * s)
        mm = np.asarray(m.resize((w, h), Image.BILINEAR)) > 127
        r, c = np.where(mm.any(1))[0], np.where(mm.any(0))[0]
        return a_cx - (c[0] + c[-1]) / 2, a_top - r[0]      # her head's top and her middle on the still's

    best = (0, 1.0, 0, 0)
    for s in np.arange(0.55, 1.60, 0.03):                  # coarse: scale, with her top and middle lined up
        dx, dy = seed(s)
        for ddx in range(-12, 13, 4):
            for ddy in range(-12, 13, 4):
                v = score(s, dx + ddx, dy + ddy)
                if v > best[0]:
                    best = (v, s, dx + ddx, dy + ddy)
    _, s0, dx0, dy0 = best
    for s in np.arange(s0 - 0.03, s0 + 0.031, 0.005):      # fine
        for ddx in range(-4, 5):
            for ddy in range(-4, 5):
                v = score(s, dx0 + ddx, dy0 + ddy)
                if v > best[0]:
                    best = (v, s, dx0 + ddx, dy0 + ddy)
    iou, s, dx, dy = best
    return float(s), float(dx * q), float(dy * q), float(iou)


def seam_psnr(clip):
    f = frames_of(clip, 270, 600, "rgb24")
    d = (f[0].astype(np.float32) - f[-1].astype(np.float32)) ** 2
    mse = d.mean()
    return 99.0 if mse == 0 else float(10 * np.log10(255 ** 2 / mse))


def region(clip, s, dx, dy, trim, q=4):
    """Where she ever is in the clip, laid by (s, dx, dy) on the phone's picture: (x, y, w, h), a few px spare."""
    f = frames_of(clip, CW // q, CH // q, "rgb24")
    if trim:
        f = f[int(trim[0] * SRC_FPS):int(np.ceil(trim[1] * SRC_FPS))]
    u = np.zeros(f.shape[1:3], bool)
    for one in f:
        a = one.astype(np.float32)
        u |= np.abs(a - X.backdrop(a)[:, None]).sum(2) > X.NEAR * 1.5
    u = X.nd.binary_opening(u, iterations=1)
    r, c = np.where(u.any(1))[0], np.where(u.any(0))[0]
    x0, y0 = max(0, int(c[0] * q * s + dx - 16)), max(0, int(r[0] * q * s + dy - 16))
    x1, y1 = min(PW, int((c[-1] + 1) * q * s + dx + 17)), min(PH, int((r[-1] + 1) * q * s + dy + 17))
    x0, y0 = x0 - x0 % 2, y0 - y0 % 2
    return x0, y0, min(PW - x0, x1 - x0 + (x1 - x0) % 2), min(PH - y0, y1 - y0 + (y1 - y0) % 2)


def render(clip, dsts, s, dx, dy, trim=None):
    """The clip's frames, laid by (s, dx, dy) on the phone's picture and cut out: dsts[device]/NNNN.webp.
    -> {device: (frames, box, how much of her inside is see-through at worst)}"""
    box = x, y, w, h = region(clip, s, dx, dy, trim)
    tmp = {d: p.with_name(p.name + ".new") for d, p in dsts.items()}
    for t in tmp.values():
        shutil.rmtree(t, ignore_errors=True)
        t.mkdir(parents=True)
    cut = ["-ss", str(trim[0]), "-t", str(round(trim[1] - trim[0], 3))] if trim else []
    p = subprocess.Popen(["ffmpeg", "-v", "error", "-threads", "2", *cut, "-i", str(clip), "-f", "rawvideo", "-pix_fmt", "rgb24", "-"],
                         stdout=subprocess.PIPE)
    n = {d: 0 for d in dsts}
    i, worst = 0, 0.0
    while len(b := p.stdout.read(CW * CH * 3)) == CW * CH * 3:
        raw = np.frombuffer(b, np.uint8).reshape(CH, CW, 3)
        rows = X.backdrop(raw)                              # (the clip's own margins; then row by row on the picture)
        at = (np.arange(y, y + h) + 0.5 - dy) / s - 0.5
        bg = np.stack([np.interp(at, np.arange(CH), rows[:, k]) for k in range(3)], 1).astype(np.float32)
        im = Image.fromarray(raw).transform((w, h), Image.AFFINE, (1 / s, 0, (x - dx) / s, 0, 1 / s, (y - dy) / s), Image.BICUBIC)
        a = np.asarray(im, np.float32).copy()
        cols = (np.arange(x, x + w) + 0.5 - dx) / s
        out = (cols < 2) | (cols > CW - 2)                   # beside the clip there is only backdrop
        a[:, out] = bg[:, None]
        a[(at < 1) | (at > CH - 2)] = bg[(at < 1) | (at > CH - 2)][:, None]
        c = X.cut(a, bg, h)
        al = c[..., 3]
        inside = X.nd.binary_erosion(X.nd.binary_fill_holes(al > 40), iterations=8)
        worst = max(worst, float(((al > 5) & (al < 200) & inside).sum() / max(1, inside.sum())))
        her = Image.fromarray(c, "RGBA")
        for d in dsts:
            if i % (SRC_FPS // FPS[d]):
                continue
            n[d] += 1
            if d == "phone":
                f = her
            else:                                            # its 480x640 piece of the picture
                full = Image.new("RGBA", (round(PARL[2]), round(PARL[2] * 640 / 480)))
                full.paste(her, (x - round(PARL[0]), y - round(PARL[1])))
                f = full.resize((480, 640), Image.LANCZOS)
            f.save(tmp[d] / f"{n[d]:04d}.webp", quality=82, method=4)
        i += 1
    p.wait()
    for d, dst in dsts.items():
        shutil.rmtree(dst, ignore_errors=True)
        tmp[d].rename(dst)
    return {d: (n[d], box if d == "phone" else (0, 0, 480, 640), worst) for d in dsts}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("scenes", nargs="*")
    ap.add_argument("--device", choices=("phone", "parliament"))
    ap.add_argument("--force", action="store_true")
    ap.add_argument("--src", type=pathlib.Path, default=SRC)
    ap.add_argument("--out", type=pathlib.Path, default=OUT)
    a = ap.parse_args()
    devices = [a.device] if a.device else ["phone", "parliament"]
    mans = {}
    for dev in devices:
        mp = a.out / dev / "manifest.json"
        mans[dev] = json.loads(mp.read_text()) if mp.exists() else {"scenes": {}}
    fits_p = a.out / "fits.json"
    fits = json.loads(fits_p.read_text()) if fits_p.exists() else {}

    todo = []
    for d in sorted(p for p in (a.src / "final").iterdir() if p.is_dir() and "-" in p.name):
        name = scene_name(d)
        if a.scenes and name not in a.scenes:
            continue
        kinds = sorted(p.name.split("-")[0] for p in d.glob("*-1080x2400.mp4") if not p.name.startswith("old-"))
        if "loop" not in kinds:
            print(f"{name}: no loop clip, skipped")
            continue
        if name not in fits:                                 # (kept: a scene must not move when its frames are redone)
            best = max((fit(d / "loop-1080x2400.mp4", STILLS / f"{f}.webp") + (f,) for f in stills(name)), key=lambda r: r[3])
            s, dx, dy, iou, still = best
            fits[name] = {"s": s, "dx": dx, "dy": dy, "iou": iou, "still": f"{still}.webp"}
            fits_p.parent.mkdir(parents=True, exist_ok=True)
            fits_p.write_text(json.dumps(fits, indent=1))
        f = fits[name]
        print(f"{name}: fit to {f['still']}: scale {f['s']:.3f} at ({f['dx']:.0f}, {f['dy']:.0f}), overlap {f['iou']:.2f}")
        for kind in kinds:
            dsts = {}
            for dev in devices:
                dst, e = a.out / dev / name / kind, mans[dev]["scenes"].setdefault(name, {}).get(kind)
                if a.force or not e or not dst.is_dir() or len(list(dst.glob("*.webp"))) != e["frames"]:
                    dsts[dev] = dst
            if dsts:
                todo.append((name, kind, d / f"{kind}-1080x2400.mp4", dsts, f))
    with concurrent.futures.ProcessPoolExecutor(10) as ex:
        jobs = {ex.submit(render, clip, dsts, f["s"], f["dx"], f["dy"], TRIM.get((name, kind))): (name, kind, clip, dsts)
                for name, kind, clip, dsts, f in todo}
        for r in concurrent.futures.as_completed(jobs):
            name, kind, clip, dsts = jobs[r]
            for dev, (n, box, worst) in r.result().items():
                e = {"frames": n, "fps": FPS[dev], "box": [int(v) for v in box]}
                if kind in ("loop", "action"):         # (an action ends on its pose: back again, not a jump)
                    e["pingpong"] = seam_psnr(clip) < PINGPONG_PSNR
                mans[dev]["scenes"][name][kind] = e
                mb = sum(x.stat().st_size for x in dsts[dev].glob("*.webp")) / 1e6
                print(f"  {dev} {name}/{kind}: {n} frames, box {box}, {mb:.1f} MB, see-through at most {100 * worst:.1f} %"
                      + (" (ping-pong)" if e.get("pingpong") else ""), flush=True)
                (a.out / dev / "manifest.json").write_text(json.dumps(mans[dev], indent=1, sort_keys=True))


if __name__ == "__main__":
    main()
