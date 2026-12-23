#!/usr/bin/env python3
"""The animated scenes' frames for both Nyxes, from the generated clips (~/Desktop/Avatar-images/nyx-video).

    ~/genai/venv/bin/python owl-avatar/art/clip_frames.py              every clip, both devices
    ~/genai/venv/bin/python owl-avatar/art/clip_frames.py coffee rain  those scenes
    ... --device phone|parliament    one device only;  --force   redo frames already built

Needs numpy and Pillow (the genai venv has both) and ffmpeg. The masters are only read: final/<NN-scene>/<kind>-1080x2400.mp4
(her colour, on a flat backdrop) and alpha/<NN-scene>/<kind>-1080x2400-matte.mp4 (her alpha, the backdrop removed).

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
import argparse, json, os, pathlib, subprocess, sys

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
# mattes with backdrop left in them: the sunny clips' have a band of it from the left edge to her hair (the matte's
# per-row backdrop model failed round the parasol); there, from x=0 to this, pixels the backdrop's colour are cleared
# again (alpha-clean/, made once; the masters stay as they are)
CLEAN = {"sunny": 330}

sys.path.insert(0, str(REPO / "owl-avatar"))
from owl_avatar.scenes import BY_NAME, SLEEP  # noqa: E402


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


def fit(matte, still, q=4):
    """(s, dx, dy): her in the clip (matte, the first frame) laid on her in the still (its alpha), picture =
    s * clip + (dx, dy), by the overlap (IoU) of the two silhouettes; worked out at 1/q size, coarse then fine."""
    a = np.asarray(Image.open(still).convert("RGBA").split()[-1].resize((PW // q, PH // q), Image.BILINEAR)) > 127
    m = Image.fromarray(frames_of(matte, CW // q, CH // q, count=1)[0])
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


def union_box(matte, s, dx, dy, canvas, q=4):
    """Where she ever is in the clip, laid by (s, dx, dy) and cut to canvas (w, h): (x, y, w, h), a few px spare."""
    f = frames_of(matte, CW // q, CH // q) > 40
    u = f.any(0)
    r, c = np.where(u.any(1))[0], np.where(u.any(0))[0]
    x0, x1 = c[0] * q * s + dx - 8, (c[-1] + 1) * q * s + dx + 8
    y0, y1 = r[0] * q * s + dy - 8, (r[-1] + 1) * q * s + dy + 8
    x0, y0 = max(0, int(x0)), max(0, int(y0))
    x1, y1 = min(canvas[0], int(np.ceil(x1))), min(canvas[1], int(np.ceil(y1)))
    x0 -= x0 % 2
    y0 -= y0 % 2
    return x0, y0, x1 - x0 + (x1 - x0) % 2, y1 - y0 + (y1 - y0) % 2


def cleaned(clip, matte, upto):
    """matte, with the backdrop-coloured pixels of its columns 0..upto cleared: alpha-clean/<scene>/<name>."""
    out = matte.parents[2] / "alpha-clean" / matte.parent.name / matte.name
    if out.exists() and out.stat().st_mtime >= matte.stat().st_mtime:
        return out
    out.parent.mkdir(parents=True, exist_ok=True)
    rd = lambda p, fmt: subprocess.Popen(["ffmpeg", "-v", "error", "-i", str(p), "-f", "rawvideo", "-pix_fmt", fmt, "-"],
                                         stdout=subprocess.PIPE)
    cp, mp = rd(clip, "rgb24"), rd(matte, "gray")
    enc = subprocess.Popen(["ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "gray", "-s", f"{CW}x{CH}",
                            "-r", str(SRC_FPS), "-i", "-", "-c:v", "libx264", "-qp", "0", "-pix_fmt", "yuv420p",
                            str(out)], stdin=subprocess.PIPE)
    n = 0
    while True:
        c, m = cp.stdout.read(CW * CH * 3), mp.stdout.read(CW * CH)
        if len(c) < CW * CH * 3 or len(m) < CW * CH:
            break
        c = np.frombuffer(c, np.uint8).reshape(CH, CW, 3).astype(np.int16)
        m = np.frombuffer(m, np.uint8).reshape(CH, CW).copy()
        bg = np.median(c[:, :12], axis=1)                       # the backdrop, row by row, from the left edge
        d = np.abs(c[:, :upto] - bg[:, None, :]).max(axis=2)
        m[:, :upto][d < 22] = 0
        enc.stdin.write(m.tobytes())
        n += 1
    enc.stdin.close()
    enc.wait()
    cp.wait()
    mp.wait()
    print(f"  cleaned {matte.name}: {n} frames")
    return out


def render(clip, matte, dst, s, dx, dy, canvas, box, every, trim=None):
    """The clip's frames, laid by (s, dx, dy) on a clear canvas (w, h), cut to box, every n-th: dst/NNNN.webp."""
    dst.mkdir(parents=True, exist_ok=True)
    for f in dst.glob("*.webp"):
        f.unlink()
    w, h = round(CW * s), round(CH * s)
    w, h = w + w % 2, h + h % 2
    bx, by, bw, bh = box
    pick = f"select='not(mod(n\\,{every}))'," if every > 1 else ""   # (then numbered afresh: 1 frame = 1 tick)
    graph = (f"[0:v]{pick}scale={w}:{h}:flags=lanczos,format=rgba,setpts=N/TB[c];"
             f"[1:v]{pick}scale={w}:{h}:flags=lanczos,format=gray,setpts=N/TB[a];"
             f"[c][a]alphamerge[her];"
             f"color=c=black@0.0:s={canvas[0]}x{canvas[1]}:r=1,format=rgba,setpts=N/TB[bg];"
             f"[bg][her]overlay=x={round(dx)}:y={round(dy)}:shortest=1:repeatlast=0:format=auto,"
             f"crop={bw}:{bh}:{bx}:{by}")
    cut = ["-ss", str(trim[0]), "-t", str(round(trim[1] - trim[0], 3))] if trim else []
    cmd = ["ffmpeg", "-v", "error", "-y", *cut, "-i", str(clip), *cut, "-i", str(matte), "-filter_complex", graph,
           "-fps_mode", "passthrough", "-c:v", "libwebp", "-lossless", "0", "-quality", "82",
           "-compression_level", "4", str(dst / "%04d.webp")]
    subprocess.run(cmd, check=True)
    return len(list(dst.glob("*.webp")))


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

    for d in sorted(p for p in (a.src / "final").iterdir() if p.is_dir() and "-" in p.name):
        name = scene_name(d)
        if a.scenes and name not in a.scenes:
            continue
        kinds = sorted(p.name.split("-")[0] for p in d.glob("*-1080x2400.mp4") if not p.name.startswith("old-"))
        if "loop" not in kinds:
            print(f"{name}: no loop clip, skipped")
            continue
        mloop = a.src / "alpha" / d.name / "loop-1080x2400-matte.mp4"
        if name in CLEAN:
            mloop = cleaned(d / "loop-1080x2400.mp4", mloop, CLEAN[name])
        if a.force or name not in fits:
            best = max((fit(mloop, STILLS / f"{f}.webp") + (f,) for f in stills(name)), key=lambda r: r[3])
            s, dx, dy, iou, still = best
            fits[name] = {"s": s, "dx": dx, "dy": dy, "iou": iou, "still": f"{still}.webp"}
            fits_p.parent.mkdir(parents=True, exist_ok=True)
            fits_p.write_text(json.dumps(fits, indent=1))
        f = fits[name]
        print(f"{name}: fit to {f['still']}: scale {f['s']:.3f} at ({f['dx']:.0f}, {f['dy']:.0f}), overlap {f['iou']:.2f}")
        for dev in devices:
            entry = mans[dev]["scenes"].setdefault(name, {})
            if dev == "phone":
                s, dx, dy, canvas = f["s"], f["dx"], f["dy"], (PW, PH)
            else:
                p = 480 / PARL[2]
                s, dx, dy, canvas = f["s"] * p, (f["dx"] - PARL[0]) * p, (f["dy"] - PARL[1]) * p, (480, 640)
            for kind in kinds:
                clip = d / f"{kind}-1080x2400.mp4"
                matte = a.src / "alpha" / d.name / f"{kind}-1080x2400-matte.mp4"
                if not matte.exists():
                    print(f"  {dev} {kind}: no matte, skipped")
                    continue
                if name in CLEAN:
                    matte = cleaned(clip, matte, CLEAN[name])
                dst = a.out / dev / name / kind
                if not a.force and kind in entry and dst.is_dir() and len(list(dst.glob("*.webp"))) == entry[kind]["frames"]:
                    continue
                box = union_box(matte, s, dx, dy, canvas) if dev == "phone" else (0, 0, 480, 640)
                every = SRC_FPS // FPS[dev]
                n = render(clip, matte, dst, s, dx, dy, canvas, box, every, TRIM.get((name, kind)))
                mb = sum(x.stat().st_size for x in dst.glob("*.webp")) / 1e6
                e = {"frames": n, "fps": FPS[dev], "box": list(box)}
                if kind in ("loop", "action"):         # (an action ends on its pose: back again, not a jump)
                    e["pingpong"] = seam_psnr(clip) < PINGPONG_PSNR
                entry[kind] = e
                print(f"  {dev} {kind}: {n} frames, box {box}, {mb:.1f} MB" + (" (ping-pong)" if e.get("pingpong") else ""))
                mp = a.out / dev / "manifest.json"
                mp.write_text(json.dumps(mans[dev], indent=1, sort_keys=True))


if __name__ == "__main__":
    main()
