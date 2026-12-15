#!/usr/bin/env python3
"""Run a test set through her mind on the phone (rules, her memory, then the local model on the NPU) and score it.

  tests/phone.py [SET.jsonl] [OUT.jsonl]     default: tests/exit-set.jsonl; OUT keeps each line's moves and time

Each line goes to `tools/nyx brain test TEXT`: her first moves, decided but not done, with the test's own memory
(emptied first, then kept from line to line, so "remember X" before "what's X" works as it would in real life).
"""
import json, os, subprocess, sys, statistics
HERE = os.path.dirname(os.path.abspath(__file__))
NYX = os.path.join(HERE, "..", "tools", "nyx")
sys.path.insert(0, HERE)
import score

def brain(cmd, arg=""):
    out = subprocess.run([NYX, "brain", cmd, arg], capture_output=True, text=True, timeout=300).stdout
    return json.loads(out)

def main():
    setf = sys.argv[1] if len(sys.argv) > 1 else os.path.join(HERE, "exit-set.jsonl")
    outf = sys.argv[2] if len(sys.argv) > 2 else os.path.join(os.environ.get("TMPDIR", "/tmp"), "nyx-phone-moves.jsonl")
    items = [json.loads(l) for l in open(setf) if l.strip()]
    brain("test", "reset")
    times = {"rule": [], "memory": [], "model": []}
    with open(outf, "w") as o:
        for i, it in enumerate(items):
            r = brain("test", it["say"])
            ms = r.get("moves", [])
            by = ms[0]["by"] if ms else "-"
            times.setdefault(by, []).append(r.get("ms", 0))
            o.write(json.dumps({"say": it["say"], "moves": ms, "ms": r.get("ms")}) + "\n")
            print(f"{i+1:3d} {r.get('ms', 0):5d} ms  {by:6s} {(ms[0]['tool'] if ms else '-'):14s} {it['say']}", file=sys.stderr)
    score.main(setf, outf)
    for k, v in times.items():
        if v: print(f"  {k}: {len(v)} lines, median {statistics.median(v):.0f} ms, max {max(v)} ms")
    print(f"moves kept in {outf}")

if __name__ == "__main__":
    main()
