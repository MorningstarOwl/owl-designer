#!/usr/bin/env python3
"""Make the voice lab's Heart blends: a copy of Kokoro v1.0's voices.bin whose first slots hold Heart mixed with
higher voices, pushed to the phone as speech/kokoro-lab (the other files link to the v1.0 pack). The order must
match BLENDS in voice-lab.py. Kokoro voices are 510 x 256 float32 style vectors, so a blend is a weighted average."""
import os
import subprocess
from array import array
from pathlib import Path

ADB = os.environ.get("ADB", str(Path.home() / "Android/Sdk/platform-tools/adb"))
SRC = Path.home() / "models/nyx-phone/x-tts/kokoro-int8-multi-lang-v1_0/voices.bin"
DST = Path.home() / "models/nyx-phone/kokoro-lab/voices.bin"
PHONE = "/data/local/tmp/nyx/speech/kokoro-lab"
HEART = 3
SIDS = {"alpha": 37, "gongitsune": 38, "nezumi": 39, "tebukuro": 40, "xiaoyi": 48}
BLENDS = [("tebukuro", 0.5), ("tebukuro", 0.3), ("alpha", 0.5), ("gongitsune", 0.5), ("nezumi", 0.5), ("xiaoyi", 0.5)]
PER = 510 * 256

a = array("f")
a.frombytes(SRC.read_bytes())
assert len(a) == 54 * PER, "unexpected voices.bin size"
out = array("f", a)
heart = a[HEART * PER:(HEART + 1) * PER]
for slot, (name, w) in enumerate(BLENDS):
    other = a[SIDS[name] * PER:(SIDS[name] + 1) * PER]
    out[slot * PER:(slot + 1) * PER] = array("f", ((1 - w) * x + w * y for x, y in zip(heart, other)))
DST.parent.mkdir(parents=True, exist_ok=True)
DST.write_bytes(out.tobytes())
subprocess.run([ADB, "shell", f"mkdir -p {PHONE}"], check=True)
subprocess.run([ADB, "push", str(DST), f"{PHONE}/voices.bin"], check=True)
links = " ".join(f"ln -sf ../kokoro-int8-multi-lang-v1_0/{f} {f};" for f in
                 ["model.int8.onnx", "tokens.txt", "lexicon-us-en.txt", "lexicon-gb-en.txt", "espeak-ng-data", "dict"])
subprocess.run([ADB, "shell", f"cd {PHONE} && {links}"], check=True)
print("blends on the phone:", ", ".join(f"heart+{n} {int(w * 100)}%" for n, w in BLENDS))
