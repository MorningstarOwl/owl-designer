"""Measure the room layer against the old path, on the same utterances, in the living room.

Every command is "turn off ..." (the lights are already off) or a question, so nothing in the house changes.
"""
import json
import statistics
import sys
import time
import urllib.request

TOK = sys.argv[1]
OUT = sys.argv[2] if len(sys.argv) > 2 else "/tmp/room-layer-measure.md"
HA = "http://192.168.1.172:8123"
DEV = "f68f1436f4c3a404b5e4705c91ca6fee"

TEXTS = [
    "turn off the lights",
    "turn off the main lights",
    "turn the lights off",
    "can you turn off the lights please",
    "shut off the accent light",
    "turn off the lights in the kitchen",
    "what's the temperature in here?",
    "is the living room lamp on?",
]


def say(agent, text):
    body = {"text": text, "agent_id": agent, "language": "en", "device_id": DEV}
    req = urllib.request.Request(
        HA + "/api/conversation/process", data=json.dumps(body).encode(),
        headers={"Authorization": f"Bearer {TOK}", "Content-Type": "application/json"}, method="POST")
    t0 = time.monotonic()
    with urllib.request.urlopen(req, timeout=120) as r:
        d = json.loads(r.read())
    return (time.monotonic() - t0) * 1000, d["response"]["speech"]["plain"]["speech"]


rows = []
for agent, label in (("conversation.owl_router_living_room", "room layer"),
                     ("conversation.hermes_living_room", "Hermes direct")):
    for text in TEXTS:
        ms, speech = say(agent, text)
        rows.append((label, text, ms, speech))
        print(f"{label:<14} {text:<36} {ms:6.0f} ms  {speech[:70]!r}")

with open(OUT, "w") as f:
    f.write("| path | said | ms | reply |\n|---|---|---|---|\n")
    for label, text, ms, speech in rows:
        f.write(f"| {label} | {text} | {ms:.0f} | {speech} |\n")
    for label in ("room layer", "Hermes direct"):
        times = [r[2] for r in rows if r[0] == label]
        f.write(f"\n**{label}**: median {statistics.median(times):.0f} ms, "
                f"min {min(times):.0f}, max {max(times):.0f}\n")
print("wrote", OUT)
