#!/usr/bin/env python3
"""Copy the trained streaming model out as <id>.tflite and write its ESPHome micro_wake_word v2 manifest <id>.json.
The cutoff is the lowest one the streaming test measured with no false accepts on the ambient test set
(dinner_party_eval), unless --cutoff says otherwise; the test table goes next to it as <id>.roc.txt."""
import argparse, json, re, shutil

ap = argparse.ArgumentParser()
ap.add_argument("--work", required=True)
ap.add_argument("--out", required=True)
ap.add_argument("--id", required=True)
ap.add_argument("--label", required=True)
ap.add_argument("--log", required=True, help="the training log with the 'Cutoff x: frr=y; faph=z' table")
ap.add_argument("--cutoff", type=float)
ap.add_argument("--model-dir", default="model")
a = ap.parse_args()

rows = [tuple(map(float, m)) for m in re.findall(r"Cutoff ([0-9.]+): frr=([0-9.]+); faph=([0-9.]+)", open(a.log).read())]
if not rows and a.cutoff is None:
    raise SystemExit("no cutoff table in the log: pass --cutoff")
zero = [r for r in rows if r[2] == 0.0]
cutoff = a.cutoff if a.cutoff is not None else (min(zero)[0] if zero else max(rows)[0])
src = f"{a.work}/{a.model_dir}/tflite_stream_state_internal_quant/stream_state_internal_quant.tflite"
shutil.copy(src, f"{a.out}/{a.id}.tflite")
with open(f"{a.out}/{a.id}.roc.txt", "w") as f:
    f.write("cutoff  false_reject_rate  false_accepts_per_hour (ambient test set)\n")
    f.writelines(f"{c:.2f}    {frr:.4f}             {faph:.3f}\n" for c, frr, faph in rows)
manifest = {
    "type": "micro", "wake_word": a.label, "author": "Owl House", "website": "https://github.com/MorningstarOwl/owl-designer",
    "model": f"{a.id}.tflite", "trained_languages": ["en"], "version": 2,
    "micro": {"probability_cutoff": round(cutoff, 2), "sliding_window_size": 5, "feature_step_size": 10,
              "tensor_arena_size": 30000, "minimum_esphome_version": "2024.7.0"},
}
with open(f"{a.out}/{a.id}.json", "w") as f:
    json.dump(manifest, f, indent=4)
    f.write("\n")
print(json.dumps(manifest["micro"]), "rows:", rows)
