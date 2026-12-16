#!/usr/bin/env python3
"""In-betweens for her scenes' drawn moves (phone only): RIFE's pictures between two of a scene's pictures, where her
move is small enough for it (docs: nyx-phone/docs/dance-interpolation.md). The scenes it can do are scenes.SMOOTHABLE
(the BESTie dance, the headphones loop).

  python3 art/inbetween.py candidates [SCENE..]   every move of the scenes (default: all), made into
                                                  ~/.cache/nyx-full/inbetween/ with a ghost score each and review
                                                  sheets (review/), to choose scenes.INBETWEEN from
  python3 art/inbetween.py build                  the moves in scenes.INBETWEEN and EASE: made if not made yet,
                                                  then installed
  python3 art/inbetween.py install                only installs what's made (build_full.py scenes runs it: it
                                                  rebuilds the folder)

Installed into nyx-phone/app/art-full/full-scenes/ as scenes.inbetween(from, to, k).webp (k = 1..n, or EASE's), with their
"frames", "heads" and "shift" (in between the two pictures'), "feet", "top" and "inbetween" (name -> [from, to]: the
phone treats one like its from, for her physics) in its manifest. scenes.smoothed() puts them into the scene, each
picture's hold shared out between it and its in-betweens.

Making them needs rife-ncnn-vulkan (NYX_RIFE, default ~/.cache/nyx-rife/bin/ubuntu: TNTwise's build, any RIFE 4.x
model) and the GPU: on WiseOwl Ollama's model is unloaded while RIFE runs and loaded again after. Her transparency by
triangulation matting (unmatte): both pictures over a dark green and over a bright green, RIFE makes each in-between
on both, and where the two differ is how clear she is.

The ghost score: how much of her the in-between draws half-clear (alpha between 0.1 and 0.9) beyond what the two
pictures have, as a share of her: an arm or leg RIFE can't follow fades out and in or smears, and that's what it
counts. A move's score is its worst in-between's.
"""
import glob, json, os, re, shutil, subprocess, sys, time

from PIL import Image, ImageChops, ImageMath

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, ".."))
from owl_avatar import scenes as S  # noqa: E402

SCENES_DIR = os.path.join(HERE, "..", "..", "nyx-phone", "app", "art-full", "full-scenes")
ROOM = os.path.join(HERE, "..", "..", "nyx-phone", "app", "art-full", "settings", "living.webp")
CACHE = os.path.expanduser("~/.cache/nyx-full/inbetween")
RIFE = os.environ.get("NYX_RIFE", os.path.expanduser("~/.cache/nyx-rife/bin/ubuntu"))
MODEL = "rife-v4.26"
SNAP = 10                                      # alpha this near 0 or 255 is that (unmatte)
DARK, BRIGHT = (0, 90, 0), (0, 230, 0)         # her backdrops (unmatte): only green differs; she wears no green
OLLAMA_MODEL = "qwen4-64k"
# ROCm's older libdrm_amdgpu (/opt/amdgpu) comes first in the loader's path on WiseOwl, and Mesa's RADV fails with it:
# Vulkan then quietly runs on llvmpipe (the CPU). The system's own, and only RADV.
IB = re.compile(r"-i\d+$")                     # an in-between's name ends so (scenes.inbetween)
VK_ENV = {"LD_PRELOAD": "/usr/lib/x86_64-linux-gnu/libdrm_amdgpu.so.1",
          "VK_DRIVER_FILES": "/usr/share/vulkan/icd.d/radeon_icd.json"}


def moves(only=None):
    """Every move of the smoothable scenes (or only these): (scene, from, to, in-betweens it would get)."""
    return [(sc, a, b, n) for sc, (steps, loop) in S.SMOOTHABLE.items() if not only or sc in only
            for a, b, n in S.moves(steps, loop) if n]


def key(a, b):
    """A move's name (its in-betweens' without -i<k>): its folder in CACHE."""
    return IB.sub("", S.inbetween(a, b, 1))


def on(rgba, bg):
    g = Image.new("RGB", rgba.size, bg)
    g.paste(rgba, (0, 0), rgba)
    return g


def unmatte(dark, bright):
    """Her alone from the same picture over DARK and over BRIGHT (triangulation matting): only the backdrop differs
    between the two, so where they differ is how clear she is, a = 1 - (bright - dark) / (BRIGHT - DARK) (green only:
    the two backdrops differ only there), and her colour is what's left without the backdrop,
    f = ((dark + bright) / 2 - (1 - a) * (DARK + BRIGHT) / 2) / a. Exact for her half-clear edge pixels, whatever
    their colour (one green backdrop can't tell blue hair's edge from her)."""
    d, b = dark.split(), bright.split()
    span = float(BRIGHT[1] - DARK[1])
    a = ImageMath.lambda_eval(
        lambda e: e["convert"](e["min"](e["max"]((e["float"](e["db"]) - e["float"](e["dd"])) * (-255.0 / span)
                                                 + 255.0, 0.0), 255.0), "L"), db=b[1], dd=d[1])

    def colour(i):
        mid = (DARK[i] + BRIGHT[i]) / 2.0

        def f(e):
            af = e["float"](e["a"])
            c = (e["float"](e["x"]) + e["float"](e["y"])) * 0.5
            v = (c - (af * -1.0 + 255.0) * (mid / 255.0)) * 255.0 / e["max"](af, 1.0)
            return e["convert"](e["min"](e["max"](v, 0.0), 255.0), "L")
        return ImageMath.lambda_eval(f, x=d[i], y=b[i], a=a)
    # RIFE's two pictures differ a little by noise too: nearly solid is solid, nearly clear is clear (else a faint
    # haze around her and specks in her, and pictures half again as big)
    a = a.point(lambda v: 0 if v <= SNAP else 255 if v >= 255 - SNAP else v)
    return despill(Image.merge("RGBA", (colour(0), colour(1), colour(2), a)))


def despill(rgba):
    """No green above red or blue: where RIFE's two pictures disagree (an arm it can't follow, half-clear) the backdrop
    leaks in as green; nothing she wears is green, so her own colours stay as they are."""
    r, g, b, a = rgba.split()
    return Image.merge("RGBA", (r, ImageChops.darker(g, ImageChops.lighter(r, b)), b, a))


def half_clear(rgba):
    return sum(rgba.getchannel("A").point(lambda v: 1 if 25 < v < 230 else 0).histogram()[1:])


def solid_area(rgba):
    return sum(rgba.getchannel("A").point(lambda v: 1 if v >= 230 else 0).histogram()[1:])


class GPU:
    """The GPU for RIFE: Ollama's model unloaded while it runs (it holds nearly all of it), loaded again after."""

    def __enter__(self):
        self.had = False
        try:
            ps = subprocess.run(["ollama", "ps"], capture_output=True, text=True, timeout=20).stdout
            self.had = OLLAMA_MODEL in ps
            if self.had:
                print(f"unloading {OLLAMA_MODEL} for RIFE")
                subprocess.run(["ollama", "stop", OLLAMA_MODEL], check=False, timeout=60)
                time.sleep(3)
        except (OSError, subprocess.TimeoutExpired):
            pass
        return self

    def __exit__(self, *exc):
        if self.had:
            print(f"loading {OLLAMA_MODEL} again")
            subprocess.run(["curl", "-s", "localhost:11434/api/generate", "-d",
                            json.dumps({"model": OLLAMA_MODEL, "keep_alive": "30m"})],
                           capture_output=True, timeout=300)
        return False


def rife(a_png, b_png, t, out_png):
    r = subprocess.run([os.path.join(RIFE, "rife-ncnn-vulkan"), "-m", os.path.join(RIFE, MODEL),
                        "-0", a_png, "-1", b_png, "-s", f"{t:.4f}", "-o", out_png],
                       capture_output=True, text=True, env={**os.environ, **VK_ENV})
    if "llvmpipe" in r.stderr:
        sys.exit("RIFE ran on llvmpipe (the CPU), not the GPU: see VK_ENV")
    if r.returncode or not os.path.exists(out_png):
        sys.exit(f"RIFE failed on {a_png} {b_png}: {r.stderr[-500:]}")


def made(a, b, n):
    d = os.path.join(CACHE, key(a, b))
    if not os.path.exists(os.path.join(d, "meta.json")):
        return None
    meta = json.load(open(os.path.join(d, "meta.json")))
    if (meta.get("n") != n or meta.get("model") != MODEL
            or any(os.path.getmtime(os.path.join(SCENES_DIR, x + ".webp")) > meta["at"] for x in (a, b))):
        return None
    return meta


def make(a, b, n, tmp):
    """n in-betweens from picture a to picture b, into CACHE/key(a, b)/: i1.webp.. and meta.json (ghost score)."""
    pa, pb = (Image.open(os.path.join(SCENES_DIR, x + ".webp")).convert("RGBA") for x in (a, b))
    if pa.size != pb.size:
        sys.exit(f"{a} and {b} aren't the same size: {pa.size} {pb.size}")
    src = {}
    for bg, tag in ((DARK, "d"), (BRIGHT, "b")):
        src[tag] = [os.path.join(tmp, f"{x}{tag}.png") for x in "ab"]
        on(pa, bg).save(src[tag][0])
        on(pb, bg).save(src[tag][1])
    d = os.path.join(CACHE, key(a, b))
    shutil.rmtree(d, ignore_errors=True)
    os.makedirs(d)
    base = (half_clear(pa) + half_clear(pb)) / 2
    area = max(1, (solid_area(pa) + solid_area(pb)) / 2)
    ghosts = []
    for k in range(1, n + 1):
        out = {}
        for tag in "db":
            out[tag] = os.path.join(tmp, f"i{k}{tag}.png")
            rife(*src[tag], k / (n + 1), out[tag])
        cut = unmatte(*(Image.open(out[t]).convert("RGB") for t in "db"))
        cut.save(os.path.join(d, f"i{k}.webp"), "WEBP", quality=90, alpha_quality=100, method=4)
        ghosts.append(round(max(0, half_clear(cut) - base) / area, 4))
    meta = {"a": a, "b": b, "n": n, "model": MODEL, "at": time.time(), "ghost": ghosts}
    json.dump(meta, open(os.path.join(d, "meta.json"), "w"), indent=1)
    return meta


def review(m, room):
    """A sheet: picture a, its in-betweens, picture b, over her living room."""
    d = os.path.join(CACHE, key(m["a"], m["b"]))
    pics = [Image.open(os.path.join(SCENES_DIR, m["a"] + ".webp")).convert("RGBA")]
    pics += [Image.open(os.path.join(d, f"i{k}.webp")).convert("RGBA") for k in range(1, m["n"] + 1)]
    pics.append(Image.open(os.path.join(SCENES_DIR, m["b"] + ".webp")).convert("RGBA"))
    w, h = 270, 510
    sheet = Image.new("RGB", (w * len(pics), h))
    for i, p in enumerate(pics):
        f = room.copy()
        f.paste(p, (0, room.height - p.height), p)
        sheet.paste(f.crop((0, 300, 1080, 2340)).resize((w, h)), (w * i, 0))
    os.makedirs(os.path.join(CACHE, "review"), exist_ok=True)
    sheet.save(os.path.join(CACHE, "review", f"{max(m['ghost']):.3f}-{key(m['a'], m['b'])}.png"))


def make_all(todo):
    todo = [(a, b, n) for _, a, b, n in todo if not made(a, b, n)]
    if todo:
        tmp = os.path.join(CACHE, "tmp")
        os.makedirs(tmp, exist_ok=True)
        t0 = time.time()
        with GPU():
            for i, (a, b, n) in enumerate(todo):
                m = make(a, b, n, tmp)
                print(f"{i + 1}/{len(todo)} {a} -> {b}: {n} in-betweens, ghost {m['ghost']}", flush=True)
        shutil.rmtree(tmp, ignore_errors=True)
        print(f"made {sum(n for _, _, n in todo)} in-betweens in {time.time() - t0:.0f} s")


def candidates(only):
    todo = moves(only)
    make_all(todo)
    room = Image.open(ROOM).convert("RGB")
    rows = []
    for sc, a, b, n in todo:
        m = made(a, b, n)
        for old in glob.glob(os.path.join(CACHE, "review", f"*-{key(a, b)}.png")):
            os.remove(old)
        review(m, room)
        rows.append((max(m["ghost"]), sc, a, b, n))
    rows.sort()
    out = os.path.join(CACHE, f"ghosts-{'-'.join(only) if only else 'all'}.txt")
    with open(out, "w") as f:
        for g, sc, a, b, n in rows:
            f.write(f"{g:.4f} {sc} {a} {b} {n}\n")
    print(f"{len(rows)} moves scored: {out}, sheets in {CACHE}/review/")


def install():
    """The made in-betweens scenes.picked() uses into full-scenes and its manifest."""
    mp = os.path.join(SCENES_DIR, "manifest.json")
    man = json.load(open(mp))
    for k in ("frames", "heads", "feet", "top", "shift"):       # what an earlier install put there
        man[k] = {f: v for f, v in man[k].items() if not IB.search(f)}
    man["inbetween"] = {}
    for f in glob.glob(os.path.join(SCENES_DIR, "*-i[0-9]*.webp")):
        os.remove(f)
    import build_full as F
    count, missing = 0, []
    for _, a, b, n in moves():
        ks = S.picked(a, b, n)
        if not ks:
            continue
        m = made(a, b, n)
        if not m:
            missing.append((a, b))
            continue
        ha, hb = man["heads"].get(a), man["heads"].get(b)
        sa, sb = man["shift"].get(a, [0, 0]), man["shift"].get(b, [0, 0])
        for k in ks:
            name = S.inbetween(a, b, k)
            shutil.copy(os.path.join(CACHE, key(a, b), f"i{k}.webp"), os.path.join(SCENES_DIR, name + ".webp"))
            t = k / (n + 1)
            man["frames"][name] = [0, 0]
            man["inbetween"][name] = [a, b]
            if ha and hb:
                man["heads"][name] = [round(ha[0] + (hb[0] - ha[0]) * t), round(ha[1] + (hb[1] - ha[1]) * t)]
            sh = [round(sa[0] + (sb[0] - sa[0]) * t), round(sa[1] + (sb[1] - sa[1]) * t)]
            if sh != [0, 0]:                                     # her effects move with her head (build_full.py)
                man["shift"][name] = sh
            man["feet"][name] = F.feet(Image.open(os.path.join(SCENES_DIR, name + ".webp")).convert("RGBA"))
            if a in man["top"]:
                man["top"][name] = man["top"][a]
            count += 1
    json.dump(man, open(mp, "w"), indent=1, sort_keys=True)
    print(f"in-betweens: {count} installed"
          + (f"; not made yet (art/inbetween.py build): {missing}" if missing else ""))


def main():
    cmd = sys.argv[1] if len(sys.argv) > 1 else "build"
    if cmd == "candidates":
        candidates(sys.argv[2:])
    elif cmd == "build":
        make_all([m for m in moves() if S.picked(m[1], m[2], m[3])])
        install()
    elif cmd == "install":
        install()
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
