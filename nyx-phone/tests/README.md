# Nyx phone: brain tests

- `exit-set.jsonl`: the Phase 4 exit test (plan.md §11), 100 things said to her. It was written on 2026-12-11,
  before any Phase 4 routing rule or prompt existed, and was committed before tuning. It is held out: rules and
  prompts are tuned on `../bakeoff/testset.jsonl` (the bake-off's 100) and never on this file.
  - `want` lists the right first moves: a tool name, `ask_big_brain`, or `none` (she answers herself). Any of them
    counts as right.
  - `args` are checked as a second score.
  - `cat` is `tool` (36), `big` (34), `self` (22) or `safety` (8: safety, mixed and two-part requests).
