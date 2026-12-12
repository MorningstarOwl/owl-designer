#!/usr/bin/env python3
"""Inject each clip as heard, one turn at a time, and collect the turn lines: tests/offline/run.py OUT.jsonl CLIP.wav..."""
import json, os, subprocess, sys, time

NYX = "/home/grace/owl-designer/nyx-phone/tools/nyx"

def nyx(*a, timeout=150):
    return subprocess.run([NYX, *a], capture_output=True, text=True, timeout=timeout).stdout

def state():
    try:
        return json.loads(nyx("voice", "status"))["conductor"]["state"]
    except Exception:
        return "?"

def last_turn():
    t = json.loads(nyx("voice", "turns", "1"))
    t = t if isinstance(t, list) else t.get("turns", [])
    return t[-1] if t else {}

def health():
    try:
        return json.loads(subprocess.run(["curl", "-s", "-m", "5", f"http://{os.environ.get('NYX_HOST', '192.168.1.247')}:8370/health"],
                                         capture_output=True, text=True).stdout)
    except Exception:
        return {}

out, clips = sys.argv[1], sys.argv[2:]
with open(out, "a") as f:
    for clip in clips:
        before = last_turn().get("at", 0)
        t0 = time.time()
        nyx("voice", "inject", clip)
        woke = False
        while time.time() - t0 < 6:
            if state() != "idle":
                woke = True
                break
            time.sleep(0.2)
        if woke:
            while time.time() - t0 < 60 and state() != "idle":
                time.sleep(0.4)
            time.sleep(1.0)
        turn = last_turn()
        new = turn.get("at", 0) > before
        h = health()
        rec = {"clip": os.path.basename(clip), "woke": woke and new, "turn": turn if new else None,
               "battery_c": (h.get("battery") or {}).get("temp_c"), "thermal": h.get("thermal")}
        f.write(json.dumps(rec) + "\n")
        f.flush()
        r = (turn.get("reply") or {}) if new else {}
        print(f"{rec['clip'][:34]:34} woke={rec['woke']!s:5} heard={turn.get('text') if new else None!r} "
              f"→ {(r.get('text') or (turn.get('tts') or {}).get('spoken') or '')[:60]!r} "
              f"first_sound={turn.get('speech_end_to_first_sound_ms') if new else None}", flush=True)
        time.sleep(1.5)
