#!/usr/bin/env python3
"""Measure wake word models the way the satellites run them (streaming, 16 kHz mono, a detection then 2 s refractory).

  wake_eval.py --model hey_nyx.json --model hey_mycroft positives clips/house clips/piper [--noise DIR --snr 5]
      detection rate per directory: each clip, padded with 1 s of silence (or noise) on both sides, counts once
  wake_eval.py --model hey_nyx.json negatives long1.wav DIR ...
      false accepts per hour over the files (or every .wav under a DIR), streamed back to back
  pw-record --target owl-aec1-clean --rate 16000 --channels 1 --format s16 - | wake_eval.py --model ... live --log f
      the same on a live mic: keeps no audio, logs one line per detection and a summary every 10 min

A --model is a microWakeWord manifest (.json, scored as the Voice PE / pymicro-wakeword do: the mean of the last
sliding_window_size probabilities over probability_cutoff), an openWakeWord .tflite, or a built-in openWakeWord name
(hey_mycroft, okay_nabu, ...; threshold 0.5 as HA's add-on). --cutoff overrides a model's threshold (repeat per model)."""
import argparse, json, os, random, sys, time, wave

import numpy as np

RATE, CHUNK = 16000, 1280            # 80 ms, as the satellites' mic pump
REFRACTORY_S = 2.0


class Det:
    def __init__(self, spec, cutoff=None):
        self.name = os.path.splitext(os.path.basename(spec))[0]
        if spec.endswith(".json"):
            from pymicro_wakeword import MicroWakeWord, MicroWakeWordFeatures
            self.kind, self.m, self.f = "micro", MicroWakeWord.from_config(spec), MicroWakeWordFeatures()
            self.cut = self.m.probability_cutoff
        else:
            from pyopen_wakeword import Model, OpenWakeWord, OpenWakeWordFeatures
            self.kind = "oww"
            self.m = OpenWakeWord.from_model(spec) if spec.endswith(".tflite") else OpenWakeWord.from_builtin(Model(spec))
            self.f, self.cut = OpenWakeWordFeatures.from_builtin(), 0.5
        if cutoff is not None:
            self.cut = cutoff
            self.name = f"{self.name}@{cutoff:.2f}"
        self.reset()

    def reset(self):
        self.f.reset(), self.m.reset()
        self.t, self.last, self.peak = 0.0, -1e9, 0.0

    def feed(self, pcm):
        """Returns the scores of the detections in this chunk (audio time decides the refractory)."""
        hits = []
        for feats in self.f.process_streaming(pcm):
            probs = [self.m.process_streaming_prob(feats)] if self.kind == "micro" else self.m.process_streaming(feats)
            for p in probs:
                if p is None:
                    continue
                self.peak = max(self.peak, p)
                if p > self.cut and self.t - self.last >= REFRACTORY_S:
                    self.last = self.t
                    hits.append(p)
        self.t += len(pcm) / 2 / RATE
        return hits


def read_wav(path):
    with wave.open(path) as w:
        assert (w.getframerate(), w.getsampwidth()) == (RATE, 2), f"{path}: need 16 kHz 16-bit"
        x = np.frombuffer(w.readframes(w.getnframes()), dtype="<i2")
        return x.reshape(-1, w.getnchannels()).mean(axis=1).astype(np.int16) if w.getnchannels() > 1 else x


def wavs(paths):
    for p in paths:
        if os.path.isdir(p):
            for root, _, files in sorted(os.walk(p)):
                yield from (os.path.join(root, f) for f in sorted(files) if f.endswith(".wav"))
        else:
            yield p


def stream(dets, x):
    hits = {d.name: [] for d in dets}
    b = x.astype("<i2").tobytes()
    for i in range(0, len(b), CHUNK * 2):
        for d in dets:
            hits[d.name] += d.feed(b[i:i + CHUNK * 2])
    return hits


def positives(dets, dirs, noise=None, snr=None, seed=1):
    rng = random.Random(seed)
    noise_files = list(wavs([noise])) if noise else []
    out = {}
    for dr in dirs:
        files = list(wavs([dr]))
        got = {d.name: 0 for d in dets}
        for f in files:
            x = read_wav(f).astype(np.float32)
            pad = np.zeros(RATE, np.float32)
            x = np.concatenate([pad, x, pad])
            if noise_files:
                n = read_wav(rng.choice(noise_files)).astype(np.float32)
                n = np.resize(n, len(x))
                ps, pn = np.mean(x ** 2) + 1e-9, np.mean(n ** 2) + 1e-9
                x = x + n * np.sqrt(ps / (pn * 10 ** (snr / 10)))
            x = np.clip(x, -32768, 32767)
            for d in dets:
                d.reset()
            for name, h in stream(dets, x).items():
                got[name] += bool(h)
        out[dr] = (len(files), got)
        print(f"{dr}: {len(files)} clips  " + "  ".join(f"{n} {g}/{len(files)} = {100 * g / max(1, len(files)):.1f}%"
                                                         for n, g in got.items()), flush=True)
    return out


def negatives(dets, paths):
    total, fa = 0.0, {d.name: 0 for d in dets}
    for d in dets:
        d.reset()
    for f in wavs(paths):
        x = read_wav(f)
        total += len(x) / RATE
        for name, h in stream(dets, x).items():
            fa[name] += len(h)
            for p in h:
                print(f"  false accept {name} {p:.2f} in {f}", flush=True)
    hours = total / 3600
    for d in dets:
        print(f"{d.name}: {fa[d.name]} false accepts in {hours:.2f} h = {fa[d.name] / max(hours, 1e-9):.2f}/h "
              f"(cutoff {d.cut:.2f}, peak {d.peak:.2f})", flush=True)
    return hours, fa


def live(dets, log):
    start, last_summary, n = time.time(), time.time(), {d.name: 0 for d in dets}
    out = open(log, "a", buffering=1) if log else sys.stdout
    out.write(f"{time.strftime('%F %T')} live start: " + ", ".join(f"{d.name}@{d.cut:.2f}" for d in dets) + "\n")
    while True:
        b = sys.stdin.buffer.read(CHUNK * 2)
        if not b:
            break
        for d in dets:
            for p in d.feed(b):
                n[d.name] += 1
                out.write(f"{time.strftime('%F %T')} detect {d.name} {p:.2f}\n")
        if time.time() - last_summary >= 600:
            last_summary = time.time()
            h = dets[0].t / 3600
            out.write(f"{time.strftime('%F %T')} summary {h:.2f} h of audio: " + ", ".join(
                f"{d.name} {n[d.name]} detections (peak {d.peak:.2f})" for d in dets) + "\n")
            for d in dets:
                d.peak = 0.0
    out.write(f"{time.strftime('%F %T')} live end after {dets[0].t / 3600:.2f} h: {json.dumps(n)}\n")


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--model", action="append", required=True)
    ap.add_argument("--cutoff", action="append", type=float)
    sub = ap.add_subparsers(dest="cmd", required=True)
    p = sub.add_parser("positives"); p.add_argument("dirs", nargs="+")
    p.add_argument("--noise"); p.add_argument("--snr", type=float, default=10.0)
    n = sub.add_parser("negatives"); n.add_argument("paths", nargs="+")
    lv = sub.add_parser("live"); lv.add_argument("--log")
    a = ap.parse_args()
    cuts = (a.cutoff or []) + [None] * len(a.model)
    dets = [Det(m, c) for m, c in zip(a.model, cuts)]
    if a.cmd == "positives":
        positives(dets, a.dirs, a.noise, a.snr)
    elif a.cmd == "negatives":
        negatives(dets, a.paths)
    else:
        live(dets, a.log)


if __name__ == "__main__":
    main()
