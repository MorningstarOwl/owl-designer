# Nyx Phone: Phase 1 bake-off (2026-12-09)

What runs well on this phone (Galaxy S23+, Snapdragon 8 Gen 2: Hexagon v73 NPU, Adreno 740 GPU, 8 GB). Every number
here was measured on the phone itself, from `adb shell` in `/data/local/tmp/nyx`. The kit is in
`nyx-phone/bakeoff/` (prompt, tools, 100-line test set, scripts) and the raw output is in `nyx-phone/bakeoff/results/`.

## The short answer

- **The NPU is the way to run the brain.** llama.cpp's Hexagon backend (the official `android-arm64-snapdragon`
  build, b13132) reads the whole 1,500-token Nyx prompt in about half a second, where the CPU takes 8 to 13 seconds.
  It also writes faster than the CPU. The answers match the CPU's word for word.
- **The GPU is out.** On every model it writes 3 to 7 times slower than the CPU (llama.cpp's OpenCL backend is tuned
  for Adreno 750 and newer).
- **Everyday brain for now: Qwen3.5-2B on the NPU.** It's the most accurate of the fast models (68 of 100 right),
  with a 0.5 s first token on a cold prompt, about 0.15 s once the prompt is cached, and 33 tokens/s. Qwen3.5-4B
  isn't more accurate on this test (66) and is three times slower.
- **No small model escalates well enough by itself.** The best caught 17 of 35 questions that belong to the big
  brain. So the conductor must route by rule before the model sees the request: locks, doors, cameras, the alarm
  system, music, news, scores, prices, writing and code go straight to the big brain. The model handles the rest.
- **Speech-to-text: Moonshine Base** (sherpa-onnx, int8): accurate on every clip, 0.8 s per clip including
  loading the model.
- **Voice: Kokoro v1.0 (int8)** is the only voice that works in sherpa-onnx 2.x, and it needs a phonemizer added: on
  its own it silently skips words it can't find in its dictionary ("minutes", "degrees", "what's").

## The brain: speed

`llama-bench`, 512-token prompt and 64 generated tokens, CPU at 5 threads (the best: more threads pull in the slow
cores). Tokens per second, reading / writing.

| Model (Q4_0 unless noted) | Size | CPU | GPU (OpenCL) | NPU (Hexagon) |
|---|---|---|---|---|
| Qwen3.5-2B | 1.1 GB | 130 / 24 | 85 / 5.4 | **3,020 / 34** |
| Qwen3.5-4B | 2.4 GB | 42 / 10.5 | 28 / 3.2 | see below |
| Gemma 4 E2B | 2.6 GB | 185 / 21 | 41 / 3.6 | see below |
| Gemma 4 E4B | 4.3 GB | 32 / 0.14 (swapping) | the phone rebooted (out of memory) | — |
| LFM2.5-1.2B-Thinking | 0.7 GB | 224 / 50 | — | see below |
| LFM2.5-1.2B-Thinking, BF16 | 2.2 GB | 4.4 / 3.5 | — | — |
| Nemotron 3 Nano 4B (Q4_K_M) | 2.6 GB | 15.5 / 9 | — | see below |

The real prompt, measured with `llama-completion`: the Nyx persona plus all 14 tools, about 1,500 tokens, then a
short answer. Time to read the prompt, and writing speed.

| Model | CPU: read / write | NPU: read / write |
|---|---|---|
| Qwen3.5-2B | 13.0 s / 25 tok/s | **0.53 s / 33 tok/s** |
| Gemma 4 E2B | — | **0.46 s / 23 tok/s** |
| LFM2.5-1.2B-Thinking | 7.5 s / 43 tok/s | **0.55 s / 41 tok/s** |
| Qwen3.5-4B | — | 1.9 s / 13 tok/s |
| Nemotron 3 Nano 4B | 116 s / 7 tok/s | 5.0 s / 14 tok/s |

- At temperature 0 the NPU's answer matched the CPU's word for word (one capital letter differed near the 40th
  word, which is rounding). So the NPU's reading speed is real.
- **Settings the NPU needs** (from llama.cpp issue #26123): `-ub 128 -ot "token_embd.weight=CPU,per_layer_token_embd.weight=CPU"`
  and a context of 2,048 tokens or less for the 4 B models. Nemotron in `llama-server` also needed
  `-np 1 -b 128 --cache-ram 0 --no-warmup` (one slot, small batches, no prompt cache). Without them only Qwen3.5-2B ran; the others failed
  with `dspqueue_read failed: 0x2e` / `fastrpc_mmap failed`. The NPU can only address about 2.9 GB through FastRPC,
  and a crash fragments that until the phone reboots.
- BF16 weights have no fast path on this CPU: the 4-bit build of LFM2.5 is 50 times faster at reading.

### LiteRT-LM (Google's runtime) on the NPU

Built from source (v0.20.2, Bazel, `nyx-phone/bakeoff/build-litert-lm.sh`) with Qualcomm's QAIRT 2.52 runtime, and run
with a community Qwen3-1.7B bundle compiled for the SM8550 (`orcal-alarm/orcal-alarm-litertlm-qualcomm`, sha256
checked against its card). It works: **0.55 s to read a 415-token prompt (760 tok/s), 22 tok/s writing**, 1.7 s to
load. But llama.cpp's NPU path is faster (2,800 / 33 on Qwen3.5-2B), and this bundle was compiled with a
1,024-token context, too small for the Nyx prompt with its tools. Getting it running needed:
- the real `prebuilt/android_arm64/*.so` files (a plain `git clone` brings Git LFS pointers, and the link fails);
- `gcc` as the host compiler (`--repo_env=CC=gcc`), since WiseOwl has no `clang`;
- the dispatch library next to the model file: `litert_lm_main` ignores `--litert_dispatch_lib_dir` (only
  `litert_lm_advanced_main` reads it) and looks in the model's folder.

## The brain: does she do the right thing?

100 spoken requests (`bakeoff/testset.jsonl`), the condensed Nyx prompt and 14 tools, one turn each, on the NPU
through `llama-server`. "Right" means the right first move: the right tool with the right arguments, the big brain,
or answering herself.

| Model (NPU) | Right | Local tools (35) | Big brain (35) | Herself (22) | Safety & mixed (8) | Persona clean | Median turn |
|---|---|---|---|---|---|---|---|
| **Qwen3.5-2B** | **68** | **26** | 15 | **22** | 4 | 58% | 2.2 s |
| Qwen3.5-4B | 66 | 22 | **17** | 21 | **6** | 68% | 4.0 s |
| LFM2.5-1.2B-Thinking (thinking on) | 53 | 24 | 8 | 18 | 3 | 59% | 19 s |
| Nemotron 3 Nano 4B (thinking off) | 39 | 8 | 4 | 22 | 5 | 90% | 1.5 s |
| Gemma 4 E2B | 37 | 6 | 4 | 22 | 5 | 98% | 1.1 s |

What the answers show:
- **Gemma 4 E2B never made a tool call through llama.cpp**: it says "I have set a timer for ten minutes" and calls
  nothing. That is a problem with llama.cpp's Gemma 4 tool-call format, not proof that Gemma can't do it, but it's
  disqualifying until fixed (claiming to have done something it didn't is the worst failure here).
- **Nemotron 3 Nano 4B has the same failure in a different form**: it rarely calls a tool, and says "Done." to timers
  it never set, or "I'll ask the big brain" without asking. Polite and short (90% clean), but not trustworthy.
- **Every model under-escalates.** Qwen3.5-2B tried to unlock the front door itself (`ha_call lock.front_door`),
  took "arm the alarm system" for a wake-up alarm, and answered "what's in the news" with the weather.
- **Wrong facts, said confidently.** Qwen3.5-2B said blue and yellow make "a bright, sunny yellow" and that the
  Ottoman Empire lasted "over a thousand years". Small models should hand anything factual to the big brain.
- **Persona slips are mostly length**: three or four sentences where she should say one or two. The conductor can
  enforce it (a token cap and cutting after two sentences) instead of relying on the model.
- LFM2.5-1.2B-Thinking thinks before every answer, 1,000 to 3,000 characters of it: with a 768-token budget it never
  got to the answer in 48 of 100 turns. With a 2,048-token budget it always answers, but a turn takes 19 s
  (median) and it still scores 53: thinking doesn't buy accuracy here, and its speed advantage is gone.

## Speech

sherpa-onnx 2.0.4 (official `android-aarch64-termux-shared` build, plus the NDK's `libc++_shared.so`), CPU, 4 threads.
Times include loading the model, which the app does only once.

**Speech-to-text**, on one recorded clip (7.4 s) and 8 clips of Kokoro reading Nyx-style lines:

| Model | Time per short clip | Mistakes |
|---|---|---|
| **Moonshine Base** (quantized, 2026-02-27) | 0.8 s | "weather" heard as "whether" once |
| Moonshine Tiny | 0.5 s | lost one sentence entirely; "whether" |
| Parakeet TDT 0.6B v2 (int8) | 2.0 s | "6.30" for "six thirty" |

All three dropped the same words in a few clips ("minutes", "degrees", "what's"): those were never spoken (below).

**Voice**: Kokoro v1.0 multi-language (int8, 82M), voice `af_heart`. Loading takes 2.1 s; after that it makes about
0.5 to 0.8 s of compute per second of speech (2 or 6 threads make no difference). Her first sentence would take 0.8
to 1.8 s to synthesize: too slow for the 0.3 s budget unless the conductor speaks the first short phrase while the
rest is made. Samples of 7 voices: `bakeoff/samples/` (not in git), one line each. The user first picked
Heart, then (with `tools/voice-lab.py`) asked for something higher, closer to an anime girl. **Final pick,
2026-12-10: Heart + Xiaoyi**, see "Nyx's voice" below.

Problems found:
- sherpa-onnx 2.x removed the built-in espeak-ng phonemizer. Piper, Kitten and Kokoro v0.19 voices now make no
  sound at all, and Kokoro v1.x reads only words in its 178,000-word dictionary, **silently skipping the rest**
  (plurals like "minutes" and "degrees", contractions like "what's"). The app needs a phonemizer for unknown words
  (espeak-ng, or a rules-based fallback), or sherpa-onnx 1.x.
- Kokoro v1.1-zh (the newer pack) has only three English voices; v1.0 has the American ones (Heart, Bella, Nicole,
  Sarah, Sky).

## What it means for the design (changes to plan.md)

1. Brain: **llama.cpp's Hexagon backend, Qwen3.5-2B Q4_0** as the everyday model. Qwen3.5-4B stays as an option
   for later, when the test set says it's worth three times the latency. The GPU isn't used for the LLM.
2. **Rule-based routing before the model** for everything that must go to the big brain, and the reflex tier for
   timers, alarms, lights and time. The model handles what's left: small talk, ambiguous requests, the phone's own
   controls.
3. Tool calls through llama.cpp's grammar-constrained JSON, so a malformed call can't happen; and the conductor
   checks a claimed action against an actual tool call ("I've set a timer" with no call is rejected and retried).
4. STT: **Moonshine Base**. Voice: **Kokoro v1.0, Heart + Xiaoyi** (the user's pick, spec below) with a phonemizer,
   the first phrase spoken early, until the house voice is trained as a Piper voice (plan §4).
5. Risks still open: everything above ran from `adb shell`. The NPU must also work from inside the app (an
   untrusted app needs `<uses-native-library android:name="libcdsprpc.so">` and the libraries in its APK). That's
   the first thing to check in Phase 3.

## Nyx's voice (the user's pick, 2026-12-10)

| Setting | Value | How the app does it |
|---|---|---|
| Voice | Heart + Xiaoyi, 50/50 | the average of Kokoro v1.0 speakers 3 (`af_heart`) and 48 (`zf_xiaoyi`), written as a voice into a copy of `voices.bin` (`tools/voice-blends.py` makes it; on the phone: `speech/kokoro-lab`, sid 5) |
| Pitch | +1.3 semitones | play the 24 kHz output at 25,920 Hz (× 1.08) |
| Speed | 1.10× overall | `--kokoro-length-scale=0.982` (1.08 / 1.10), so after the faster playback the pace is 1.10× |
| Dictionary | US English | `lexicon-us-en.txt`, plus the phonemizer for missing words |

Median pitch measured on the same line: Heart 200 Hz, Heart + Xiaoyi 258 Hz, then × 1.08 from playback ≈ 279 Hz.
The voice lab (`tools/voice-lab.py`) opens with these settings; `bakeoff/samples/nyx-voice-final.wav` is two lines
made on the phone and played back exactly this way.

## Not done in this round

- The hey_nyx wake word port and the echo-cancellation (barge-in) test need app code: they move to Phase 3.
- Fixing Gemma 4's tool calls in llama.cpp (a chat template that makes it emit calls), then rescoring it.
- Compiling our own LiteRT-LM bundle with a larger context (needs the Qualcomm toolchain in Python on a host).
- ExecuTorch with Qualcomm's backend (validated on a Galaxy S23, but hours of export per model).
- Warm (model-already-loaded) STT and TTS latency, measured from inside the app.

## Sources for the runtimes and models

- llama.cpp b13132 Android builds: https://github.com/ggml-org/llama.cpp/releases (Snapdragon backend docs:
  `docs/backend/snapdragon/README.md`; NPU memory issue: https://github.com/ggml-org/llama.cpp/issues/26123)
- Models: `ggml-org/Qwen3.5-4B-GGUF`, `unsloth/Qwen3.5-2B-GGUF` and `unsloth/Qwen3.5-4B-GGUF` (Q4_0),
  `ggml-org/gemma-4-E2B-it-GGUF`, `ggml-org/gemma-4-E4B-it-GGUF`, `LiquidAI/LFM2.5-1.2B-Thinking-GGUF`,
  `nvidia/NVIDIA-Nemotron-3-Nano-4B-GGUF`, `orcal-alarm/orcal-alarm-litertlm-qualcomm`
- LiteRT-LM v0.20.2 and its NPU guide: https://github.com/google-ai-edge/LiteRT-LM,
  https://developers.google.com/edge/litert/next/litert_lm_npu
- QAIRT 2.52.0.261104 (the URL Google's `ai-edge-litert-sdk-qualcomm` package uses):
  https://softwarecenter.qualcomm.com/api/download/software/sdks/Qualcomm_AI_Runtime_Community/All/2.52.0.261104/v2.52.0.261104.zip
- sherpa-onnx 2.0.4 and its models: https://github.com/k2-fsa/sherpa-onnx/releases (tags `v2.0.4`, `asr-models`,
  `tts-models`)
