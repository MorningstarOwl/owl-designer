# Casting test for Phone Nyx

How much of other apps' sound and picture can an app capture on the Galaxy S25 Edge? This small app measures loudness and
brightness once a second (no sound or picture is kept, no internet permission); `drive.py` plays the apps over adb once the
person has allowed the capture on the phone.

    nyx-personal/cast-test/build.sh --install                     # ANDROID_SERIAL = the S25 Edge
    nyx-personal/cast-test/drive.py OUT.jsonl                     # then tap Round 1, later Round 2
    nyx-personal/cast-test/drive.py OUT.jsonl library             # only Round 2: Jellyfin, Symfonium, Symfonium locked

## Results, 2026-12-26 (SM-S937U1, One UI 9, Android 17, December patch)

| App | Sound | Picture |
| --- | --- | --- |
| YouTube Music 9.51.51 | captured | captured, about 26 frames/s |
| YouTube 21.51.370 | captured | captured, about 60 frames/s |
| Chrome 159 (Web Audio tone) | captured | captured |
| Jellyfin 2.7.3 (a video) | captured | seen in a screenshot, no secure window; not measured in a capture |
| Symfonium 16.0.0 | captured, also with the phone locked | not measured |
| Spotify 9.2.10 | **silence**, although its manifest allows capture and it was playing on the phone itself | captured |
| Netflix 9.96.1 | not run: its manifest refuses capture | not run |

**Locking the phone.** A capture with a picture is stopped at once. A sound-only capture goes on; Android logs
"Continuing MediaProjection as current projection has no VirtualDisplay". So sound casting must never create a virtual
display. With Symfonium playing, sound arrived in every one of the 34 seconds the phone was locked with the screen off. Longer
runs and battery saving are not tested.

Android asks for permission at every start, and one capture replaces the one before it.

`adb shell am start -n house.owl.nyx.casttest/.MainActivity --ei tone 25` plays 440 Hz (add `--ei amp 30` for one nobody hears) and captures nothing: something for Phone Nyx's own
cast to send. Chrome's sound can't be captured on the Android 14 emulator, although it can on the S25.
