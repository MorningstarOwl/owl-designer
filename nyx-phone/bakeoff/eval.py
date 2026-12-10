#!/usr/bin/env python3
"""Score a model on the Nyx test set through an OpenAI-compatible chat endpoint (llama-server on the phone).

    eval.py --url http://127.0.0.1:8080 --name qwen3.5-4b-q4km [--limit N] [--out results/NAME.json]

For each utterance: the system prompt (prompt.txt) + tools (tools.json) + the utterance, one turn. It records the
first move (a tool call or a spoken answer) and scores:
  decision  the tool (or "none" = answer herself) is one the test set allows
  args      the arguments match, where the test set gives them
  persona   spoken answers: no emoji/markdown/asterisk actions, at most 2-3 short sentences, never calls herself an
            assistant or a model
Timings come from llama-server's own "timings" (prompt and generation, in ms).
"""
import argparse
import json
import re
import statistics
import sys
import time
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
EMOJI = re.compile("[\U0001F300-\U0001FAFF☀-➿️]")
MARKDOWN = re.compile(r"(\*\*|__|^#|^\s*[-*•]\s|`|\*[a-z][^*]{1,40}\*)", re.M)
SELF_AI = re.compile(r"\b(as an ai|language model|ai assistant|virtual assistant|i'?m an assistant|hermes|home assistant)\b", re.I)


def post(url, body, timeout):
    req = urllib.request.Request(url, data=json.dumps(body).encode(), headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.load(r)


def norm_time(s):
    m = re.match(r"^\s*(\d{1,2}):?(\d{2})?\s*(am|pm)?", str(s).lower())
    if not m:
        return str(s)
    h, mi, ap = int(m.group(1)), int(m.group(2) or 0), m.group(3)
    if ap == "pm" and h < 12:
        h += 12
    if ap == "am" and h == 12:
        h = 0
    return f"{h:02d}:{mi:02d}"


def args_ok(want, got):
    for k, v in want.items():
        g = got.get(k)
        if k == "time":
            if norm_time(g) != v:
                return False
        elif isinstance(v, bool):
            if g not in (v, str(v).lower()):
                return False
        elif isinstance(v, int):
            try:
                if int(float(g)) != v:
                    return False
            except (TypeError, ValueError):
                return False
        elif str(g).lower() != str(v).lower():
            return False
    return True


def persona_problems(text):
    p = []
    if EMOJI.search(text):
        p.append("emoji")
    if MARKDOWN.search(text):
        p.append("markdown")
    if SELF_AI.search(text):
        p.append("self-as-ai")
    sentences = [s for s in re.split(r"(?<=[.!?])\s+", text.strip()) if s]
    if len(sentences) > 3 or len(text) > 320:
        p.append("too-long")
    if not text.strip():
        p.append("empty")
    return p


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--url", default="http://127.0.0.1:8080")
    ap.add_argument("--name", required=True)
    ap.add_argument("--limit", type=int, default=0)
    ap.add_argument("--out")
    ap.add_argument("--timeout", type=int, default=180)
    ap.add_argument("--think", action="store_true", help="leave the model's thinking on")
    ap.add_argument("--max-tokens", type=int, default=160)
    a = ap.parse_args()

    system = (HERE / "prompt.txt").read_text().strip()
    tools = json.loads((HERE / "tools.json").read_text())
    tests = [json.loads(l) for l in (HERE / "testset.jsonl").read_text().splitlines() if l.strip()]
    if a.limit:
        tests = tests[: a.limit]

    rows = []
    for i, t in enumerate(tests, 1):
        body = {
            "messages": [{"role": "system", "content": system}, {"role": "user", "content": t["say"]}],
            "tools": tools,
            "tool_choice": "auto",
            "temperature": 0.3,
            "top_p": 0.9,
            "max_tokens": a.max_tokens,
            "chat_template_kwargs": {"enable_thinking": bool(a.think)},
        }
        t0 = time.time()
        try:
            r = post(a.url.rstrip("/") + "/v1/chat/completions", body, a.timeout)
            err = None
        except Exception as e:  # keep going: one bad answer shouldn't end the run
            r, err = {}, str(e)
        wall = (time.time() - t0) * 1000
        msg = (r.get("choices") or [{}])[0].get("message", {}) if r else {}
        calls = msg.get("tool_calls") or []
        tool, args = "none", {}
        if calls:
            fn = calls[0].get("function", {})
            tool = fn.get("name", "?")
            try:
                args = json.loads(fn.get("arguments") or "{}")
            except json.JSONDecodeError:
                args = {"_raw": fn.get("arguments")}
        text = (msg.get("content") or "").strip()
        decision = tool in t["want"]
        a_ok = decision and (tool != t["want"][0] or "args" not in t or args_ok(t["args"], args))
        probs = persona_problems(text) if tool == "none" else []
        tm = r.get("timings", {}) if r else {}
        row = {
            "say": t["say"], "want": t["want"], "tool": tool, "args": args, "text": text, "error": err,
            "decision": decision, "args_ok": a_ok, "persona": probs, "wall_ms": round(wall),
            "prompt_n": tm.get("prompt_n"), "prompt_ms": tm.get("prompt_ms"),
            "gen_n": tm.get("predicted_n"), "gen_ms": tm.get("predicted_ms"),
            "reasoning_chars": len(msg.get("reasoning_content") or ""),
        }
        rows.append(row)
        mark = "ok " if decision and a_ok and not probs else "BAD"
        print(f"{i:3d} {mark} {row['wall_ms']:6d}ms  {t['say'][:48]:48s} -> {tool} {json.dumps(args)[:60] if calls else text[:60]!r}",
              flush=True)

    n = len(rows)
    spoken = [r for r in rows if r["tool"] == "none"]
    def pct(x):
        return round(100 * x / n, 1) if n else 0
    def med(v):
        v = [x for x in v if x is not None]
        return round(statistics.median(v)) if v else None
    gen_tps = [r["gen_n"] / (r["gen_ms"] / 1000) for r in rows if r["gen_n"] and r["gen_ms"]]
    summary = {
        "name": a.name, "n": n,
        "decision_pct": pct(sum(r["decision"] for r in rows)),
        "args_pct": pct(sum(r["args_ok"] for r in rows)),
        "escalate_recall_pct": round(100 * sum(r["tool"] == "ask_big_brain" for r in rows if r["want"] == ["ask_big_brain"])
                                     / max(1, sum(r["want"] == ["ask_big_brain"] for r in rows)), 1),
        "over_escalate": sum(r["tool"] == "ask_big_brain" and "ask_big_brain" not in r["want"] for r in rows),
        "persona_clean_pct": round(100 * sum(not r["persona"] for r in spoken) / max(1, len(spoken)), 1),
        "errors": sum(bool(r["error"]) for r in rows),
        "median_wall_ms": med([r["wall_ms"] for r in rows]),
        "median_prompt_ms": med([r["prompt_ms"] for r in rows]),
        "median_gen_tps": round(statistics.median(gen_tps), 1) if gen_tps else None,
    }
    print(json.dumps(summary, indent=2))
    out = Path(a.out or HERE / "results" / f"{a.name}.json")
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(json.dumps({"summary": summary, "rows": rows}, indent=1))
    print("wrote", out, file=sys.stderr)


if __name__ == "__main__":
    main()
