# Owl avatar: Nyx

Nyx is the living room voice assistant's face. She runs full screen on the hub's (parliament's) PiSugar Whisplay HAT+
screen (480×640, portrait, with touch), and she follows the assistant as it works. She sleeps at night.

- **She follows the assistant.** The app holds a WebSocket open to the engine (`ws://127.0.0.1:8362/api/dsp/ws`).
  The engine sends a `voice` event at every change of state. She waits, listens, thinks, talks, and is happy or
  puzzled. `owl_avatar/director.py` maps each state to her face, and `art/LAYERS.md` lists the moods.
- **Tap to talk.** A tap on the screen sets `voice.ptt`. In wake-word mode, the engine starts a command run, as if
  it had heard "Hey Nyx". This needs owl-node with that change: see its CHANGELOG. An older engine refuses the
  tap, and Nyx shows her "oops" face.
- **Tap again to cancel.** While she is listening, a tap sets `voice.cancel` (owl-node's Unreleased engine change): the engine ends the
  run and drops its answer, so a half-heard sentence is never spoken back — the phone's face does the same. Her
  border fades and she is back to waiting for her word. For a few seconds afterwards she refuses a new run (her
  "oops" face, `engine refused: she is still finishing the run you cancelled`) — Home Assistant is still finishing
  the cancelled one, and starting another on top of it is what leaves the next one mute. Nothing happens while she
  thinks or answers yet (the phone stops her there too; the engine can already, the screen could be told to).
- **The neon border.** The moment she hears "Hey Nyx" (or a tap starts a run), the screen's edge flashes neon pink
  with a burst of sparkles all the way round, then keeps a soft breathing glow and two running glints while she
  listens, and fades when she stops: the phone's listening border (nyx-phone 0.8.40), in `owl_avatar/neon.py`. It
  follows the engine's `listening` state directly, so it doesn't wait for her wake reaction.
- **Night.** During the night hours (22:00–07:00 by default), once nothing has happened for 30 s, she falls asleep:
  the night sky, zzz, and the whole frame darkened to about a quarter. While she's working at night the frame is
  dimmed about halfway. If the panel has a backlight the app can write to, it dims that too (see below).
- **Light on the hub.** She uses pygame (already on Raspberry Pi OS) and only the standard library: about 6% of one
  core while calm, more while talking, and about 140 MB of RAM. She redraws only when the frame changes.

## Install, update, remove

From a desktop machine with this repository:

```bash
owl-avatar/install.sh --to grace@192.168.1.241
```

That copies this folder to `~/owl-avatar` on parliament, then installs and starts it there. The same command updates
it later. On parliament itself:

```bash
~/owl-avatar/install.sh --restart
```

The other options: `--stop` (until the next login) and `--uninstall` (removes the autostart entry). She starts with the
desktop session, from an XDG autostart entry that runs `run.sh`; `run.sh` restarts her if she crashes. The log is in
`~/.cache/owl-avatar/avatar.log`. The settings are in `~/.config/owl-avatar.env`: night hours, the engine's address,
which assistant to follow, and backlight levels. Run `--restart` after changing them.

Without the hardware: `python3 -m owl_avatar --windowed --demo` cycles through the moods in a window, and
`python3 -m owl_avatar --shots DIR` writes a PNG of each mood (no display needed).

## Timers

A voice timer set on the living room's assistant ("set a timer for 10 minutes") gets a card at the bottom of the
screen, over her body: a ring that empties as time runs out, the timer's name, and the time left, every second. Up to
three show (then "+ N more"); a paused one says so. When one runs out the engine rings the alarm and its card turns into
a big flashing "Time's up!" with the screen at full brightness; the wake word or a tap silences it and the card goes. A
cancelled timer's card goes at once. At night the countdown keeps the backlight at a readable level. The timers come
with the engine's voice status (`timers`, owl-node 0.14.1 with the timer change or later; an older engine sends none
and nothing shows). `owl_avatar/timers.py` draws them; `--shots` writes `timers.png` and `timer-done.png`.

## Idle scenes, the ribbon and the weather

`docs/idle-scenes.md` is the plan: what she does while nobody talks to her, the outfits, and the pictures still to
draw. What's built so far:

- **Scenes** (`owl_avatar/scenes.py`). Each one says its frames, effects, outfit, day parts and wake reaction.
  `director.py` plays them while she's calm. A conversation, or 1–2 min after one, comes first. Then a scene plays
  for 3–6 min, she stands for 30–90 s, and the next scene starts. It's picked by the time of day and the weather,
  never one of the last two. The first scene of the morning is coffee. A tap or the wake word plays the scene's wake
  reaction (at most 0.8 s before listening); after the conversation she goes back to standing.
- **Stand-ins.** A scene plays only once its pictures are drawn, unless `OWL_AVATAR_PLACEHOLDERS=1`: then today's
  frames stand in (`PLACEHOLDERS` in `scenes.py`), to try the timing and the effects.
- **Effects** (`owl_avatar/fx.py`) are drawn in code: steam, music notes, sparkles, hearts, crumbs, rain, snow, sun
  glints, sweat, zzz, a "!", the gum bubble and its pop. The sparkle twirl covers an outfit change.
- **Outfits.** Her conversation frames in an outfit go in `assets/frames-body-<outfit>/`, the scenes' pictures in
  `assets/frames-scenes/` (both made by the build once the pictures exist). She changes outfit with the twirl when a
  scene calls for one whose art exists. At night she changes into her nightgown.
- **The ribbon** across the top: the weather icon and temperature on the left, the time in the middle (12-hour;
  `OWL_AVATAR_CLOCK=24h`), her mood on the right (`OWL_AVATAR_MOOD_ENTITY`, for later). It's drawn behind her: her
  pixels in its strip are laid back over it. It's in URW Gothic, which Raspberry Pi OS ships. `OWL_AVATAR_RIBBON=0`
  hides it.
- **The weather** (`owl_avatar/weather.py`) comes from Home Assistant every 10 minutes: `weather.openweathermap`, or
  `OWL_AVATAR_WEATHER`. Rain and snow bring their scenes. So does a sunny day at 82 °F or more (`OWL_AVATAR_HOT`). It
  uses Hermes's Home Assistant address and token: `install.sh --to` copies `HASS_URL` and `HASS_TOKEN` from
  `~/.hermes/.env` into `~/.config/owl-avatar.env` the first time (that file is readable only by its owner).

**Scene pictures.** `art/scene-prompts.md` has a Gemini prompt for every picture. `art/build_scenes.py --import
~/Desktop/Avatar-images/scenes` copies the finished pictures into `art/source/scenes/` and builds
`assets/frames-scenes/`. It puts each picture at her usual distance: a first guess from her head and hair, then a
search for the size and place where her head best matches her standing frame. `--sheet OUT.png` shows each frame next
to the same frame laid over her standing one, to check the fit. `art/source/scenes/fit.json` corrects a frame by hand.
A scene plays with its own pictures once all of them are built, and before that only with stand-ins.

**Making the pictures with Gemini.** `art/gemini_scenes.py NAME --n 3` sends a picture's prompt and reference to
Gemini's image model (Nano Banana Pro, `gemini-3-pro-image`). It saves the versions in
`~/Desktop/Avatar-images/candidates/`. `--sheet NAME...` lays them side by side, and `--pick NAME K` keeps one (in
`scenes/` or `outfits/`). The API key is read from `~/.config/owlhouse/gemini.env` and never printed. Each request's
usage goes to `candidates/log.jsonl`.

**Outfits.** `art/build_outfits.py` builds `assets/frames-body-<outfit>/` from `art/source/outfits/<outfit>-stand.jpg`.
That picture is Gemini's edit of `down-worried.jpg` with only the clothes changed, so `build_body.py` builds every
conversation frame on it as it does on the everyday body. The cheer and hand-on-head frames use the standing pose
instead: thinking turns her visible eye up to the side.

**Settings (2026-12-10).** She stands in a painted place, the phone's (`art/gemini_settings.py`, the user picked each):
her room, the same room at night (sleep), a rainy park (rain), that park in snow (snow), a beach (sunny), a kitchen
(coffee, snack, celery), a living room (reading, sketching, dozing) and a workout corner with a mat (workout, jumping
jacks; these three are drawn to her scale from a size guide, her silhouette where the phone draws her). Her scene
picks the place, else her outfit (nightgown, bikini, snow coat), else her room (its night version from 18:00 to the
morning and in the night hours: the pose's `dark`; the kitchen and living room have evening versions of their own,
`kitchen-night` and `living-night`); a change cross-fades over a second. Rain and snow land on a setting's ground (its far
edge, `far` in the manifest, in this screen's pixels): raindrops splash in a ripple, flakes settle and melt; her feet
are below the screen, so all of that is behind her, and some rain still falls past the bottom in front of her.

Her hair's swing (owl_avatar/soft.py) keeps off her arms and hands when a hand is up by her head (her skin found on
each picture, gaps such as bracelets closed, the swing fading out over 20 px round them), so a raised arm no longer
wobbles with her hair; the phone's Rig.Pins does the same.
`art/build_full.py settings` writes `assets/settings/`: parliament's waist-up view of each place (`PARL_VIEW`, found by
matching her face on both screens). For that every picture of her is a cutout: `build_body.py`, `build_outfits.py` and
`build_scenes.py` write JPEGs on her flat backdrop and then `art/cutout_frames.py` turns each set into WebPs with alpha
(the backdrop clear, including pockets of it trapped in her hair; her edge part clear with the backdrop's colour taken
out) and marks its manifest `"cutout": true`. Cross-fades between pictures are a true dissolve (the setting with the
last picture and with the next, mixed), and the hair warp (`soft.bend`) moves her transparency with her.

**Animated scenes (2026-12-22).** Each scene can play as video: generated clips (`~/Desktop/Avatar-images/nyx-video`:
`final/`, kept untouched) become frames for both Nyxes with
`~/genai/venv/bin/python art/clip_frames.py` (needs numpy, scipy and Pillow). It cuts her out of the flat backdrop (since
2026-12-28 as `motion_frames.py` does; the older mattes left her dark jeans half see-through) and lays each scene's clips onto that scene's own
picture (its loop's first frame fitted to the loop's first still by the overlap of her silhouettes), so she doesn't
change size or jump when a clip takes over from a still, and the effects stay where they were drawn for. Parliament's
frames are that fit cut to its waist-up view, at 12 fps (about 7 ms a frame on the hub); the phone's are 24 fps in its
picture space. `scenes.with_clips` swaps a scene's loop, action and wake for its clips' frames (`clip:<scene>:<kind>:<n>`;
a loop whose ends don't meet plays forward then back), the director plays a clip's wake reaction whole (up to
`CLIP_WAKE_MAX`, 4 s, then her listening face) and doesn't blink over a clip, and the gum's drawn bubble and pop give way
to the clip's own. The weather and her other effects are still drawn live over the clips. A scene without clips keeps
its pictures.

**Her conversation moves and her gothic look (2026-12-28).** The phones' videos of her listening, thinking and talking, and
of turning to you from each scene, play here too, 24 frames a second. `art/living_frames.py` cuts the phone's finished frames
to this screen (nothing is laid again), with the gothic scenes and the standing pictures of all seven outfits.
`owl_avatar/moves.py` picks the frame (the phone's `Moves.java`: change both); `director.py` says what she is doing. She
turns to you in about a second, thinks until her voice is there (`director.heard`: the hub says "responding" from the moment
the answer is written, and its `timings` say when the sound begins), and talks only while it lasts, her mouth riding on her
head. The hub doesn't say how loud she is, so the mouth's shapes are made up, as before. Without the frames she uses her
pictures. On the hub a move costs about 18% of one core.

**Her look** (`owl_avatar/look.py`): colorful or gothic, from the menu's Gothic look / Colorful look tile, by voice ("go
goth", "change your look") or with `look goth|nyx|other` in the command file. It's kept in `~/.config/owl-avatar-look`. The
gothic look has its own scenes and bed (`scenes.GOTH`), its own emotes, and no hearts or dots.

`tools/clips-to-parliament.sh` copies the frames to parliament's `~/.local/share/owl-avatar/clips` (outside
this folder: `install.sh --to` replaces it) and restarts her; `OWL_AVATAR_CLIPS=0` in the settings turns them off.

**Her conversation moves (art made 2026-12-28, for the phone, which plays them since nyx-personal 0.24.0).** `art/gemini_motion.py` makes, for each of
her six outfits, the videos of starting to listen, listening, starting to think, thinking, thinking for longer, talking (the body; her mouth is laid on
it live), happy and oops, and one turn to the viewer out of each scene. Since then also standing about (`idle`) for every outfit and a second way of talking for the everyday one. Every move starts and ends in the outfit's standing, listening or
thinking picture, so they join; the way back is the same frames backwards. `art/motion_frames.py` cuts her out, lays each video on its own pictures again
(they come back up to 2 % smaller) and writes the frames; it also finds where in each the move begins and ends, and her head while she talks. It says so when a video did not start from its picture. Google's filter
refused three (thinking in the nightgown, twice, and the turn out of her sleep): `REFUSED` says what stands in for them. Videos, frames and the
costs are in `~/Desktop/Avatar-images/animation`, outside git.

To try it in a window: `python3 -m owl_avatar --windowed --placeholders`. Press `n` for the next scene now and `t` for
the twirl. `--shots DIR` also writes a still of several scenes, the twirl and a wake reaction.

## Alarms

Her alarms are this Nyx's own: the hermes-timers jobs on WiseOwl (`OWL_AVATAR_TIMERS`, default
http://192.168.1.212:8654) that ring here, through the hub's Sound player block `alarm1`
(`OWL_AVATAR_ALARM_BLOCK`). A button in the bottom-left corner shows the next alarm (or the running stopwatch) and
opens the clock screen, with tabs across the top:

- **Alarms**: each alarm with an on/off switch and an x; a tap on it, or "+ Add", opens the picker: the time and the days
  it repeats on (once, weekdays, weekends, daily or any days). (`owl_avatar/alarms.py`; `cron.py` turns the days into the
  cron schedule hermes-timers keeps and back)
- **Timers**: the voice timers, each with Pause/Resume, +1 min and Cancel; "+ New" (presets 1-30 min, or hours,
  minutes and seconds) starts one on this satellite; "Cancel all" when there are several. (`owl_avatar/timer_panel.py`)
- **Stopwatch**: tenths, Start/Stop, Lap/Reset, the laps newest first. It keeps running when the screen closes (the
  corner button shows it) and doesn't let the screen idle shut while it runs; an avatar restart resets it.
  (`owl_avatar/stopwatch.py`)

Beside the card, or Done, closes the screen; so do 45 s without a tap. While `alarm1` plays, a card covers the screen at
full brightness. For an alarm it has **Snooze** (9 minutes) and **Stop**: a tap anywhere but on Stop snoozes, and so does
"Hey Nyx" (then "stop" or "I'm up" ends it, "snooze for twenty minutes" makes it longer). The Voice PE's button stops it for
good. Unanswered, it rings 10 minutes (hermes-timers' limit) and snoozes itself, three times at most. A snooze is a
one-time hermes-timers alarm named "Snooze", cleared away afterwards. For a voice timer a tap anywhere still stops it.
Not on the ribbon. `owl_avatar/clock_screen.py` holds the
button, the tab bar and the Stop card; `--shots` writes `clock-alarms.png`, `clock-timers.png`,
`clock-timer-new.png` and `clock-stopwatch.png`.

## Alarm clock mode

The phone's alarm clock (`nyx-phone/docs/alarm-clock-plan.md`) on this screen: big pink Fredoka digits on black in place of
her, the date, the next alarm and a running timer in quiet lines, and the little owl on its branch, asleep at night.
`owl_avatar/clock_face.py` has the mode and the picture, `owl_art.py` the owl, `skin.py` the two sets of colours,
`clock_words.py` the phrases.

- **On and off**: the menu's Clock tile, "clock mode", or "good night" (she answers first). Back: the Nyx tile, "come back".
- **A tap splits it**: the clock above, Alarms, Timers, Music, Stopwatch, Chat and Nyx below, in dark colours; 30 s
  untouched, or a tap on the time, closes it. Taps don't start a conversation here; "Hey Nyx" does, with the sparkling
  border, and the words show under the time.
- **Auto clock** (in both menus): when it comes on by itself and when she comes back, or never. It acts at those two
  moments; what anyone picks in between stands. Off to begin with, with 10 PM to 7 AM filled in.
- **At night** (`OWL_AVATAR_NIGHT`) the digits go darker, and lighten for 20 s after a touch or a word. The backlight itself
  stays on unless "Night: dimming the backlight" below is set up. The panel is an LCD, so nothing shifts against burn-in.
- **Kept** in `~/.config/owl-avatar-clock.json`: a restart comes back as the clock.

The screen acts on the engine's transcript itself; her brain hears the same sentence and only answers (owlhouse
`profiles/nyx.SOUL.md`). Setting and changing alarms by voice is her brain's: wiseowl-local 2.4.0's `timer_set` (repeating:
a cron schedule) and `timer_adjust` (change, off, on, skip the next ring; hermes-timers' `POST /api/jobs/ID/skip`).

Her brain can't hear the alarm, and once answered "stop" by turning the TV off. So when a sentence is only such a word
and the hub's alarm rings or went quiet in the last minute (`quiet_since` in `GET /api/dsp/sounds`), wiseowl-local
2.5.0 (`tools/alarm_words.py`) tells her what it was about and refuses every tool call of that turn.

`python3 -m unittest discover -s tests` checks the rules (it needs pygame, no screen, and rings nothing; `tests/test_moves.py`, her moves and looks, does without); `--shots` writes
`alarm-clock*.png`; the command file takes `clock on|off|split`.

## Timers

A voice timer set on the living room's assistant ("set a timer for 10 minutes": Home Assistant keeps it, not her
Hermes brain) gets a card above the alarm button: a ring that empties as time runs out, the timer's name, and the time
left, every second. Up to three show (then "+ N more"); a paused one says so; a cancelled one goes at once. At night
the countdown keeps the backlight readable. When one runs out, the engine (owl-node with a timer alarm block, alarm1)
says "Time's up!" and then plays the alarm music: the alarm's Stop card covers the screen saying "Time's up!" and the
timer's name, and a tap anywhere stops it (as do the Voice PE button and "Hey Nyx"). An engine that rings its chime
instead gets a flashing "Time's up!" card; a tap silences it. The timers come with the engine's voice status
(`timers`); `owl_avatar/timers.py` draws them; `--shots` writes `timers.png`, `timer-done.png` and `timer-alarm.png`.

A tap on a counting card ("tap for options") opens the clock screen on its Timers tab. The tab changes the timers
the way a spoken command would, through Home Assistant's intent API with the timer's satellite as device_id
(`OWL_AVATAR_HA_URL`/`OWL_AVATAR_HA_TOKEN`, as the weather; a new one goes to `OWL_AVATAR_TIMER_DEVICE`, default the
living room's Owl DSP satellite). HA's intents have no timer id, so two unnamed timers started with the same length
can't be told apart; the tab says so. Her Hermes brain sees and changes the same timers (wiseowl-local plugin 2.3.0:
timer_list,
timer_cancel, timer_adjust, and timer_set with action_type countdown).

## The menu

A second corner button (bottom right, a 2x2 grid of dots) opens a full-screen page of pastel tiles: the phone's
launcher (`nyx-phone`'s landscape Menu page), on one 480x640 screen. `owl_avatar/menu.py` holds the button, the
page and its pages; `app.py` gives it the taps after the ringing alarm and before the clock screen.

- **Emotes** — a page listing the scenes this screen can play (the phone's `scenes.EMOTES`, filtered by what the
  art or a clip has; `director.scene_ok`). A tap plays it for 15 s (`director.emote`) and the page closes; while
  one plays the page shows a **Stop** row. On this screen that is Groove, Headphones, Strike a pose, Jumping
  jacks and Bubble gum; BESTie is phone-only art.
- **Music** — now playing with its cover, transport (previous, play/pause, next) and volume for the room's Music
  Assistant player, through Home Assistant: the phone embeds MA's own web UI, and a pygame screen has no
  browser. The cover comes from `entity_picture_local` with the same token as the weather; the player is
  `OWL_AVATAR_MEDIA_ENTITY` (default `media_player.living_room_speaker`).
- **Alarms**, **Timers**, **Stopwatch** — hand off to the clock screen on that tab (`ClockScreen.show`): one
  clock screen, one Stop card, one place where the timers are changed.
- **Chat** — her last exchange. The engine's status carries `last_text` and `last_reply` and nothing older, so
  this is not a transcript; the page says so. A real one wants a turn log in owl-node first.
- **Voice** (`owl_avatar/voices.py`) — which voice she speaks with, from those the text-to-speech engine offers in Home
  Assistant. A tap sets it for the voice assistant that speaks through that engine (the same setting as in Home Assistant under
  Voice assistants, and nothing else of it), then for the hub's spoken timer line, and she says a few words in it. It needs an
  administrator's token; with another the page says it can't.
- **Personality** (`owl_avatar/tone.py`) — how she talks: whatever the dropdown helper `OWL_AVATAR_PERSONALITY` offers in Home
  Assistant (Settings > Devices & services > Helpers). A tap sets it and she answers in it. She also hears "be sweet" (until
  midnight, then the usual one comes back), "always be sweet", "stop flirting" and "be yourself again", as on the phones. The choice only
  means something if your voice assistant's instructions read it; they are a template, so for example
  `{% if is_state('input_select.nyx_living_room_personality', 'Sweet') %}Sweet and sunny. No flirting.{% endif %}`. As "Executive
  officer" she smiles when she is done, without winks or hearts. The page describes, and by voice she knows, the phones' six: Flirty,
  Sweet, Witty, Cozy, Executive officer and Mysterious; the helper's options need these names. Any goes with any voice: "use your
  cozy voice" is not a personality and changes nothing here, the Voice page does that. Both pages hold up to eight.

The page covers her, so it takes every tap while it is open and push-to-talk waits: 45 s without a tap closes it
(`ClockScreen.IDLE_S`), as do the `‹` pill, a tile that opens the clock screen, an alarm starting to ring (the
Stop card outranks every panel) and a voice run starting (she is behind the page, so the answer would be
hidden). At night it raises the backlight like the clock screen's card, and nothing is dimmed behind it. The
corner button itself stays live over the clock screen's card, which would otherwise read that press as a tap
beside itself and close.

Its settings (in `~/.config/owl-avatar.env`, then `install.sh --restart`):

| Setting | |
|---|---|
| `OWL_AVATAR_MENU=0` | no button at all (the screen is then exactly as it was before the menu) |
| `OWL_AVATAR_MENU_MUSIC=0` | no Music tile, and nothing polls Home Assistant |
| `OWL_AVATAR_MENU_CHAT=0` | no Chat tile |
| `OWL_AVATAR_MENU_VOICE=0` | no Voice tile |
| `OWL_AVATAR_MENU_PERSONALITY=0` | no Personality tile, and she doesn't change it when asked |
| `OWL_AVATAR_PERSONALITY` | the helper that holds it (default `input_select.nyx_living_room_personality`) |
| `OWL_AVATAR_TTS` | the text-to-speech engine the Voice page is about (default `tts.nyx`) |
| `OWL_AVATAR_MEDIA_ENTITY` | the player the Music page follows |

`--shots DIR` writes `menu-button.png` (just the button on her), `menu.png`, `menu-emotes.png`,
`menu-chat.png`, `menu-music.png`, `menu-voice.png` and `menu-personality.png`. From the shell (there is no admin API on the hub),
`~/.cache/owl-avatar/command` takes one line per command, like the `play` file does for a scene:
`menu open|close|grid|emotes|music|chat|auto|voice`, `clock on|off|split`, `emote NAME|stop`, `look goth|nyx|other`, `tap X Y` (a press through the same hit path as a
finger) and `shot PATH`. Every action writes one line to `~/.cache/owl-avatar/avatar.log`.

While the page is open nothing behind it is drawn at all, so a static page costs less than her: about 3% of one
core against 6% with her on screen, and the Music page about the same at one redraw a second.

## Her art

**With her body (the default).** `art/build_body.py` builds `owl_avatar/assets/frames-body/` from the full-body
pictures in `art/source/body/`. Every frame is built on one of them, `down-worried.jpg`, so her ears, earrings,
necklace, watch and bracelets are identical in every frame. Only her eye (with its brow) and her mouth change.
They're laid in from the other pictures and from the pixel sheet's mouths: each part is fitted to the body's eye and
mouth positions, brought to its skin tone, and blended in. The body's sweat drops are cut out and kept as their own
piece, laid back in on the confused and error frames. The 99 frame names the animation uses share 46 pictures,
named `<eye>+<mouth>.jpg`; `manifest.json` maps one to the other. `fists-wince.jpg` isn't used: its blank eye
doesn't sit well on the body.

Two poses join the body, made to wear the body's jewelry first. Each gets the body's ear and hoop earring (other
earrings are cut out), the body's necklace in place of its own, and the black watch strap.
- **Cheer** (`fists-calm.jpg`, fists up) plays the excited ending after an answer, with faces laid in as on the body.
- **Puzzled** (`hand-on-head.jpg`) plays the start of a tap and of a failed run, with its own face. It's also her
  thinking pose: her eyes turn up-right and up-left (the irises moved within the eye openings), with a pursed or
  small "o" mouth now and then. A thought bubble rises beside her head: two small circles, then a cloud whose dots
  fill in one by one and repeat while she thinks. The bubble is the set's own art (`fx-think-1..6.png`, drawn by
  `build_body.py`).

Their pictures are named `cheer-…` and `puzzled-…`.

All three stand at the same distance, the one in `hand-on-head.jpg`: the body and cheer pictures are scaled down
(to 0.81 and 0.84) so her shirt's widest line matches that picture's, in size and place (`FIT` in `build_body.py`).
Their backgrounds are shifted to the body's colour too (`match_bg`), so a pose change doesn't flicker the backdrop.

**Face only.** The earlier art, from the expression sheets in `art/source/`: the animated sheet (12 expressions × 4 frames) and the
pixel sheet (12 expressions, one frame each). `art/slice_sheets.py` cuts them into `owl_avatar/assets/frames-anime/`
and `frames-pixel/`. It lines the frames up, scales them to the screen, and gives them one shared soft edge and a
background that continues the sheet's own. Run it again after changing a sheet, then `install.sh --to`.

The sheets show the expressions, not every frame an animation needs, so the slicer fills in the rest:

- **Blinks.** A closed and a half-closed eye for each frame with an open eye (the eye patched in from `neutral-3`).
- **Talking.** Four mouth shapes on one still face (the mouths from `talking-1..4`). Cycling the sheet's own frames
  makes her hair shimmer, because each frame was drawn separately.
- **One eye colour.** The sheet's iris colour drifts from frame to frame; every frame gets the same one.

`art/frames-preview.png` shows each mood. `owl_avatar/director.py` (`SEQUENCES`) says which frames each mood plays.
Calm, she blinks, and every half-minute or so she plays a smug, wink or shy flourish. A tap gets a surprised look.
Thinking loops the thinking frames. Talking cycles the mouths with an occasional pause. A finished answer gets a
happy, wink or excited ending. A failed run gets confused, and lost contact with the assistant gets the error
glitch. New expressions cross-fade over 0.16 s.

`OWL_AVATAR_ART` (in `~/.config/owl-avatar.env`) picks the art: `body` (the default), `anime`, `pixel`, or `layers`, the
older face-in-parts art from `art/build.py`. `art/LAYERS.md` describes that art; its effects (zzz, thought dots,
sound arcs, heart) still draw over the frames.

**Her earring.** A medium gold hoop (`art/source/jewelry/hoop.png`, cut from the phone's full-body art and picked by
the user on 2026-12-10). `build_body.py` paints out the small hoop drawn in the body pictures and hangs this one from
her earlobe, behind the lobe. The snow coat's earmuffs and the workout picture's own gold hoop are left as they are.

**Physics.** When she moves, so do her hair, her chest and her earring (`owl_avatar/soft.py`, a port of the phone's
`Physics.java`). Her body's motion drives them: the director's sway and the bounces of her moods, and the scenes'
own moves (`soft.MOVES`: side steps in the dance, toe taps, a dip per workout rep). Each jolt kicks two damped springs
(her chest mostly up and down, her hair mostly sideways) and a pendulum (the hoop). The rig bends each picture with
numpy in three soft regions hung off her face's centre (`"heads"` in each manifest, found by `art/soft.py` when the
frames are built) and swings the earring about its top; her face never bends. It takes about 13 ms a frame on
parliament while something moves, and nothing when she's still. Two pictures of a scene (a dance step) cross-fade
in 0.05 s, nearly a cut.

## The Whisplay speaker's buffer

`host/51-whisplay-speaker.conf` (WirePlumber, `~/.config/wireplumber/wireplumber.conf.d/` on parliament) gives the
Whisplay speaker 1024 frames (~21 ms) of headroom. Without it the speaker ran dry about every 25 s, and each time its
driver froze a CPU core for ~50 ms and the hub's outgoing audio skipped (`max_resync, resetting` in the
`owl-node-audio-1` log). `install.sh` does not copy it. It is read when WirePlumber starts; after restarting WirePlumber
on parliament, always `docker restart owl-node-audio-1` too, or the living room voice stays deaf.

## Night: dimming the backlight

The Whisplay overlay drives the backlight as on/off by default, so the app can only darken the picture. The
overlay's `pwm_backlight` option gives a 0–100 brightness control at `/sys/class/backlight/whisplay-backlight`. It is
500 Hz software PWM on GPIO22 (see `~/vendor/whisplay-plus/README.md`). To enable it on parliament, do this yourself
(it needs sudo and a reboot, and the reboot interrupts the house audio):

1. In `/boot/firmware/config.txt`, change `dtoverlay=whisplay-plus` to `dtoverlay=whisplay-plus,pwm_backlight`.
2. Let the `video` group write the brightness:
   ```bash
   echo 'SUBSYSTEM=="backlight", RUN+="/bin/chgrp video /sys%p/brightness", RUN+="/bin/chmod g+w /sys%p/brightness"' | sudo tee /etc/udev/rules.d/90-owl-backlight.rules
   ```
3. Reboot.

After the reboot the log says `backlight: /sys/class/backlight/whisplay-backlight (max 100)`. She then sets 100% by
day and 4% while asleep (`OWL_AVATAR_DAY_BRIGHTNESS`, `OWL_AVATAR_NIGHT_BRIGHTNESS`).
