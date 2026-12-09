# Wake words

The house's own wake words, as **microWakeWord** models: a `<id>.tflite` and its `<id>.json` manifest. The same two
files run on every satellite:

| Satellite | Engine | Where the files go | How the word is chosen |
|---|---|---|---|
| Living room (owl-node on the hub, `assist_satellite.living_room_owl_dsp_living_room`) | owl-node's on-device engine, pymicro-wakeword | `/var/lib/owl-node/wake-models/` on the hub | `select.owl_dsp_living_room_wake_word_model` (and `…_wake_word_model_2`) |
| Bedroom Sleepy-Owl (owl-node on the hub, `assist_satellite.master_bedroom_owl_dsp_living_room_bedroom_assistant`) | the same | the same | `select.owl_dsp_living_room_bedroom_assistant_wake_word_model` (and `…_2`) |
| Bedroom Voice PE (`assist_satellite.bedroom_voice`) | microWakeWord in the ESP32 firmware | compiled in: `/config/esphome/wake-words/` on Home Assistant, listed under `micro_wake_word: models:` in `home-assistant-voice-0994d0.yaml` | `select.bedroom_voice_wake_word` / `select.bedroom_voice_wake_word_2` |

Both owl-node satellites detect on the hub (parliament) from the echo-cancelled mic, so Home Assistant's own
openWakeWord add-on (`wake_word.openwakeword`, the pipelines' wake word setting) is only their fallback if the hub's
engine cannot load; it has no Hey Nyx model.

## Hey Nyx

`hey_nyx/`: trained 2026-12-08 for the voice assistant Nyx. Said "hey nicks".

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
4. **Training**: microWakeWord's MixedNet (the notebook's settings, batch 16, 40,000 steps), with the standard
   negative sets (speech, dinner party, no speech) weighted as in the March run, plus the near misses.
5. **Export**: the quantized streaming model; the cutoff is the lowest one with no false accepts on the ambient test
   set (dinner party audio).

Re-run: `training/nas-train.sh stage` (once; copies ~31 GB), `start`, `status` until it says done, `fetch`, `remove`.
A different word: copy `training/lab/hey_nyx.env`, change it, and run with `WORD=<id>`.

The negative and background datasets carry mixed licenses; like every microWakeWord model trained on them, this one is
for personal, non-commercial use.

### Measurements

RESULTS_PLACEHOLDER

### Installing

- **owl-node satellites**: copy `hey_nyx.json` and `hey_nyx.tflite` into `/var/lib/owl-node/wake-models/` on the hub
  and restart its dsp container (the select's options are built then). Choose it with the satellite's *Wake word
  model* select, or *Wake word model 2* to keep the old word listening as well.
- **Voice PE**: copy both files to `/config/esphome/wake-words/` on Home Assistant, add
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
