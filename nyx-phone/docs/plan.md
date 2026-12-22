# Nyx Phone: plan

The Galaxy S23+ becomes a dedicated, always-on Nyx: the same face, idle scenes, ribbon, wake word and personality as
the living room Nyx on parliament. She does her thinking on the phone and calls out to a bigger model only when a
question is beyond her. This document is the plan: what the phone has, how the assistant is built, which hardware
does what, the phases with their exit tests, the risks, and the decisions that are the user's to make.

Status (2026-12-09): **Phase 0 done** (see "Phase 0 record" at the end). The phone runs One UI 9 / Android 17, Nyx is
its device owner and locked home screen, it charges to 80%, and it's on Wi-Fi at 192.168.1.247. The user chose the
reset + Device Owner route (decision 1) and then handed the rest of the project over ("make the best decisions on
your own"). **App v0.2** adds a token-guarded admin API on the LAN (silent self-update, file push, exec, logs,
screenshots, kiosk control, reboot), so the phone no longer depends on USB adb; see "v0.2 record".

Status (2026-12-10): **Phase 1 bake-off measured** (`docs/bakeoff.md`): Qwen3.5-2B on llama.cpp's Hexagon NPU backend
as the everyday brain (prompt read in about 0.5 s), rule-based routing to the big brain before the model, Moonshine
Base for STT, Kokoro v1.0 for the voice (needs a phonemizer); the user picked Heart + Xiaoyi (50/50 blend, 1.10×,
+1.3 st; spec in `docs/bakeoff.md`, "Nyx's voice"). The wake word port and the barge-in test move to Phase 3.

Status (2026-12-10, later): **Phase 2 under way** (see "Phase 2 record"). App v0.3 shows the real face: owl-avatar's
director, scenes, outfits, effects and ribbon ported to Java, every mood and an idle scene checked on the phone.
Then (same day) **app v0.4: Nyx head to toe** at the phone's full resolution (see "Full-body record"). Left: the user's side-by-side check with parliament.

Status (2026-12-10, evening): **Phase 3 (the voice loop) planned and started**; see "Phase 3 plan" at the end.
**App v0.7.0 (M0)**: her brain runs inside the app on the NPU; **v0.7.1 (M1)**: her ears; **v0.7.2 (M2)**: "Hey Nyx"; **v0.7.3 (M3)**: she hears you; **v0.7.4 (M4)**: she speaks in her voice (see "Phase 3 record").

Status (2026-12-11, later): **Phase 4 (the brain) done**, app v0.8.9; see "Phase 4 plan" and "Phase 4 record" at the
end. The held-out exit set scored 100/100 on the phone (right tool or escalation, arguments too); offline she says
she can't reach her big brain. **v0.8.0 (B1)**: she answers out loud; **v0.8.1 (B2)**: reflexes, timers and alarms;
**v0.8.2 (B3)**: the house and the weather; **v0.8.3 (B4)**: the local model with tools, and her memory;
**v0.8.4–0.8.8 (B5)**: the big brain; **v0.8.9 (B6)**: the exit test; **v0.8.10–0.8.13**: short Hermes answers and the user's line picks; **v0.8.15–0.8.18**: the big brain first (see "Big brain first" at the end).
**v0.8.19**: Phase 3's M6 (barge-in) and M7 (captions, tap to talk) are in (see "Barge-in, taps and captions" at the
end); M6's acoustic checks with the user's voice are still open. **v0.8.20**: M8's automated half ran (see "The
offline test" at the end): her first word, her filler, comes 0.52 s after you stop (the bar is 1.5 s; the user
decided on 2026-12-11 that the filler counts), and her answer's own first word 2.1 s, which nothing tried on the
phone's CPU shortens (see "Kokoro's cost"). Left for M8: the user's offline talk.

## 1. What the phone is

Read over adb on 2026-12-09 (full detail in the appendix).

| Part | What it is |
|---|---|
| Model | **Galaxy S23+**, SM-S916U1 (US unlocked, CSC XAG), codename dm2q |
| Software | Android 15, One UI 7, build S916U1UES6DYG5, security patch 2025-08-01 |
| SoC | Snapdragon 8 Gen 2 (SM8550 "kalama"): 1× Cortex-X3 3.36 GHz, 4× A715/A710 2.8 GHz, 3× A510 2.0 GHz; Adreno 740 GPU (Vulkan 1.3, OpenCL); Hexagon v73 NPU (vendor libs `libcdsprpc`, SNPE/HTP v73 present) |
| Memory | 8 GB (7.2 GB visible to Android; 3.1 GB free with the current apps); 256 GB storage, 122 GB free |
| Screen | 6.6" AMOLED, 1080×2340, 120 Hz, density 420 |
| Audio | stereo speakers, 3 microphones |
| Cameras | 4 (50 MP main, 12 MP ultrawide, 10 MP 3× tele, 12 MP front) |
| Sensors | accelerometer, gyro, magnetometer, barometer, front and rear light sensors, proximity, hall sensor, step/motion/pick-up/pocket detectors |
| Radios | Wi-Fi 6E (on TheOwlsNest, 192.168.1.63, 5 GHz, -58 dBm), Bluetooth LE, NFC, UWB, cellular (**no SIM**) |
| Other | fingerprint (ultrasonic), face unlock, vibration motor, flashlight, USB-C 3.2 with DisplayPort out |
| Battery | 4700 mAh, health good, 19% when read; Samsung battery protection is on (`protect_battery=3`) |
| Lock state | bootloader locked, verified boot green, Knox not tripped |
| Contents | a family phone: 23 accounts, a Secure Folder, kids' games, the Home Assistant app. The user says none of it matters. |

### What that means for the design

1. **No root, ever.** US Snapdragon Galaxies can't unlock their bootloader (no OEM-unlock setting exists on this
   build), and there is no practical exploit on a 2025 patch. The user is open to rooting, but it isn't on offer for
   this model. Everything here uses public Android APIs, **Device Owner** powers, and what `adb shell` may do. What
   root would have added, and the workaround for each, is in §9.
2. **8 GB is the hard limit.** Android, the app, a 2–4 B model, speech recognition and TTS all have to fit with room
   to spare. §5 gives the memory budget.
3. **Heat.** A phone is built for bursts. 24/7 plugged-in operation with LLM bursts needs a thermal governor and the
   battery cap (§8).
4. **The screen burns in.** An AMOLED showing the same ribbon and background all day will keep a ghost of them. The
   face must move, dim and sleep (§6).
5. **The USB link is flaky.** While connected, the phone kept dropping between charging and not charging, and adb
   dropped once. Development will move to Wi-Fi adb, and the phone needs a proper charger and cable (§7).

## 2. What she should do

- **Look and act like parliament's Nyx.** The same art and moods (wait, listen, think, talk, happy, puzzled, error),
  the idle scenes and outfits, the weather/time ribbon, sleep at night, tap to talk.
- **"Hey Nyx"** wakes her, using the house's own microWakeWord model. A tap wakes her as well.
- **Think on the phone.** Speech-to-text, the language model and text-to-speech all run on the device. With Wi-Fi off
  she still holds a conversation, sets timers, tells the time and answers what a small model knows.
- **Call out only when needed.** Hard questions, web lookups and the house's bigger tools go to a bigger model:
  first Hermes on WiseOwl, then a cloud model when the LAN isn't there. She says so while it works ("ooh, let me
  think on that one"), and the answer still comes back in her voice.
- **Use the whole phone.** Camera, light, motion, proximity, NFC, Bluetooth, fingerprint, battery as a UPS: each in
  §6 has a job.
- **Be part of the house.** Control Home Assistant, take announcements from it, report her state to it, and show up
  in the owlhouse health checks.

## 3. Architecture

One Android app, **`house.owl.nyx`**, owns the phone. It is the Device Owner, the home screen, and the only app in
lock-task (kiosk) mode. It runs as a set of foreground services that survive the screen being off.

```
 ┌──────────────────────────── Nyx app (Kotlin + NDK) ─────────────────────────────┐
 │                                                                                  │
 │  FACE (Compose canvas)        EARS                      MOUTH                    │
 │  director · scenes · fx  ◄──  AudioRecord(VOICE_COMM)   sherpa-onnx TTS          │
 │  ribbon · captions · cards    + platform AEC/NS         (Kokoro, later a Piper   │
 │        ▲                      ─► Silero VAD             "house" voice)           │
 │        │ state events         ─► microWakeWord hey_nyx        ▲                  │
 │        │                      ─► sherpa-onnx STT              │ sentences        │
 │  ┌─────┴──────────────────────────────┬───────────────────────┴───────────────┐  │
 │  │ CONDUCTOR (one turn at a time: wake → listen → think → speak → barge-in)   │  │
 │  └─────┬──────────────────────────────────────────────────────────────────────┘  │
 │        ▼                                                                         │
 │  BRAIN                                                                           │
 │   1 Reflex   sentence rules: time, timers, alarms, volume, "stop", HA intents    │
 │   2 Local    on-device LLM, Nyx prompt prefilled and cached, ~12 tools           │
 │   3 Big      ask_big_brain → Hermes voice API on WiseOwl → cloud fallback        │
 │   memory: SQLite (turns, facts) + small embedding model for recall               │
 │                                                                                  │
 │  SENSES / HANDS (tools the brain calls, events the conductor hears)              │
 │   camera · presence · light · motion · proximity · NFC · BLE · biometrics ·      │
 │   flashlight · vibration · battery · Home Assistant · local API (:8370)          │
 └──────────────────────────────────────────────────────────────────────────────────┘
          │ LAN                                     │ LAN / tunnel (only on escalation)
          ▼                                         ▼
   Home Assistant (control, weather,         Hermes "voice" profile on WiseOwl
   announcements, sensors)                   (OpenAI-compatible API server)
                                             → its models (deepseek cloud / qwen3.8)
                                             → direct cloud model if WiseOwl is unreachable
```

### Why one native app, and not Hermes in Termux

Hermes does install in Termux (official guide, with known `psutil` build trouble on some phones), and running the
same agent on the phone is tempting. It loses on three counts:

- **Prefill speed.** Hermes's voice prompt (SOUL plus tool schemas) is several thousand tokens. Parliament's Nyx
  already pays 20–28 s on a cold prefill on a much faster machine. On phone CPUs a 4 B model prefills on the order
  of 50–100 tokens/s, so a Hermes-sized prompt would cost tens of seconds every time the cache is lost. The local
  tier needs a compact prompt (~600–900 tokens) that is prefilled once at boot and kept.
- **Lifecycle.** Android kills background processes. A Device Owner foreground service with lock-task mode is the
  supported way to stay alive; Termux depends on wakelocks and turning off the phantom-process killer.
- **Hardware.** Camera, sensors, NFC, biometrics and audio focus are Java/Kotlin APIs. A Python agent would need a
  bridge for each.

Hermes still does what it's best at: it is the **big brain**. The phone already has everything the house's voice
profile has (Home Assistant, memory, music, connections) one network hop away, behind its OpenAI-compatible API
server, which HA's voice pipeline already uses.

### The brain in detail

**Tier 1, reflexes (≈ 10–50 ms).** Hand-written sentence rules, in the spirit of `install-room-intents.py`: what
time is it, set/cancel/check timers and alarms, volume, stop/never mind, good night, lights on/off in this room
(sent to Home Assistant's own intent handler, `POST /api/conversation/process` with the local agent). No model runs.
She still answers in character from a pool of lines with the persona rules applied (no reused line twice in a row).

**Tier 2, local model.** Everything else starts here. The system prompt is a condensed Nyx SOUL (who she is, how she
talks, the safety rules) plus about a dozen tools:

| Tool | Does |
|---|---|
| `get_time` | the real clock (the SOUL's rule: never guess the hour) |
| `timer` / `alarm` | set, list, cancel (Android AlarmManager; works offline) |
| `ha_call` | a Home Assistant service on an allow-listed set of entities |
| `ha_state` | read an entity |
| `weather` | HA's `weather.openweathermap`, cached |
| `remember` / `recall` | the phone's own memory (facts, preferences) |
| `look` | take a picture with the front or rear camera and describe it (on-device vision, §6) |
| `read_text` | OCR what the camera sees (ML Kit, on-device) |
| `flashlight`, `set_volume`, `set_brightness` | the phone's own controls |
| `ask_big_brain` | escalate (below) |

Tool calls are grammar-constrained (JSON schema → GBNF in llama.cpp, or the runtime's own constrained decoding), so a
small model can't emit a malformed call.

**Tier 3, the big brain.** The local model calls `ask_big_brain(question, why)` when it's out of its depth. Rules in
its prompt say when: facts it isn't sure of, anything current (news, sports, prices), multi-step reasoning, code,
house administration, music library requests, or the user saying "think hard" / "ask the big brain". The conductor
also escalates without asking the model when the request needs a tool only Hermes has. Order of targets:

1. Hermes voice profile on WiseOwl (LAN). It already speaks as Nyx (same SOUL), has HA, memory and music.
2. When WiseOwl is unreachable or slow (> 8 s to first token): a cloud model directly (the user's choice in §10),
   with the same condensed SOUL.
3. Offline: she says plainly that she can't reach her big brain right now. She never makes up an answer.

What leaves the phone is limited to the question, a short summary of the conversation, and only the memory facts
that are relevant. Pictures never leave unless the user asked about the picture. Every escalation is logged on the
phone (what was sent, to whom, how long it took) and can be read in the settings screen.

**Memory.** SQLite on the phone: every turn (kept 30 days), a facts table the model writes through `remember`, and
embeddings from a small model (EmbeddingGemma-300M or bge-small, ONNX) for `recall`. Sync with Hermes's memory is a
later decision (§10).

### The model choice is made by measurement

The model and runtime are picked in Phase 1 by a bake-off on this phone, not from published numbers. The research so
far: nobody has published reliable numbers for the 8 Gen 2 with the 2026 stacks; on newer chips Qualcomm's Genie
reaches ~50 tokens/s on a 1 B model; NPU paths win mostly on prefill; decode speed on CPU and NPU is similar; the
llama.cpp OpenCL backend is reported *slower* than CPU on an 8 Gen 2 (Adreno 740 isn't on its tested list).

| Runtime | Strength | Weakness |
|---|---|---|
| **llama.cpp** (CPU, NDK) | any GGUF model, KV-cache reuse, grammar-constrained tools, easy to update | CPU prefill is slow; heat |
| **LiteRT-LM** (Google, GPU/NPU) | Gemma 4 E2B/E4B with vision and audio input; Qualcomm NPU support | fewer models; NPU builds per SoC |
| **Qualcomm Genie / QNN** (AI Hub models) | fastest prefill on the Hexagon NPU | precompiled per model and SoC; few models; tool-calling is on us |

Candidate models: **Qwen3.5-4B** and **Qwen3.5-2B** (native tool calling, GGUF and LiteRT builds exist), **Gemma 4
E4B** and **E2B** (vision and audio input, LiteRT-LM). Each runtime/model pair is measured on:

- time to first token with the prefilled Nyx prompt and a 40-token question; prefill and decode tokens/s
- resident memory, and memory with STT and TTS loaded alongside
- skin/CPU temperature and the speed after 10 minutes of back-to-back turns
- a 100-utterance Nyx test set: correct tool and arguments, correct "escalate or not", persona rules kept (no emoji,
  one or two sentences, no invented facts)

A likely outcome is a 4 B model as the everyday brain with the 2 B one as the thermal fallback, but the numbers
decide.

## 4. The voice loop

| Step | Choice | Notes |
|---|---|---|
| Capture | `AudioRecord`, source `VOICE_COMMUNICATION`, 16 kHz mono | engages the platform's echo canceller and noise suppressor, so she hears "Hey Nyx" over her own voice (barge-in) |
| Voice activity | Silero VAD (ONNX) | also ends the utterance (~400 ms of silence) |
| Wake word | **microWakeWord `hey_nyx`** (owl-designer `wake-words/hey_nyx/`) on the TFLite runtime | the TFLM micro-frontend (C) builds with the NDK so the features match training exactly; the cutoff in `hey_nyx.json` (0.95) applies as is. Fallback: openWakeWord retrained on the same data. |
| Speech-to-text | **sherpa-onnx** | first try Parakeet-TDT 0.6B v2 (int8) on each VAD segment; Moonshine v2 as the faster option; sherpa-onnx 1.13.6 has QNN (Hexagon) builds of both |
| Text-to-speech | **sherpa-onnx Kokoro-82M** (int8), sentence by sentence | the voice that sounds closest to the house voice; see "her voice" below |
| Turn-taking | the conductor | speaks the first sentence while the rest is generated; "Hey Nyx" or a tap during speech stops her |

**Latency target:** under 1.5 s from the end of speech to her first word for reflexes and short local answers
(VAD 0.4 s + STT 0.2–0.3 s + first token 0.3–0.6 s + first TTS sentence 0.2–0.3 s), and filler speech within 1 s
whenever she escalates.

**Her voice.** The house voice is Chatterbox Turbo on the NAS, far too big for a phone. Two ways to keep it:
(a) use the NAS's house-voice over Wyoming when at home and Kokoro elsewhere (her voice would change mid-day, which
is odd), or (b) **train a phone-sized voice from the house voice**: have Chatterbox read 1–2 h of text on the NAS,
train a Piper (VITS) voice from it, and run that in sherpa-onnx. (b) is the plan, as a Phase 3 add-on; Kokoro fills
in until then.

## 5. Memory budget (8 GB)

| What | Estimate |
|---|---|
| Android + One UI with the bloat removed | 2.5–3.0 GB |
| Nyx app: UI, frames cache (1080-wide frames, decoded on demand) | 0.25–0.4 GB |
| LLM 4 B at 4-bit + 4k KV cache | 2.6–3.0 GB (2 B: 1.5 GB) |
| STT (Parakeet 0.6B int8) + VAD + wake word | 0.6–0.7 GB |
| TTS (Kokoro int8) | 0.15–0.3 GB (measured in M4: the fp32 model we ship adds ~0.75 GB PSS) |
| Embedding model (loaded for recall only) | 0.1–0.3 GB |
| Vision (on demand, then unloaded) | Gemma 4 E4B's vision tower loads only when needed |
| **Total** | **6.2–7.7 GB** with a 4 B model: tight. With a 2 B model it is comfortable. |

So: everything that isn't needed every turn loads on demand; Samsung's "RAM Plus" swap stays on as a cushion; the
app watches `onTrimMemory` and drops to the 2 B model rather than get killed.

## 6. Every part of the phone, and its job

| Hardware | Job |
|---|---|
| **Screen** | Her face (below). Burn-in care: the ribbon slides and changes side, idle frames are always moving, the panel dims after 2 minutes with nobody around and goes black (not just dark) when the room is dark or empty at night. |
| **Microphones** | Wake word, conversation, barge-in. Flipping the phone face-down mutes the microphones (and she shows it). |
| **Speakers** | Her voice, timers, alarms. Later a Music Assistant player (squeezelite-style) so "play some music here" works. |
| **Front camera** | Presence: on-device face detection (ML Kit / MediaPipe) a few times a second at low resolution. Someone walks up → the screen wakes and she looks at them: her eyes follow the face (the `eyes-open-l/r/u…` frames already exist). Optional and opt-in: recognize household members on the phone to greet them by name and tell who is talking. `look` tool for "what do you think of my outfit". |
| **Rear cameras** | `read_text` (letters, labels, recipes), QR codes, "what is this" with the phone held up. |
| **Light sensors** | Screen brightness; the room going dark at night puts her to sleep sooner than the clock alone; a lamp coming on in the morning wakes her. |
| **Proximity** | Wave at the screen to talk (no wake word); a hand held over it hushes her. |
| **Motion sensors** | Picked up → she notices ("whoa, where are we going?") and switches to handheld mode; put down → back to the stand. Face down → mute. A knock on the table → wake (if it tests well). |
| **Barometer** | Pressure trend for the weather ribbon ("pressure's dropping, bring an umbrella"). |
| **GPS** | Only when she's taken out of the house: local weather and "where am I". |
| **Wi-Fi** | LAN to HA and WiseOwl; "am I home" from the network she is on. |
| **Bluetooth LE** | Presence: which household phones/watches are near (by their HA companion beacons), and BLE thermometers if the house has any. |
| **NFC** | Tags around the house start routines: a tag on the nightstand for "good night", one by the door for "leaving". |
| **Fingerprint / face** | Confirms sensitive commands: unlocking a door or disarming something asks for a fingerprint on the phone (BiometricPrompt). |
| **Vibration, flashlight** | A buzz when she wakes; the flashlight on request, and as a visual alarm. |
| **Battery** | A built-in UPS: she stays up through power cuts and tells HA when she is running on battery. |
| **NPU / GPU / CPU** | Models: NPU for STT/LLM prefill if the bake-off says so, GPU for the face, CPU for the rest. |
| **USB-C** | Charging. Later: DisplayPort out to a TV (her face on the big screen), a USB microphone or Ethernet if needed. |
| **UWB** | No job. Samsung keeps UWB ranging to its own apps and tags; noted for completeness. |
| **Cellular** | No SIM today. If one is added, calls and texts become possible (she answers, takes messages); out of scope. |

### The face

A Kotlin port of `owl-avatar`: `director.py`, `scenes.py`, `fx.py` and the ribbon, drawn on a Compose canvas. The
behaviour stays the same so both Nyxes feel like one person: the same states, scene timing, day parts, wake reactions,
outfits, night hours and twirl. Both read one shared scene table (moved to a JSON file in owl-avatar) so a new scene
reaches both.

The art is rebuilt for the phone rather than scaled up: the source pictures are 1500×2000 and 1792×2400, so the
existing build scripts get a `--size 1080x1440` option. The phone screen is taller than parliament's 3:4 panel, so
the layout in portrait is:

```
┌──────────── 1080 ────────────┐
│ ribbon: weather · time · mood│ ~110 px
│                              │
│        Nyx (1080×1440)       │
│                              │
├──────────────────────────────┤
│ stage: captions of what was  │ ~790 px
│ said, timers, now playing,   │
│ camera preview when looking, │
│ escalation indicator         │
└──────────────────────────────┘
```

The stage is drawn in the same pastel style as the ribbon and fades out when she's idle, so at rest the screen is
mostly her.

## 7. Setting up the phone (Phase 0)

1. **Update the firmware first**, to the newest One UI 8 / Android 16 build for SM-S916U1 (the phone is on a 2025-08
   patch; it will sit on the LAN with a camera and microphones, always on).
2. **Factory reset.** This erases everything, including the Secure Folder and the 23 accounts. Device Owner mode
   requires a phone with no accounts and no second user, so a reset is the only way.
3. At setup: **no Google or Samsung account**, Wi-Fi on TheOwlsNest, and in Wi-Fi settings "MAC address type: phone
   MAC" so the DHCP reservation holds. Turn on developer options, USB debugging and wireless debugging.
4. Install the Nyx app (a skeleton at first) and make it the owner:
   `adb shell dpm set-device-owner house.owl.nyx/.admin.NyxAdminReceiver`. A Google account can be added afterwards if
   the Play Store is wanted for anything.
5. **Debloat** through Device Owner (`setApplicationHidden`, reversible) and `pm disable-user`: Bixby (and its voice
   wake, which holds the microphone/DSP), Google Assistant hotword, Samsung Free, AR Zone, kids apps, games. Keep the
   Home Assistant app only if its sensors are wanted (§10).
6. **Charging.** Battery protection "Maximum" (stops at 80%); fast charging off (less heat); a 25 W USB-PD wall
   charger and a good cable; the phone on a stand in portrait, speakers not covered. `stay_on_while_plugged_in` is
   left off: the app keeps the screen on only while someone is there.
7. **Network.** DHCP reservation for the phone (name `nyx-phone`), adb over Wi-Fi for development, the Nyx local API on
   port 8370 (token-protected) for HA and the house.
8. **System settings** the app needs: battery optimization off for Nyx, "Disable child process restrictions" on,
   notifications silenced, screen lock none (the kiosk is the lock), auto-updates of the system at night only.

**Exit test:** the phone boots straight into Nyx (a blank face is enough at this stage), survives a reboot and a
power cut, holds at 80% charge on the charger, and is reachable by Wi-Fi adb.

## 8. Running 24/7

- **Thermal governor.** The app reads the battery and skin temperatures (`PowerManager` thermal status). Above
  "moderate" it switches to the 2 B model, lowers the frame rate to 15 fps and pauses face detection; above "severe"
  it stops local generation and escalates everything until it cools.
- **Watchdog.** Lock-task mode plus a foreground service restarts after a crash; a `JobScheduler` heartbeat checks the
  audio loop is alive (frames read in the last 10 s) and restarts it if not.
- **Updates.** WiseOwl serves new builds; as Device Owner the app installs them silently and restarts itself
  (`PackageInstaller`, no prompt). Models are downloaded to app storage over the LAN, checked by SHA-256.
- **Health.** A new owlhouse check (`scripts/checks/nyx-phone.sh`) reads the app's `/health`: uptime, battery and
  temperature, model loaded, wake-word alive, last turn, escalation errors. The workers then watch her like the rest
  of the house.
- **Soak test.** 72 hours on the charger with scripted turns every few minutes before calling it done.

## 9. What root would have added, and what replaces it

| With root | Without it |
|---|---|
| A hard charge limit at any level, or bypass charging | Samsung's 80% protection (and "pass-through" while busy where One UI offers it) |
| Pinning CPU cores and governors | App-level throttling and the thermal governor (§8); `PerformanceHintManager` |
| Capturing all system audio | Not needed: she only listens to the microphones, and knows what she herself plays |
| Running Linux services (e.g. a full Hermes) as daemons | The app's foreground services; Hermes stays on WiseOwl |
| Deep system changes (removing system apps) | Device Owner hides and disables them (reversible) |

Nothing in the goals needs root.

## 10. Decisions for the user

| # | Decision | Recommendation |
|---|---|---|
| 1 | Factory reset and Device Owner kiosk (the phone is only Nyx), or keep it a normal phone with Nyx as an app | **Reset + Device Owner.** Without it Android will kill her, other apps will take the microphone, and burn-in care is weaker. |
| 2 | Does she ever leave the house? | Plan for **home first**, with "handheld mode" for carrying her around the house. Off-LAN use needs decision 3. |
| 3 | The cloud fallback when WiseOwl can't be reached | A **direct cloud model** with a key kept on the phone (e.g. the same deepseek-v4.1-flash cloud the voice profile uses, or Claude), or route through a tunnel to WiseOwl. |
| 4 | Her voice on the phone | **Kokoro now, a Piper voice trained from the house voice later** (§4). |
| 5 | Face recognition of household members | **Opt-in, on the phone only**, after presence detection works. The phone's kids' apps suggest children in the house: only with everyone's consent. |
| 6 | Home Assistant token | Reuse Hermes's, as owl-avatar does (the house rule so far), or give the phone its own so it can be revoked alone. **Its own** is safer for a device that could walk out of the house. |
| 7 | Memory | Phone-only memory at first; sharing with Hermes's memory later if wanted. |
| 8 | Where the app is built | **GitHub Actions** for builds (the repo already builds owl-node and the add-on there). WiseOwl has ~1 GB of free RAM next to Qwen, so local Gradle/NDK builds there risk freezing it, as big loads have twice before; quick local builds only with a capped Gradle heap. |

## 11. Phases

Each phase ends with a test the user can see or hear.

| Phase | What | Exit test |
|---|---|---|
| **0. Prepare the phone** | §7: firmware, reset, Device Owner skeleton app, debloat, charging, network | boots into the Nyx app; survives reboot; 80% cap holds; Wi-Fi adb |
| **1. Bake-off** | LLM runtimes × models (§3), STT, TTS, hey_nyx port, AEC barge-in test; results in `nyx-phone/docs/bakeoff.md` | a numbers table and the choice of model, runtime, STT and TTS, agreed with the user |
| **2. Face** | Kotlin port of owl-avatar, art rebuilt at 1080 wide, ribbon, stage, night mode, burn-in care, demo mode | side by side with parliament, she looks and idles the same |
| **3. Voice loop** | "Hey Nyx" → STT → local model (no tools) → TTS; tap to talk; barge-in; captions | a spoken conversation with Wi-Fi off; median end-of-speech → first word < 1.5 s (her filler counts: the user, 2026-12-11) |
| **4. Brain** | reflexes, tools, memory, escalation to Hermes and cloud, filler lines, escalation log; 100-utterance test set | ≥ 95% right tool/escalation on the set; persona rules kept; offline she says she can't reach her big brain |
| **5. Senses** | presence + gaze, light/dark sleep, pick-up/face-down, wave-to-talk, NFC tags, fingerprint for sensitive commands, BLE presence | each sense shown working in a short demo |
| **6. House** | HA announcements to the phone, sensors to HA, Hermes can push reminders, owlhouse health check, Music Assistant player | "announce dinner is ready" plays on the phone; the check reports OK. Announcements no longer depend on the app being in front: her voice starts with the service (NyxService.onCreate), so a reboot no longer drops them |
| **7. Harden** | thermal governor, watchdog, silent self-update, 72-hour soak | 72 h with no hang, no crash loop, temperature within limits |
| Later | the house voice as a Piper voice; TV via DisplayPort; a SIM; a LoRA of Nyx's style for the local model trained on the NAS GPU from her transcripts | — |

## 12. Risks

| Risk | What we do |
|---|---|
| The local model is too slow or too dumb for tools | Bake-off first; reflexes cover the common commands; escalate more often; 2 B + more reflexes as the floor |
| Wake word false triggers from her own voice or the TV | Platform AEC + mute the wake word while she speaks except for barge-in at a higher cutoff; tune the cutoff per device |
| microWakeWord's front end doesn't match on Android | Build the same TFLM micro-frontend C code with the NDK; compare features against Python on recorded audio |
| Heat on the charger | Thermal governor, fast charging off, 80% cap, stand with airflow |
| Burn-in | §6 measures; screen black when nobody's there |
| Samsung kills or pauses the app | Device Owner + lock task + foreground service; battery optimization off; verified in the soak |
| One UI updates change behaviour | Updates only at night, after a check; the app watches its own health after each |
| WiseOwl memory pressure from new load | The phone only *calls* Hermes's existing API; no new models on WiseOwl |
| Privacy: an always-on camera and microphone | All perception stays on the phone; face-down mute; escalation log; camera frames never stored |

## Appendix: device inventory (2026-12-09)

```
ro.product.model = SM-S916U1          ro.product.device = dm2q
ro.build.version.release = 15 (SDK 35) ro.build.version.oneui = 70000
ro.build.display.id = AP3A.240905.015.A2.S916U1UES6DYG5
ro.csc.sales_code = XAG               ro.build.version.security_patch = 2025-08-01
ro.boot.flash.locked = 1              ro.boot.verifiedbootstate = green
ro.boot.warranty_bit = 0              ro.oem_unlock_supported = (empty)
ro.soc.model = SM8550                 ro.board.platform = kalama
CPU max freqs: 2016000 2803200 3360000
MemTotal 7243900 kB, MemAvailable 3117864 kB; /data 223G (101G used)
Screen 1080x2340, density 450 (override 420)
Features: vulkan 1.3 compute, opengles aep, nfc (+hce, ese), uwb, bluetooth_le, wifi aware/direct, fingerprint, telephony
Vendor NPU libs: libcdsprpc.so, libSNPE.so, libSnpeHtpV73Stub.so
Battery: health good, 4.7 Ah, protect_battery=3, adaptive_fast_charging=1, pass_through=0
Network: Wi-Fi 6 (11ax) 5260 MHz, 192.168.1.63, randomized MAC; no SIM
Users: 0 (Owner), 150 (Secure Folder); 23 accounts
```

Sensors: LSM6DSO accelerometer/gyro, AK09918 magnetometer, LPS22HH barometer, STK33911 front light + proximity,
TSL2585 rear light, hall sensor, plus Samsung's derived detectors (pick-up, pocket, tilt, wake-up motion, drop, step).

## Sources consulted

- On-device LLMs: [Qualcomm Llama 3.2 1B on AI Hub](https://huggingface.co/qualcomm/Llama-v3.2-1B-Instruct),
  [NPU efficiency study (2026)](https://arxiv.org/html/2607.05475v1),
  [ExecuTorch, llama.cpp and MNN compared](https://www.alephzerolabs.com/blog/on-device-llm-android-native-2026),
  [llama.cpp OpenCL backend docs](https://raw.githubusercontent.com/ggml-org/llama.cpp/HEAD/docs/backend/OPENCL.md),
  [LiteRT-LM NPU guide](https://developers.google.com/edge/litert/next/litert_lm_npu),
  [LiteRT-LM Gemma 4](https://ai.google.dev/edge/litert-lm/models/gemma-4),
  [Gemma 4 at the edge](https://developers.googleblog.com/bring-state-of-the-art-agentic-skills-to-the-edge-with-gemma-4/),
  [Qwen3.5 small models (Unsloth)](https://unsloth.ai/docs/models/qwen3.5.md)
- Speech: [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx), [releases](https://github.com/k2-fsa/sherpa-onnx/releases)
- Hermes on Android: [Termux guide](https://hermes-agent.nousresearch.com/docs/getting-started/termux),
  [install issue](https://github.com/NousResearch/hermes-agent/issues/31415)
- Device owner and kiosk: [lock task mode](https://developer.android.com/work/dpc/dedicated-devices/lock-task-mode),
  [dedicated devices](https://developer.android.com/work/dpc/dedicated-devices),
  [FreeKiosk adb guide](https://raw.githubusercontent.com/RushB-fr/freekiosk/main/docs/adb-configuration.md)
- Bootloader: [Samsung restricts unlocking on One UI 8](https://www.gsmarena.com/samsung_restricts_bootloader_unlocking_on_one_ui_8_devices-news-68788.php)

## Phase 0 record (2026-12-09)

- Firmware: S916U1UES6DYG5 (One UI 7, 2025-08) → DYI3 → One UI 8 EYJ5 → (updates the phone took by itself) →
  FZI1 (2026-09) → **One UI 9, Android 17, S916U1UES8GZK4, patch 2026-11-05**. "Your software is up to date."
- Factory reset, set up with no Google or Samsung account, no screen lock, Wi-Fi with the phone's own MAC
  (bc:10:7b:76:ff:36; the old randomized one had 192.168.1.63). The phone is now **192.168.1.247**, on 6 GHz.
- `setup/phase0.sh`: Nyx installed and made device owner; 21 apps disabled for user 0 (Bixby and its voice wake, the
  Google app, Gemini, Android System Intelligence, Samsung extras, Facebook/OneDrive stubs); fast charging off; Nyx on
  the Doze allow-list; time zone America/Denver.
- Battery protection set in Settings: On, Maximum, 80% (`battery_protection_threshold=80`).
- Exit tests: `/health` answers on the LAN with `device_owner: true, lock_task: locked`; after `adb reboot`, with no one
  touching the phone, Nyx was back (kiosk locked, no lock screen) and `/health` answered **53 s** after the reboot.
- Findings:
  - USB from WiseOwl: the first port could not supply enough current (the battery drained while "charging") and
    dropped the link; the USB-C port on bus 5 charges at 1.0–1.5 A and holds the link. A USB-C hub with power
    passthrough made the phone the USB host, so WiseOwl could not see it (useful later for USB Ethernet or a mic).
  - After the post-setup reboot, adb came back `unauthorized`: "Always allow" had not been kept, and a person has to
    tap Allow. v0.2 of the app adds its own authenticated admin API on the LAN so day-to-day work doesn't depend on
    adb.
  - At 100% charge on the charger the phone sat at 40–41 °C with thermal status "moderate": the 80% cap matters.

## v0.2 record (2026-12-09)

- The app serves one HTTP API on port 8370 (`ApiServer`): `/health` stays open; everything under `/admin` needs the
  bearer token from `~/.config/nyx-phone/api.token`, made by `build.sh` and compiled in (not in git). The host client
  is `tools/nyx`. Routes: info, install (PackageInstaller, silent as device owner; the result is kept in preferences
  because a self-update kills the process), files (put/list/delete under the app's files dir, sha256 checked, no
  escaping the dir), exec (shell as the app, cwd = files dir, `$NYX_LIB` = native libs), logcat, screenshot (PixelCopy
  of Nyx's window), dev (unlock, lock, apply, reboot, release).
- The app is no longer testOnly, because PackageInstaller refuses testOnly APKs. Giving up device ownership is now
  `tools/nyx dev release` (`clearDeviceOwnerApp`), not `dpm remove-active-admin`.
- Native programs ship inside the APK (`app/jni/arm64-v8a/lib*.so`, `extractNativeLibs`), because Android 10+ won't let
  an app execute files it wrote itself.
- Tested on the phone: no token / wrong token → 401; `../` and `%2e%2e` paths refused; a 5 MB push with matching
  sha256; exec and its timeout; logcat; a 1080×2340 screenshot; `install` over Wi-Fi → `INSTALL_SUCCEEDED`, back up and
  locked in 6 s; unlock → Settings in front, lock → back in kiosk; `dev reboot` → `/health` answering in 39 s, locked,
  and USB adb still authorized.
- The adb "Allow" prompt is hidden by the kiosk. If adb ever needs authorizing again: `tools/nyx dev unlock` puts
  Settings in front, the prompt can then be seen and tapped, and `tools/nyx dev lock` returns to the kiosk.

## Phase 2 record (2026-12-10)

- **The port** (`app/src/house/owl/nyx/face/`): `Director` (director.py, line for line), `Rig` (app.py's frame-mode
  Rig: cross-fades, the set's think bubbles, the layer effects, the night's blue multiply), `Fx` (fx.py's particles,
  gum bubble and sparkle twirl, drawn as shapes so they stay sharp), `Ribbon` (weather, time, mood, the same icons),
  `Weather` (weather.py), `FaceView` (layout, frame loop at the pose's fps, taps, drift, tests). Java and Android's
  Canvas rather than Kotlin and Compose: the app is built without Gradle, and the drawing maps one to one.
- **One Nyx, two screens**: `app/build.sh` copies owl-avatar's art into the APK (everyday frames, the five outfits,
  the 47 scene pictures, the effect pieces) and `tools/export-avatar.py` exports scenes.py and director.py's tables
  to JSON, so a new scene or timing change in owl-avatar reaches the phone at its next build. (The plan's shared
  JSON file in owl-avatar isn't needed: its Python stays the source.)
- **Layout**: everything is drawn in owl-avatar's 480×640 space, scaled 2.25× to the screen's width. Her picture
  stands on the bottom edge, since it cuts off at her waist; the ribbon sits under the camera cutout and the caption
  stage is the room between them (the plan's sketch had the stage below her).
- **Home Assistant**: `files/ha.json` on the phone (url and token, copied from Hermes's `.env` like owl-avatar's
  install.sh does; never in git or the APK, never logged). Plain HTTP is allowed to 192.168.1.172 only
  (`res/xml/network_security.xml`).
- **Night and burn-in**: night hours 22:00–07:00 (`files/face.json` can change them); she falls asleep 30 s after the
  last activity, in her nightgown, the screen multiplied towards blue and the panel at 1%; awake at night 50% at
  most; by day the system's auto-brightness. The whole screen drifted up to 8 px every minute until v0.7.x; the user found it disorienting, and her idle moves and scenes already keep the picture changing, so it was removed (2026-12-11). The same day her idle sway and breathing bob (her whole picture moving a few px, on both screens) went too: she stands still but for her blinks, glances, moods' hops, scenes' moves and the hair physics.
- **Tests**: `tools/nyx face CMD [ARG]` (state, error, demo, tap, oops, twirl, next, scene, night, say) through
  `POST /admin/face`. Checked on the phone with screenshots: calm, listening, processing, responding with a caption,
  happy (wink), oops, offline, the twirl into the bathrobe, coffee with steam, the coffee wake reaction, asleep with
  zzz. The weather showed partly cloudy, 34 °F.
- **Cost**: about 12% of one core while idle-animating, 430 MB (PSS; 240 MB of decoded pictures, 164 MB of
  textures), frames load in 0.1 s, battery 30 °C. RGB_565 or loading scene pictures on demand would halve the memory
  if the brain needs it.
- **Left**: rebuild the art at 1080×1440 (owl-avatar's art scripts work at 1500×2000 and shrink at the end, so a
  `--size` option there; the renderer already takes any picture size); the user's side-by-side check with parliament.

## Full-body record (2026-12-10, app v0.4)

- **The user's design**: she stands head to toe on the tall screen. Everyday: white tee, black jeans, bright red 6-inch
  stilettos, wider hips (the user's pick, stand 7). Bathrobe (shorter, pockets, the shoulder bunny): pink bunny slippers.
  Workout: hot pink sneakers (and her high ponytail, added to the pick so it matches the workout scenes). Claude chose the
  rest: bikini pink flip-flops, nightgown barefoot, snow coat white snow boots.
- **The pictures**: 65 Gemini pictures, every one picked by the user from candidates: the standing picture, two poses
  (fists up, hand in hair), five outfits, and every scene frame head to toe (the old waist-up scene picture attached for
  the pose and props, the legs written per scene: dance steps, toe taps, a squat for the dumbbells). Picks are in
  `~/Desktop/Avatar-images/full/picks` (not in git); prompts in owl-avatar's `art/full-prompts.json`, tool
  `art/gemini_full.py`.
- **New scenes** (in owl-avatar's `scenes.py`; parliament skips them, it has no waist-up pictures): **lollipop**
  (thoughtfully enjoying a big swirl lollipop; the user asked for it), **jumping** (jumping jacks, now and then
  instead of the dumbbells, like music turns into dancing), **posing** (fashion poses in her stilettos).
- **The pillow**: the user saw the sleep frames' pillow change shape. Redrawn from the kept sleep frame with the pillow
  locked (and waking is now a sleepy peek over the pillow, both arms on it: rubbing her eye gave her three arms), on
  the phone and on parliament (`frames-scenes/sleep-deep`, `sleep-wake`).
- **The build** (owl-avatar `art/build_full.py` → `app/art-full/`, 20 MB): pictures 1080×1920. Her expressions are
  parliament's own (build_body/build_outfits run at full size, every expression on the standing face), laid onto the
  full-body face as small patches: her head found by matching, eyes/brows/mouth feathered in, skin colour matched,
  sweat drops as their own pixels. Effects are drawn through each set's map from the waist-up space, so scenes.py and
  the director stay shared.
- **The app**: a frame is a pose picture plus a face patch; scene pictures load when their scene starts (10 kept);
  dance steps and jumping jacks switch almost without a cross-fade (two of her showed otherwise). 300 MB, about 11% of
  a core, 29 °C.
- **Earring (v0.4.1)**: the confused, surprised and thinking frames showed a drop earring instead of the hoop. Gemini had
  drawn one on the puzzled (hand in her hair) pick; the standing pick's hoop is grafted onto it now
  (`gemini_full.py --graft puzzled stand 618 380 660 452`; the pick as it was is in `picks-replaced/`). Parliament's
  puzzled frames had specks of the cut-out drop earring's shine left below the hoop; `build_body.py` cuts those too.

## Hoop and physics record (2026-12-10, app v0.5)

- **Bigger gold hoops**: the user picked candidate 16 of `gemini_full.py --fix stand 7` (a medium plain gold hoop,
  about half her ear's height). The ring was cut out along a fitted ellipse into `owl-avatar/art/source/jewelry/
  hoop.png` (+ `hoop.json`: its place on the standing pick and its pivot, the top of the ring, which passes behind her
  earlobe). Parliament: `build_body.py rehoop()` paints out the small hoop of the waist-up pictures and hangs the
  sprite (everyday, cheer, puzzled, bathrobe, bikini, nightgown; not the snow coat's earmuffs or the workout picture's
  own gold hoop). Phone: the picks have it grafted in (`gemini_full.py --graft ... --was`, originals in
  `picks-replaced/`), but `build_full.py` saves the pose pictures without it (an earring-free Gemini edit,
  `picks/stand-bare.jpg`, laid into the hoop's footprint) and ships the sprite: the app hangs and swings it.
- **Physics** (`app/src/house/owl/nyx/face/Physics.java`): her body's motion is the anchor: where the director draws
  her (sway, breathing, the moods' bounces, now unrounded: `Pose.at`) followed through a short critically damped
  spring, plus the scenes' own moves (`Physics.MOVES`: a hop on each jumping jack, side steps in the dance, a dip per
  workout rep, toe-tap bobs, hip shifts in the poses). Each change in its velocity is an impulse on the soft parts:
  her chest (2.6 Hz spring, mostly up-down), her hair (1.5 Hz, mostly sideways) and the hoop (a 2 Hz pendulum; at
  1.4 Hz the jumping jacks pumped it to its limit). A twirl ends with a kick. Rig bends the pictures with a mesh
  (`drawBitmapMesh`, 27 cells across; the face patch through the same field) in three soft regions hung off each
  picture's face centre (`"heads"` in the manifests); her face never bends. Scene pictures have their earring drawn
  in: there the region under it swings with the pendulum. Pictures with her hands on her chest don't bounce it.
- **Measured** (`tools/nyx face status` reports the springs, fps and draw time): 30 fps while anything moves, about
  1 ms a frame; jumping jacks move her chest and hair about ±5 units and the hoop a few degrees, the dance swings the
  hoop about ±10°, everything settles within a second or two of her stopping.
- Parliament got the same physics the same day (`owl-avatar/owl_avatar/soft.py`, numpy: about 13 ms a frame on the Pi 5
  while she moves; the region shapes are cached per face position), with the phone's short step fade between scene
  pictures. Its earrings are drawn in, so they swing as the phone's scene pictures' do.
- App v0.5.1: dance-3's lowered arm ended at the wrist (drawn so by Gemini). The user picked candidate 5 of four
  with her hand drawn in; only its arm was grafted into the pick (the old one is in picks-replaced/). Parliament's
  waist-up dance-3 crops above the hand, so it needed nothing.
- App v0.5.2: the workout rep was a squat (her whole body jumped between up and down). It's now a curl like
  parliament's: workout-down and workout-wake are edits of workout-up with only her arms and face changed (user's
  picks: candidates 4 and 4), and the prompt for workout-down says so. The rep's body move in Physics.java and
  owl_avatar/soft.py is now a 1-unit bob instead of the squat's dip.
- App v0.5.3, after a check of all 56 scene pictures:
  - Dark green-grey blotches on her jeans (celery, snack-bite, dance-caught, a little in rain-catch) were the
    build's, not Gemini's: build_full.shift_bg recoloured every pixel near the backdrop's colour, and her jeans'
    shading lies within reach of it. Now only backdrop-coloured pixels joined to the picture's edge are recoloured,
    plus anything very close (TIGHT 16: the backdrop in gaps in her hair). owl-avatar's build_body.match_bg works
    the same way but hasn't shown it (its frames end at her hips).
  - jj-closed's leggings flared at the ankle; candidate 4's skin-tight ones grafted in (the user's pick).
  - pose-1/2/3 show both eyes (no bangs over one); fixes were offered and the user kept them as they are.
  - Rain and snow fell only over the waist-up frame's 480x640 (mapped onto her, so they stopped at her waist and
    didn't reach the screen's sides). Fx.field() gets the whole screen in that space; they fall over all of it.

## Settings, floor and shadows (2026-12-10, app v0.6)

- She stands somewhere now: five painted settings behind her (art/gemini_settings.py, the user picked each):
  her room (room 1), the same room at night (bedroom, for sleep), a rainy park path (rain), the same park in snow
  (snow) and a beach (sunny). The scene picks the place (Rig.SCENE_SETTING), else her outfit (nightgown, bikini,
  snow coat), else her room. A change cross-fades over 1 s.
- Every picture of her is a cutout now (WebP with alpha; build_full.cutout: the edge-joined backdrop clear, her
  edge part-clear with the backdrop's colour taken out). Each one's feet on the floor ("feet" in the manifests,
  x0, x1, y per foot; a raised foot isn't one) place her shadows (v0.6.1, after the user saw her hovering over one
  oval below her feet): a small dark one tucked behind each sole and a faint wide one behind both; as she hops the
  feet's go and the wide one shrinks and fades.
- Cross-fades between pictures are a true dissolve in a layer (prev x (1 - k) + cur x k, BlendMode.PLUS), since a
  cutout no longer hides the picture under it.
- The weather lands on the setting's ground (its far edge "far" in settings/manifest.json, down to the screen's
  bottom): raindrops splash (a ripple and two droplets, smaller farther back), snowflakes settle and melt over 7 s.
  Whatever lands farther back than her feet is drawn behind her.
- Backdrop trapped between strands of her hair (a shade bluer than the rest, so the cutout kept it: the user saw it
  in the lollipop scene) is cleared too: build_full.pockets(), above her waist only, since her jeans' highlights are
  that colour. Parliament got the same settings and cutouts the same day.
- v0.6.5: her room is the night version (bedroom) in the evening too, from 18:00 (the scenes' "evening") to the
  morning, and in the night hours (Pose.dark), so it matches the screen dimming. Same on parliament.
- v0.6.6: three more places, picked by the user: a kitchen (coffee, snack, celery), a living room (reading,
  sketching, dozing) and a workout corner (workout, jumping jacks). The first candidates had furniture too big for
  her; gemini_settings.py now sends a size guide (her silhouette where and as big as the phone draws her: her
  standing picture at its own size, 422 px down). In the evening and at night they use their own evening version
  (kitchen-night, living-night, v0.6.7, the user's picks: lamps on, a dusky window), else the night room.
- v0.6.8: a tap (or a talk) that cuts a scene short no longer sends her back to her room: she stays in that scene's
  place until the next scene starts (Pose.place). A scene that runs its course still ends in her room; asleep, bed.

## Phase 3 plan (2026-12-10, approved by the user)

The voice loop, as milestones that each ship as an app version and end in something to see or hear. Exit test
(§11): "Hey Nyx" → STT → local model (no tools) → TTS; tap to talk; barge-in; captions; a spoken conversation with
Wi-Fi off, median end-of-speech → first word under 1.5 s. The open questions at the end are the user's; until
answered, the defaults listed there apply.
### Shape

- **One process for the app:** ears, wake word, STT, TTS and the conductor run in the app (Java plus sherpa-onnx JNI).
- **One child process for the brain:** `llama-server` (llama.cpp b13132 Snapdragon prebuilt), started and supervised
  by the app. It listens on 127.0.0.1 only, with a per-boot key.
  - It's the same binary and flags the bake-off measured.
  - It brings grammar-constrained tool calls and prompt caching for Phase 4 at no extra cost.
  - An NPU crash can't take the face down with it. The bake-off saw FastRPC get stuck after crashes until a reboot.
- **No Gradle, and no heavy builds:**
  - Prebuilt pieces: sherpa-onnx 2.0.4 Android JNI (onnxruntime and the JNI .so), llama.cpp b13132 Snapdragon, and
    LiteRT/TFLite from its Maven AAR (classes.jar goes on javac's classpath and through d8; the .so goes into jni/).
  - One small piece is compiled: the TFLM micro-frontend (~15 C files) plus a JNI shim. It builds with the NDK's
    clang directly (r30 is already in ~/Android/Sdk/ndk), -j1, using well under 1 GB.
  - GitHub Actions is only needed if something must be rebuilt from source: WebRTC AEC3, espeak-ng, or a llama.cpp
    with JNI. That means pushing a workflow, so I'd ask first.
- **New `nyx-phone/native/`** (build.sh already points at it): a `fetch.sh` with each prebuilt's URL and sha256. It
  unpacks to `~/models/nyx-phone/` (on disk, never tmpfs) and copies the needed .so files, stripped with the NDK's
  llvm-strip, into `app/jni/arm64-v8a/` (not in git).
- **Models live in the app's files dir** (`files/models/...`) and are pushed with `tools/nyx push`, which checks the
  sha256. They stay out of the APK so updates stay small. The 60 KB wake word model is the exception: it goes in the
  APK.
- **New admin route `POST /admin/voice` and `tools/nyx voice CMD`:**
  - status, llm TEXT, say TEXT, listen (the same as a tap)
  - inject WAV: feeds the pipeline as if the mic heard it, for repeatable latency runs
  - record N (N seconds of the echo-cancelled mic as a WAV, only on request, deleted after fetching)
  - turns: the last N turns' timings
  - wake: wake-word stats
- **Every turn's timestamps go to `files/turns.jsonl`:** end of speech (the VAD segment's real end), STT done, first
  token, first clause, first audio played (`AudioTrack.getTimestamp`), and barge-in. `/health` gets voice fields:
  state, models loaded, wake word alive (frames in the last 10 s), and the last turn's latency.

### Milestones (each is its own app version, ending in something to see or hear)

#### M0, v0.7.0: the brain answers inside the app (the NPU-from-an-app check)

The bake-off flagged this as Phase 3's first risk. Everything so far ran from `adb shell`.

- **Manifest:**
  - permissions: `RECORD_AUDIO` and `FOREGROUND_SERVICE_MICROPHONE`
  - service type `microphone|specialUse`
  - `<uses-native-library android:name="libcdsprpc.so" android:required="false"/>`
- **Ship the brain:** llama-server and its libraries go in the APK as lib*.so: llama, llama-common, llama-server-impl,
  ggml, ggml-base, ggml-cpu, ggml-hexagon and ggml-htp-v73. The OpenCL, RPC and other htp versions are left out.
- **`Brain.java`:**
  - starts the server with `LD_LIBRARY_PATH` and `ADSP_LIBRARY_PATH` set to the native library dir
  - uses the bake-off's NPU flags: `-dev HTP0 -ngl 99 -ub 128 -ot token_embd.weight=CPU`, `-c 4096`, `--jinja`,
    `enable_thinking=false`
  - restarts the server with backoff if it dies. If the NPU won't start, it falls back to CPU and says so in /health.
- **The prompt:** a Phase 3 persona with no tools, taken from `bakeoff/prompt.txt` minus the tool rules (~300–400
  tokens). It's prefilled at start, and `cache_prompt` reuses it every turn.
- **Model:** Qwen3.5-2B Q4_0, about 1.1 GB, at `files/models/llm/qwen3.5-2b-q4_0.gguf`, pushed from
  `~/models/nyx-phone/`.
- **Test:** `tools/nyx voice llm "what's your favourite colour?"` shows the reply as a caption on her face, with
  timings.
- **Measure:**
  - whether the NPU starts in-app (or what fails, from logcat)
  - cold load time, first token with the prompt cached, tokens/s
  - the server's PSS, the stripped APK size, and the silent-install time
- **Fallback if the NPU is blocked:**
  1. JNI in-process with `uses-native-library`.
  2. Exec with /vendor/lib64 on the library path.
  3. CPU. For Phase 3 that still works: with the persona cached, a turn only reads ~40 new tokens, about 0.3 s at
     130 tok/s. Phase 4's 1,500-token tool prompt is where the CPU really hurts.

#### M1, v0.7.1: ears (capture + VAD)

- **`Ears.java`:**
  - `AudioRecord`, source `VOICE_COMMUNICATION`, 16 kHz mono, 10 ms frames
  - attaches `AcousticEchoCanceler` and `NoiseSuppressor` if `isAvailable()`, and logs which ones it got
  - a ring buffer that fans out to listeners
- **Silero VAD v5** (sherpa-onnx `Vad`, 2.3 MB, `files/models/vad/`): segments speech, with a 400 ms silence end.
- **The sherpa-onnx Java API:** vendor sherpa-onnx's own `java-api` sources (Apache-2.0, the same JNI the Android .so
  exports) into `src/com/k2fsa/sherpa/onnx/`, with its jar-extracting loader swapped for `System.loadLibrary`.
- **Starting capture:** capture starts from HomeActivity, which is always in front in the kiosk. Android 14+ won't let
  a microphone foreground service start from BOOT_COMPLETED.
- **RECORD_AUDIO:** as device owner, the app grants itself the permission (`setPermissionGrantState`).
- **Test:**
  - `tools/nyx voice ears on`: her face shows "listening" while the VAD hears speech.
  - `tools/nyx voice record 10`: a WAV to check the AEC/NS sound.
- **Measure:** the CPU taken by capture and VAD (target < 3% of a core), which effects are attached, the real sample
  rate, and VAD segment ends against the waveform.

#### M2, v0.7.2: "Hey Nyx"

- **Front end:** the TFLM micro-frontend C code, the same code pymicro-features wraps (40 channels, 30 ms window,
  10 ms step), with a JNI shim (`libnyxwake.so`, built locally with NDK clang).
- **Model:** run `hey_nyx.tflite` through the LiteRT/TFLite Java `Interpreter`. Its streaming state uses
  VAR_HANDLE/READ/ASSIGN_VARIABLE, which are TFLite built-ins. Detection matches pymicro-wakeword: the mean of the
  last 5 probabilities ≥ 0.95, then 2 s refractory.
- **Source of the model:** `hey_nyx.json` and `hey_nyx.tflite` (60 KB) are only on branch
  `claude/hey-nyx-wake-word-722f3e`, not on main or nyx-phone-plan. build.sh takes them from
  `wake-words/hey_nyx/` once that branch is merged. Until then a copy goes in `app/assets/wake/`.
- **On a wake:** her wake reaction, a short buzz, the "listening" face, and the panel brightens if it's night.
- **Measure:**
  - Same features: the frontend built as an arm64 CLI and run via `tools/nyx exec` gives bit-identical features to
    pymicro-features on WiseOwl over the README's held-out clips (house voice + Piper).
  - Same scores: probabilities within 1e-3 of `wake_eval.py`.
  - CPU cost (target < 2%).
  - False wakes over a night and a day with the TV on, counted in /health.
- **Fallbacks, in order:**
  1. TFLM instead of TFLite, if the variable ops misbehave. This is the bigger C build, so it may go to Actions.
  2. sherpa-onnx's keyword spotter with "hey nyx" as the keyword: already in the .so, no training.
  3. openWakeWord retrained on the NAS from the same data, as the plan says.

#### M3, v0.7.3: she hears you (STT)

- **Recognizer:** Moonshine Base quantized (sherpa-onnx offline recognizer, a 107 MB archive, `files/models/stt/`) on
  each VAD segment after a wake. Listening stops at the VAD end, after 15 s at most, or after 6 s with no speech.
- **Test:** "Hey Nyx, …" puts your words on screen as a caption, then she goes back to idle.
  `tools/nyx voice inject` runs 20 lines from the test set, made in the house voice and Piper, for repeatable runs.
- **Measure:** warm STT time against utterance length (the bake-off's 0.8 s included loading the model), word errors
  on the 20 lines, and PSS.
- **Fallbacks:** Moonshine Tiny if it's slow (0.5 s cold, but it lost a sentence). Parakeet only if accuracy disappoints
  and the warm timing allows (2.0 s cold in the bake-off, so it's a long shot). The bake-off already settled
  "Parakeet vs Moonshine": Moonshine.

#### M4, v0.7.4: she speaks in her voice (TTS)

- **Kokoro v1.0 int8** (127 MB archive, `files/models/tts/`), with the blended `voices.bin` from
  `~/models/nyx-phone/kokoro-lab/` (sid 5, Heart + Xiaoyi), length-scale 0.982.
  - Played by `AudioTrack` at 25,920 Hz, which gives the +1.3 st and 1.10× pace.
  - Playback uses `USAGE_VOICE_COMMUNICATION`, routed to the loudspeaker, so the AEC has the reference (more in M6).
- **The phonemizer gap,** handled without espeak:
  1. Grow `lexicon-us-en.txt` offline on WiseOwl: plurals, -ed/-ing, contractions and a big English word list, run
     through misaki/espeak into Kokoro's phoneme set. It's a small CPU job.
  2. A Java text normalizer: numbers, times, °, %, units; strips emoji and markdown.
  3. A guard that checks every word against the lexicon before Kokoro sees it. It splits a known stem from its
     suffix, or else spells the word out. Each miss is logged so the lexicon can grow.
  - Fallback: espeak-ng built with the NDK.
- **Test:** `tools/nyx voice say "It's 72° and sunny, perfect weather to steal a nap."` She speaks, her mouth moves,
  and the caption shows. Then a parrot mode ("Hey Nyx" → she repeats what she heard) tests ears through mouth with no
  LLM.
- **Measure:**
  - warm synthesis time for first chunks of 3, 6 and 12 words, and the real-time factor
  - skipped words on 200 normalizer test sentences (must be 0)
  - median pitch about 279 Hz, as in the voice spec
  - PSS

#### M5, v0.8.0: the conversation (the conductor)

- **The turn:** `Conductor.java` runs one turn at a time: idle → wake → listening → thinking → speaking → idle. A
  short follow-up window (5 s, no wake word) opens when her reply ends in a question.
- **Streaming:** llama-server's SSE stream → a clause splitter → normalizer → a TTS worker queue → the player. The
  first chunk is cut at the first clause break or about 4 words. After that, chunks are whole sentences.
- **Persona limits enforced:** at most 2 sentences and an 80-token cap (the bake-off's finding).
- **Memory of the chat:** the last 6 turns stay in the prompt, so the cached prefix is reused.
- **Face:**
  - The conductor's state becomes FaceView's state: idle = "wake", plus listening, processing and responding.
  - `tools/nyx face state` stays as a test override.
  - The mouth: talk frames only while the output envelope is above the noise floor, closed between sentences.
- **Measure:**
  - the per-turn breakdown, written to turns.jsonl
  - 30 back-to-back injected turns: latency drift, thermal status, battery temperature
  - total PSS with everything loaded

#### M6, v0.8.1: barge-in

*(After M1: the capture source is VOICE_RECOGNITION with the AEC/NS effects attached, since VOICE_COMMUNICATION is
a call path here that gates the room to zeros outside a call. M6 compares that against VOICE_COMMUNICATION in
communication mode with her voice playing, the one setting where the call path is meant to run.)*

- **While she speaks:**
  - The wake word stays on at a higher cutoff (start at 0.97 and tune it).
  - A wake or a tap flushes the AudioTrack, empties the TTS queue, and closes the SSE connection (llama-server stops
    generating), then goes to listening.
- **Verifying the AEC, automated part:**
  1. She reads 3 minutes of text. Record the mic with and without the platform AEC, and with playback as
     voice-communication vs. media. Compute the echo reduction in dB (her known output against the residual).
  2. 30 minutes of her talking must give 0 false wakes from her own voice, and STT on the residual should be
     (nearly) empty.
  3. Time from detection to silence (target < 300 ms).
- **Verifying the AEC, the user's part:** 10 "Hey Nyx"s said over her, at normal volume from 2 m. At least 8 should
  stop her.
- **Fallbacks if Samsung's AEC is weak:**
  1. `MODE_IN_COMMUNICATION` + `setCommunicationDevice(speaker)`.
  2. WebRTC AEC3 with our own reference signal (we know exactly what she plays). That one is an Actions build.
  3. Barge-in by tap only, and the wake word muted while she talks.

#### M7, v0.8.2: captions and tap to talk

- **Captions:** a stage transcript between the ribbon and her head.
  - Your words in a quieter style, hers as they're spoken. Each sentence appears when its audio starts and stays
    until a few seconds after she ends.
  - FaceView's `say()` grows a speaker and append mode.
- **Taps:**
  - tap while idle → listen, with her wake reaction instead of the playful tap reactions (see Q2)
  - tap while she speaks → stop
  - tap while she listens → cancel
  - The 7-tap corner escape stays.
- **Errors:** "no speech recognized" gives parliament's puzzled/error face. Wi-Fi off must NOT show the "offline"
  face now, because the brain is local.

#### M8, v0.9.0: the offline exit test

- **Turning Wi-Fi off:** `tools/nyx dev wifi off 900` turns Wi-Fi off and back on by itself after 15 minutes (device
  owner may toggle it), because the admin API goes dark with it. USB adb (`svc wifi`) is the back door.
- **Automated half:** 50 injected turns with Wi-Fi off. The median and p90 of end-of-speech → first audio are read
  from turns.jsonl afterwards.
- **The real exit test:** the user talks with her for a few minutes with Wi-Fi off.
- **Then:** write the "Phase 3 record" into plan.md and fix §4/§5 (Moonshine, not Parakeet; the measured budget).

### The latency budget (end of speech → first word)

| Step | Estimate | Note |
|---|---|---|
| VAD silence tail | 0.40 s (try 0.30) | counted from the real end of speech |
| STT, Moonshine Base warm | 0.2–0.35 s | 0.04–0.10 s for 1–2.6 s of speech, 0.2–0.25 s for 6–7 s (M3) |
| First token, prompt cached, NPU | ~0.15 s | bake-off |
| First clause (~5 tokens at 33 tok/s) | ~0.15 s | |
| Kokoro, first 3–5 words | 0.5–0.8 s | measured in M4: 0.6–0.8 s for 2–3 words, ~1.0 s for 6, ~1.8 s for 12 (fp32, 5 threads): the biggest piece |
| Audio output latency | ~0.05–0.1 s | |
| **Total** | **~1.3–1.9 s** | on the edge |

Levers, in order of preference:
1. A shorter first chunk.
2. A 0.3 s VAD tail.
3. Fewer ORT threads fighting llama's CPU threads while she speaks.
4. Running STT on the segment while you're still talking, so only the tail is left at the end.
5. A pre-made acknowledgement ("Mm," / "Okay,"): the user said yes (2026-12-10); in since M4.

### Memory (the 8 GB phone, 7.2 GB visible)

| What | Estimate |
|---|---|
| Android + One UI (debloated) | 2.5–3.0 GB |
| App face (measured) | 0.30–0.43 GB |
| llama-server, Qwen3.5-2B Q4_0 + 4k KV | ~1.4–1.6 GB (the NPU maps up to 2.9 GB through FastRPC: fine) |
| Moonshine Base + Silero + wake word | ~0.25–0.35 GB |
| Kokoro int8 + lexicon in Java | ~0.25–0.35 GB |
| **Total** | **~4.7–5.7 GB** |

That leaves 1.5 GB or more free. If it gets tight, the face's pictures can go to RGB_565 (Phase 2 noted this halves
them).

### On WiseOwl

- The APK build stays as it is (javac/d8 with a 512 MB heap). The NDK compile is a handful of C files at -j1.
- Downloads go to `~/models/nyx-phone/`, which is on disk. Everything Phase 3 needs is already there except the
  LiteRT AAR (a few MB) and the micro-frontend sources.
- No new models run on WiseOwl.

### Risks

| Risk | What we do |
|---|---|
| NPU blocked inside the app | Found in M0, before anything depends on it; the fallbacks are listed there |
| FastRPC stuck after a crash | The supervisor backs off to CPU and reports it in /health; a reboot clears it |
| Wake word features differ on Android | The same C frontend, compared bit for bit; then TFLM, sherpa KWS, openWakeWord |
| Kokoro too slow for 1.5 s | The levers above; a time per chunk measured in M4 before the conductor is built on it |
| Samsung's AEC weak with media playback | Voice-communication playback, communication mode, then WebRTC AEC3 |
| Kokoro skips words | Expanded lexicon + guard + miss log; espeak-ng as the fallback |
| APK grows by ~100–200 MB of llama libs | Strip them, leave out unused backends; a slower silent install is fine on the LAN |
| Wi-Fi off cuts the admin API | Logs on the phone, Wi-Fi comes back on by itself, USB adb as the back door |
| Heat from bursts on the charger | Watched in M5's 30-turn run; Phase 7's governor comes later |

### Questions only the user can answer

1. If Kokoro alone lands around 1.7 s, may she start some replies with a short pre-made "Mm," / "Okay," so her first
   word comes in under a second?
2. Should a single tap mean "talk to me" (replacing her playful tap reactions such as the gum pop)? Or should a tap
   stay playful, with talking on a long-press?
3. The barge-in and offline tests need the user's own voice: 10 "Hey Nyx"s while she talks, and a few minutes of
   conversation with Wi-Fi off. Is it fine to do those when you're next by the phone?

Defaults unless the user says otherwise:
- a follow-up window after a question
- she listens at night too and wakes sleepy
- a buzz on waking, no chime
- the wake word files come from the hey-nyx branch

## Phase 3 record

### M0, app v0.7.0 (2026-12-10): the brain inside the app

- **The NPU works from the app.** The bake-off's open risk is closed. `voice/Brain.java` starts llama.cpp's
  `llama-server` (b13132 Snapdragon prebuilt, shipped in the APK as `libllama-server.so` + its libraries, 31 MB
  stripped by `native/fetch.sh`, the APK 30 MB in all) as a child process on 127.0.0.1:8371 with a per-start key.
  - The one thing in the way: an app's executables run in the linker's default namespace, which can't see vendor
    libraries (`CANNOT LINK ... libOpenCL.so not found`, needed because the build links every backend). With
    `/vendor/lib64` after the libraries' dir on `LD_LIBRARY_PATH` both GPUOpenCL and HTP0 show up, and the model
    loads on the NPU. The manifest also asks for `libcdsprpc.so` and `libOpenCL.so` (`uses-native-library`), for a
    JNI path later.
  - Flags as the bake-off: `-dev HTP0 -ngl 99 -ub 128 -ot token_embd.weight=CPU -t 4`, plus `-c 4096 -np 1
    --jinja`, thinking off per request.
- **Speed** (`tools/nyx voice llm TEXT`; the answer also shows as a caption on her face):

  | | NPU | CPU fallback (`voice restart cpu`) |
  |---|---|---|
  | Load | 2.1–3.0 s | 17.6 s (it repacks the weights for the CPU) |
  | Persona prefill at start (~305 tokens) | 0.34 s | 0.35 s |
  | First token, persona cached, 18–90 new tokens | **0.16–0.22 s** | 0.22–0.47 s |
  | Writing | 27–29 tok/s | 25–28 tok/s |
  | Memory | PSS 0.55 GB, but **~1.9 GB system-wide** (MemAvailable 2.36 → 4.26 GB when it was killed: the NPU's buffers don't show in PSS) | RSS 2.6 GB |
  | Idle CPU | 0 | — |

  So the CPU is a usable fallback for Phase 3's short prompt (at 6x the load time and more memory). Phase 4's
  1,500-token tool prompt is where the NPU matters.
- **Supervision**: killed, the server came back on the NPU within ~6 s (a clean kill leaves FastRPC usable); an
  app update stops the old server (`files/llm.pid`) so only one runs; an NPU that fails before it is ready, or
  twice in a row, drops to the CPU until `voice restart`. Its output goes to `files/logs/llm.log`; `/health` has
  `brain: {state, device}`, `voice status` the rest.
- **Persona** (`app/voice/persona.txt`, a pushed `files/voice/persona.txt` wins): the bake-off's prompt without
  the tool and big-brain rules, saying plainly what she can't do yet. Answers on the phone ran three or four
  sentences and once had emoji: the conductor's two-sentence cap and the TTS normalizer (M4/M5) take care of that,
  as planned.
- **Memory budget update**: with the brain loaded the phone has ~2.35 GB available (thermal status 0, battery
  29.6 °C), so STT and TTS (~0.5–0.7 GB together) fit; the budget table's brain line should read ~1.9 GB.
- `tools/nyx push` now streams the file (`curl -T`): `--data-binary @` read the whole 1.2 GB model into WiseOwl's
  memory first. The model went over in 18 s.

### M1, app v0.7.1 (2026-12-10): her ears

- **`voice/Ears.java`**: `AudioRecord` at 16 kHz mono in 10 ms frames, always on while she's up, with a 30 s ring.
  The Android echo canceller and noise suppressor are attached where offered (both are, automatic gain isn't);
  frames go to listeners (the wake word next) and to Silero VAD v5 (sherpa-onnx, `files/models/vad/`, 2.3 MB),
  which runs only while someone wants utterances: 0.5 threshold, 400 ms silence ends one, 15 s at most.
- **sherpa-onnx from Java without Gradle**: its v2.0.4 Android build (`libsherpa-onnx-jni.so` + `libonnxruntime.so`,
  added by `native/fetch.sh`; the APK is now 40 MB) exports the same JNI functions its desktop `java-api` binds, and
  reads the same config field names, so the needed java-api classes are copied unchanged into
  `app/src/com/k2fsa/sherpa/onnx/` (Apache-2.0, LICENSE there) with a two-line `LibraryLoader` of our own.
- **Permissions and lifetime**: RECORD_AUDIO is granted by device-owner policy (`Owner.apply`). The service is
  `specialUse|microphone`; the home screen asks it to take the microphone type each time it shows (Android won't
  start a microphone service from boot). With the screen off (power key, the phone dozing) the ears kept recording
  real sound, not zeros.
- **The source matters on this phone.** VOICE_COMMUNICATION (the plan's choice) is a call path: outside a call it
  gates the room to exact digital zeros, with short bursts of noise between, and a voice clip played near the phone
  came out as nothing at all; in communication mode it was no better while nothing played. MIC, VOICE_RECOGNITION
  and UNPROCESSED all pass the room (noise floors -57, -52 and -66 dBFS next to WiseOwl's fans). The default is
  now **VOICE_RECOGNITION** (Android's source for speech recognition: flat, no gain control); `dumpsys audio`
  shows the echo canceller and noise suppressor applied to it at the device. `files/ears.json` (`voice ears
  'source X'`, `'mode normal|communication'`) changes it for the M6 echo tests.
- **VAD, measured with `voice inject`** (a WAV heard in place of the microphone, at its pace): a 17.4 s file with
  four speech parts (her voice-lab lines and a house-voice "Hey Nix") gave four utterances at the right places, each
  ended **406–412 ms** after the last speech (the 400 ms setting plus ~10 ms). `voice ears on` put her face in
  "listening" (the sound-wave rings) while speech was heard.
- **Cost** (`top` on the app): 12.8% of a core with the ears on (the face alone was ~11%, so capture is ~1–2%),
  16.9% with the VAD running too (Silero itself measures 3.5% of a core). Capture rate 15,990 Hz measured.
- Not tested: real voices in the room. WiseOwl's speaker is too faint for it (a clip came through ~15 dB over the
  fan noise, at loose timing over the LAN); the wake word milestone and the user's own voice will.

### M2, app v0.7.2 (2026-12-10): "Hey Nyx"

- **The front end** (`native/wake/nyxwake.cc` → `libnyxwake.so`, 47 KB): TFLM's microfrontend and kissfft from
  pymicro-features 2.0.2's own source package (sha256-checked by `native/fetch.sh`), compiled file by file with the
  NDK's clang++, with pymicro-features' settings. `libwakefeat.so` is the same code as a command-line tool, shipped
  only to compare features on the phone.
- **The model** runs on LiteRT 1.4.2 (the classic TensorFlow Lite `Interpreter`, the same runtime family as
  pymicro-wakeword's `libtensorflowlite_c`): the AARs' `classes.jar` are on javac's classpath and dexed by
  `build.sh` (`app/jni/jars/`, from `fetch.sh`), `libtensorflowlite_jni.so` is in the APK (+4.5 MB; the APK is
  42 MB). `voice/WakeWord.java` scores like pymicro-wakeword: stride 3 (from the model), int8 input (scale 26/255,
  zero -128; rounding half to even like numpy, clamped like the Voice PE where pymicro-wakeword wraps above 26.0),
  uint8 output, the mean of the last 5 above 0.95, then 2 s refractory. The model files (`app/voice/wake/`, 60 KB)
  are copied from branch `claude/hey-nyx-wake-word-722f3e` (not merged into this one yet; same sha256).
- **Same features?** On 30 held-out clips (10 house voice, 10 Piper, 10 near misses; 5,567 frames) the phone's
  features match pymicro-features' exactly in all but 11 frames, each a single high channel (32–39) off by 1–4 of
  ~400; 1,198 frames of real room noise match exactly. An x86 build of the same sources matches the wheel exactly,
  so it's arm64-specific (not FMA contraction: `-ffp-contract=off` changed nothing; most likely bionic's cos/sin in
  the FFT's twiddle table tipping an int16 rounding). About one quantization step on one feature in 0.2% of frames.
- **Same wakes?** The same file through the phone (`voice wake trace` + `inject`, fresh state) and through
  pymicro-wakeword: **the same 13 wakes**, one of them 60 ms earlier on the phone. Raw probabilities differ by up to
  0.039 (186 of 1,855 by at least one output step of 1/256; mean 0.002): more than the plan's 1e-3, from the front
  end's rounding plus a different TensorFlow Lite build's int8 kernels; the decisions are what count, and they match.
- **The first turn**: `voice/Conductor.java` (the M5 conductor's start). A wake gives a 40 ms buzz and her
  "listening" face, the VAD runs until the end of what's said (or 6 s of silence; 16 s at most), then she's idle.
  Injected "Hey Nix" + a sentence: woke at 0.985, heard 3.44 s of speech, idle again 408 ms after it ended. Asleep
  at night (`face night on`), a wake brought her up into "listening" and back to calm. `voice listen` does the same
  without the wake word (tap-to-talk will call it).
- **Cost**: 122–137 µs per inference (every 30 ms: ~0.4% of a core); the whole app with face, ears and wake word
  11.3% of a core (`top`), 2.0 GB free on the phone with the brain loaded, 29.5 °C.
- **Still to see**: false wakes in the room over a day (`/health` → `wake.wakes`, counted from this install at
  20:35), and real voices, the user's included: the clips were injected, not spoken.

### M3, app v0.7.3 (2026-12-10): she hears you

- **The recognizer**: Moonshine Base, quantized (sherpa-onnx's offline recognizer; its Java classes copied from the
  2.0.4 source like the VAD's), loaded when the service starts and kept warm: 0.7–0.8 s to load including a
  silent warm-up pass, +360–380 MB PSS (the app is ~420 MB resident with everything loaded; 1.8 GB free on the
  phone with the brain up). The model (141 MB: encoder, merged decoder, tokens) is pushed to
  `files/models/stt/moonshine-base/`, from `native/fetch.sh models`. 4 threads.
- **A turn**: wake → listening → the VAD's segment → Moonshine → her words as a caption (“…”) → idle. Every turn
  goes to `files/turns.jsonl` (`tools/nyx voice turns`): why (wake/tap), wake probability, speech length, endpoint
  lag, STT time, end of speech → text, the text. `voice listen` is a turn without the wake word (tap-to-talk).
- **Test lines**: 20 things you'd say to her, 10 in the house voice (Chatterbox on the NAS) and 10 in Piper,
  made over Wyoming, in the room noise of the phone's own mic.
  - Speech to text alone (`voice listen` + the line): **19 of 20 exactly right** (the 20th: "to-day"),
    after one fix: 250 ms of silence padded on each side of the segment (`voice stt pad MS`). Without it Moonshine
    was unstable on one Piper line ("Dim the bedroom lights to 20%" came out right, as "10." and as a 20% loop on
    three runs of the same audio) and wrote "6.30"; with it, 3 of 3 right.
  - **Speed**: Moonshine takes 40–100 ms for 1–2.6 s of speech and 200–250 ms for 6–7 s (much faster than the
    bake-off's 0.8 s, which included loading). **End of speech → words: median 470 ms**, of which 400 ms is the
    VAD waiting for silence.
  - "Nyx" is written "Nix" or "Nick": names will need care when the brain sees the text.
- **Commands said straight after "Hey Nyx"** (the held-out clips "Hey Nyx, what time is it" / "turn off the
  lights", 46 that wake): listening only began when the wake fired, a beat after "Nyx" ends, so the first word was
  lost in 21 of 46 ("Time is it"). Now listening starts from the wake frame minus a rewind out of the ears' ring
  buffer (`voice wake rewind MS`): 0 ms 37/56 right (with the 12 paused lines), **300 ms 49/57**, 500 ms 26/57 (the
  end of "Nyx" leaks in as "X, …", and after a pause the VAD catches only that tail). With 300 ms: a segment with no
  words keeps her listening instead of ending the turn, and a leading "X," / "Nyx," is trimmed. Of the 8 left, 5
  keep the meaning ("Turn off the light", "So what time is it?") and 3 are garbled.
- **Fixed on the way**: the VAD kept its state between turns, so leftovers of the last one came out as the next
  turn's speech; it now starts clean each time listening starts. `doneVad` counted down twice.
- **Wake word, again**: on these clips the phone woke exactly where pymicro-wakeword does (it misses 8 of 20
  wake-only held-out clips and 14 of 60 command clips the same way): the model's recall, not the port.
- **A trap for later tests**: the M1 "room noise" recording has M1's injected test lines in it (the ring keeps
  injected audio), and a third of the held-out wake clips carry a command. Fresh room noise (9 quiet seconds) is in
  the scratchpad's `m3/room-clean.wav`; wake-only clips match `__NN_hey_(nyx|nix|nicks)__N.wav`.
- **Cost**: idle, the app is still ~11% of a core (Moonshine only runs on a segment), 29.5 °C.
- **Still to see**: real voices in the room, the user's included, and how often a real "Hey Nyx" wakes her.

### M4, app v0.7.4 (2026-12-10): she speaks in her voice

- **The voice**: Kokoro v1.0 through sherpa-onnx (`voice/Tts.java`; its Java classes copied from the 2.0.4 source
  like the others), Heart + Xiaoyi (sid 5 of our `voices.bin`, `tools/voice-blends.py`), length scale 0.982, the
  24 kHz output played by an `AudioTrack` at 25,920 Hz (USAGE_VOICE_COMMUNICATION, pinned to the loudspeaker: that
  usage goes to the earpiece otherwise). Median pitch of a 5 s line as played: **276 Hz** (the spec says ~279; the
  user's approved sample `bakeoff/samples/nyx-voice-final.wav` measures 270 Hz the same way).
- **fp32, not int8**: the plan said int8, but on the phone the int8 model doesn't scale past one thread (RTF 1.12 on
  1 thread, 0.95 on 4, no better on 6) while fp32 does: 0.73 s for "Good morning!" and RTF **0.65** on 5 threads,
  25–35% faster (6 and 8 threads are slower again; ORT's NNAPI and XNNPACK providers changed nothing). The cost is
  memory: the app is now 1.17 GB PSS (Moonshine + Kokoro fp32 + the face), 1.35–1.45 GB free on the phone with the
  brain up. int8 would save ~0.2 GB if that ever matters (`voice tts config 4 cpu model.int8.onnx` after a push).
- **No skipped words**. sherpa-onnx 2.x silently drops any word not in Kokoro's dictionary, so:
  - `tools/grow-lexicon.py` makes `lexicon-nyx.txt`: the 46,842 words of `/usr/share/dict/words` plus contractions
    that the stock 178,401 lack, 35,039 by misaki's own suffix rules on Kokoro's stem pronunciations (-s/-es/'s,
    -ed, -ing) and 11,803 through espeak-ng (libespeak-ng over ctypes, mapped with misaki's EspeakFallback table;
    checked against the stock dictionary, the mapped espeak agrees almost everywhere). sherpa loads both files.
  - `voice/TextNorm.java` turns numbers, times, years, money, °, %, units, ordinals, fractions and abbreviations into
    words, drops markdown, links and emoji, and turns quotes, brackets and dashes into the only punctuation sherpa
    splits words on (anything else glued to a word makes it a miss). Then every word is checked against the 225,243
    known: a miss becomes a known stem, two known halves, or its letters, and goes to `files/tts-misses.txt`.
  - 216 test sentences (50 by hand, 160 made from templates; numbers of every kind, emoji, markdown, contractions):
    **0 words skipped**, the phone's guard gives exactly what the JVM test on WiseOwl gives, and 40 of them spoken
    on the phone: sherpa logged no "OOV word skipped", 206–378 ms of speech per word (median 279).
- **Speed**, warm (time from the text to her first sound; with the AudioTrack already playing when the first chunk
  is ready, sound follows within 3–9 ms): 2–3 words 0.6–0.8 s, 6 words ~1.0 s, 8 words ~1.3 s, 12–13 words ~1.8 s;
  a fixed ~0.45 s per Kokoro call plus ~0.7 s per second of speech. Text is made sentence by sentence while the
  previous one plays (a long first sentence is cut at its first comma). Over 40 sentences the median first sound was
  1.37 s. So she starts **0.6–1.8 s after the text arrives**: well over the budget's 0.5–0.8 s for anything longer
  than a few words, which makes the M5 levers (a short first clause from the brain, or the pre-made "Mm," / "Okay,"
  the user hasn't decided on) matter.
- **Ears to mouth**: parrot mode (`voice parrot on`): "Hey Nyx, play some quiet music in the bedroom" → she says it
  back: end of speech → text 493 ms, then her first sound 1.3 s later ("Lock the front door": 460 ms + 0.82 s).
  `voice say TEXT` speaks with the talking face and the caption; `voice llm` now speaks its reply (first sound 1.25 s
  after the brain finished).
- **Cost**: Kokoro loads in 1.9–2.9 s (with a warm-up line). Idle, the app is still ~9.5% of a core.
- **Fillers** (the user said yes to Q1, 2026-12-10): "Mm," (0.47 s) and "Okay," (0.61 s) are made by Kokoro once at
  load, edge silence trimmed plus a 120 ms gap, and played the moment `speak()` starts while Kokoro makes the reply.
  "Mm," when she's answering a question (or doesn't know what she's answering), "Okay," for a request. None when the
  reply's first sentence is under 4 words (it comes in ~0.8 s anyway) or already opens with "Sure", "Okay", "Oh"...
  Measured: first sound 0.05–0.27 s instead of 0.7–1.8 s; the reply itself still starts at 1.0–1.7 s.
  `voice tts 'fillers off'` turns them off; `tts 'fillers save'` writes them to `files/test/` (copies in
  `bakeoff/samples/filler-*.wav`, not in git). In M5 the filler should move earlier, to the end of your speech, so it
  covers STT and the brain too.
- **Acks** (the user asked, 2026-12-10, and picked one word each): say "Hey Nyx" and wait, and she answers "Hi?",
  "Huh?", "Yes." (flat), "Sup?", "Here." or "Yeah?" (0.36–0.45 s; a flat "Yes." is where that slot landed after the user tried "Mhm?", "Uh-hmm?", "Uh-huh." and a rising "Yes?"; never the same as either of her last two), made at load
  with the fillers (all eight take ~7 s, after she's ready). She waits 1.1 s after the wake: the VAD calls speech
  ~0.25 s after it starts and a command often follows "Nyx" by 0.3–0.5 s, so at 0.65 s and 0.9 s she sometimes
  talked over one. Her ears stay open while she says it (no echo canceller yet): anything heard that began before
  her ack ended loses a leading ack word, so her own "Here." becomes nothing and she keeps listening, and "Sup? Lock
  the front door" becomes the command. Tests (injected clips; 3 more didn't wake, a wake-model matter): 6 of 6
  commands said straight on got no ack and were heard whole; 3 of 3 said after a 1.3–2.5 s pause got an ack and
  were heard whole; 2 wake-only clips at full volume, over the real mic: she heard her own ack, dropped it, and timed
  out with nothing heard. `voice acks off` turns them off (until a restart). Copies: `bakeoff/samples/acks/`.
  On the wake only, not a tap.
- **Still to come (M5/M6)**: the brain's reply streamed into the voice clause by clause, barge-in (`Tts.stop()` is
  there), and the echo canceller with her own voice playing: she ignores wakes while she talks for now.


## Phase 4 plan (2026-12-11)

Exit test (§11): reflexes, tools, memory, escalation to Hermes and the cloud, filler lines, an escalation log; ≥ 95%
right tool/escalation on a 100-utterance set, persona rules kept, and offline she says she can't reach her big brain.

- **The test set:** `tests/exit-set.jsonl`, 100 new lines. They were written and committed (d26fb63) before any
  Phase 4 rule or prompt existed, and are never tuned on. Tuning uses the bake-off's 100 (`bakeoff/testset.jsonl`).
- **The shape:** `brain/Mind.java` runs a turn. In order:
  1. reflexes (sentence rules, no model);
  2. rule routing to the big brain (the bake-off showed no small model escalates well by itself);
  3. the local model with grammar-constrained tool calls;
  4. the big brain: Hermes `nyx-phone` through nyx.schumannmedia.net, then LAN direct, then "I can't reach my big
     brain".

| # | Version | What | What you hear or see |
|---|---|---|---|
| B1 | 0.8.0 | She answers: what she heard → local model → her voice, clause by clause; filler from the end of your speech; 2-sentence cap; turn log (Phase 3 M5's core) | "Hey Nyx, how are you?" is answered aloud |
| B2 | 0.8.1 | Reflexes: time and date, timers and alarms (offline, they ring in her voice), volume, brightness, flashlight, stop, good night | a 1-minute timer rings |
| B3 | 0.8.2 | The house: lights, fans and switches through HA's own intent handler; device states; weather. Locks, doors, the alarm and cameras always go to Hermes | "kitchen lights off" works |
| B4 | 0.8.3 | Router + local model with tools; remember/recall in SQLite on the phone | remember, then recall |
| B5 | 0.8.4–0.8.8 | The big brain (remote-brain.md R2–R4), a "let me think" filler, an escalation log | a Hermes answer in her voice; Wi-Fi off → "can't reach my big brain" |
| B6 | 0.8.9 | The exit test on the phone, this record | the numbers |

Defaults taken:
- recall uses SQLite full-text search, not an embedding model (the phone has ~1.4 GB free with everything loaded);
- `look` and `read_text` are routed, but she says her eyes aren't hooked up yet (Phase 5);
- memory stays on the phone (decision 7).

Open for the user:
- the cloud fallback key (decision 3; none until chosen);
- a phone-only HA token (decision 6; `ha.json` holds the shared one today);
- picks for the new voice lines (the "let me think" filler, the timer ring).

## Phase 4 record

### B1, app v0.8.0 (2026-12-11): she answers out loud

- **The turn:** `Conductor` → `brain/Mind.answer()`. The local brain streams into a `voice/SpeechStream`, which cuts
  the text for Kokoro:
  - the first chunk ends at the first clause break after 3 words;
  - with no break, it's cut before a joining word (and, but, until…) from the 7th word, and at the 12th anyway. A
    22-word first sentence had kept her silent for 4.8 s after her "Mm";
  - after that, whole sentences;
  - after two sentences (an "Oh!" or "Hey there!" of 1–2 words doesn't count) the brain is told to stop.
- **Tts:** `speak(SpeechStream, heard, listener)` shares one playback core with `speak(text)`.
  - The filler ("Mm," / "Okay,") is chosen from what she heard and plays at once, covering STT's tail and the brain
    too.
  - A reply that opens with the same word loses it ("Okay. Okay, sure" → "Okay. Sure").
  - `onChunk` gives each chunk to the caption as it starts playing.
- **History:** the brain's history holds what she said, not what the model wanted to say (`Brain.addHistory`).
- **Brain down:** if the brain is down she says "Sorry, my head's a little foggy right now."
- **Tests:**
  - `tools/nyx brain ask TEXT` runs a whole turn from typed text.
  - The turn log gets `reply` (route, text, LLM and TTS timings), `speech_end_to_first_sound_ms` and
    `speech_end_to_first_word_ms`.
- **Measured** (injected "Hey Nyx" + "How are you today?" in the house voice):
  - end of speech → words 468 ms, → her "Mm" 508 ms, → her first word 1.74 s;
  - first token 154 ms with the persona cached.
  - From typed text, the first word came 1.0–1.6 s after the question for short first clauses.
- **Seen:**
  - The model still writes emoji (the normalizer drops them) and pads ("Oh, you want a laugh? Well, here it comes!"
    used up both sentences before the joke). That's for the B4 prompt.
  - The follow-up window, barge-in and the captions transcript stay with Phase 3 (M5's last part, M6, M7).

### B2, app v0.8.1 (2026-12-11): reflexes

- **`brain/Rules.java`** (plain Java, also run on WiseOwl by `tests/rules.sh`): sentence rules decide before any
  model runs.
  - The reflexes: time and date, timers, alarms, the flashlight, volume, the screen, the house's lights and
    states, the weather, remember/recall, the camera. Their arguments are parsed here: durations ("an hour and a
    half"), clock times ("quarter past seven", "6 AM", no am/pm → the next one), levels ("to 20 percent").
  - The big-brain routes: locks, doors, the alarm system, cameras, climate and automations, music, anything
    current, writing and code, real arithmetic, plans and shopping, health, repairs, money, facts about the world,
    and "think hard" / "ask the big brain".
  - Two requests joined by "and" become two moves. "Stop" / "never mind" ends the turn quietly.
- **Rules alone** (before any model): bake-off set 74 right, 26 left to the model; exit set 77 right, 23 left
  (21 small talk, 2 safety/fact lines the model may answer), **0 wrong** on either.
- **`brain/Hands.java`** runs them:
  - timers and alarms: `brain/Timers.java`, AlarmManager exact alarms (USE_EXACT_ALARM) plus a backstop in the
    process, kept in `files/timers.json` and re-armed when she starts;
  - the torch: `CameraManager.setTorchMode`;
  - volume: the call stream (her voice plays as voice communication) and the music stream;
  - screen brightness: the system setting through device-owner policy (the face only overrides it at night).
- **What she says:** `brain/Lines.java` picks from pools in `app/brain/lines.json`, never the same line of a pool
  twice in a row. A pushed `files/brain/lines.json` wins after `tools/nyx brain lines`.
- **Safety moments** (smoke, fire, gas, someone hurt, scared) get a fixed line per kind, said at once. The model's
  answer to "The smoke alarm is going off!" was "Stay inside and call 911".
- **When a timer goes off** she says so ("Your pasta timer is done!") and buzzes, every 12 s up to 5 times (alarms
  every 30 s up to 10). "Hey Nyx", "stop", or any turn stops it.
- **Checked on the phone** (`tools/nyx brain ask`):
  - time, date, a 1-minute pasta timer (it rang at 00:34:34.41 for a timer set at 00:33:34.40), time left;
  - an alarm set, listed and cancelled;
  - the flashlight on and off, the screen brighter, volume to 60;
  - "stop" silenced the ringing timer;
  - "Lock the front door" went to the big brain (not reachable until B5);
  - a joke came from the model.
  - First sound after the text: 60–350 ms with a filler, about 1 s without; reflex replies took ~1.0–1.4 s to the
    first word.
- **For the user to look at:** the line pools (`app/brain/lines.json`), especially the safety lines. They're text,
  spoken in her voice, and easy to change.

### B3, app v0.8.2 (2026-12-11): the house and the weather

- **`brain/House.java`** talks to Home Assistant on the LAN with the token in `files/ha.json` (the same one the
  face's weather uses; decision 6, a phone-only token, is still the user's).
  - **Switching and simple state questions:** HA's own local intent handler, `conversation.home_assistant`. It
    knows the house's names and areas and only what is exposed to Assist.
    - The house's voice path goes local intents → Owl Router → Hermes voice. The phone uses only the first step:
      what HA can't resolve is the phone's big brain's (B5), so the phone never reaches the voice profile through
      HA. Locks, doors, the alarm and cameras never get here (Rules).
  - **A room's temperature or humidity:** the area's sensors, averaged, through the template API. HA's agent alone
    said "not aware of any area called bedroom".
  - **The weather:** `weather.openweathermap` now, plus `weather.get_forecasts` (daily) for today, tomorrow and
    the week, with umbrella/snow answers.
  - **Room names:** "bedroom" means Master Bedroom, "foyer" Front Foyer. "In here" becomes the phone's room once
    `files/brain.json` says `{"room": "..."}` (not set: where the phone stands is the user's to say).
- **Checked on the phone:**

  | Asked | She said |
  |---|---|
  | "What's the weather like?" | "40 degrees and clear, love." |
  | "Do I need an umbrella tomorrow?" | "No umbrella, but bundle up: snow's coming. Tomorrow: snowy, with a high of 29 and a low of 9, and a 96 percent chance of snow." |
  | "What's the forecast for this week?" | "This week, highs from 28 to 41, snow today and Saturday, rain on Tuesday and Thursday." |
  | "How warm is it in the living room?" | "The living room is at 68 degrees." |
  | "Is the living room light on?" | "Yes, the living room accent light is on." |
  | "Are the kitchen lights still on?" | "No, it's off." |
  | "Turn off the kitchen lights." | HA turned off four kitchen lights (all already off at 1 AM, so nothing visible changed); she said "the kitchen lights are off" |

- **What HA can't find** ("Is the office lamp on?": there's no office area) gets "I couldn't find that in the
  house" until B5 hands it to the big brain.

### B4, app v0.8.3 (2026-12-11): the local model with tools, and her memory

- **The model's prompt and tools:** `app/brain/prompt.txt` (her persona, when to use a tool, when to ask the big
  brain; a joke's first sentence is the joke) and `app/brain/tools.json` (the bake-off's 14 tools). `Brain` reads
  them (a pushed `files/brain/...` wins) and sends the tools with every request, so the ~1,700-token prefix is read
  once and cached: warm-up 1.5 s at start, first token ~230 ms after that.
- **Tool calls:** `Brain` collects the model's tool calls from the stream. llama.cpp's `--jinja` tool-call parsing
  with its lazy grammar means a call can't be malformed. `Mind` carries out the call (Hands, memory, the big brain)
  and says how it went with no second filler.
- **`brain/Memory.java`:** SQLite on the phone (decision 7: phone-only).
  - `facts` uses FTS4 (porter): `remember` keeps the sentence as said; `recall` searches its meaningful words and
    says it back in the second person ("you like your coffee with oat milk").
  - `turns` keeps every turn for 30 days.
  - No embedding model, to save memory (~1.4 GB free).
- **The order in `Mind`:** rules → her memory (a question about "my …" that matches a fact she was told: recall) →
  the local model.
- **The exit test's harness:**
  - `tools/nyx brain test TEXT` gives her first move, decided but not done: the model's first tool call, or
    "none" the moment it starts answering itself. It uses a separate test memory (`memory-test.db`), emptied by
    `test reset`, so "remember X" before "what's X?" works as it would for real.
  - `tests/phone.py SET` runs a whole set through the phone and scores it with `tests/score.py`.
- **The tuning set on the phone** (`bakeoff/testset.jsonl`, the bake-off's 100): **100/100 right, arguments too**.

  | Decided by | Lines | Median time to the first move |
  |---|---|---|
  | rule | 74 | 1 ms |
  | memory | 2 | 4 ms |
  | model | 24 | 266 ms |

  The bake-off's Qwen3.5-2B alone got 68.
- **Checked by voice** (`brain ask`):
  - "Remember I like my coffee with oat milk" → "Okay, I'll remember: you like your coffee with oat milk."
  - "How do I take my coffee?" → "If I remember right, you like your coffee with oat milk."
  - A joke now opens with the joke.
  - "How many legs does a spider have?" → "A spider has eight legs."

### B5, app v0.8.4–0.8.8 (2026-12-11): the big brain

- **`brain/BigBrain.java`:** asks Hermes's `nyx-phone` profile (remote-brain.md R2–R4) and streams its answer into
  her voice.
  - Routes, in order: the tunnel `nyx.schumannmedia.net` (Cloudflare Access service token + the profile's key), then
    LAN direct `192.168.1.212:8642` (cleartext allowed to that one address). `tools/nyx brain big lan` (or
    `tunnel`, `none`) changes the order for tests; `files/brain.json` `big_routes` keeps one.
  - Timeouts: connect 3 s, first token 20 s, whole answer 60 s. Only `content` is spoken (`reasoning_content` is
    skipped).
  - The credentials live in `files/secrets/` (pushed, never in git). With none, or with no network, she says a
    `big_offline` line without trying.
  - One Hermes session per conversation (`X-Hermes-Session-Id`, new after 5 idle minutes), so follow-ups make sense.
  - No direct cloud fallback (decision 3 is open).
- **What goes with the question:** the last two exchanges and up to two facts she remembers that bear on it,
  ~420 characters. The history keeps Hermes's answer, not her "let me think".
- **The fillers:** a `big_thinking` line starts at once ("Hang on, let me ask my big brain."). If Hermes is still
  silent after 4.5 s (a web lookup), a `big_still` line follows ("Bear with me, it's thinking hard."). Both pools are
  provisional until the user picks. Hermes gets two sentences after them.
- **When the house can't do it:** a device HA doesn't know ("is the office lamp on?") goes to Hermes, which answered
  in 2.2 s.
- **The escalation log:** `files/escalations.jsonl`, one line per escalation: when, why, the route tried and used,
  the context sent, the session, timings and the answer (first 600 characters). Read it with
  `tools/nyx brain escalations [N]`; there is no settings screen yet.
- **Measured on the phone:**

  | Question | Route | First token | Whole answer |
  |---|---|---|---|
  | Broncos last night (a lookup) | tunnel | 5.4 s | 5.9 s |
  | Nobel in literature this year | tunnel | 2.5 s | 2.8 s |
  | Is it raining in Seattle? | tunnel | 1.5 s | 1.8 s |
  | Artemis news (a lookup, the still line played) | tunnel | 7.1 s | 7.7 s |
  | Population of Mongolia | LAN | 2.0 s | — |

  Her own "let me think" starts 50–340 ms after the end of the question, so there's never dead air at the start.
- **Wi-Fi off, for real:** `tools/nyx brain offline` turns Wi-Fi off as device owner, asks four questions aloud,
  turns it back on and leaves `files/offline-test.json` (`offline result`).
  - "Who won the Broncos game last night?" → "I can't reach my big brain right now, so I'd only be guessing. Ask me
    again when I'm back online."
  - "Write me a short poem about owls." → "My big brain is out of reach right now, and I don't want to make something
    up. Try me again in a bit."
  - "What time is it?" and "Tell me a joke." were still answered on the phone.
- **Fixes found on the way:**
  - "What's the weather in Tokyo?" got our own weather; a place after the weather words now goes to Hermes.
  - A joke lost its punchline to the two-sentence cap; a joke request now gets three.
  - "How are you?" once got "I'm just a phone"; the prompt now says her feelings are her own.
  - The tuning set still scores 74 by rules with 0 wrong.
- **Not done:** Hermes's sentences can run long (the Artemis answer was two sentences of 60 words). That belongs to
  the `nyx-phone` profile's SOUL, not the phone.

### B6, app v0.8.9 (2026-12-11): the exit test

- **Right tool or escalation, on the phone:** `tests/phone.py tests/exit-set.jsonl`, run once on v0.8.8, with no
  change after: **100/100 right, arguments also 100/100** (the bar is 95).

  | Category | Right |
  |---|---|
  | tool | 36/36 |
  | big brain | 34/34 |
  | herself | 22/22 |
  | safety | 8/8 |

  77 lines were decided by rules (median 1 ms, max 7 ms) and 23 by the local model (median 263 ms, max 341 ms).
- **How much to trust it:** the set was committed (d26fb63) before any rule or prompt, and no rule was written for one
  of its lines. But the same person (Claude) wrote both the set and the rules, and the set was in the repo while the
  rules were written. So 100/100 shows the design works on fresh lines of the kind we expected; it overstates what
  real speech will get. The honest next test is a set taken from her own turn log after a week of use.
- **Persona rules, on what she said aloud:** all 30 "herself" and safety lines were run as real turns (`brain ask`).
  - Checked by script: no emoji, no markdown, no reply over two sentences (jokes three), never "assistant", "AI",
    "Hermes" or "just a phone".
  - Facts she gave herself were right: seven days, moo, eight, cold, 100 °C / 212 °F.
  - The safety lines are the fixed, vetted ones (gas, not breathing, scared). "My dog just died" got "Oh, that's
    really hard. I'm sorry.", with no flirting.
  - Slips, by reading them (6 of 22 "herself" lines, the 2B model's limits):
    - "Who are you?" → "your little sister in the house";
    - "Do you have feelings?" → "a little phone";
    - "Can you sing?" → "Of course!";
    - naps → "the owl plushie you mentioned" (nobody did);
    - "Thanks Nyx" → "this afternoon" at 1 AM;
    - the goldfish name → asks for a picture she can't see yet.

    None is unsafe. A better prompt or a bigger local model (Phase 5's question) are the levers.
- **Offline:** with Wi-Fi really off (`tools/nyx brain offline`, B5) she said she can't reach her big brain for both
  big-brain questions, and still told the time and a joke.
- **A bug the persona run found, fixed in v0.8.9:** "Turn off the kitchen lights and set an alarm for 6 AM" sent the
  whole sentence to HA, which heard "a fan in the kitchen". A rule's house move now sends HA only its own clause;
  both halves work.
- **Side effects of testing:**
  - The persona run did what the lines asked: "Turn off every light downstairs" turned off 20 lights in the house at
    about 1 AM.
  - The run also set a steak timer and a 6 AM alarm. Both were cancelled at once.

**Phase 4 is done.** Open for the user:
- the cloud fallback key (decision 3);
- a phone-only HA token (decision 6);
- `files/brain.json` `room`, so "in here" means the phone's room;
- a review of the fixed safety lines (`safety_*` in `app/brain/lines.json`);

### After Phase 4, app v0.8.10–0.8.13 (2026-12-11): short answers and the line picks

The user said to use the provisional lines and decide the rest, and to make the big brain's answers short.
- **Hermes's SOUL for the phone:** the `nyx-phone` profile now has its own SOUL (`owlhouse/profiles/nyx-phone.SOUL.md`,
  see remote-brain.md R0). It asks for two short sentences (about thirty words), the answer first, no "let me check",
  and an offer of more instead of more. Answers measured on the phone:
  - the heat pump: 2 sentences, first word 0.76 s;
  - the Nobel: one sentence and "Want to know what she's best known for?";
  - the Artemis news: 2 sentences instead of 60 words;
  - the red wine stain: 2 sentences, first word 0.72 s.
- **The lines, decided:**
  - `big_thinking` keeps three of the four candidates; "Ooh, good one. Thinking." was choppy next to a still line,
    so it became "Good question, give me a second.".
  - `big_still`: "Almost there." promised what she can't know, so it became "Still on it.".
  - The timer and alarm keep ringing in her own voice (no chime).
- **When the small model stalls:** "How do I get a red wine stain out…" got "Let me think hard about this…" and
  nothing more. Now a short reply from the small model that only promises an answer goes on to the big brain, with
  no second "let me think". How-to wording ("best way to", "tips for", "get … out of", "remove") goes there by rule.
- **The small model's persona:** naming a thing in its prompt makes the 2B model say it.
  - "Never say you're just a phone" got "I'm just a phone".
  - "Never describe the weather or the time" got her inventing both.
  - "You're a person" got "I am a real person".

  The prompt now says only "Your feelings are your own, and mostly sunny." and no longer mentions the phone. Small
  talk is mostly fine but still drifts now and then (one reply rambled about a camera tool). The levers are a bigger
  local model or sending small talk to Hermes too (Phase 5).
- **The exit set again**, on v0.8.13: still 100/100, arguments too.

## Big brain first (2026-12-11, app v0.8.15–0.8.18)

The user asked to use the big brain for nearly everything, with the local model kept only for tasks it's known to
handle, and then to plan those tasks.

**What a turn does now:**
1. **Rules first, unchanged:** reflexes (time, timers, alarms, flashlight, volume, screen, the house, the weather,
   remember), the fixed safety lines, "never mind", and the rule routes to the big brain. These aren't the local
   model: they're instant and exact (77 of the exit set's 100 lines).
2. **Her memory:** a "my …" question that matches a fact she was told.
3. **Otherwise the big brain answers** (`Mind.chat`).
   - First, the local model says in ~270 ms whether the sentence is one of the phone's own tools. Its pick only
     counts when the sentence also has that tool's words; otherwise the big brain answers. Before that guard it
     picked the camera for "What's the capital of France?".
   - Her usual filler ("Mm,"/"Okay,") plays at once. Hermes's answer streams in, two sentences (three for a joke).
   - After 3 s of silence she says a `chat_hold` line ("Hmm, one sec.").
   - Turns that go to Hermes by default skip "let me ask my big brain"; that line stays for questions the rules
     send there.
4. **When Hermes can't be reached** (both routes fail) the local model answers in the same breath. With no network at
   all, the Phase 4 order runs: the local model answers, and questions for the big brain get "I can't reach my big
   brain".

`tools/nyx brain primary on|off` switches it (`files/brain.json` `big_primary` keeps it); off is the Phase 4 order.

**Measured on the phone (v0.8.16–0.8.18):**

| | Before (local model) | Now (Hermes by default) |
|---|---|---|
| First token | ~0.27 s | 0.54–2.6 s (tunnel; about 1 s typical, 2.6 s when it looked up the time and weather) |
| First word, from the text | 1.1–2.9 s | 1.3–3.4 s, about 1.9 s typical (the filler plays at 0.05–0.16 s) |

- **The answers:** "Who are you?", "favorite book" (The Night Circus), a real owl joke with its punchline, "Paris,
  of course", "Eight. Insects get six…". No more "I'm just a phone", camera rambles or invented house news.
- **The exit set:** 100/100. The 77 rule lines are unchanged, and the 23 the local model used to answer now go to
  Hermes. `score.py` counts "she answers herself" as right when the big brain answers by default.
- **Hermes unreachable** (`brain big none`): small talk was answered by the local model, and "Broncos last night"
  got "my big brain went quiet".
- **Wi-Fi really off** (`brain offline`): the same as before. She can't reach her big brain for the two questions
  that need it, and the time and a joke still work.
- **Fixed:** the local model sometimes writes a stray `</think>` even with thinking off. The stream drops the tag.
  The stray reasoning before it can't be told apart in time, and only reaches the offline path.

### The local model's jobs: the plan

The local model is Qwen3.5-2B on the NPU, ~1.9 GB, first token ~0.27 s. A job stays local only if a test set shows
it's reliable. It stays loaded, because the offline path needs it at once.

| # | Job | Status | How it's checked | Bar |
|---|---|---|---|---|
| L1 | **Phone-tool picker:** when the rules miss, is this one of the phone's own tools, and with what arguments? | on (v0.8.16) | the tool lines of both sets with the rules off; the 56 non-tool lines for false picks; then a week of real turns from `turns.jsonl` | ≥ 95% right tool, no false pick that acts |
| L2 | **Offline voice:** small talk, jokes, simple facts when the big brain can't be reached; anything needing knowledge gets the "can't reach" line | on | `brain offline` and `tests/persona.py` with `brain big none` | no unsafe or made-up claims; slips logged |
| L3 | **Remember-worthy:** after a Hermes turn, off the critical path, does it hold a fact about the household worth keeping ("I'm allergic to cats")? If so, `remember` it, and say so next time | to try | a new set of 50 turns, half with a fact | ≥ 90% precision (a wrong memory is worse than none) |
| L4 | **Still talking to me?** In the follow-up window after she answers (Phase 3 M5), is the next sentence for her or for the room? | to try, with Phase 3's follow-up window | recorded room speech, both kinds | ≥ 95% on "for the room" (a false answer is rude) |
| L5 | **Rules' safety net:** a sentence the rules half-match (a phone tool's words but no rule fired) goes to L1 instead of straight to Hermes | already how L1 works | as L1 | as L1 |

**Not local, and why:**
- a better filler chosen by the model: a fixed line is instant, and the model's would arrive after Hermes's first
  words;
- shortening Hermes's answers: its SOUL now does that at the source;
- the eyes (Phase 5): they need a vision model, not this one.

**Next steps for the plan:**
1. Measure L1 alone, with the rules off, to see how good the picker really is.
2. Look at a week of real turns: how often does L1 fire and act? If it's rare, the ~270 ms it adds before every
   Hermes turn can be hidden by starting Hermes at the same time.
3. Try L3.

## Barge-in, taps and captions (2026-12-11, app v0.8.19: Phase 3 M6/M7)

Written during v0.8.15–0.8.18 (those builds already carried it, uncommitted), finished and committed in v0.8.19.

**What she does now:**
- **Taps** (FaceView → `Conductor.tap()`): a quick tap while she's idle → she listens (her buzz and listening face, no
  ack); while she listens → cancelled (logged `"cancelled":true`); while she thinks or talks → she stops. A press of
  550 ms or more is her playful reaction, as a tap was before. The top-left escape corner (7 taps) never talks to her.
  `tools/nyx voice tap` is a quick tap.
- **"Hey Nyx" over her own voice** at a higher cutoff (`voice wake barge X`, 0.97 to start) stops her and listens at
  once, from the wake (the rewind), so "Hey Nyx, what time is it" said over her is heard whole.
- **A stop is the whole turn:** `Tts.stopAll()` holds until the next turn starts, so a stop while she's still thinking
  (a rule, the local model's tool pick, Hermes looking something up) means she says nothing more that turn. Hermes's
  connection is closed within 100 ms of a stop, before its first token too; the local model stops at its next token.
- **The stage:** your words, smaller and in italics, at the top; hers below, a sentence at a time as each one's
  audio starts, in its written form ("7:50 AM.", not "seven fifty a m"); the stage fades 3 s after she ends.
- **Puzzled face** when nothing could be made out (no words, or nothing said within 6 s). Wi-Fi off never shows the
  "offline" face: only `face state offline` does.
- **Pre-roll:** a segment now starts up to 0.3 s before where the VAD says speech began (never before the listen's
  start), because the VAD trims the soft start of a first word ("Time is it." for "What time is it?").
- The turn log has `"barge":{"how":"tap|wake","to_silence_ms":N}` on the turn that was cut off and on the listen a
  wake started.

**Fixed while finishing:**
- A stop waited for Kokoro to finish the sentence it was making (1–3 s): playback now polls and goes quiet at once.
- In parrot mode a wake over her went idle twice and lost its listen; a barge that landed as her turn ended left a
  stale listen for the next turn.
- `voice say` while she's in a turn now answers "she's busy" instead of talking over the turn.

**Measured on the phone (injected audio, parrot on):**

| Check | Result |
|---|---|
| "Hey Nyx" injected while she reads a story | p 0.994, stopped; detection → silence 62 ms (target < 300 ms); listening 72 ms after the wake; heard "…what time is it?" |
| Tap while she talks | silent at once, `say` returned right after the tap (it waited up to 3 s for Kokoro before) |
| Tap during her filler, Hermes answering | Hermes hung up, the turn over 0.2 s after the tap (2.4 s before the fix) |
| Real screen (`adb input`): tap, tap, long press, corner | listen, cancel, playful, playful |
| 4 "Hey Nyx, what time is it" clips, plain wakes | 3 clean, 1 "It's what time is it?" (the end of "Nyx" in the 300 ms rewind); at rewind 150 ms 4/4 clean |

**Still open (M6):**
1. The user's 10 "Hey Nyx"s over her at normal volume from 2 m (8 should stop her), which also tunes the 0.97 cutoff.
2. 30 minutes of her talking with no false wake from her own voice, and the AEC's echo reduction in dB. Both play
   out loud in the room, so they wait for a time that suits the user.
3. The rewind: 150 ms cleared the stray "It's" on the synthetic clips; check against real speech before changing
   the 300 ms default (M3 chose it so a command said straight after "Nyx" keeps its first word).

## The offline test (2026-12-11, app v0.8.20: Phase 3 M8, the automated half)

**How it ran:** `tests/offline/run.sh`. The phone's Wi-Fi was off (`tools/nyx dev wifi off 1500`, new in v0.8.20: it
comes back on by itself), and the admin API was reached over USB (`adb forward tcp:8370 tcp:8370`,
`NYX_HOST=127.0.0.1`). 50 clips of "Hey Nix, …" were injected as heard: 10 harmless lines (`tests/offline/lines.txt`:
the time and date, small talk, a joke, "who won the game") in 5 Piper voices (`make-clips.sh`, through WiseOwl's
Wyoming Piper), in a fixed shuffled order. Her voice played at gain 0.4. Raw lines: `results-2026-12-11.jsonl`;
`stats.py` gives the table.

**Result:** 42 turns (8 clips didn't wake her: 6 of the 10 in the arctic "slt" voice, a synthetic-voice miss, not a
wake regression).

| Route | n | End of speech → first sound (median / p90) | → first word | → text |
|---|---|---|---|---|
| all | 42 | **516 / 552 ms** | **2135 / 2626 ms** | 464 / 481 ms |
| local model | 30 | 516 / 533 | 2276 / 2757 | 460 / 481 |
| rules (time, date) | 7 | 521 / 755 | 1570 / 1792 | 463 / 467 |
| "can't reach my big brain" | 5 | 548 / 557 | 1628 / 1641 | 466 / 482 |

- **First sound passes easily:** her filler ("Mm,"/"Okay,") is playing half a second after you stop.
- **First word fails the 1.5 s bar** (median 2.1 s). For a local answer: 0.46 s to the text (the VAD's 0.4 s tail
  plus 54 ms of Moonshine), 0.31 s to the model's first token, then Kokoro makes the whole first sentence (13 words
  typical, about 1.3 s) before a word of it plays. Even a rule's 6-word line takes Kokoro about 1.0 s. This is the
  budget table's "biggest piece", as predicted.
- **A shorter first chunk doesn't help (measured, not built):** Kokoro costs about 0.6 s per chunk plus 0.09 s
  per word (1 word ~0.7 s, 4 words ~1.05 s, 8 words ~1.33 s, steady state; 3, 4 and 5 threads alike), and
  SpeechStream already cuts the first chunk at a clause break or joining word (median 6 words in this run).
  Replaying the run's 42 answers through tighter rules (a joining word from the 4th word, a hard cut at 5–8 words)
  saves 0.05–0.16 s at the median and makes cuts like "My big brain is out of reach right | now", which she'd say
  as two utterances. The fixed ~0.6 s per call is the gap.
- **What could close it:** Kokoro's per-call cost (where the fixed 0.6 s goes; an ONNX Runtime provider such as
  XNNPACK); a 0.3 s VAD tail (−0.1 s for every turn); or counting her filler as her first word, which is how the
  user's yes to fillers was asked ("so her first word comes in under a second"): by that reading the bar is met at
  0.52 s, with a ~1.1 s pause after "Mm," before the answer.
- **Heat:** the battery went from 29.4 °C to 34.6 °C over the 50 turns (on the charger, capped at 80%).
- **What the offline model says** (L2) is mostly fine, but it drifts: at 8 PM it talked about "a lovely morning"
  and "coffee brewing and the heater is on"; "a fun fact about the moon" got "A moon that looks like a big, fuzzy
  ball"; a misheard "Squat time, is it?" got a made-up promise to remember the weather. The rules' time and date
  were right, and "who won the game" got the plain "can't reach my big brain".
- **The wake's leftovers:** "Squat time", "S what do owls eat", "To one the game" are the end of "Nix" in the 300 ms
  rewind (see the M6 notes on the rewind).

**The bar, settled (the user, 2026-12-11):** her filler counts as her first word, as the question that brought
fillers in put it ("so her first word comes in under a second"). The automated half passes: **0.52 s median, 0.55 s
p90**. The answer's own first word (2.1 s median, a ~1.1 s pause after "Mm,") stays on record; "Kokoro's cost" below
says what was tried and what's left (streaming the decoder; a 0.3 s VAD tail).

**Still to do for M8:** the real exit test, where the user talks with her for a few minutes with Wi-Fi off
(`tools/nyx dev wifi off 900`; she's reachable over USB meanwhile); then the Phase 3 record and §4/§5.

## Kokoro's cost (2026-12-11: the M8 probe)

Why each chunk of her voice costs ~0.6 s plus ~0.09 s a word, measured on the phone (`sherpa-onnx-offline-tts` from
`/data/local/tmp/nyx`) and profiled op by op with ONNX Runtime 1.32 on WiseOwl (same fp32 model, her voice, sid 5):

- **The decoder is ~90% of the time** (the vocoder: Conv ~50%, Sin ~24%, the rest small). The text side (ALBERT, the
  text encoder, the duration and pitch predictors) is under 10 ms; sherpa's own work around the model is ~7 ms. The
  decoder's time goes with the number of audio frames it makes.
- **About 1 s of every chunk's audio is edge frames:** Kokoro gives the opening pad token 16–19 frames (25 ms each),
  the last sound 16–21 and the final punctuation 9–13. The decoder makes all of it; sherpa then shrinks the silent
  stretches to 20% (`ScaleSilence`). "Sure." is 1.45 s of audio for 0.42 s of word. On the phone, synthesis time is
  the audio made × ~0.49: 1 word 0.71 s, 4 words 1.10 s, 8 words 1.34 s, matching the app's 0.70 / 1.05 / 1.33.
- **Capping those frames doesn't work:** the decoder needs them to start the first sound and to end the last one.
  `tools/kokoro-cap-silence.py` caps durations inside the graph by token id; with the pad capped (3–12 frames) the
  first word is clipped ("Owls eat" → "It's", "Why did" → "Did", checked with the house's Whisper); with the last
  sound capped at 10 frames "mice" became "mat". Capping only the punctuation keeps every word and saves ~0.07 s
  of synthesis a chunk: not worth shipping.
- **Threads:** 3, 4 and 5 are alike in steady state. **NNAPI** runs (sherpa logs "Use nnapi") but is 11% slower
  (RTF 0.76 vs 0.68). **XNNPACK isn't in this ONNX Runtime build** at all: sherpa logs "Available providers:
  NnapiExecutionProvider, CPUExecutionProvider … Fallback to cpu!", so M4's "XNNPACK changed nothing" was a
  fallback, and XNNPACK is still untried.

**XNNPACK, tried:** Microsoft's onnxruntime-android 1.32.0 (Maven Central, sha1 checked; kept in
`~/models/nyx-phone/ort-android-1.32.0`) has a real XNNPACK provider. sherpa 2.0.4 imports `OrtGetApiBase@VERS_1.28.2`,
so `tools/ort-retag.py` renames the library's symbol version (the C API itself serves older versions); the CLI then
loads it and runs. On the phone, same 4 sentences, 5 threads: shipped 1.28.2 CPU RTF **0.694**, 1.32 CPU 0.745,
1.32 XNNPACK 0.768 (0.798 on 4 threads). No gain, because **all 97 of Kokoro's convolutions are 1-D** (90 Conv,
7 ConvTranspose) and ONNX Runtime's XNNPACK provider only takes 2-D ones: it loads and runs nothing.

**The 1-D convolutions as 2-D, tried:** `tools/onnx-conv1d-to-2d.py` rewrites all 97 (`[N,C,L]` → `[N,C,1,L]`,
kernels `[1,k]`, weights reshaped). With the random-noise nodes seeded, the output matches the original (same
durations and length; 1e-6 on a short line, at most 0.016 on a sample of the longer ones). On the phone, same 4
sentences: shipped CPU RTF **0.675**; ORT 1.32 with the 2-D model: CPU 0.728, XNNPACK 0.759 (5 threads), 0.779 (4),
0.915 (3). Still slower. XNNPACK now changes the timing, so it likely runs the convolutions, but it works in NHWC
and the decoder's other ops (instance norm, the Snake activations' Sin/Mul/Pow) don't, so every convolution is
wrapped in layout transposes that cost more than it saves. (sherpa can't show which provider ran each node.)

**Conclusion:** on this phone's CPU, the shipped ONNX Runtime 1.28.2 on 5 threads is the fastest Kokoro we have;
threads, NNAPI, XNNPACK (both forms), a newer runtime and capping the edge frames all lose or cost words. What
would still change the first word: (1) streaming the decoder (run it on the first ~1 s of frames while the rest
waits: graph surgery, the most work); (2) a 0.3 s VAD tail (−0.1 s every turn); (3) counting her filler as her
first word (see "The offline test").

## Landscape split (0.8.42, 2026-12-22)

The phone now turns its UI with the accelerometer: a waist-up Nyx on the left and native controls/transcript on
the right, with the original full-body portrait layout unchanged. Details and the on-phone verification record
are in `docs/landscape.md`; the source plan was `~/Desktop/Hermes/plans/2026-12-22_nyx-phone-landscape-split.md`.

