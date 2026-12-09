#!/usr/bin/env python3
"""Make a smaller copy of the dinner party ambient set for training-time validation.

The trainer cuts validation_ambient into overlapping 1.5 s windows, as float32, all in RAM: the full ~9 h set needs
several GB and broke the NAS app's 9 GB limit. Checkpoint selection only needs a couple of hours, so about --hours of it (whole recordings: the first one always) (from the
start of each spectrogram list) go to <dst>/validation_ambient; <dst>/testing_ambient links to the full testing set,
which the final streaming test reads one spectrogram at a time."""
import argparse, os

from mmap_ninja.ragged import RaggedMmap

ap = argparse.ArgumentParser()
ap.add_argument("--src", required=True, help="negative_datasets/dinner_party_eval")
ap.add_argument("--dst", required=True)
ap.add_argument("--hours", type=float, default=3.0)
a = ap.parse_args()

os.makedirs(os.path.join(a.dst, "validation_ambient"), exist_ok=True)
link = os.path.join(a.dst, "testing_ambient")
if not os.path.islink(link):
    os.symlink(os.path.join(a.src, "testing_ambient"), link)
srcdir = os.path.join(a.src, "validation_ambient")
mmaps = sorted(d for d in os.listdir(srcdir) if d.endswith("_mmap"))
budget = a.hours * 3600 * 100 / len(mmaps)          # 10 ms feature frames per source mmap
for d in mmaps:
    out = os.path.join(a.dst, "validation_ambient", d)
    if os.path.isdir(out):
        continue
    src = RaggedMmap(os.path.join(srcdir, d))
    take, frames = [], 0
    for i in range(len(src)):
        if frames >= budget:
            break
        take.append(i)
        frames += src[i].shape[0]
    RaggedMmap.from_generator(out_dir=out + ".partial", sample_generator=(src[i] for i in take), batch_size=50,
                              verbose=False)
    os.rename(out + ".partial", out)
    print(f"{d}: {len(take)}/{len(src)} spectrograms, {frames / 360000:.2f} h")
