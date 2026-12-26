# Wake words

The house's own wake words, as **microWakeWord** models: a `<id>.tflite` and its `<id>.json` manifest. The same two
files run on every satellite:

| Satellite | Engine | Where the files go | How the word is chosen |
|---|---|---|---|
| Living room (owl-node on the hub, `assist_satellite.living_room_owl_dsp_living_room`) | owl-node's on-device engine, pymicro-wakeword | `/var/lib/owl-node/wake-models/` on the hub | `select.owl_dsp_living_room_wake_word_model` (and `…_wake_word_model_2`) |
| Bedroom Sleepy-Owl (owl-node on the hub, `assist_satellite.master_bedroom_owl_dsp_living_room_bedroom_assistant`) | the same | the same | `select.owl_dsp_living_room_bedroom_assistant_wake_word_model` (and `…_2`) |

Both owl-node satellites detect on the hub (parliament) from the echo-cancelled mic, so Home Assistant's own
wake stage is not used. There is no fallback behind it: the openWakeWord server Home Assistant used was retired on
2026-12-25 (it had no Hey Nyx model), so if the hub's engine cannot load, the wake word stops until it does.

The Voice PE left this table on 2026-12-25. It is no longer a Home Assistant satellite but a USB accessory of parliament
(`nyx-voice-pe/`): the living room's microphone, with the wake word detected on the hub like everything else.

## Hey Nyx

`hey_nyx/`: trained 2026-12-08 for the voice assistant Nyx. Said "hey nicks".

Since 2026-12-09 it is the only wake word of the house's three satellites (living room and bedroom assistant on
parliament, the bedroom Voice PE, at the time a satellite), after a by-ear trial next to Hey Mycroft in all three rooms; Hey Mycroft is off.

### Why microWakeWord

- The Voice PE can only run microWakeWord, and the owl-node satellites can run either once owl-node loads
  microWakeWord manifests (added with this model). One model then serves every room, with one set of numbers.
- The house already had the whole microWakeWord training set on disk (`~/microwakeword-data` on WiseOwl: the negative
  spectrogram sets, AudioSet, FMA, MIT room impulse responses, and the trainer from the March 2026 run). openWakeWord
  would have needed its ~17 GB ACAV100M negative feature set on top.
- Training an openWakeWord model as well is possible later (the satellites' engine runs both), but there was no need.

### How it was trained (`training/`)

On the NAS, as a one-shot TrueNAS custom app (`training/nas-train.sh`): WiseOwl has no RAM to spare next to Qwen4, and
the NAS has a GPU for sample synthesis and 16 threads for training.

1. **Positives**: 50,000 clips from piper-sample-generator 3.1.0 with the LibriTTS-R model (904 speakers, mixed and
   varied in speed and noise), a third each of "hey nyx", "hey nicks" and "hey, nyx".
2. **Near misses** (negatives the model must not wake on): 21 phrases x 1,200 clips, among them "nyx" and "nicks"
   alone (people will say "ask Nyx"), "hey nick", "hey next", "hey mix", "hey max", "hey alex", "hey mycroft",
   "the knicks" (see `training/lab/hey_nyx.env`).
3. **Augmentation** as microWakeWord's notebook: AudioSet and FMA background at -5..10 dB SNR, MIT room impulse
   responses, EQ, distortion, pitch and gain.
4. **Training**: microWakeWord's MixedNet (the notebook's settings; run 1 batch 16 x 40,000 steps, run 2 batch 128 x 12,000), with the standard
   negative sets (speech, dinner party, no speech) weighted as in the March run, plus the near misses.
5. **Export**: the quantized streaming model; the cutoff is the lowest one with no false accepts on the ambient test
   set (dinner party audio).

Re-run: `training/nas-train.sh stage` (once; copies ~31 GB), `start`, `status` until it says done, `fetch`, `remove`.
A different word: copy `training/lab/hey_nyx.env`, change it, and run with `WORD=<id>`.

The negative and background datasets carry mixed licenses; like every microWakeWord model trained on them, this one is
for personal, non-commercial use.

### Measurements

Run 1 (2026-12-09; batch 16, 40,000 steps, 21 near-miss phrases), which is the model in `hey_nyx/` now. Held-out
sets, none of them seen in training: 96 Piper clips (24 voices x 4 phrasings), 30 clips of the house voice (Chatterbox,
spelled "Hey Nix"/"Hey Nicks" so it says it right), 160 sound-alikes (8 Piper voices x 20 phrases), and 5.4 h of
LibriSpeech test-clean read speech for false wakes. "Music" mixes FMA music in at 10 dB SNR.

| Cutoff | Piper | House voice | Piper, music | House, music | Sound-alikes woke it | False wakes/h (LibriSpeech) |
|---|---|---|---|---|---|---|
| 0.98 (the export's choice) | 65% | 37% | 56% | 10% | 12% | 0.00 |
| 0.96 | 75% | 60% | 67% | 40% | 15% | 0.37 |
| **0.95 (shipped)** | **76%** | **73%** | **70%** | **40%** | **16%** | **0.74** |
| 0.93 | 80% | 77% | 73% | 57% | 18% | 1.11 |
| 0.90 | 83% | 83% | 78% | 60% | 19% | 2.22 |
| 0.83 | 89% | 87% | 81% | 70% | 23% | 3.70 |

For scale, on the same LibriSpeech hours: stock Hey Mycroft 0.19/h, the March Nocturna model 16.1/h.

- The sound-alikes that wake it are "phoenix", "hey mix", "hey next" and "hey necks" (the last is close to the same
  word). "Onyx", "the Knicks", "ask Nyx", "Hey Siri", "Okay Nabu", "Hey Jarvis" and "Hey Alex" never did.
- Its LibriSpeech false wakes are ordinary words ending in "-is"/"-iks" ("fingers", "goddess", "the sea is",
  "knave"): it learned part of "Nyx" without "hey".
- The training run's own streaming test (augmented clips, 5 h of dinner party audio): 0.98 misses 54% with no false
  accepts; 0.83 misses 26% at 0.19/h; 0.60 misses 14% at 1.1/h (`hey_nyx/hey_nyx.roc.txt`).

Run 2 (2026-12-09; the notebook's batch 128 x 12,000 steps, plus 18 more near misses of that "-is/-iks" kind, as
`training/lab/hey_nyx.env` has it now), on the same sets, with run 1 at 0.95 for comparison:

| Model @ cutoff | Piper | House voice | Piper, music | House, music | Sound-alikes woke it | False wakes/h (LibriSpeech) |
|---|---|---|---|---|---|---|
| run 1 @ 0.95 (shipped) | 76% | 73% | 70% | 40% | 16% | 0.74 |
| run 2 @ 0.97 | 67% | 27% | 67% | 17% | 6% | 0.19 |
| run 2 @ 0.95 | 74% | 43% | 72% | 23% | 9% | 0.37 |
| run 2 @ 0.91 (the export's choice) | 83% | 57% | 77% | 40% | 13% | 0.56 |
| run 2 @ 0.85 | 88% | 67% | 82% | 57% | 16% | 1.30 |
| run 2 @ 0.80 | 89% | 67% | 84% | 70% | 18% | 1.85 |

Run 2 is better on Piper voices and on what it must ignore (its own streaming test: 0.91 misses 29% with no false
accepts, against run 1's 54% at 0.98), but at comparable false wakes it hears clean house-voice clips worse (57-67% against 73-83%),
and run 1 already works in both rooms, so run 1 stays the shipped model. Run 2's files are not kept here; to get
run 1 again, set `TRAINING_STEPS=40000`, `BATCH_SIZE=16` and `MODEL_DIR=model` and drop the run 2 near misses.

### Installing

- **owl-node satellites**: copy `hey_nyx.json` and `hey_nyx.tflite` into `/var/lib/owl-node/wake-models/` on the hub
  and restart its dsp container (the select's options are built then). Choose it with the satellite's *Wake word
  model* select, or *Wake word model 2* to keep the old word listening as well.
- **A Voice PE on its stock ESPHome firmware** (none in the house since 2026-12-25): copy both files to `/config/esphome/wake-words/` on Home Assistant, add
  `- model: wake-words/hey_nyx.json` (`id: hey_nyx`) under `micro_wake_word: models:` in the device's YAML, and
  install it from the ESPHome Device Builder (or `owlhouse/scripts/esphome/esphome-run.py install …`). It then appears
  in the device's *Wake word* and *Wake word 2* selects.

### Testing a model

`training/wake_eval.py` scores models the way the satellites run them (streaming, then 2 s refractory):

```bash
wake_eval.py --model hey_nyx/hey_nyx.json --model hey_mycroft positives clips/house clips/piper
wake_eval.py --model hey_nyx/hey_nyx.json negatives librispeech_test_clean/
```

`training/wyoming_tts.py` makes held-out clips from any Wyoming TTS server (the house voice on the NAS, Piper on
WiseOwl). The house voice says "Nyx" as "Nex", so its clips spell it "Hey Nix" / "Hey Nicks".
