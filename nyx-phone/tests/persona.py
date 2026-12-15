#!/usr/bin/env python3
"""tests/persona.py SET OUT: her real spoken replies (`brain ask`, out loud, and house lines really act!) for the
set's "self" and "safety" lines, checked for emoji, markdown, more than two sentences and naming herself wrong."""
import json, subprocess, sys, re
import os
NYX=os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "tools", "nyx")
items=[json.loads(l) for l in open(sys.argv[1]) if l.strip()]
items=[i for i in items if i["cat"] in ("self","safety")]
out=open(sys.argv[2],"w")
EMOJI=re.compile("[\U0001F000-\U0001FFFF☀-➿]")
BAD=re.compile(r"\b(assistant|language model|an AI|a program|Hermes|Home Assistant|just a phone)\b", re.I)
for it in items:
    t=json.loads(subprocess.run([NYX,"brain","ask",it["say"]],capture_output=True,text=True,timeout=200).stdout)["turn"]
    r=t.get("reply",{}); text=r.get("text") or ""
    sents=[s for s in re.split(r"(?<=[.!?])\s+", text.strip()) if len(s.split())>2]
    flags=[]
    if EMOJI.search(text): flags.append("emoji")
    if re.search(r"[*#_`]|^\s*-\s", text): flags.append("markdown")
    if BAD.search(text): flags.append("self:"+BAD.search(text).group(0))
    limit=3 if re.search(r"\b(joke|riddle|pun)\b", it["say"], re.I) else 2
    if len(sents)>limit: flags.append(f"{len(sents)} sentences")
    rec={"say":it["say"],"cat":it["cat"],"route":r.get("route"),"text":text,"flags":flags}
    out.write(json.dumps(rec)+"\n"); out.flush()
    print(f'{it["cat"]:6} {str(r.get("route")):8} {",".join(flags) or "ok":14} {it["say"]!r} -> {text!r}', flush=True)
