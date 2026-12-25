#!/usr/bin/env python3
"""drive-make.py OUT_DIR: whole talks in the car as raw 16 kHz recordings: her name, the request, a pause while she reads it back, the answer.

Each talk three ways: clear; on the road; and as from a purse on the road, which is a guess: the high sounds cut and the voice far weaker
than the road. Needs what spoken-make.py needs. Voices are made up; nobody's real voice is used."""
import os, sys
import numpy as np, sherpa_onnx

K = os.path.expanduser('~/models/nyx-phone/x-tts/kokoro-int8-multi-lang-v1_0/')
R = 16000
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
tts = sherpa_onnx.OfflineTts(sherpa_onnx.OfflineTtsConfig(model=sherpa_onnx.OfflineTtsModelConfig(
    kokoro=sherpa_onnx.OfflineTtsKokoroModelConfig(model=K + 'model.int8.onnx', voices=K + 'voices.bin', tokens=K + 'tokens.txt',
        data_dir=K + 'espeak-ng-data', lexicon=K + 'lexicon-us-en.txt'), num_threads=4)))
TALKS = {'send': ["Hey Nyx, text Jessica I'm ten minutes late.", 'Send it.'], 'yes': ['Hey Nyx, tell Jessica dinner is ready.', 'Yes.'],
         'no': ["Hey Nyx, text Jessica I'm ten minutes late.", "Don't send it."], 'maps': ['Hey Nyx, take me to the airport.']}


def cut(x, low):
    spec = np.fft.rfft(x); f = np.fft.rfftfreq(len(x), 1 / R)
    return np.fft.irfft(spec / np.sqrt(1 + (f / low) ** 4), len(x))


def road(n, rnd):
    spec = np.fft.rfft(rnd.standard_normal(n)); f = np.fft.rfftfreq(n, 1 / R)
    x = np.fft.irfft(spec / np.maximum(f, 40), n)
    return x / x.std()


for k, (name, parts) in enumerate(TALKS.items()):
    whole = [np.zeros(int(1.0 * R))]
    for p in parts:
        a = tts.generate(p, sid=(11, 11, 17, 24)[k], speed=1.0)
        x = np.array(a.samples); n = int(len(x) * R / a.sample_rate)
        spec = np.fft.rfft(x); spec[np.fft.rfftfreq(len(x), 1 / a.sample_rate) > 7600] = 0
        x = np.interp(np.arange(n) * a.sample_rate / R, np.arange(len(x)), np.fft.irfft(spec, len(x)))
        whole += [x / np.abs(x).max() * .5, np.zeros(int(float(os.environ.get('GAP', 5)) * R))]
    x = np.concatenate(whole); loud = x[np.abs(x) > .02].std(); rnd = np.random.default_rng(k)
    for kind, y in {'clear': x, 'road': x + road(len(x), rnd) * loud * 10 ** (-10 / 20),
                    'purse': .3 * (cut(x, 1200) + road(len(x), rnd) * loud * 10 ** (-12 / 20))}.items():
        (np.clip(y, -1, 1) * 32767).astype('<i2').tofile(f'{out}/drive-{name}-{kind}.pcm')
print(len(TALKS) * 3, 'recordings')
