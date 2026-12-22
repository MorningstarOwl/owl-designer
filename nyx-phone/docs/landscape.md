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

**0.8.44 cute launcher and Music Assistant panel:** the menu is a two-row app-bubble grid (Emotes, Music
Assistant, Alarms, Timers, Stopwatch, Chat) with a pastel card, a round colour icon and a short caption for
each. The icons are drawn by `tools/make-panel-icons.py` into `app/res/drawable-nodpi/`; the home screen's Menu
and Chat buttons use the same bubble style. Music Assistant opens in the right half in landscape with two
tabs. Controls is native: it reads the signed-in WebView's MA access token (kept in memory, never logged),
calls MA's HTTP JSON-RPC `players/all` and `players/cmd/*`, and shows the player selector, album art,
now-playing, progress, previous/play-pause/next, volume and power. Browse keeps the ordinary MA web UI for
library and sign-in. Rotating to portrait moves the same WebView full-screen; rotating back restores the
panel and its state. Playback was tested by pressing play/pause twice (Playing -> Paused -> Playing), volume
by dragging the slider (76 -> 69 -> restored 76), and by rotating both ways with the track still playing.

**0.8.45 grouped-player fix:** Music Assistant was not fighting the WebView; the native panel was listing
individual group members and sending commands to them. A member `volume_set` made MA break the group,
promote the member to leader and resume that member's old queue (and a member play/pause could start the
leader's old queue). Reproduced with Living Room Speaker + Master Bedroom. Controls now lists only group
leaders/ungrouped players, shows `Living Room Speaker + 1 (2 speakers)`, and sends transport, volume and
power to the leader. Group membership is detected from `group_members` plus `active_source`/`synced_to`, so
the check does not depend on polling order. Polling sends only `players/all`; no command is issued unless a
control is pressed.

**0.8.46 Music Assistant simplification:** even with leader routing, the custom controls still got in
Music Assistant's way during grouping. The native Controls/Browse panel and the entire `MusicAssistant` API
client were removed. In landscape, the Music button now hosts MA's own web UI in the whole right panel under
the back bar; player selection/grouping, transport, queue and volume are all MA's own controls. Rotating to
portrait moves the same WebView full-screen and back. The app no longer reads MA tokens, polls `players/all`,
or sends any MA control commands; verified by screenshot and `NyxMusic` log lines showing only open/rotation.

**0.8.47 compact landscape player:** the MA page is still MA's own UI, but the app now injects a compact
stylesheet only while it is in the landscape pane. The fullscreen player's two-column metadata/art area is
rebalanced into a readable 80 px art block, the title/artist no longer overlap the waveform, header and
playback buttons have larger touch targets, dialog rows are taller, and the volume slider has a 10 px track,
18 px knob and a 44 px touch target. The mini player gets the same larger controls. Portrait removes the
stylesheet and uses MA's normal page. Rotation was tested both ways: the style is removed in portrait and
reapplied in landscape.
