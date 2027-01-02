# Nyx phone: brain tests

- `exit-set.jsonl`: the Phase 4 exit test (plan.md §11), 100 things said to her. It was written on 2026-12-11,
  before any Phase 4 routing rule or prompt existed, and was committed before tuning. It is held out: rules and
  prompts are tuned on `../bakeoff/testset.jsonl` (the bake-off's 100) and never on this file.
  - `want` lists the right first moves: a tool name, `ask_big_brain`, or `none` (she answers herself). Any of them
    counts as right.
  - `args` are checked as a second score.
  - `cat` is `tool` (36), `big` (34), `self` (22) or `safety` (8: safety, mixed and two-part requests).

`tests/persona.py exit-set.jsonl OUT.jsonl` runs the set's "self" and "safety" lines as real turns, out loud, and
checks the persona rules a script can (no emoji or markdown, at most two sentences, never "assistant"/"AI"/"just a
phone"). The rest needs reading. Lines that act on the house or set alarms really do; cancel them after.

# How she reads things

`tests/spoken.sh` (no phone needed): `spoken.tsv` is what is written and how it has to sound, `cuts.tsv` is where a reply is cut while it is being
written. Add a line for every misreading you hear. Accented words, with a small dictionary of their own, are in `SpokenMain.java`.
