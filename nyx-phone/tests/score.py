#!/usr/bin/env python3
"""Score Nyx's first moves against a test set.

  score.py SET.jsonl MOVES.jsonl    MOVES: one JSON list of moves per line (from rules.sh, or the phone's
                                     `brain route`), each {"tool", "args", "by"}; an empty list = left to the model
Right = the first move's tool is one of `want` (the exit test's "right tool / right escalate-or-not").
Args right = also the expected args where the set gives them.
With the big brain first, a line that wants "none" (she answers herself) is also right when it goes to the big brain
by default (by "default"); a tool line must still get its tool.
"""
import json, sys
from collections import Counter, defaultdict

def args_ok(want, got):
    for k, v in (want or {}).items():
        g = got.get(k)
        if isinstance(v, (int, float)) and not isinstance(v, bool):
            if g is None or float(g) != float(v): return False
        elif g != v: return False
    return True

def main(setf, movesf, verbose=True):
    items = [json.loads(l) for l in open(setf) if l.strip()]
    moves = [json.loads(l) for l in open(movesf) if l.strip()]
    assert len(items) == len(moves), (len(items), len(moves))
    right = argsright = 0; by = Counter(); cats = defaultdict(lambda: [0, 0]); left = 0; wrong = []
    for it, ms in zip(items, moves):
        if isinstance(ms, dict): ms = ms.get("moves", [])
        first = ms[0] if ms else {"tool": "(model)", "args": {}, "by": "-"}
        if not ms: left += 1
        ok = first["tool"] in it["want"]
        # big brain first (2026-12-11): "she answers herself" now means the big brain answers by default
        if not ok and first.get("by") == "default" and first["tool"] == "ask_big_brain" and "none" in it["want"]: ok = True
        cat = it.get("cat") or ("big" if it["want"] == ["ask_big_brain"] else "self" if it["want"] == ["none"] else "tool" if len(it["want"]) == 1 else "safety")
        cats[cat][1] += 1
        if ok:
            right += 1; cats[cat][0] += 1
            if args_ok(it.get("args"), first.get("args", {})): argsright += 1
            elif verbose: wrong.append(("ARGS", it["say"], it.get("args"), first.get("args")))
        elif ms and verbose:
            wrong.append(("WRONG", it["say"], it["want"], first["tool"] + " " + json.dumps(first.get("args", {}))))
        elif verbose:
            wrong.append(("LEFT", it["say"], it["want"], ""))
        by[first.get("by", "-")] += 1
    n = len(items)
    print(f"right {right}/{n}  (args also right {argsright})  left to the model {left}  by {dict(by)}")
    print("  " + "  ".join(f"{c} {r}/{t}" for c, (r, t) in sorted(cats.items())))
    for w in wrong: print("  ", *w)

if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
