#!/usr/bin/env python3
"""Says tests/phase1-spoken.tsv aloud into raw 16 kHz recordings: spoken-make.py OUT_DIR [PART PARTS]
Needs numpy and sherpa-onnx below 1.13: later ones silently drop words that are not in the word list. Each line gets one of 28 American and British voices, its own speed and loudness; every
second one has a room or a road behind it. The same seed gives the same recordings."""
import os, random, subprocess, sys
import numpy as np, sherpa_onnx

here = os.path.dirname(os.path.abspath(__file__))
K = os.path.expanduser('~/models/nyx-phone/x-tts/kokoro-int8-multi-lang-v1_0/')
TALK = os.path.expanduser('~/hey-nyx-work/negatives')          # LibriSpeech, for the murmur of other people
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
tts = sherpa_onnx.OfflineTts(sherpa_onnx.OfflineTtsConfig(model=sherpa_onnx.OfflineTtsModelConfig(
    kokoro=sherpa_onnx.OfflineTtsKokoroModelConfig(model=K + 'model.int8.onnx', voices=K + 'voices.bin', tokens=K + 'tokens.txt',
        data_dir=K + 'espeak-ng-data', lexicon=K + 'lexicon-us-en.txt'), num_threads=2)))
part, parts = (int(a) for a in sys.argv[2:4]) if len(sys.argv) > 3 else (0, 1)
rnd = random.Random(24); nrnd = None
R = 16000
flacs = sorted(os.path.join(d, f) for d, _, fs in os.walk(TALK) for f in fs if f.endswith('.flac'))

def to16k(x, rate):
    n = int(len(x) * R / rate)
    spec = np.fft.rfft(x); f = np.fft.rfftfreq(len(x), 1 / rate); spec[f > 7600] = 0
    return np.interp(np.arange(n) * rate / R, np.arange(len(x)), np.fft.irfft(spec, len(x)))

def road(n):
    spec = np.fft.rfft(nrnd.standard_normal(n)); f = np.fft.rfftfreq(n, 1 / R)
    return np.fft.irfft(spec / np.maximum(f, 40), n)

def people(n):
    mix = np.zeros(n)
    for f in rnd.sample(flacs, 4):
        raw = subprocess.run(['ffmpeg', '-v', 'error', '-stream_loop', '-1', '-i', f, '-t', str(n / R + .1), '-ar', str(R), '-ac', '1', '-f', 's16le', '-'],
                             capture_output=True).stdout
        x = np.frombuffer(raw, '<i2')[:n] / 32768
        mix[:len(x)] += x / (x.std() + 1e-6)
    return mix

lines = [l.rstrip('\n').split('\t')[0] for l in open(os.path.join(here, 'phase1-spoken.tsv')) if l.strip() and l[0] != '#']
voices = [v for _ in range(4) for v in rnd.sample(range(28), 28)]
with open(os.path.join(out, f'how-{part}.tsv'), 'w') as how:
    for i, text in enumerate(lines):
        if i % parts != part: continue
        rnd = random.Random(2400 + i); nrnd = np.random.default_rng(2400 + i)
        speed = rnd.uniform(.9, 1.2)
        a = tts.generate(text, sid=voices[i], speed=speed)
        x = to16k(np.array(a.samples), a.sample_rate)
        x = np.concatenate([np.zeros(int(.4 * R)), x, np.zeros(int(1.3 * R))])
        kind = 'quiet' if i % 2 == 0 else ('people' if i % 4 == 1 else 'road')
        snr = 0
        if kind != 'quiet':
            noise = people(len(x)) if kind == 'people' else road(len(x))
            snr = rnd.uniform(8, 18)
            loud = np.abs(x) > .02
            x = x + noise * (x[loud].std() / (noise.std() * 10 ** (snr / 20)))
        x = x / np.abs(x).max() * rnd.uniform(.15, .8)
        (x * 32767).astype('<i2').tofile(os.path.join(out, f'{i + 1:03}.pcm'))
        how.write(f'{i + 1}\t{voices[i]}\t{speed:.2f}\t{kind}\t{snr:.0f}\t{text}\n')
