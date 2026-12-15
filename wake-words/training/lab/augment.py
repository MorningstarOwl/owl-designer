#!/usr/bin/env python3
"""Augment generated clips and save microWakeWord spectrogram features, as microWakeWord's training notebook does,
in parallel shards. --clips holds one sub-directory per phrase (0/, 1/, ...); each phrase is cut into 10 shards by the
last digit of the file name, and every shard writes its own <phrase>_<digit>_mmap RaggedMmap into training/,
validation/ and testing/ (the trainer reads every *_mmap folder of a split). Augmentation: background noise from
AudioSet + FMA at -5..10 dB SNR, MIT room impulse responses, EQ, distortion, pitch, gain, as the notebook."""
import argparse, os, shutil, sys
from multiprocessing import Pool

SPLITS = (("training", "train", 2, 10), ("validation", "validation", 1, 10), ("testing", "test", 1, 1))


def shard(job):
    clips_dir, tag, digit, out, data = job
    from mmap_ninja.ragged import RaggedMmap
    from microwakeword.audio.augmentation import Augmentation
    from microwakeword.audio.clips import Clips
    from microwakeword.audio.spectrograms import SpectrogramGeneration
    name = f"{tag}_{digit}_mmap"

    def done(split_dir):       # run.sh moves the validation shards it leaves out to validation_unused/
        return any(os.path.isdir(p) for p in (os.path.join(out, split_dir, name),
                                              os.path.join(out, split_dir + "_unused", name),
                                              os.path.join(out, split_dir, name + ".unused")))
    if all(done(s) for s, *_ in SPLITS):
        return name, "kept"
    clips = Clips(input_directory=clips_dir, file_pattern=f"*{digit}.wav", max_clip_duration_s=None,
                  remove_silence=False, random_split_seed=10, split_count=0.1)
    aug = Augmentation(augmentation_duration_s=3.2,
                       augmentation_probabilities={"SevenBandParametricEQ": 0.1, "TanhDistortion": 0.1,
                                                   "PitchShift": 0.1, "BandStopFilter": 0.1, "AddColorNoise": 0.1,
                                                   "AddBackgroundNoise": 0.75, "Gain": 1.0, "RIR": 0.5},
                       impulse_paths=[os.path.join(data, "mit_rirs_16k")],
                       background_paths=[os.path.join(data, "fma_16k"), os.path.join(data, "audioset_16k")],
                       background_min_snr_db=-5, background_max_snr_db=10, min_jitter_s=0.195, max_jitter_s=0.205)
    for split_dir, split, repeat, slide in SPLITS:
        target = os.path.join(out, split_dir, name)
        if done(split_dir):
            continue
        spec = SpectrogramGeneration(clips=clips, augmenter=aug, slide_frames=slide, step_ms=10)
        tmp = target + ".partial"
        if os.path.isdir(tmp):              # left by a stopped run
            shutil.rmtree(tmp)
        RaggedMmap.from_generator(out_dir=tmp, sample_generator=spec.spectrogram_generator(split=split, repeat=repeat),
                                  batch_size=100, verbose=False)
        os.rename(tmp, target)
    return name, "made"


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--clips", required=True)
    ap.add_argument("--out", required=True)
    ap.add_argument("--data", required=True)
    ap.add_argument("--workers", type=int, default=max(1, (os.cpu_count() or 2) - 2))
    a = ap.parse_args()
    for s, *_ in SPLITS:
        os.makedirs(os.path.join(a.out, s), exist_ok=True)
    phrases = sorted(d for d in os.listdir(a.clips) if os.path.isdir(os.path.join(a.clips, d)))
    jobs = [(os.path.join(a.clips, p), f"p{p}", d, a.out, a.data) for p in phrases for d in range(10)]
    with Pool(a.workers) as pool:
        for n, (name, what) in enumerate(pool.imap_unordered(shard, jobs), 1):
            print(f"[{n}/{len(jobs)}] {name} {what}", flush=True)


if __name__ == "__main__":
    sys.exit(main())
