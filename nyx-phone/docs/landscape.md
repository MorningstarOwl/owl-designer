# Landscape split (0.8.42, 2026-12-22)

Turning the phone sideways now uses the accelerometer (`Posture`, with an Android `PostureSensor` adapter) to
switch `HomeActivity` to a 50/50 layout: the live face in a waist-up camera on the left and a native
`LandscapePanel` on the right. Portrait is still the original full-body path. Both landscape directions are
accepted; flat/near-flat holds the current posture; the classifier low-passes gravity, needs a dominant axis,
and waits 500 ms before switching (plus an 800 ms cooldown).

- The camera uses the top 1000 px of the 1080x1920 art. `Rig` aspect-fills settings instead of stretching them.
  Neon stays on the left; a window-level multiply dims both panes at night.
- The panel has Menu (Emotes, Music Assistant, Alarms, Timers, Stopwatch), a caption card, and a transcript of
  the conductor's completed turns. The clock pages reuse the same `AlarmUi`; the transcript reads
  `files/turns.jsonl` and appends through a `Conductor` listener. Typed test turns are labelled "You (typed)".
- A full-window `RingingOverlay` puts the ringing alarm/timer Stop card above the split and above Music
  Assistant; rotation keeps the panel page, current emote and voice turn.
- Test hooks: `nyx face layout auto|on|off|portrait|landscape|status`, `nyx face panel
  home|menu|emotes|transcript|clock [alarms|timers|stopwatch]`, `nyx face transcript selftest`. Runtime kill
  switch: `files/face.json` `{"landscape": false}`. Desk tests: `tests/posture.sh` (14 checks).

Verification on the S23+ (0.8.42): auto sensor transition from forced portrait to landscape was observed with
the real accelerometer; flat hold and both landscape directions are covered by the classifier tests. Portrait
was A/B-compared against the previous APK with the same emote: mean absolute channel difference 3.63/255
(7.15% of pixels above 12), the difference being the clock and animation phase, not layout. Music Assistant
survived two rotations full-screen. A typed voice turn survived four rotations with the ears service uptime
continuous and its text in the transcript. Timer ringing closed Music Assistant and showed a full-screen Stop;
the kiosk escape gesture worked in both orientations. Physical rotation through all four orientations was not
performed; the classifier's portrait/landscape/flat/shake boundaries are covered by `tests/posture.sh`.

**0.8.43 stopwatch fix:** the landscape clock card now uses the available height, and the stopwatch lays out the
time, Start/Stop, Lap/Reset and laps above the Done row instead of using portrait's width-based spacing. The
landscape screenshot with the stopwatch running showed 0:03.1, two laps and Done with no overlap; portrait's
stopwatch path is unchanged and was checked separately.
