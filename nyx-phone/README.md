# Nyx on the phone

A Galaxy S23+ (SM-S916U1) as a dedicated, mostly self-hosted Nyx: the same face and personality as the living room
Nyx on parliament, thinking on the phone, calling a bigger model only when needed. `docs/plan.md` is the plan and the
record of what's done.

| Path | What it is |
|---|---|
| `docs/plan.md` | the plan: hardware, architecture, phases, decisions, and the record of each phase |
| `app/` | the Android app (`house.owl.nyx`): device owner, home screen, kiosk, LAN API. Plain Java, no Gradle. |
| `app/build.sh` | builds `app/build/nyx.apk` with aapt2/javac/d8 (`--install` also installs it over adb) |
| `tools/nyx` | manages the phone over Wi-Fi through the app's admin API: install, push, exec, logs, screenshot, kiosk, reboot, face and voice tests |
| `app/art-full/` | her full-body art, built by owl-avatar's `art/build_full.py` from the user's picks |
| `tools/export-avatar.py` | exports owl-avatar's scene and timing tables to JSON for the app (run by `app/build.sh`) |
| `tools/voice-lab.py` | a local page (http://127.0.0.1:8371) to hear Kokoro voices say any line, made on the phone over adb; `tools/voice-blends.py` makes its Heart blends |
| `tools/grow-lexicon.py` | makes `lexicon-nyx.txt`, the ~47,000 words Kokoro's dictionary lacks (plurals, -ed/-ing, contractions), so her voice skips nothing; `fetch.sh models` runs it if needed |
| `native/fetch.sh` | fetches the prebuilt native pieces and models (sha256 checked) to `~/models/nyx-phone/` and puts the stripped libraries the app ships into `app/jni/arm64-v8a/` (not in git); `fetch.sh models` prints the `tools/nyx push` lines |
| `app/voice/` | the voice loop's own files in the APK (her Phase 3 persona prompt) |
| `setup/phase0.sh` | sets up a freshly reset phone: install, device owner, debloat, charging, Doze; `--check` only reports |

## Day to day

- The phone: **192.168.1.247** on TheOwlsNest (its own MAC, bc:10:7b:76:ff:36). `curl http://192.168.1.247:8370/health`
  says whether Nyx is up, device owner, locked in kiosk mode, the battery, heat and free memory.
- Build and install: `nyx-phone/app/build.sh && nyx-phone/tools/nyx install` (over Wi-Fi, silent, she restarts in a
  few seconds). `build.sh --install` does the same over USB adb.
- Secrets live in `~/.config/nyx-phone/`, never in the repository: the signing key `nyx-release.jks` (back it up: a
  device-owner app can only be updated with the key it was installed with) and the admin API token `api.token`.
- `nyx-phone/tools/nyx` with no arguments lists its commands: `health`, `info`, `install`, `push`, `ls`, `rm`, `exec`,
  `logcat`, `shot`, `dev unlock|lock|apply|reboot|release`. `NYX_HOST` picks another address.
- Alarms: the ⏰ button (bottom left) shows the next one and opens her alarm screen (add, cancel; a ringing one shows a
  big Stop). They are the phone's own (files/timers.json) and ring here, playing `files/alarm.mp3` on a loop at the
  alarm volume: `tools/nyx push ~/.hermes/hermes-timers/media/alarm-africa.mp3 alarm.mp3` (not in git).
- Her room: `files/brain.json` `{"room": "Master Bedroom"}`; "the lights" with no room named means hers.
- Leave kiosk mode on the phone: tap the top-left corner 7 times within 4 s; Settings opens, and Home locks it again.
  Remotely: `tools/nyx dev unlock` (and `dev lock`). From adb:
  `adb shell am broadcast -n house.owl.nyx/.DevReceiver -a house.owl.nyx.DEV --es cmd unlock`.
- If USB adb needs authorizing again, the kiosk hides the Allow prompt: `tools/nyx dev unlock`, tap Allow, `dev lock`.
- Give up device ownership (the phone becomes ordinary and can be reset from Settings): `tools/nyx dev release`.
- Re-enable something `phase0.sh` disabled: `adb shell pm enable <package>`; the list is in the run's log in
  `~/.cache/nyx-phone/`.

## Building needs

Android SDK build-tools 35.0.0 and platform android-35 in `~/Android/Sdk`, and a JDK 17+ (`~/.local/jdk/jdk-21*` on
WiseOwl). Every Java step is capped at 512 MB, so it is safe next to WiseOwl's resident model.
