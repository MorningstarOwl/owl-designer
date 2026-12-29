# Casting to the bedroom TV: plan

Status, 2026-12-28: steps 1 and 3 are done (the user picked the quiet owl). Step 4 is switched on, and the user says that casting works; the TV turning itself on, a wide film and sound only with the phone locked are still to try. Steps 2, 5, 6 and 7 are open. The volume of a cast is Phone Nyx 0.22.0 (branch `nyx-personal/cast-volume`), by the phone's volume buttons. This finishes step 2 of `picture-routing-plan.md` for phones. Goal, in the user's words:
"I want to ensure we can cast to the bedroom TV from the nyx app", and "when casting isn't happening, I also want a graphic up on screen with
instruction on how to cast from a phone".

**In short:** the programs are already on Sleepy-Owl, and the phone needs no update. What is left is the TV's picture setting, one switch in the
design, the graphic, and a real test. No new owl-node image is needed, on the hub or on Sleepy-Owl.

## What was found
"Measured" was read from the machines on 2026-12-28. "Assumed" still has to be shown by a test.

| Question | Answer | |
|---|---|---|
| Will the app offer the bedroom's screen? | The S25 runs 0.21.2. Its casting code is the code that worked in the living room, apart from wording and looks. It joins a room's screen to its sound when both come from the same address, and here they do. "Bedroom: screen and sound" should appear by itself. | code read; assumed until step 4 |
| Will Sleepy-Owl accept the phone? | It holds the same cast key as Loud-Owl, and the same receiver program, byte for byte. | measured |
| Why 30 Hz? | The TV itself asks for it, not the cable or an adapter: "100012584" is the TV's own model number. That HDMI input describes itself as HDMI 1.4, which stops at 4K 30. It does offer 1080p 60. | measured |
| Can the TV do 4K 60? | Roku describes an *HDMI mode* setting per input (Auto, 1.4, 2.0). Whether this onn model shows it is not known. | assumed |
| Which input is Sleepy-Owl on? | **HDMI 2.** The TV tells every device which input it is on. | measured |
| What is that input called? | "Nintendo Switch", and so is HDMI 3. Home Assistant can't tell them apart: if the TV were on HDMI 3, the block would think it was already right and leave it there. | measured |
| Can the TV be turned on from here? | Home Assistant has it as `media_player.bedroom_tv`, now off, and can turn it on and choose inputs. In standby it still keeps the HDMI connection alive. | standby measured; turning on assumed |
| What does the TV show with no cast? | The Raspberry Pi desktop, its top bar, and a leftover "Connection successful" box from a Bluetooth pairing. Nothing blanks the screen or puts it to sleep. | measured |
| Where does the sound come out? | From the bedroom speakers, through Phone cast, ducker and volume. HDMI sound is switched off on Sleepy-Owl. | measured |
| Is the audio priority fix in? | No. The sound server there still runs without real-time priority. | measured |

**Keep sound off HDMI.** The TV's own sound already runs into Sleepy-Owl and out of the bedroom speakers. Sound sent to the TV as well would come
back through that path a moment later, as an echo.

## Decisions built into this plan
- **1080p at 60, not 4K at 30.** The phone sends 1080 lines, up to 60 times a second. At 4K 30 half the pictures have nowhere to go, and the player
  could stutter (assumed). 1080p 60 is also less work for the Pi. Changing the TV's HDMI mode is only worth it later, for 4K films.
- **The graphic is the desktop's background**, with the top bar and the icons hidden. A cast covers it because the player is full screen, and it is
  back when the cast ends. No extra program runs and the Screen block stays as it is.
- **When nothing plays stays "Nothing".** For the block that means the desktop, which is now the graphic.

## Steps
In this order. Steps 4 and 5 need a moment when nobody is listening or casting in the bedroom.

### 1. Save the code
Commit the uncommitted Screen, cast and DLNA work in this worktree, which is its only source copy, on `phone-nyx/casting`. Local only.
- **Check:** all owl-node tests pass (the 59 for Screen, TV and cast did on 2026-12-28), and no address, key or personal detail is in the files.
- **Undo:** not needed; no machine changes.
- **Pull request:** separate, in step 7.

### 2. The TV's input name *(the user, on the TV)*
Rename **HDMI 2** in the Roku's settings for inputs, to a name no other input has. Suggested: **Owl**. If the TV only offers a fixed list, pick any
unused name.
- **Check:** Home Assistant lists the new name once.
- **Undo:** rename it back.

### 3. Picture setting and graphic on Sleepy-Owl
- Set HDMI to 1080p 60 in the desktop's display settings file (`~/.config/kanshi/config`, empty today), so that it holds after a restart.
- Put the graphic up as the background, hide the top bar and the wastebasket, and close the leftover box.
- **Check:** the output reports 1080p 60, a screenshot shows only the graphic, and the user can read it from the bed. The test picture then covers it
  and gives it back.
- **Undo:** restore the saved copies of the settings files. Music is not touched.
- **As built:** hiding the top bar left a white line, so it is not started at all. `owl-node/screen/README.md` says how.

### 4. Switch the bedroom screen on, and cast
- Back up the live design. Then set on *Bedroom TV* (`screen2`): Show = **Automatic**, TV = `media_player.bedroom_tv`, TV input = the name from step 2.
  Switch *Jellyfin may cast films here* off until somebody signs in there.
- Work from the live design, not from an old canvas draft. Such a change did not restart the bedroom's sound blocks on 2026-12-26.
- **Check, by computer:** all wires ok; `_owl-screen._tcp` is announced; Loud-Owl still shows the Media Machine; a test picture runs at 60 with few skips.
- **Check, with the user:** TV off, then cast from the S25 with "Bedroom: screen and sound". The TV should turn on, go to the input and show the phone.
  Then: a video for lips and voices, a very wide film with *Fill the TV* on and off, locking the phone (the cast ends, the graphic is back), and
  "sound only" with the phone locked.
- **Lips and voices:** the picture is held back 140 ms, measured on Loud-Owl, not here. Change `PHONE_PICTURE_DELAY_MS` on Sleepy-Owl if they don't match.
- **Undo:** Show = Nothing. That alone takes the bedroom's screen off the phone's list. Or deploy the backup.

### 5. Audio priority and one restart of Sleepy-Owl
Add the desktop user to the group `pipewire`, the fix that ended the skips on Loud-Owl and the hub, then restart once. The session that found the
cause offered to do this; tell it first, so that it is done once.
- It comes after step 4 so that a fault has one possible cause, and because the same restart proves steps 3 and 4.
- Bedroom music stops during the restart. The agent and audio containers may come back on the image the dsp container already uses, as on Loud-Owl.
- **Check:** restart with the TV **off**. Afterwards: real-time priority on both sound programs, clock locked, all wires ok, music plays, still
  1080p 60, graphic up, HDMI sound still off, and one more cast.
- **Undo:** take the user out of the group and restart. If the picture setting is lost when the TV is off at startup, fix the mode at boot.

### 6. A longer try
A cast of film length to the bedroom while the living room shows the Media Machine.
- **Check:** no breaks, no missed audio cycles, temperature normal (53 °C at rest).

### 7. Pull request
Push `phone-nyx/casting` and open a pull request for the owl-node half. The repository is public, so this needs its own yes.
- It merges cleanly with `main` today. PR 44 changes `voice.py`, which this work doesn't touch; both add to `CHANGELOG.md`, so whichever comes second may
  need a small fix there. This plan deploys no hub code, so nothing here can overwrite PR 44's change.

## The graphic
Dark background, large type for reading from the bed, in the style of Nyx. Two drafts to choose from before it goes up. It is a picture without
addresses or keys, kept with its source in `owl-node/screen/`. Wording, with the names the app uses:

> **Show your phone on this TV**
> 1. Open **Nyx**, then her settings, and tap **Cast this phone to a room**
> 2. Tap **Bedroom: screen and sound**
> 3. Allow it when Android asks
>
> To stop: tap **Stop** in the notification, or lock the phone.
> Music only? Choose **Bedroom: sound only**; the phone may be locked.
> Netflix stays black and Spotify stays silent.

- The words on Android's own question are checked on the S25 in step 4 and corrected here if needed.
- There is a shorter way: the *Nyx cast* tile in the phone's quick settings. It is not on the S25 now. If the user adds it, step 1 becomes
  "Swipe down and tap **Nyx cast**".
- It shows only while the TV is on Sleepy-Owl's input. It does not turn the TV on or stay up over other inputs, and the TV stays on after a cast.
- The living room keeps the Media Machine as its resting picture.

## What needs the user
| When | What |
|---|---|
| Now | Yes or no to steps 1 to 6 |
| Step 2 | Rename HDMI 2 on the TV |
| Step 3 | Pick one of two drafts of the graphic |
| Step 4 | Tap Android's permission, look at the TV, listen |
| Before steps 4 and 5 | Say when nobody is listening in the bedroom |
| Step 7 | A separate yes to push and open the pull request |

## What could go wrong
- **The TV is slow to wake.** The hub tries for 45 seconds. The cast itself does not wait for the TV.
- **A cast takes over the TV** while somebody watches something else on it. That is how the living room works too; *Turn the TV on when something
  is cast here* switches it off.
- **Protected apps** stay black, as in the living room.
- **The other phone** in the bedroom runs the same app now. It is left alone.

## Later, each with its own yes
- **Jellyfin on the bedroom TV:** the user signs in once on Sleepy-Owl, then its switch goes on.
- **The Media Machine on the bedroom TV:** needs Moonlight on Sleepy-Owl and a pairing that adds an entry on the Media Machine. Not agreed.
- **4K 60:** the TV's HDMI mode, if the menu has it.
