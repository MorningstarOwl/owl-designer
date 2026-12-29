#!/usr/bin/env python3
"""The small Nyx's moves, head and shoulders, in both looks (goth, and the colorful one: nyx), with Gemini.

  moves.py pictures                  the portraits the videos start and end on, with her jewelry on, from build.py's picks
  moves.py make NAME... [--again]    the pictures and videos (a name, or a start: "goth-"); no NAME lists them
  moves.py frames [NAME...]          the app's frames from them (cut out; see frames())

Everything is in ~/Desktop/Avatar-images/animation, beside the tall Nyx's moves (owl-avatar/art/gemini_motion.py, whose limit on
what it all may cost holds here too), outside git. The style (the user): colorful Nyx as cute as can be, goth Nyx mature and sultry.
"""
import concurrent.futures, json, os, shutil, sys

import numpy as np
from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "../../owl-avatar/art"))
import gemini_motion as M  # noqa: E402

FACES = os.path.expanduser("~/Desktop/Avatar-images/nyx-phone-faces")
WIDE, TALL = 1920, 1080                 # a video's picture (16:9): the square portrait in its middle, on flat green
GREEN = (0, 255, 0)


def picture(look, pose):
    return os.path.join(M.STILLS, f"{look}-small-{pose}.png")


def stage(portrait):
    im = Image.new("RGB", (WIDE, TALL), GREEN)
    p = portrait.convert("RGBA").resize((TALL, TALL), Image.LANCZOS)
    im.paste(p, ((WIDE - TALL) // 2, 0), p)
    return im


def pictures():
    """build.py's portraits at their full 1024 pixels with her jewelry on (it hangs the earring in the app)."""
    import tempfile
    ns = builder()
    with tempfile.TemporaryDirectory() as t:
        os.makedirs(os.path.join(t, "app/res/drawable-nodpi"))
        os.makedirs(os.path.join(t, "art"))
        ns["HERE"], ns["OUT"] = os.path.join(t, "art"), os.path.join(t, "app/faces")
        for look in ("goth", "nyx"):
            os.makedirs(os.path.join(ns["OUT"], look), exist_ok=True)
            big, links, save, chain = {}, [], ns["save"], ns["chain"]
            ns["save"] = lambda s, n, im: (big.__setitem__(n, im.copy()), save(s, n, im))
            ns["chain"] = lambda *a: links.append(chain(*a)) or links[0]
            ns["build"](look)
            ns["save"], ns["chain"] = save, chain
            if look == "nyx":                                    # her gold hoop, from its 560 px place
                j, k = ns["JEWEL"]["nyx"], 1024 / ns["SIDE"]
                hoop = Image.open(j["file"]).convert("RGBA")
                hoop = hoop.resize((round(hoop.width * k), round(hoop.height * k)), Image.LANCZOS)
                links = [Image.new("RGBA", (1024, 1024))]
                links[0].paste(hoop, (round((j["at"][0] - j["hook"][0]) * k), round((j["at"][1] - j["hook"][1]) * k)))
            for pose in ("rest", "chin"):
                im = big[pose].copy()
                im.alpha_composite(links[0])
                stage(im).save(picture(look, pose))
                print(picture(look, pose))


KEEPS = {
    "goth": "She is a poised, confident grown woman in her late twenties with straight black shoulder-length hair, blue eyes, dark red lipstick, a black lace high collar with a garnet "
            "brooch, a black velvet bodice, a silver ear cuff and thin silver chains at her ear. ",
    "nyx": "She is a sweet, lively young adult woman with long wavy hair in pink, white and light blue, a blue eye, a gold necklace, a gold hoop earring and a white t-shirt. ",
}
POSE = ("Edit the attached picture of this adult woman, an anime assistant character. Change ONLY her pose and expression: {} Everything else stays exactly as it is: the same face, hair, "
        "clothes and every piece of jewelry, the same drawing style, the same head-and-shoulders framing, size and position. Exactly five fingers on the hand. The background stays one flat "
        "pure green (#00FF00) with nothing in it.")
POSES = {
    "goth-ponder": "she is thinking, elegant and self-assured: the back of her loosely curled fingers rests lightly under her chin, her index finger along her jaw, head tilted slightly, "
                   "eyelids lowered halfway, a cool sidelong glance to one side, lips closed in the faintest knowing smile. No blush.",
}
SHOT = ("The video starts exactly on the first picture and ends exactly on the second. Single continuous shot, no cuts, locked camera, no zoom, the framing never changes; flat plain pure green "
        "(#00FF00) backdrop that never changes, with nothing in it. 2D anime animation, clean line art. ")
END = (" Her lips stay closed in every frame: she does not speak. Her shoulders stay at the bottom edge of the picture; her face shape, clothes, hair colours and jewelry never change. Her hair and "
       "earring follow the motion softly. No text, no symbols, no effects. Silent.")
#     name: first, last, seconds, {look: what happens}
MOVES = {
    "idle": ("rest", "rest", 6, {
        "goth": "She is at ease, quietly confident: slow breathing, one long slow blink, her gaze wanders aside for a moment and returns to the viewer as one corner of her closed mouth curls a little.",
        "nyx": "She is waiting happily: soft breathing, a quick blink, a tiny bouncy sway from side to side, a curious look aside and back to the viewer with a brighter closed-lip smile."}),
    "listen": ("rest", "rest", 4, {
        "goth": "She listens closely: her head tilts a little to one side, eyelids slightly lowered, a steady warm gaze holds the viewer, one eyebrow lifts a touch, a slow blink, a small slow nod.",
        "nyx": "She listens with bright attention: her head tilts cutely to one side, her eye wide and shining at the viewer, two tiny eager nods, a quick blink."}),
    "think-in": ("rest", "think", 3, {
        "goth": "In the first second and a half her hand rises unhurriedly and comes to rest under her chin while her eyelids lower and her gaze glides aside; then she stays so.",
        "nyx": "In the first second and a half her hand rises and one fingertip comes to rest on her chin while her eye looks up to the side; then she stays so."}),
    "think": ("think", "think", 6, {
        "goth": "She is thinking, cool and composed: her sidelong gaze travels slowly to the other side and back from under lowered lashes, one finger strokes slowly along her jaw, one slow blink.",
        "nyx": "She is thinking, adorable: her eye wanders from one upper corner to the other, her fingertip taps her chin twice, she blinks, her head tips a little the other way and back."}),
    "think-long": ("think", "think", 6, {
        "goth": "She considers it at leisure: she closes her eyes slowly, takes a calm breath, holds it a moment, then opens them halfway with one eyebrow raised and the hint of a smirk that fades again.",
        "nyx": "She concentrates in a cute way: she closes her eye, puffs one cheek with her lips pressed together, holds it for two seconds, lets it go, then looks up to the side again."}),
    "talk": ("rest", "rest", 6, {
        "goth": "Her bearing while she tells the viewer something, in an unhurried, velvety manner: a slight turn of one shoulder, a slow blink, a small graceful tilt of her head, an eyebrow that lifts. "
                "Her head stays almost still, facing the viewer; no hands. Her mouth does not move.",
        "nyx": "Her bearing while she tells the viewer something friendly: lively little sways of her shoulders, a blink, small cheerful tilts of her head. Her head stays almost still, facing the viewer; "
               "no hands. Her mouth does not move."}),
    "talk-more": ("rest", "rest", 6, {
        "goth": "Her bearing while she explains something to the viewer, calm and alluring in her certainty: she leans in a touch, tilts her head slowly to the other side, narrows her eyes a little with "
                "amusement, one slow blink, and leans back. Her head stays almost still, facing the viewer; no hands. Her mouth does not move.",
        "nyx": "Her bearing while she explains something exciting to the viewer: a little nod, her shoulders bob, she leans in a touch with a widening eye, a quick double blink, and leans back. "
               "Her head stays almost still, facing the viewer; no hands. Her mouth does not move."}),
    "idea": ("rest", "rest", 3, {
        "goth": "She has the answer: one eyebrow rises, she gives the viewer a slow, knowing wink and a closed-lip smirk, then settles.",
        "nyx": "She has the answer: her eye goes wide and sparkling, a little hop of her shoulders, a happy wink with a closed-lip smile, then she settles."}),
    "happy": ("rest", "rest", 3, {
        "goth": "She is pleased: a low, quiet chuckle with closed lips, eyes half closed, her shoulders move with it once, chin dips a little, then she looks at the viewer again.",
        "nyx": "A burst of joy: eyes squeezed shut in happy curves, shoulders up to her cheeks, a beaming closed-lip smile, a quick wiggle, then she settles."}),
}


def of(look, pose):
    if pose == "think":
        return picture("goth", "ponder") if look == "goth" else picture("nyx", "chin")
    return picture(look, pose)


def jobs():
    out = {"goth-ponder": ("still", [picture("goth", "rest")], POSE.format(POSES["goth-ponder"]), None, picture("goth", "ponder"), "16:9")}
    for look in ("goth", "nyx"):
        for m, (a, b, secs, what) in MOVES.items():
            out[f"{look}-small-{m}"] = ("video", [of(look, a), of(look, b)], SHOT + KEEPS[look] + what[look] + END, secs, os.path.join(M.VIDEO, f"{look}-small-{m}.mp4"), "16:9")
    return out


def make(names, again):
    all_ = jobs()
    if not names:
        for n, j in all_.items():
            print(n, "made" if os.path.exists(j[4]) else "to make")
        return
    pick = [n for n in all_ if any(n == x or x.endswith("-") and n.startswith(x) for x in names)]
    todo = [n for n in pick if (again or not os.path.exists(all_[n][4])) and all(os.path.exists(p) for p in all_[n][1])]
    for n in pick:
        if n not in todo:
            print(f"{n}: " + ("made already" if os.path.exists(all_[n][4]) else "waits for a picture"))
    key = M.G.api_key()
    with concurrent.futures.ThreadPoolExecutor(6) as ex:
        for r in ex.map(lambda n: M.make(key, n, all_[n]), todo):
            print(r, flush=True)
    print(f"spent so far, with the tall Nyx's: ${M.spent():.2f} of at most ${M.LIMIT:.0f}")


SIDE = 640                              # the app's frames (its stills are 560: she is drawn at up to about 780 on the S25)
OUT = os.path.join(M.HOME, "devices", "small")


def builder():
    path = os.path.join(HERE, "build.py")
    ns = {"__file__": path, "__name__": "build"}
    exec(compile(open(path).read().rsplit("\nfor s in sys.argv", 1)[0], path, "exec"), ns)
    return ns


def read(video):
    import subprocess
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", video, "-vf", "crop=720:720", "-f", "rawvideo", "-pix_fmt", "rgb24", "-"], capture_output=True, check=True).stdout
    n = 720 * 720 * 3
    return [Image.frombytes("RGB", (720, 720), raw[i:i + n]) for i in range(0, len(raw) - n + 1, n)]


def clear(im, green):
    """Off the green, wherever it shows (she wears none), and the green out of her edges; `green` is the video's."""
    a = np.asarray(im, np.float32)
    full = green[1] - max(green[0], green[2])
    alpha = 1 - np.clip((a[..., 1] - np.maximum(a[..., 0], a[..., 2]) - 22) / (full * .72), 0, 1)
    alpha[alpha < .08] = 0
    c = np.where(alpha[..., None] > 0, (a - (1 - alpha[..., None]) * green) / np.maximum(alpha[..., None], .08), 0)
    c[..., 1] = np.minimum(c[..., 1], np.maximum(c[..., 0], c[..., 2]) + 4)
    side = np.clip(np.minimum(np.arange(im.width), np.arange(im.width)[::-1]) / (im.width * .07), 0, 1)     # a hand that comes in from the side
    return Image.fromarray(np.dstack([np.clip(c, 0, 255), alpha * side * 255]).round().astype(np.uint8), "RGBA")


def follow(g, box):
    """Where her mouth is in each frame, from its place in the first one: across, down, and how far it is turned (degrees, clockwise). She keeps
    it shut in these videos, so it is found again by itself, with her nose and chin."""
    cx, cy = (box[0] + box[2]) / 2, (box[1] + box[3]) / 2
    yy, xx = (v.ravel().astype(np.float32) for v in np.mgrid[-52:46:3, -62:63:3])
    pick = lambda f, dx, dy, a: f[np.clip(np.rint(cy + dy + xx * np.sin(a) + yy * np.cos(a)).astype(int), 0, SIDE - 1),
                                  np.clip(np.rint(cx + dx + xx * np.cos(a) - yy * np.sin(a)).astype(int), 0, SIDE - 1)]
    ref, at, last = pick(g[0], 0, 0, 0), [], (0, 0, 0)
    for f in g:
        for far, step, turn in ((21, 3, 4), (3, 1, 2), (1, .5, 1)):
            n = round(far / step)
            last = min((float(np.abs(pick(f, last[0] + i * step, last[1] + k * step, np.radians(last[2] + t * turn)) - ref).mean()), last[0] + i * step, last[1] + k * step, last[2] + t * turn)
                       for i in range(-n, n + 1) for k in range(-n, n + 1) for t in (-1, 0, 1))[1:]
        at.append(last)
    at = np.pad(np.array(at, float), ((1, 1), (0, 0)), "edge")
    return (at[:-2] + 2 * at[1:-1] + at[2:]) / 4


def cut(name):
    look, move = name.split("-small-")
    b, (_, pics, _, _, video, _) = builder(), jobs()[name]
    fr = read(video)
    square = [Image.open(p).convert("RGB") for p in pics]
    square = [p.crop(((p.width - p.height) // 2, 0, (p.width + p.height) // 2, p.height)).resize((1024, 1024), Image.LANCZOS) for p in square]
    big = [f.resize((1024, 1024), Image.LANCZOS) for f in (fr[0], fr[-1])]
    e, s, x, y = b["align"](big[0], square[0])
    e2 = b["align"](big[1], square[1])
    green = np.median(np.concatenate([np.asarray(f, np.float32)[:200, :60].reshape(-1, 3) for f in fr[::12]]), 0)
    m = (1 / s, 0, 512 - 512 / s - 2 * x / s, 0, 1 / s, 512 - 512 / s - 2 * y / s)          # as build.moved(), from 720 px to SIDE
    k, j = 1024 / SIDE, 720 / 1024
    m = (m[0] * k * j, 0, m[2] * j, 0, m[4] * k * j, m[5] * j)
    fill = tuple(int(v) for v in green)
    laid = [f.transform((SIDE, SIDE), Image.AFFINE, m, Image.BICUBIC, fillcolor=fill) for f in fr]
    # its colours are a shade off: evened out by what differs on her in the first frame
    want, got = np.asarray(square[0].resize((SIDE, SIDE), Image.LANCZOS), np.float32), np.asarray(laid[0], np.float32)
    on = (got[..., 1] - np.maximum(got[..., 0], got[..., 2]) < 10) & (np.abs(got - want).sum(2) < 60)
    tint = np.clip(np.median((want - got)[on], 0), -8, 8)
    small = [np.asarray(f.resize((160, 160), Image.BILINEAR), np.float32) for f in laid]
    use = [0, len(fr) - 1]
    if move in ("think-in", "idea", "happy"):                       # it waits at both ends
        d = lambda p, q: float(np.sort(np.abs(p - q).sum(2).ravel())[-400:].mean())
        go = [i for i, f in enumerate(small) if d(f, small[0]) > 40]
        there = [i for i, f in enumerate(small) if d(f, small[-1]) > 60]
        use = [max(0, go[0] - 1) if go else 0, min(len(fr) - 1, there[-1] + 2) if there else len(fr) - 1]
    out = {"frames": use[1] - use[0] + 1}
    if move in ("talk", "talk-more"):                                              # where her mouth is, for the one that is laid over it
        at = follow([np.asarray(f.convert("L"), np.float32) for f in laid], [v * SIDE / 1024 for v in b["LIPS"][look]])
        out["head"] = [[round(float(v), 1) for v in at[:, i] * (1 if i == 2 else 560 / SIDE)] for i in (0, 1, 2)]
    d = os.path.join(OUT, look, move)
    shutil.rmtree(d, ignore_errors=True)
    os.makedirs(d)
    size, area = 0, []
    for i, f in enumerate(laid[use[0]:use[1] + 1]):
        f = Image.fromarray(np.clip(np.asarray(f, np.float32) + tint, 0, 255).round().astype(np.uint8))
        c = clear(f, green)
        area.append(int((np.asarray(c)[..., 3] > 128).sum()))
        p = os.path.join(d, f"{i + 1:04d}.webp")
        c.save(p, "WEBP", quality=75, alpha_quality=90, method=4)
        size += os.path.getsize(p)
    jumps = [i + 2 for i, (p, q) in enumerate(zip(area, area[1:])) if abs(q - p) > .03 * p]
    head = f", her mouth moves {min(out['head'][0])}..{max(out['head'][0])} across, {min(out['head'][1])}..{max(out['head'][1])} down, turns {min(out['head'][2])}..{max(out['head'][2])}" if "head" in out else ""
    return f"{look}/{move}", out, (f"{name}: {out['frames']} of {len(fr)} frames, {size / 1e6:.1f} MB, first and last {e:.1f} and {e2[0]:.1f} from their pictures"
                                   f" (the last off by {2 * (e2[2] - x):+.0f},{2 * (e2[3] - y):+.0f}){head}" + (f", outline jumps at {jumps}" if jumps else ""))


def frames(names):
    """The app's: devices/small/LOOK/MOVE/NNNN.webp, only the ones in which she moves, and LOOK/moves.json. app/build.sh takes them along."""
    todo = [n for n, j in jobs().items() if j[0] == "video" and os.path.exists(j[4]) and (not names or any(n == x or x.endswith("-") and n.startswith(x) for x in names))]
    with concurrent.futures.ProcessPoolExecutor(6) as ex:
        for f in concurrent.futures.as_completed([ex.submit(cut, n) for n in todo]):
            rel, e, says = f.result()
            print(says, flush=True)
            look, move = rel.split("/")
            path = os.path.join(OUT, look, "moves.json")
            man = json.load(open(path)) if os.path.exists(path) else {}
            man[move] = e
            with open(path, "w") as o:
                json.dump(man, o, sort_keys=True)


if __name__ == "__main__":
    a = sys.argv[1:]
    names = [x for x in a[1:] if not x.startswith("--")]
    if a[:1] == ["pictures"]:
        pictures()
    elif a[:1] == ["make"]:
        make(names, "--again" in a)
    elif a[:1] == ["frames"]:
        frames(names)
    else:
        sys.exit(__doc__)
