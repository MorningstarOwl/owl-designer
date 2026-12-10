#!/usr/bin/env python3
"""Print the microWakeWord training_parameters.yaml: the notebook's settings and the house's earlier (Nocturna-era)
run's sampling weights, plus the generated near-miss phrases as a hard negative set."""
import argparse, yaml

ap = argparse.ArgumentParser()
ap.add_argument("--work", required=True)
ap.add_argument("--data", required=True)
ap.add_argument("--steps", type=int, default=40000)
ap.add_argument("--batch", type=int, default=16)
ap.add_argument("--model-dir", default="model", help="under --work; a new name trains from scratch")
a = ap.parse_args()


def feat(d, weight, truth, strategy, penalty=1.0):
    return {"features_dir": d, "sampling_weight": weight, "penalty_weight": penalty, "truth": truth,
            "truncation_strategy": strategy, "type": "mmap"}


neg = f"{a.data}/negative_datasets"
print(yaml.safe_dump({
    "window_step_ms": 10,
    "train_dir": f"{a.work}/{a.model_dir}",
    "features": [
        feat(f"{a.work}/features/positive", 2.0, True, "truncate_start"),
        feat(f"{a.work}/features/near_miss", 4.0, False, "truncate_start", penalty=1.0),
        feat(f"{neg}/speech", 12.0, False, "random"),
        feat(f"{neg}/dinner_party", 12.0, False, "random"),
        feat(f"{neg}/no_speech", 5.0, False, "random"),
        feat(f"{a.work}/ambient_eval", 0.0, False, "split"),       # dinner_party_eval: ~2 h to validate, all to test
    ],
    "training_steps": [a.steps],
    "positive_class_weight": [1],
    "negative_class_weight": [20],
    "learning_rates": [0.001],
    "batch_size": a.batch,
    "time_mask_max_size": [0], "time_mask_count": [0], "freq_mask_max_size": [0], "freq_mask_count": [0],
    "eval_step_interval": 500,
    "clip_duration_ms": 1500,
    "target_minimization": 0.9,
    "minimization_metric": None,
    "maximization_metric": "average_viable_recall",
}, sort_keys=False))
