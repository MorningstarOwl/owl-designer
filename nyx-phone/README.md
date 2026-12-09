# Nyx on the phone

A Galaxy S23+ (SM-S916U1) as a dedicated, mostly self-hosted Nyx: the same face and personality as the living room
Nyx on parliament, thinking on the phone, calling a bigger model only when needed. `docs/plan.md` is the plan and the
record of what's done.

| Path | What it is |
|---|---|
| `docs/plan.md` | the plan: hardware, architecture, phases, decisions, and the record of each phase |
| `app/` | the Android app (`house.owl.nyx`): device owner, home screen, kiosk, health endpoint. Plain Java, no Gradle. |
| `app/build.sh` | builds `app/build/nyx.apk` with aapt2/javac/d8 (`--install` also installs it over adb) |
| `setup/phase0.sh` | sets up a freshly reset phone: install, device owner, debloat, charging, Doze; `--check` only reports |

## Day to day

- The phone: **192.168.1.247** on TheOwlsNest (its own MAC, bc:10:7b:76:ff:36). `curl http://192.168.1.247:8370/health`
  says whether Nyx is up, device owner, locked in kiosk mode, the battery, heat and free memory.
- Build and install: `nyx-phone/app/build.sh --install` (USB adb). The signing key is
  `~/.config/nyx-phone/nyx-release.jks` (not in the repository; back it up: a device-owner app can only be updated with
  the key it was installed with).
- Leave kiosk mode on the phone: tap the top-left corner 7 times within 4 s; Settings opens, and Home locks it again.
  From adb: `adb shell am broadcast -n house.owl.nyx/.DevReceiver -a house.owl.nyx.DEV --es cmd unlock` (or `lock`).
- Take device ownership back without a reset (the app is testOnly):
  `adb shell dpm remove-active-admin house.owl.nyx/.NyxAdminReceiver`.
- Re-enable something `phase0.sh` disabled: `adb shell pm enable <package>`; the list is in the run's log in
  `~/.cache/nyx-phone/`.

## Building needs

Android SDK build-tools 35.0.0 and platform android-35 in `~/Android/Sdk`, and a JDK 17+ (`~/.local/jdk/jdk-21*` on
WiseOwl). Every Java step is capped at 512 MB, so it is safe next to WiseOwl's resident model.
