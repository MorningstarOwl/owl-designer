#!/usr/bin/env python3
"""Export owl-avatar's behaviour tables to JSON for the phone app, so both Nyxes play the same scenes the same way:
the idle scenes and the night (scenes.py), and the moods' frame sequences, flourishes, blink and timing (director.py).
Run by nyx-phone/app/build.sh; scenes.py and director.py stay the one source.

    python3 nyx-phone/tools/export-avatar.py OUT.json
"""
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "owl-avatar"))
from owl_avatar import director as D  # noqa: E402  (no pygame in director.py or scenes.py)
from owl_avatar import scenes as S  # noqa: E402


def steps(s):
    return [[f, d] for f, d in s]


def effects(e):
    return [[n, list(o)] for n, o in e]


def scene(sc):
    return {"name": sc.name, "outfit": sc.outfit, "parts": list(sc.parts), "hours": [list(h) for h in sc.hours],
            "weight": sc.weight, "weather": sc.weather, "loop": steps(sc.loop),
            "every": list(sc.every) if sc.every else None, "action": steps(sc.action), "wake": steps(sc.wake),
            "fx": effects(sc.fx), "action_fx": effects(sc.action_fx), "wake_fx": effects(sc.wake_fx),
            "tilt": sc.tilt, "variant": sc.variant, "bubble": sc.bubble}


out = {
    "timing": {"scene_after_talk": D.SCENE_AFTER_TALK, "scene_len": D.SCENE_LEN, "scene_gap": D.SCENE_GAP,
               "scene_fade": D.SCENE_FADE, "wake_max": D.WAKE_MAX, "clip_wake_max": S.CLIP_WAKE_MAX, "twirl_s": D.TWIRL_S,
               "variant_after": D.VARIANT_AFTER, "variant_chance": D.VARIANT_CHANCE, "variant_len": D.VARIANT_LEN},
    "bursts": sorted(D.BURSTS),
    "clip_draws": sorted(S.CLIP_DRAWS),
    "sequences": {k: {"steps": steps(v[0]), "loop": v[1]} for k, v in D.SEQUENCES.items()},
    "flourishes": {k: steps(v) for k, v in D.FLOURISHES.items()},
    "blink": steps(D.BLINK),
    "own_fx": sorted(D.OWN_FX),
    "parts": [list(p) for p in S.PARTS],
    "points": {"mouth": S.MOUTH, "chest": S.CHEST, "head": S.HEAD},
    "scenes": [scene(sc) for sc in S.SCENES + S.GOTH],
    "emotes": [list(e) for e in S.EMOTES + S.GOTH_EMOTES], "emote_s": S.EMOTE_S,
    "sleep": scene(S.SLEEP),
    "placeholders": S.PLACEHOLDERS,
}
Path(sys.argv[1]).write_text(json.dumps(out, indent=1))
print(f"avatar tables: {len(out['scenes'])} scenes -> {sys.argv[1]}")
