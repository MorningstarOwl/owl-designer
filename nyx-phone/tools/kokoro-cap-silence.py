#!/usr/bin/env python3
"""
Caps Kokoro's predicted durations at the edges of a chunk, inside the ONNX graph, so the decoder doesn't spend time
making silence that sherpa-onnx throws away afterwards.

Why: sherpa wraps every chunk in pad tokens and has Kokoro make the whole clip, then shrinks the silent stretches to
20% (ScaleSilence). Kokoro gives the opening pad 16-19 frames (25 ms each), the closing punctuation 9-13, and the
last sound before it 16-21, so about a second of each chunk is silence the decoder still has to make, and the
decoder's time goes with the audio's length: on the phone that was ~0.5 s of every chunk, most of her first-word
wait. The cap is by token id (a lookup table), so a chunk that ends without punctuation keeps its last sound whole.

    tools/kokoro-cap-silence.py IN.onnx OUT.onnx [--lead N] [--end 4] [--mid 6] [--last N]

Needs onnx and numpy (on WiseOwl: ~/models/nyx-phone/venv-ort/bin/python, made with uv).

  --lead  frames for the pad token (id 0), default uncapped
  --end   frames for . ! ? (ids 4-6)
  --mid   frames for ; : , — … (ids 1-3, 9, 10)
  --last  frames for the sound just before a final . ! ? (0, the default: leave it)

Measured 2026-12-11 (plan.md "Kokoro's cost"): the edge frames aren't only silence. The decoder needs the pad's
frames to start the first sound and the last sound's frames to end it, so capping either clips words ("Owls eat"
-> "It's", "Why did" -> "Did" at --lead 3-12; "mice" -> "mat" at --last 10). The defaults, the punctuation alone,
keep every word but save only ~0.13-0.22 s of audio per chunk (~0.07 s of synthesis on the phone): not shipped.
"""
import argparse

import numpy as np
import onnx
from onnx import helper, numpy_helper, TensorProto

DUR = "onnx::Shape_3411"        # Squeeze(Cast(Clip(Round(sum / speed)))): frames per token, int64 [T]
BIG = 10_000


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("inp")
    ap.add_argument("out")
    ap.add_argument("--lead", type=int, default=BIG)
    ap.add_argument("--end", type=int, default=4)
    ap.add_argument("--mid", type=int, default=6)
    ap.add_argument("--last", type=int, default=0)
    a = ap.parse_args()

    m = onnx.load(a.inp)
    g = m.graph
    prod = [n for n in g.node if DUR in n.output]
    assert len(prod) == 1 and prod[0].op_type == "Squeeze", "not the Kokoro v1.0 graph this was written for"
    prod[0].output[0] = DUR + "_raw"

    table = np.full(256, BIG, dtype=np.int64)       # cap per token id
    table[0] = a.lead
    table[[4, 5, 6]] = a.end
    table[[1, 2, 3, 9, 10]] = a.mid
    last = np.full(256, BIG, dtype=np.int64)        # cap for the sound before position T-2, by the token at T-2
    if a.last > 0:
        last[[4, 5, 6]] = a.last

    c = lambda name, arr: g.initializer.append(numpy_helper.from_array(np.asarray(arr), name))
    c("cap_table", table)
    c("cap_last_table", last)
    c("cap_axes0", np.array([0], dtype=np.int64))
    c("cap_two", np.array([2], dtype=np.int64))
    c("cap_three", np.array([3], dtype=np.int64))
    big = helper.make_tensor("cap_big", TensorProto.INT64, [1], [BIG])

    nodes = [
        helper.make_node("Squeeze", ["tokens", "cap_axes0"], ["cap_tok"]),                    # [T]
        helper.make_node("Gather", ["cap_table", "cap_tok"], ["cap_by_id"], axis=0),          # [T]
        helper.make_node("Shape", ["cap_tok"], ["cap_T"]),                                    # [1]
        helper.make_node("Sub", ["cap_T", "cap_two"], ["cap_i2"]),                            # [1] = T-2
        helper.make_node("Sub", ["cap_T", "cap_three"], ["cap_i3"]),                          # [1] = T-3
        helper.make_node("Gather", ["cap_tok", "cap_i2"], ["cap_tok2"], axis=0),              # [1]
        helper.make_node("Gather", ["cap_last_table", "cap_tok2"], ["cap_lastv"], axis=0),    # [1]
        helper.make_node("ConstantOfShape", ["cap_T"], ["cap_bigs"], value=big),              # [T]
        helper.make_node("ScatterElements", ["cap_bigs", "cap_i3", "cap_lastv"], ["cap_pos"], axis=0),
        helper.make_node("Min", ["cap_by_id", "cap_pos"], ["cap_all"]),
        helper.make_node("Min", [DUR + "_raw", "cap_all"], [DUR]),
    ]
    at = list(g.node).index(prod[0]) + 1
    for i, n in enumerate(nodes):
        g.node.insert(at + i, n)
    onnx.checker.check_model(m)
    onnx.save(m, a.out)
    print(f"wrote {a.out}: lead {a.lead}, end {a.end}, mid {a.mid}, last {a.last} frames")


if __name__ == "__main__":
    main()
