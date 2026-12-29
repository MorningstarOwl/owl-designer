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
- Alarms, timers, stopwatch (0.8.41): the ⏰ button (bottom left) shows the next alarm, or the running stopwatch, and
  opens her clock screen with tabs across the top: Alarms (add, cancel), Timers (Pause/Resume, +1 min, Cancel,
  Cancel all, "+ New" with presets or hours/min/sec) and Stopwatch (Start/Stop, Lap/Reset; in memory, runs on when
  closed). A tap on a timer's countdown card opens Timers; a ringing one shows a big Stop. By voice she also pauses,
  resumes, adds or takes off time, and cancels a timer by its name or length ("cancel the ten minute timer").
  Tests: `tools/nyx face alarms timers`, `tools/nyx face alarmtap "X Y"`. They are the phone's own (files/timers.json) and ring here, playing `files/alarm.mp3` on a loop at the
  alarm volume: `tools/nyx push ~/.hermes/hermes-timers/media/alarm-africa.mp3 alarm.mp3` (not in git).
- Her room: `files/brain.json` `{"room": "Master Bedroom"}`; "the lights" with no room named means hers.
- Landscape (0.8.42): turning the phone sideways uses the accelerometer to split the screen: Nyx from the waist up
  on the left (the same live face, outfits, scenes and tap-to-talk), and native controls on the right: Menu
  (Emotes, Music Assistant, Alarms, Timers, Stopwatch) and Chat transcript, plus the current caption. Both
  landscape directions work; laying the phone flat holds the current layout, and portrait is unchanged. The
  transcript is the conductor's completed turns (`files/turns.jsonl`), including turns made while in portrait.
  The menu is a pastel app-bubble launcher with its own icons (`tools/make-panel-icons.py`). In landscape,
  Music Assistant opens its own web UI in the right half, so player selection/grouping, transport and volume are
  all Music Assistant's controls; rotating to portrait expands the same page full screen and back. There is no
  separate native MA API client. In landscape the app injects a compact stylesheet into MA's own page (larger
  touch targets, a readable fullscreen player and a thicker volume slider); portrait uses the normal page. Kill
  switch: `files/face.json` `{"landscape": false}`; test hooks: `tools/nyx face layout
  auto|portrait|landscape|status`, `tools/nyx face panel home|menu|emotes|transcript|clock [alarms|timers|
  stopwatch]`, and `tools/nyx face transcript selftest`. Desk tests: `tests/posture.sh`.
- Alarm clock mode (0.8.50): the Clock bubble on the landscape home page swaps her for a full-screen clock: pink Fredoka
  digits on black, the date, next alarm and running timer, and a line-art owl that sleeps when it's dark. A tap splits
  the screen with a dark menu (Alarms, Timers, Music, Stopwatch, Chat, Nyx); a tap on the clock, or 30 s untouched (45 s
  on a page, 5 min on Music Assistant), fills the screen again. The Nyx bubble brings her back; upright shows her until
  it's turned again; a restart keeps the mode. "Hey Nyx" works as usual, tap-to-talk doesn't. In a dark room (the
  light sensor at 0 for a minute) the window goes to 2%, in the night hours with a light on 10%: `files/face.json`
  `{"clock_dark": 0.02, "clock_evening": 0.10}`; `{"clock": false}` turns the mode off. Tests: `tools/nyx face clock
  on|off|full|split|"tap X Y"|status`, `tools/nyx face ambient 0`, `tests/clock.sh`. Plan: `docs/alarm-clock-plan.md`.
- Automatic clock (0.8.51): the "Automatic clock" strip under both menus sets when the clock comes on by itself and when
  she comes back (or never); off to begin with. It acts at those two moments only, so a choice made in between stands,
  and it waits while she's talking, an alarm rings or Music Assistant is open. Test: `tools/nyx face clock "auto 22:00
  07:00"` (or `HH:MM never`, `auto off`). In clock mode the glittery listening edge now starts at once and goes round
  the whole window (`face/NeonOverlay`).
- Alarms repeat and snooze (0.8.52): days, an on/off switch and an editor on the Alarms tab. A ringing alarm has Snooze
  (9 min) and Stop; a touch anywhere else, or just "Hey Nyx", snoozes; Stop, "stop" (within 30 s) or "I'm up" ends it.
  Unanswered it rings for 10 min, snoozes itself three times, then gives up. "Cancel my alarm" switches a repeating one
  off and deletes a one-time one. Alarms are re-armed as soon as the service starts, and it reopens the home screen if a
  crash took it. Tests: `tools/nyx brain timers "alarm HH:MM DAYS"|snooze|quiet|hush|"remove ID"|"pace SNOOZE_S RING_S
  VOLUME"` (shorter and quieter until a restart).
- Sturdier alarms (0.8.57): set as Android's own alarm-clock kind (never put off; other apps can read "next alarm"), a
  list a crash can't tear (`brain/SafeFile`), a built-in sound when `alarm.mp3` is missing or won't play
  (`brain/Chime`), and a spare bell in a process of its own (`brain/Bell`): if she hasn't started ringing 20 s after an
  alarm's time, or stops ringing without an answer, it rings with Snooze and Stop on the screen until she's back. Tests:
  `tests/bell-desk.sh`, and on a virtual phone (never the S23+) `tests/bell.sh`; `tools/nyx brain timers "in SECONDS"`.
- Clock and alarms by voice (0.8.53): "clock mode" / "come back", "good night" (her usual reply, then the clock), "wake
  me every weekday at 6:30", "change my weekday alarm to 7", "cancel tomorrow's alarm" (a repeating one skips that date),
  "turn my 6:30 alarm back on", "snooze for twenty minutes". Rules, no model: `brain/AlarmWords`, `Rules.clockMode`.
  Tests: `tests/clock.sh`, `tools/nyx brain route "SENTENCE"` (decides, does nothing).
- Animated scenes (0.8.48): her idle scenes play as video, from frames in `files/clips` (owl-avatar's
  `art/clip_frames.py` builds them, `tools/nyx clips push` sends them, about 700 MB; not in git or the APK). Drawn on
  her usual canvas where the scene's picture goes, so the ribbon, effects, neon border and alarms stay on top, in both
  layouts. Decoded a few frames ahead on their own thread; a clip missing frames isn't played. Kill switch:
  `files/face.json` `{"clips": false}`. Check: `tools/nyx face scene coffee`, then `tools/nyx face status` (the frame
  is `clip:coffee:loop:<n>`) and `tools/nyx clips status`.
- Leave kiosk mode on the phone: tap the top-left corner 7 times within 4 s; Settings opens, and Home locks it again.
  Remotely: `tools/nyx dev unlock` (and `dev lock`). From adb:
  `adb shell am broadcast -n house.owl.nyx/.DevReceiver -a house.owl.nyx.DEV --es cmd unlock`.
- If USB adb needs authorizing again, the kiosk hides the Allow prompt: `tools/nyx dev unlock`, tap Allow, `dev lock`.
- Hand the phone to another app without a reset (0.8.57, `Owner.handOver`): the other app needs its own package, a
  device-admin receiver with `<support-transfer-ownership />`, and `dpm set-active-admin`. Then over adb: `am broadcast -n
  house.owl.nyx/.DevReceiver -a house.owl.nyx.DEV --es cmd handover --es to PACKAGE/.RECEIVER`. Her alarms go along, she
  stops arming her own, and is hidden with her data kept. Back again: the other app shows her, `--es cmd ready` to her,
  `dpm set-active-admin house.owl.nyx/.NyxAdminReceiver`, and it hands over the same way. The app that gives the phone
  away must switch its own admin receiver off (`Owner.adminOn`), or Android neither hides nor uninstalls it; the one that
  gets it must drop the other's claim on Home before setting its own, so it sets nothing in `onEnabled`, which comes
  first (`Owner.takeOver`). Tried on a virtual phone (Android 14)
  only: `tests/handover.sh`, and with the merged app `tests/merged.sh` (`../nyx-personal/tools/stay from-kiosk` and `to-kiosk`).
- The merged app (`../nyx-personal`, "The whole kiosk") is built from these same classes. Whatever is this house's own, addresses and keys,
  goes through `Site.java`, which the merged app replaces with one of its own: put nothing of the kind anywhere else (0.8.58; it isn't on
  the S23+, where nothing would change).
- Give up device ownership (the phone becomes ordinary and can be reset from Settings): `tools/nyx dev release`.
- Re-enable something `phase0.sh` disabled: `adb shell pm enable <package>`; the list is in the run's log in
  `~/.cache/nyx-phone/`.

### Her face in a conversation (since 0.23.0)

Her mouth moves only while she can be heard: `voice/Sounding.java` compares what was given to the speaker with what it has
played, and `Conductor.FaceFollows` passes that on (talking, a pause, thinking again). "Mm." is hummed with closed lips in
her thinking pose, "Okay." said from it. The wake clip ends as soon as she thinks or speaks, an announcement skips it, and a
turn that was stopped ends without her happy face. The thinking pictures are a finger on her chin, looking up, and a puffed
cheek (the other outfits have the face without the hand). `owl-avatar/art/faces.py` draws every expression's brow, eye and
mouth from clean pictures made for it. Parliament's Nyx is as she was.
`tests/face.sh` plays whole turns on the computer; `tools/nyx face turn` shows a slow answer on her face, without sound or brain.

Since 0.24.0 she does all this in moves, if the phone has them: she turns to you out of her scene (a second, not the four of
the wake clip), leans in to listen, puts a finger to her chin to think (another way of thinking after six seconds), talks
with her hands, is happy, or "oops"; and she gets into and out of her scenes by the same turns. `face/Moves.java` finds the way
from one to the next (every move starts and ends standing; a pose is left by its way in, backwards) and says which frames come
next, so they are decoded in time; where one clip can't lead to the next she is dissolved, 0.15 s. Her mouth is drawn over the
talking move and follows how loud she is (`Tts.loudness`). Clips are drawn in step with the screen.
The frames are made by owl-avatar's `art/gemini_motion.py` and `art/motion_frames.py`, and are in neither git nor the APK:
`tools/nyx moves push` sends them (about 500 MB) to `files/clips/moves`, found when the app next starts. Without them, or
with `files/face.json` `{"moves": false}`, her face is as in 0.23.0.
Since 0.25.0 she also stirs now and then while she just stands there (not by night), and has a second way of talking in her everyday clothes.

**Her gothic look (0.26.0).** The owl's menu (since 0.27.1), the emote menu ("Gothic look", "Colorful look"), her voice ("switch to your gothic look", "go goth", "change your look":
`brain/Looks`, the same words as on the phone you carry) or `tools/nyx face look goth|nyx|other` change it, with the sparkles; it is kept. To the face it is one
more outfit, `art-full/full-body-goth`, worn for everything: standing, listening, thinking and talking in moves of her own (`moves/goth/`), without hearts and
dots. The other outfits are the colorful one's.
The set is built by owl-avatar's `art/goth_set.py` from one full-length picture and the faces of the small gothic Nyx.
Since 0.27.0 she has ten scenes of her own in it (coffee in the morning, reading, wine in the evening, tarot cards, writing with a quill, her black cat, slow music,
an umbrella when it rains, a long coat when it snows, a lace fan when it is hot) and a bed: `scenes.py`'s `GOTH`. They are clips only, with no stills:
`tools/nyx clips push` sends the scenes, `tools/nyx moves push` her turns out of them. Without them she stands and stirs, and by night stands with her eyes shut, dimmed.
Any filmed scene now goes on to its action, or ends, where its loop comes round, and no standing picture flashes up as one begins or ends.

## Building needs

Android SDK build-tools 35.0.0 and platform android-35 in `~/Android/Sdk`, and a JDK 17+ (`~/.local/jdk/jdk-21*` on
WiseOwl). Every Java step is capped at 512 MB, so it is safe next to WiseOwl's resident model.
