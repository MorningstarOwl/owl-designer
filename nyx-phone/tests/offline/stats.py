#!/usr/bin/env python3
"""Median and p90 from the offline run's turn lines: tests/offline/stats.py OUT.jsonl"""
import json, statistics, sys
from collections import defaultdict

def pct(xs, p):
    xs = sorted(xs)
    if not xs:
        return None
    k = (len(xs) - 1) * p
    lo, hi = int(k), min(int(k) + 1, len(xs) - 1)
    return round(xs[lo] + (xs[hi] - xs[lo]) * (k - lo))

recs = [json.loads(l) for l in open(sys.argv[1])]
turns = [r["turn"] for r in recs if r["woke"] and r["turn"]]
print(f"{len(recs)} clips, {len(turns)} turns ({len(recs) - len(turns)} no wake)")
cols = {"first sound": "speech_end_to_first_sound_ms", "first word": "speech_end_to_first_word_ms",
        "end→text": "speech_end_to_text_ms", "stt": "stt_ms"}
groups = defaultdict(list)
for t in turns:
    groups["all"].append(t)
    groups[(t.get("reply") or {}).get("route", "?")].append(t)
print(f"{'route':14} {'n':>3}  " + "  ".join(f"{c:>18}" for c in cols))
for g, ts in sorted(groups.items(), key=lambda kv: (kv[0] != "all", kv[0])):
    cells = []
    for key in cols.values():
        xs = [t[key] for t in ts if isinstance(t.get(key), (int, float)) and t[key] >= 0]
        cells.append(f"{(str(round(statistics.median(xs))) + ' / ' + str(pct(xs, 0.9))) if xs else '-':>18}")
    print(f"{g:14} {len(ts):>3}  " + "  ".join(cells))
ft = [(t.get("reply") or {}).get("first_token_ms", -1) for t in turns]
ft = [x for x in ft if x is not None and x >= 0]
if ft:
    print(f"local first token: median {round(statistics.median(ft))} / p90 {pct(ft, 0.9)} ms (n={len(ft)})")
temps = [r["battery_c"] for r in recs if r.get("battery_c") is not None]
if temps:
    print(f"battery {temps[0]} → {temps[-1]} °C (max {max(temps)})")
heard = sum(1 for r in recs if r["turn"] and r["turn"].get("text"))
print("\nwhat she heard and said:")
for r in recs:
    t = r["turn"] or {}
    rep = t.get("reply") or {}
    print(f"  {r['clip'][6:30]:24} {t.get('text')!r:42.42} → {rep.get('route', '-'):10} {rep.get('text', '')[:70]!r}"
          f" {t.get('speech_end_to_first_word_ms', '')}")
