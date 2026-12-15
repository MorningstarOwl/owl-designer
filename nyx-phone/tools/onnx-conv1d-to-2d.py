#!/usr/bin/env python3
"""
Rewrites every 1-D Conv and ConvTranspose in an ONNX model as a 2-D one with a height of 1, so ONNX Runtime's XNNPACK
provider (2-D only) can run it: X [N,C,L] -> Unsqueeze -> [N,C,1,L] -> Conv with kernel [1,k] -> [N,O,1,L'] ->
Squeeze -> [N,O,L']. The weights (initializers) are reshaped in place; strides, dilations, pads and output_padding
gain a leading 1 or 0. The maths is unchanged.

    tools/onnx-conv1d-to-2d.py IN.onnx OUT.onnx

Written for Kokoro v1.0 (97 1-D convolutions, all in the decoder; plan.md "Kokoro's cost"). Needs onnx and numpy
(on WiseOwl: ~/models/nyx-phone/venv-ort/bin/python).
"""
import sys

import numpy as np
import onnx
from onnx import helper, numpy_helper


def main():
    inp, out = sys.argv[1], sys.argv[2]
    m = onnx.load(inp)
    g = m.graph
    inits = {i.name: i for i in g.initializer}
    uses = {}
    for n in g.node:
        for i in n.input:
            uses[i] = uses.get(i, 0) + 1
    g.initializer.append(numpy_helper.from_array(np.array([2], dtype=np.int64), "c2d_axis2"))

    new_nodes, done = [], 0
    for n in g.node:
        k = next((a for a in n.attribute if a.name == "kernel_shape"), None)
        if n.op_type not in ("Conv", "ConvTranspose") or k is None or len(k.ints) != 1:
            new_nodes.append(n)
            continue
        w = n.input[1]
        assert w in inits and uses[w] == 1, f"{n.name}: weight {w} isn't a private initializer"
        arr = numpy_helper.to_array(inits[w])                       # Conv [O, C/g, k]; ConvTranspose [C, O/g, k]
        inits[w].CopyFrom(numpy_helper.from_array(arr.reshape(arr.shape[0], arr.shape[1], 1, arr.shape[2]), w))

        x4, y4 = n.input[0] + f"__c2d{done}_in", n.output[0] + "__c2d_out"
        new_nodes.append(helper.make_node("Unsqueeze", [n.input[0], "c2d_axis2"], [x4], name=f"{n.name}/c2d_unsqueeze"))
        attrs = {}
        for a in n.attribute:
            v = helper.get_attribute_value(a)
            if a.name == "kernel_shape" or a.name in ("strides", "dilations"):
                attrs[a.name] = [1] + list(v)
            elif a.name == "pads":                                  # [begin, end] -> [0, begin, 0, end]
                attrs[a.name] = [0, v[0], 0, v[1]]
            elif a.name == "output_padding":
                attrs[a.name] = [0] + list(v)
            elif a.name == "output_shape":
                attrs[a.name] = [1] + list(v)
            else:
                attrs[a.name] = v
        new_nodes.append(helper.make_node(n.op_type, [x4] + list(n.input[1:]), [y4], name=n.name, **attrs))
        new_nodes.append(helper.make_node("Squeeze", [y4, "c2d_axis2"], [n.output[0]], name=f"{n.name}/c2d_squeeze"))
        done += 1

    del g.node[:]
    g.node.extend(new_nodes)
    onnx.checker.check_model(m)
    onnx.save(m, out)
    print(f"{out}: {done} 1-D convolutions made 2-D")


if __name__ == "__main__":
    main()
