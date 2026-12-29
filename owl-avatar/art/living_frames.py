#!/usr/bin/env python3
"""The living room Nyx's pictures from the phone's: her conversation moves, her gothic scenes, and her standing pictures.

  ~/genai/venv/bin/python owl-avatar/art/living_frames.py [moves] [scenes] [stills] [--force]      (all three without a name)

The living room's 480x640 screen is a fixed piece of the phone's 1080x1920 picture space (clip_frames.py's PARL), so nothing is cut out or
laid again here: each finished frame is cut to that piece. What fits together on the phone does so here too.

  moves    ~/Desktop/Avatar-images/animation/devices/phone -> .../devices/parliament, 24 fps as there (she only plays them while you talk with
           her, and in and out of a scene); manifest.json has each move's frames, "use" and "one_way", and her "head" in this screen's pixels
  scenes   the gothic scenes in ~/Desktop/Avatar-images/nyx-video/devices/phone -> .../parliament, 12 fps, as clip_frames.py does the others
  stills   nyx-phone/app/art-full/full-body* -> owl_avatar/assets/frames-body*: the clean faces, the thoughtful thinking and the gothic look, and
           her mouths alone ("mouths"), to ride on her head while she talks

Then: owl-avatar/tools/clips-to-parliament.sh (the first two), install.sh --to (the last).
"""
import concurrent.futures, glob, json, os, shutil, sys

import numpy as np
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.join(HERE, "..", "..")
sys.path.insert(0, HERE)
from clip_frames import PARL  # noqa: E402

HOME = os.path.expanduser("~/Desktop/Avatar-images")
MOVES, SCENES = os.path.join(HOME, "animation", "devices"), os.path.join(HOME, "nyx-video", "devices")
FULL, ASSETS = os.path.join(REPO, "nyx-phone", "app", "art-full"), os.path.join(HERE, "..", "owl_avatar", "assets")
X, Y, K = round(PARL[0]), round(PARL[1]), 480 / round(PARL[2])
SIZE = round(PARL[2]), round(PARL[2] * 640 / 480)
LROUND, LSOFT, MOUTH = 24, 6, (10, 120, 122, 174)          # the phone's Rig.java: how round and soft the place of her mouth is, and where


def piece(im, x=0, y=0):
    """The screen's piece of a picture that lies at (x, y) in the phone's space."""
    full = Image.new("RGBA", SIZE)
    full.paste(im, (x - X, y - Y))
    return full.resize((480, 640), Image.LANCZOS)


def clip(src, dst, e, step):
    tmp = dst + ".new"
    shutil.rmtree(tmp, ignore_errors=True)
    os.makedirs(tmp)
    n = 0
    for i in range(1, e["frames"] + 1, step):
        n += 1
        with Image.open(os.path.join(src, f"{i:04d}.webp")) as im:
            piece(im.convert("RGBA"), *e["box"][:2]).save(os.path.join(tmp, f"{n:04d}.webp"), quality=84, method=4)
    shutil.rmtree(dst, ignore_errors=True)
    os.rename(tmp, dst)
    return n


def stale(src, dst, n):
    return not os.path.isdir(dst) or len(os.listdir(dst)) != n or os.path.getmtime(src) > os.path.getmtime(dst)


def save(path, m):
    with open(path + ".tmp", "w") as f:
        json.dump(m, f, indent=1, sort_keys=True)
    os.replace(path + ".tmp", path)


def moves(ex, force):
    src, dst = os.path.join(MOVES, "phone"), os.path.join(MOVES, "parliament")
    man, out, jobs = json.load(open(os.path.join(src, "manifest.json"))), {}, []
    for k, e in man.items():
        a, b = os.path.join(src, k), os.path.join(dst, k)
        if force or stale(a, b, e["frames"]):
            jobs.append(ex.submit(clip, a, b, e, 1))
        o = out[k] = {"frames": e["frames"], "fps": 24}
        for x in ("use", "one_way"):
            if x in e:
                o[x] = e[x]
        if "head" in e:
            o["head"] = [[round(v * K, 1) for v in xs] for xs in e["head"]]
    for j in concurrent.futures.as_completed(jobs):
        j.result()
    save(os.path.join(dst, "manifest.json"), out)
    print(f"moves: {len(out)}, {len(jobs)} made")


def scenes(ex, force):
    src, dst = os.path.join(SCENES, "phone"), os.path.join(SCENES, "parliament")
    man, out, jobs = json.load(open(os.path.join(src, "manifest.json")))["scenes"], json.load(open(os.path.join(dst, "manifest.json"))), []
    for s, kinds in man.items():
        for k, e in kinds.items() if s.startswith("goth-") else ():
            a, b, n = os.path.join(src, s, k), os.path.join(dst, s, k), (e["frames"] + 1) // 2
            if force or stale(a, b, n):
                jobs.append(ex.submit(clip, a, b, e, 2))
            out["scenes"].setdefault(s, {})[k] = {"box": [0, 0, 480, 640], "fps": 12, "frames": n, "pingpong": e.get("pingpong", False)}
    for j in concurrent.futures.as_completed(jobs):
        j.result()
    save(os.path.join(dst, "manifest.json"), out)
    print(f"gothic scenes: {sum(s.startswith('goth-') for s in out['scenes'])}, {len(jobs)} clips made")


def mouth(face, at):
    """Her mouth alone from a face patch, with a soft edge: (picture, its place on the patch)."""
    a = np.asarray(face).astype(np.float32)
    l, t, r, b = at
    yy, xx = np.mgrid[0:a.shape[0], 0:a.shape[1]] + 0.5
    dx = np.maximum(0, np.abs(xx - (l + r) / 2) - ((r - l) / 2 - LROUND))
    dy = np.maximum(0, np.abs(yy - (t + b) / 2) - ((b - t) / 2 - LROUND))
    k = np.clip((LSOFT - (np.hypot(dx, dy) - LROUND)) / (2 * LSOFT), 0, 1)
    a[..., 3] *= k * k * (3 - 2 * k)
    return Image.fromarray(a.round().astype(np.uint8), "RGBA")


def stills():
    for d in sorted(glob.glob(os.path.join(FULL, "full-body*"))):
        outfit = os.path.basename(d)[len("full-body"):]
        m, out = json.load(open(os.path.join(d, "manifest.json"))), os.path.join(ASSETS, "frames-body" + outfit)
        os.makedirs(out, exist_ok=True)
        pic = lambda n: Image.open(os.path.join(d, n)).convert("RGBA")
        hoop, heads, files = m.get("hoop"), {}, sorted(set(m["frames"].values()))
        for f in glob.glob(os.path.join(out, "*.webp")):
            os.remove(f)
        for f in files:
            p = m["patches"][f]
            im = pic(p["base"])
            im.alpha_composite(pic(f), tuple(p["at"]))
            if hoop:
                im.alpha_composite(pic(hoop["file"]), tuple(hoop["at"]))
            piece(im).save(os.path.join(out, f), quality=90, method=6)
            hx, hy = m["heads"][p["base"]]
            heads[f] = [round((hx - X) * K), round((hy - Y) * K)]
        mouths = {}
        for i in range(1, 5):
            f = m["frames"][f"neutral-1.talk{i}"]
            c = piece(mouth(pic(f), m.get("mouth", MOUTH)), *m["patches"][f]["at"])
            box = c.getbbox()
            name = f"mouth-talk{i}.webp"
            c.crop(box).save(os.path.join(out, name), lossless=True)
            mouths[f"talk{i}"] = {"file": name, "pos": list(box[:2])}
        for v in m["fx"].values():
            shutil.copyfile(os.path.join(d, v["file"]), os.path.join(out, v["file"]))
        body = os.path.join(ASSETS, "frames-body")
        if not os.path.exists(os.path.join(out, "bg.png")):
            shutil.copyfile(os.path.join(body, "bg.png"), os.path.join(out, "bg.png"))
        save(os.path.join(out, "manifest.json"), {
            "set": "body" + outfit, "source": f"nyx-phone/app/art-full/full-body{outfit}", "size": [480, 640], "format": "webp", "cutout": True,
            "files": m["frames"], "frames": {k: [0, 0] for k in m["frames"]}, "heads": heads, "head": m["head"], "fx": m["fx"],
            "fx_nudge": m["fx_nudge"], "mouths": mouths, "chest": m.get("chest", True), "earring": bool(hoop)})
        print(f"frames-body{outfit}: {len(m['frames'])} frames, {len(files)} pictures")


def main():
    a, force = [x for x in sys.argv[1:] if not x.startswith("--")] or ["moves", "scenes", "stills"], "--force" in sys.argv
    with concurrent.futures.ProcessPoolExecutor(10) as ex:
        if "moves" in a:
            moves(ex, force)
        if "scenes" in a:
            scenes(ex, force)
    if "stills" in a:
        stills()


if __name__ == "__main__":
    main()
