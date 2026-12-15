# A second Nyx on the Galaxy S7? Feasibility (2026-12-14)

The user plugged a Galaxy S7 into WiseOwl by USB and asked whether a version of Nyx could run on it. It was read
over adb (USB debugging was already allowed). **Nothing on it was changed:** no installs, settings, accounts or
prompts. This doc is the finding and the proposal; nothing here has been built.

## The short answer

**Yes, as a "thin" Nyx: her face, her ears and "Hey Nyx" run on the S7, and her thinking and voice come from the
house.**

- **Her face** fits well. The screen already runs at 1080×1920, the exact size of her full-body art. The GPU and RAM
  are enough; the frame rate may need to drop on the old CPU.
- **Her ears** fit: the wake word, the VAD and Moonshine speech-to-text.
- **The local model doesn't fit** (no usable NPU, 3.8 GB RAM), so every turn that isn't a reflex goes to Hermes over
  the LAN.
- **Kokoro, her phone voice, is too slow here.** Her voice would have to come from the network.
- **Android stops at 8.0** (API 26), and the app needs 33. So the app needs an API-26 build of the same source, about
  50 small call sites. No LineageOS or root exists for this US Snapdragon model.
- **The two real risks** are a 10-year-old battery that would sit on a charger 24/7 with no charge cap, and a
  7-year-old security patch.

## What it is (read 2026-12-14)

| Part | What it is |
|---|---|
| Model | **Galaxy S7, SM-G930U** (US Snapdragon, `heroqlteue`), Verizon firmware (CSC VZW) |
| Software | **Android 8.0.0, API 26**: the last official update. Samsung Experience 9.0 (pre-One UI, `sem` 2601), build G930UUESBCTA3, **security patch 2019-12-01** |
| SoC | Snapdragon 820 (MSM8996): 2× Kryo 2.15 GHz + 2× Kryo 1.59 GHz, Adreno 530 (OpenGL ES 3.2, Vulkan 1.0.3). The Hexagon 680 DSP is not usable from an app by our llama.cpp build (it targets HTP v73) |
| Memory | 3.8 GB (2.1 GB available as read); 32 GB storage, **18 GB free** |
| Screen | 5.1" AMOLED, 1440×2560 panel, running at **1080×1920 (density 480)** |
| Audio | one bottom loudspeaker (mono) plus earpiece; **two microphones** (bottom `BUILTIN_MIC`, top `BACK_MIC`) |
| Sensors and radios | proximity, front camera, NFC, BLE, Wi-Fi 5 GHz (on the house Wi-Fi now, 192.168.1.23, −59 dBm); no SIM |
| Battery | 3000 mAh design. Health "Good", **831 charge cycles**, cell dated 2016-10, a recorded peak of **74.8 °C**. Samsung's own estimate (ASOC) says 100%; the fuel gauge's full-capacity figure (`fg_fullcapnom` 1374) would mean ~46% if it is in mAh (its unit isn't certain). On USB at 100% now, 25 °C |
| Accounts | **2: a Google account and a Samsung account** (names not read); one user |
| Apps | ImmichFrame, Home Assistant, SmartThings, ARCore, **Samsung Kids** (kids home, camera, gallery). It looks like it's in use as a photo frame or kids' device |
| Device admins | Find My Device (Google) only; **no device owner** and no profile owner |
| Bootloader | locked US Snapdragon bootloader. `ro.oem_unlock_supported=1`, but OEM unlock is not allowed (`sys.oem_unlock_allowed=0`), as on every US Snapdragon Galaxy. Knox v30, warranty bit 0 |
| FRP | present (`/dev/block/persistent`) and **armed by the Google account**: a factory reset with it still signed in would ask for that account on setup |
| Browser | Chrome 138, which is also the WebView. It's the last version for Android 8, so no more updates |
| Other | screen off after 30 s, `stay_on_while_plugged_in` off, developer options and USB debugging on. Load average was ~8 while it showed its screensaver |

## What could run on it, piece by piece

The S23+ numbers below come from plan.md. The S7 numbers are **estimates**, not measurements: a Snapdragon 820
core is roughly a third of the S23+'s fastest core, and it has 4 cores against 8.

| Piece | On the S23+ | On the S7 (estimate) | Verdict |
|---|---|---|---|
| **The face** (full-body art, settings, physics, `drawBitmapMesh`) | ~300 MB, ~11% of a core at 30 fps, ~1 ms a frame | 300 MB of 2.1 GB available is fine. Maybe 30–40% of a core; 20–24 fps if it runs hot | ✅ The art is 1080×1920, exactly this screen. The S7's 16:9 screen leaves less room for the caption stage than the S23+'s 19.5:9 |
| **Ears** (AudioRecord + Silero VAD) | ~2% + 3.5% of a core | a few % | ✅ Android 8's echo canceller and noise suppressor on this mic path need testing (plan M1 found the source matters per phone) |
| **"Hey Nyx"** (microWakeWord on LiteRT) | 130 µs per 30 ms | under 1 ms | ✅ `libnyxwake.so` needs a rebuild for API 26 (it's built for 33) |
| **STT** (Moonshine Base, sherpa-onnx) | 40–100 ms for a short command, +370 MB | ~0.2–0.6 s; Moonshine Tiny if it's too slow | ✅ The bundled `libonnxruntime.so` declares API 27, so it needs an older or rebuilt onnxruntime for 26 |
| **Local LLM** (Qwen 2B on the Hexagon NPU) | ~1.5 GB, NPU | no NPU path, 3.8 GB RAM; on the CPU a 0.5 B model would be slow and dull | ❌ Drop it. Reflexes (time, timers, HA intents in `Rules.java`) stay local; everything else goes to Hermes |
| **Kokoro TTS** (fp32, 5 threads) | RTF 0.65, ~0.75 GB | RTF ~2–4: several seconds per sentence. int8 saves memory but not time | ❌ Not usable live. Use a voice from the network (below) |
| **Big brain** (Hermes) | Cloudflare tunnel + service token + `nyx-phone` profile | the same `BigBrain.java`, but over the **LAN direct** (`http://192.168.1.212:8642`) with its own profile and key. The S7 has no SIM and would stay home, so no tunnel or service token is needed | ✅ |

**Her voice on the S7.** Kokoro can't run on it, so there are three ways, and the pick is the user's:

1. **The house voice** (Chatterbox on the NAS, Wyoming on :10200). It's ready today, but it isn't phone-Nyx's
   voice: two Nyxes would sound different.
2. **Kokoro served from the NAS**, with the same blend and settings as the phone (Heart + Xiaoyi, sid 5). This is
   one more small Wyoming service there (~0.3–0.8 GB RAM on the NAS, not WiseOwl, which has no room). The S7 then
   sounds exactly like the S23+.
3. **The Piper voice trained from the house voice** (plan §4 b, not built yet). It would run on the S7 itself, so it
   works offline too.

Fillers and acks ("Mm,", "Hi?") can be made once on the server and cached on the S7, so they stay instant.

## Android 8: the options

| Option | Effort | Risk | Verdict |
|---|---|---|---|
| **A. The same app, also built for API 26** ("Nyx Lite"): one source tree, a `MIN_API=26` switch in `build.sh` (d8 `--min-api 26`, `uses-sdk 26`), no llama.cpp libraries (−35 MB APK) | ~1–2 days of session work | low; it's testable piece by piece on the S7 | **Recommended** |
| B. LineageOS or another custom ROM | — | — | ❌ No official build for the G930U (LineageOS `herolte` is the Exynos G930F/FD). A locked bootloader with no OEM unlock means nothing can be flashed without an exploit |
| C. Root through engineering bootloaders or combination firmware | hours to days | high: Verizon/US Snapdragon root kits for old bootloader revisions, a brick risk, Knox tripped. Root would only give a hard charge cap | ❌ Not worth it |
| D. A kiosk browser or WebView showing a web port of the face | the face (Director, Rig, Physics, Fx, ~4–5k lines) rewritten in JS, plus wake word and STT in the browser | medium; Chrome 138 is frozen, and mic and audio in a WebView kiosk are fragile | ❌ More work than A, and a second face to keep in step |

**What A means in the code** (counted in `app/src`; everything fits in `Build.VERSION.SDK_INT` guards, so the
S23+ build doesn't change):

- **Android APIs newer than 26, ~20 sites:**

  | Newer API | Replacement on Android 8 |
  |---|---|
  | `BlendMode` (5) | `PorterDuff.Mode.ADD` / `PorterDuffXfermode` |
  | `WindowInsetsController` (4) | `setSystemUiVisibility` immersive flags |
  | foreground-service types (3) | plain `startForeground` |
  | `setLockTaskFeatures` (API 28) | lock task's default on 8: no home, no recents |
  | `getCurrentThermalStatus` (29) | battery temperature |
  | `setPreferredDevice` (28) | speakerphone routing |
  | `USE_EXACT_ALARM` | not needed on 8 |
  | `setSystemUpdatePolicy` | no-op: there are no more updates |

- **Java library calls Android 8 lacks, ~30 sites.** d8 desugars records and lambdas, but not these:

  | Call | Replacement |
  |---|---|
  | `List.of` / `Set.of` / `Map.of` (14) | small helpers |
  | `InputStream.readAllBytes` (8) | a copy loop |
  | `String.isBlank` (10) | `trim().isEmpty()` |

  `java.time` is fine (API 26).
- **Native libraries:** rebuild `libnyxwake.so` and `libwakefeat.so` with `aarch64-linux-android26-clang++`.
  Replace `libonnxruntime.so` (it declares API 27) with an onnxruntime build for API ≤26. sherpa-onnx's JNI
  (API 21) and `libtensorflowlite_jni.so` (21) are fine.
- **New in the app:** a Wyoming TTS client (for voice option 1 or 2), and a "no local model" brain path: reflexes,
  then Hermes, with the escalation filler at once.
- **Hermes:** a `nyx-s7` (or `nyx-den`, …) profile cloned from `nyx-phone`, with its own key, so its chats and
  memory are separate and it can be revoked alone. Or it shares `nyx-phone`'s profile, if the user wants one memory
  for both.

## Kiosk, device owner and running 24/7

- **Device owner** works on Android 8 (`dpm set-device-owner` from adb), but only with **no accounts** on the phone.
  Today it has a Google and a Samsung account. Two ways:
  - (a) Remove both accounts in Settings. That's enough for `dpm`, and nothing else is lost.
  - (b) A clean start: remove the Google account first (so FRP doesn't lock the reset), then factory reset, and set
    up with no accounts, like the S23+ (plan §7).

  (b) also clears Samsung Kids, ImmichFrame and the rest.
- **Lock task, boot to Nyx, silent updates over the admin API:** all available on 8 (device-owner lock task since
  Android 6, `PackageInstaller` silent install for the device owner since 6).
- **Heat:** four old cores at 30–40% for the face, plus the always-on mic. Expect it warmer than the S23+'s 29 °C.
  The thermal governor would read battery temperature (no thermal-status API on 8) and lower the frame rate.
- **The battery is the main hardware risk.** It's a 2016 cell with 831 cycles and a recorded 74.8 °C peak. **Android
  8 on the S7 has no "protect battery" (85%) setting, and without root there's no charge cap**, so it would sit at
  100% on the charger around the clock, which is exactly what makes old Li-ion cells swell. In order of preference:
  1. **Look at it now:** a back glass that's lifting, a phone that rocks on a table, or a gap at the screen edge means
     a swollen cell. Don't keep it plugged in if so.
  2. **A new battery** (a ~$20–30 part; the back glass is glued, so a shop job). After that, the S7 is a sound
     24/7 device.
  3. **And/or a smart plug on its charger, run by HA**, using the battery level the app reports: charge 40 → 75%,
     then cut power. That's the only charge cap possible without root, and worth doing even with a new battery.
  4. Fast charging off (Settings → Battery; that's a settings change, so it's left for setup), a 5–10 W charger, and
     the phone in open air, not in a case.
- **Security:** the 2019-12 patch means 7 years of known Android holes, and no fixes will come. It's fine on the home
  LAN as a kiosk with no accounts, but:
  - its admin API (:8370, with exec and install) should answer **only WiseOwl's address**;
  - it should not leave the house or join other networks (no tunnel token for it);
  - ideally it goes on an IoT VLAN or guest network if the router has one, with a hole to HA, Hermes and the NAS.

## Recommendation

Go with **A, "Nyx Lite"**: the same app built a second time for API 26, staying home, and talking to Hermes over the
LAN. In steps, each one ending in something to see or hear:

1. **The face alone** on the S7 (compat build, no voice). This answers the speed and heat question with numbers in
   about a day. It needs device owner (or, for a first look only, a plain install with Nyx set as home; no accounts
   need to go for that).
2. **Ears and wake word**, with Moonshine (Base, or Tiny if needed) and captions.
3. **Her voice from the network**, per the user's pick (1, 2 or 3 above), with fillers and acks cached.
4. **The brain:** reflexes, then Hermes on its own profile. Then a 72-hour soak on the charger, with the smart-plug
   charge cap.

**Rough total:** 2–4 days of session work, about the size of Phase 3's first milestones. Most of it is the compat
pass and a TTS client; the face, physics, conductor and brain code are reused as they are.

**Not worth doing:** LineageOS (none exists for this model), root, a local LLM, or a web port of the face.

## Decisions only the user can make

1. **May the S7 be wiped?** Either remove its Google and Samsung accounts only (enough for device owner), or do a
   full factory reset (removing the Google account first, because of FRP). It currently has Samsung Kids, ImmichFrame
   and Home Assistant: is it in use as a photo frame or by a child?
2. **Where does it live?** Every satellite in earshot answers "Hey Nyx". It's best in a room without another
   satellite (parliament is the living room; Sleepy-Owl the bedroom), and near an outlet on a smart plug.
3. **Her voice there:** the house voice (Chatterbox, ready now), Kokoro served from the NAS (sounds like phone Nyx),
   or wait for the trained Piper voice.
4. **One Nyx or two?** One memory shared with phone Nyx (`nyx-phone` profile) or its own Hermes profile.
5. **The battery:** replace it, or run the original only with the smart-plug cap and a swelling check. A smart plug
   for its charger is needed either way.
6. **Its network:** may it stay on the main Wi-Fi with the admin API limited to WiseOwl, or should it go on an
   IoT/guest network?

## How it was read (all read-only)

The SDK's `~/Android/Sdk/platform-tools/adb -s 9226be69 shell` was used, with: `getprop`, `/proc/meminfo`, `df`,
`wm size|density`, `/proc/cpuinfo` and cpufreq, `dumpsys SurfaceFlinger|battery|account|device_policy|
media.audio_policy|wifi|power`, `/sys/class/power_supply/battery/*`, `pm list features|packages|users`,
`settings get`. Account names, the Wi-Fi name and MAC addresses were filtered out and not recorded. The native
libraries' API levels come from their ELF `.note.android.ident`.
