"""A dance video as the reference for Nyx's dance pictures: her poses come from a real dancer's, as stick figures, so
Gemini draws what a body really does (and never a third arm). Only the stick figures go to Gemini, never the video.

Runs in a venv with mediapipe and opencv (~/nyx-dance-work/venv; pose model: pose_landmarker_heavy.task there).
Work folder W (default ~/nyx-dance-work): video/<name>.mp4, stills/ (ffmpeg -vf fps=6), poses-<name>.json.

  python art/dance_ref.py detect NAME [FPS]          stills/ -> poses-NAME.json (her 33 landmarks per still)
  python art/dance_ref.py keys NAME                  the stills where she hits a pose (her limbs stop for a moment)
  python art/dance_ref.py sheet NAME OUT S1 S2 ...   stick figures of those stills in one row (a sheet's reference)
"""
import json, os, sys

import cv2
import numpy as np

W = os.path.expanduser(os.environ.get("NYX_DANCE", "~/nyx-dance-work"))
FPS = 6

# mediapipe's landmarks: 0 nose, 2/5 eyes, 7/8 ears, 11/12 shoulders, 13/14 elbows, 15/16 wrists, 17/18 pinkies,
# 19/20 index fingers, 21/22 thumbs, 23/24 hips, 25/26 knees, 27/28 ankles, 29/30 heels, 31/32 toes (odd: her left)
LEFT, RIGHT = (255, 160, 40), (40, 70, 255)          # BGR: her left limbs blue, her right limbs orange-red... see KEY
LIMBS = [  # (a, b, her side)
    (11, 13, "L"), (13, 15, "L"), (15, 19, "L"), (15, 17, "L"), (15, 21, "L"),
    (12, 14, "R"), (14, 16, "R"), (16, 20, "R"), (16, 18, "R"), (16, 22, "R"),
    (23, 25, "L"), (25, 27, "L"), (27, 29, "L"), (29, 31, "L"), (27, 31, "L"),
    (24, 26, "R"), (26, 28, "R"), (28, 30, "R"), (30, 32, "R"), (28, 32, "R"),
]
COLOR = {"L": (230, 120, 30), "R": (40, 60, 230)}    # BGR: her left side blue, her right side red
KEY = "her RIGHT arm and leg are drawn RED, her LEFT arm and leg BLUE"


def detect(name, fps=FPS):
    import mediapipe as mp
    from mediapipe.tasks.python import BaseOptions, vision
    opts = vision.PoseLandmarkerOptions(
        base_options=BaseOptions(model_asset_path=os.path.join(W, "pose_landmarker_heavy.task")),
        running_mode=vision.RunningMode.VIDEO, num_poses=1)
    stills = sorted(f for f in os.listdir(os.path.join(W, "stills")) if f.endswith(".jpg"))
    out = []
    with vision.PoseLandmarker.create_from_options(opts) as lm:
        for i, f in enumerate(stills):
            img = cv2.imread(os.path.join(W, "stills", f))
            h, w = img.shape[:2]
            res = lm.detect_for_video(mp.Image(image_format=mp.ImageFormat.SRGB,
                                               data=cv2.cvtColor(img, cv2.COLOR_BGR2RGB)), round(i * 1000 / fps))
            pts = None
            if res.pose_landmarks:
                pts = [[p.x * w, p.y * h, p.z * w, p.visibility] for p in res.pose_landmarks[0]]
            out.append({"still": f, "t": round(i / fps, 3), "pts": pts})
    with open(os.path.join(W, f"poses-{name}.json"), "w") as f:
        json.dump(out, f)
    print(f"{sum(1 for o in out if o['pts'])}/{len(out)} stills with her pose -> poses-{name}.json")


def load(name):
    with open(os.path.join(W, f"poses-{name}.json")) as f:
        return json.load(f)


def _torso(p):
    p = np.asarray(p)
    return np.linalg.norm((p[11, :2] + p[12, :2]) / 2 - (p[23, :2] + p[24, :2]) / 2)


def keys(name, gap=3):
    """Her pose hits: the stills where her limbs (elbows, wrists, knees, ankles, against her hips) move least, at
    least gap stills apart (gap 3 at 6 fps: half a second, a beat at 120 bpm)."""
    poses = load(name)
    J = [13, 14, 15, 16, 25, 26, 27, 28]
    speed = [np.inf] * len(poses)
    for i in range(1, len(poses) - 1):
        a, b, c = poses[i - 1]["pts"], poses[i]["pts"], poses[i + 1]["pts"]
        if not (a and b and c):
            continue
        rel = lambda p: np.asarray(p)[J, :2] - (np.asarray(p)[23, :2] + np.asarray(p)[24, :2]) / 2
        speed[i] = (np.linalg.norm(rel(b) - rel(a), axis=1).sum()
                    + np.linalg.norm(rel(c) - rel(b), axis=1).sum()) / _torso(b)
    order = sorted(range(len(poses)), key=lambda i: speed[i])
    picked = []
    for i in order:
        if speed[i] == np.inf:
            break
        if all(abs(i - j) >= gap for j in picked):
            picked.append(i)
    picked.sort()
    for i in picked:
        print(f"{poses[i]['still']}  t={poses[i]['t']:6.2f}s  stillness {speed[i]:.2f}")
    return [poses[i]["still"] for i in picked]


def draw(p, img, cx, base, s):
    """One stick figure (pose p, picture pixels) on img: the middle of its width at x=cx, its lowest foot at y=base,
    scaled s."""
    p = np.asarray(p, dtype=float)
    xs = p[[0, 7, 8, 11, 12, 15, 16, 17, 18, 19, 20, 23, 24, 27, 28, 31, 32], 0]
    hip = np.array([(xs.min() + xs.max()) / 2, 0])
    low = max(p[[27, 28, 29, 30, 31, 32], 1])
    q = lambda k: (int(cx + (p[k, 0] - hip[0]) * s), int(base + (p[k, 1] - low) * s))
    th = max(4, int(0.012 * s * _torso(p) * 3))
    torso = np.array([q(11), q(12), q(24), q(23)], np.int32)
    cv2.fillPoly(img, [torso], (200, 200, 200))
    cv2.polylines(img, [torso], True, (90, 90, 90), max(2, th // 3))
    for a, b, side in LIMBS:
        cv2.line(img, q(a), q(b), COLOR[side], th if a in (11, 12, 13, 14, 23, 24, 25, 26) else max(3, th * 2 // 3),
                 cv2.LINE_AA)
    for k in (13, 14, 15, 16, 25, 26, 27, 28):
        cv2.circle(img, q(k), th // 2 + 2, (40, 40, 40), -1, cv2.LINE_AA)
    # the head: an oval round the ears and nose, a neck, and a dot on the nose (which way she looks)
    ears = (np.array(q(7)) + np.array(q(8))) / 2
    r = max(np.linalg.norm(np.array(q(7)) - np.array(q(8))) * 0.75, 0.22 * s * _torso(p))
    neck = (np.array(q(11)) + np.array(q(12))) // 2
    cv2.line(img, tuple(int(v) for v in neck), tuple(int(v) for v in ears), (90, 90, 90), th, cv2.LINE_AA)
    cv2.ellipse(img, (int(ears[0]), int(ears[1] - r * 0.15)), (int(r), int(r * 1.2)), 0, 0, 360, (200, 200, 200), -1,
                cv2.LINE_AA)
    cv2.ellipse(img, (int(ears[0]), int(ears[1] - r * 0.15)), (int(r), int(r * 1.2)), 0, 0, 360, (90, 90, 90),
                max(2, th // 3), cv2.LINE_AA)
    cv2.circle(img, q(0), max(4, th // 2), (60, 60, 60), -1, cv2.LINE_AA)
    for k in (2, 5):
        cv2.circle(img, q(k), max(3, th // 3), (60, 60, 60), -1, cv2.LINE_AA)


def sheet(name, out, stills, w=2100, h=900, size=0.62):
    """Stick figures of these stills side by side, evenly spaced, one scale for all, on white."""
    by = {o["still"]: o for o in load(name)}
    poses = [by[s]["pts"] for s in stills]
    allp = [o["pts"] for o in load(name) if o["pts"]]
    tall = np.median([max(np.asarray(p)[[27, 28], 1]) - np.asarray(p)[0, 1] for p in allp])
    s = size * h / tall
    img = np.full((h, w, 3), 255, np.uint8)
    n = len(poses)
    for i, p in enumerate(poses):
        draw(p, img, (i + 0.5) * w / n, int(0.94 * h), s)
    cv2.imwrite(out, img)
    print(f"saved {out}")


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[0] == "detect":
        detect(a[1], float(a[2]) if len(a) > 2 else FPS)
    elif a[0] == "keys":
        keys(a[1])
    elif a[0] == "sheet":
        sheet(a[1], a[2], a[3:])
