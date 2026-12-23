# Owl avatar: Nyx

Nyx is the living room voice assistant's face. She runs full screen on the hub's (parliament's) PiSugar Whisplay HAT+
screen (480×640, portrait, with touch), and she follows the assistant as it works. She sleeps at night.

- **She follows the assistant.** The app holds a WebSocket open to the engine (`ws://127.0.0.1:8362/api/dsp/ws`).
  The engine sends a `voice` event at every change of state. She waits, listens, thinks, talks, and is happy or
  puzzled. `owl_avatar/director.py` maps each state to her face, and `art/LAYERS.md` lists the moods.
- **Tap to talk.** A tap on the screen sets `voice.ptt`. In wake-word mode, the engine starts a command run, as if
  it had heard "Hey Nyx". This needs owl-node with that change: see its CHANGELOG. An older engine refuses the
  tap, and Nyx shows her "oops" face.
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
`final/` her colour, `alpha/` her matte, both kept untouched) become frames for both Nyxes with
`~/genai/venv/bin/python art/clip_frames.py` (needs numpy and Pillow). It lays each scene's clips onto that scene's own
picture (its loop's first frame fitted to the loop's first still by the overlap of her silhouettes), so she doesn't
change size or jump when a clip takes over from a still, and the effects stay where they were drawn for. Parliament's
frames are that fit cut to its waist-up view, at 12 fps (about 7 ms a frame on the hub); the phone's are 24 fps in its
picture space. `scenes.with_clips` swaps a scene's loop, action and wake for its clips' frames (`clip:<scene>:<kind>:<n>`;
a loop whose ends don't meet plays forward then back), the director plays a clip's wake reaction whole (up to
`CLIP_WAKE_MAX`, 4 s, then her listening face) and doesn't blink over a clip, and the gum's drawn bubble and pop give way
to the clip's own. The weather and her other effects are still drawn live over the clips. A scene without clips keeps
its pictures. `tools/clips-to-parliament.sh` copies the frames to parliament's `~/.local/share/owl-avatar/clips` (outside
this folder: `install.sh --to` replaces it) and restarts her; `OWL_AVATAR_CLIPS=0` in the settings turns them off.

To try it in a window: `python3 -m owl_avatar --windowed --placeholders`. Press `n` for the next scene now and `t` for
the twirl. `--shots DIR` also writes a still of several scenes, the twirl and a wake reaction.

## Alarms

Her alarms are this Nyx's own: the hermes-timers jobs on WiseOwl (`OWL_AVATAR_TIMERS`, default
http://192.168.1.212:8654) that ring here, through the hub's Sound player block `alarm1`
(`OWL_AVATAR_ALARM_BLOCK`). A button in the bottom-left corner shows the next alarm (or the running stopwatch) and
opens the clock screen, with tabs across the top:

- **Alarms**: each alarm with an x to cancel it, "+ Add" with a time picker, Done. (`owl_avatar/alarms.py`)
- **Timers**: the voice timers, each with Pause/Resume, +1 min and Cancel; "+ New" (presets 1-30 min, or hours,
  minutes and seconds) starts one on this satellite; "Cancel all" when there are several. (`owl_avatar/timer_panel.py`)
- **Stopwatch**: tenths, Start/Stop, Lap/Reset, the laps newest first. It keeps running when the screen closes (the
  corner button shows it) and doesn't let the screen idle shut while it runs; an avatar restart resets it.
  (`owl_avatar/stopwatch.py`)

Beside the card, or Done, closes the screen; so do 45 s without a tap. While `alarm1` plays, a Stop card covers the
screen at full brightness, and a tap anywhere stops it. Not on the ribbon. `owl_avatar/clock_screen.py` holds the
button, the tab bar and the Stop card; `--shots` writes `clock-alarms.png`, `clock-timers.png`,
`clock-timer-new.png` and `clock-stopwatch.png`.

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
