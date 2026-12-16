# Nyx's idle scenes

**Status: agreed with the user 2026-12-08. Built and live on parliament the same day: the rotation, effects, weather and ribbon, and every picture (all 15 scenes and 5 outfits) made with Gemini (art/gemini_scenes.py) and picked by the user. The stand-ins are off.** This is the plan for what Nyx does while nobody is talking to
her: small everyday scenes that change with the time of day and the weather, each with its own outfit and its own
wake reaction. The user draws the pictures. Claude builds everything else: slicing, effects, the scene rotation and
deploys.

Every scene stays **cute and feminine**: soft smiles, blushes, little sparkles and hearts, pastel props, never
anything clumsy or grim.

## Today

While calm, she only blinks and plays a smug, wink or shy flourish every 20–60 s (`FLOURISHES` in
`owl_avatar/director.py`). At night the screen dims to the asleep screensaver: the standing picture with closed eyes
and a zzz.

## Rules every picture follows

- **Size and distance.** 1500×2000, at the same distance as `art/source/body/hand-on-head.jpg`: same head size and
  head position, same flat backdrop colour (51, 63, 79). Then a cross-fade between two pictures doesn't jump.
- **The visible box.** The screen shows only x 150–1350, y 400–2000 of the picture (`CROP` in `art/build_body.py`),
  which cuts at her jeans waistband. Props are held between her chin and her shirt hem, never in her lap. Raised
  hands and umbrella tops may run off the top, but her hands should stay below about y 400.
- **Same jewelry.** Keep her ear, hoop earring and gold necklace the way they are in the body pictures, so the build
  can match them across pictures as it does now. The watch and bracelets can come off where an outfit calls for it.
  Her earring is a medium gold hoop since 2026-12-10 (the user's pick 16): `build_body.py` paints out the small hoop
  drawn in the body pictures and hangs `art/source/jewelry/hoop.png` from her earlobe (not on the snow coat's
  earmuffs; the workout picture keeps the gold hoop it was drawn with). The phone swings the same hoop live.
- **The wake picture looks at you.** Each scene's wake reaction ends on a picture with her face toward the viewer and
  her eyes on them. That picture cross-fades into listening.
- **Effects are Claude's.** Steam, music notes, raindrops, snowflakes, crumbs, hearts, sparkles, the gum bubble and
  the zzz are drawn by the build, like today's thought bubble. The pictures show only Nyx and her props.
- **Blinks.** Front-facing pictures get blinks laid in by the build, as today. Pictures where she looks down at
  something don't need them.

## Outfits

She wears the outfit of the scene she's in. Between scenes and during a conversation she keeps it, and she changes
only when the next scene calls for another outfit. The change hides behind a short **sparkle twirl**: a swirl of
sparkles and a soft pink flash over a slower (about 0.6 s) cross-fade, like a magical-girl change.

**She keeps her outfit while she listens, thinks and talks** (the user's choice). For that, each outfit needs
**one standing picture**: arms down, in the
same pose and place as `down-worried.jpg` (tracing over it is easiest). The build lays her faces and mouths into it
exactly as it does for the everyday body, so every conversation frame comes out in that outfit. For the thinking and
cheer poses she uses the outfit's standing picture with the thinking eyes and bubble, or the happy face. Thinking and
cheer pictures for an outfit can be drawn later if wanted.

| Outfit | Worn for | Ideas (the user's call) | Standing picture |
|---|---|---|---|
| **Everyday** (today's) | reading, music, dancing, snack (banana or celery), dozing, sketching, phone, bubble gum, rain | white tee, black jeans | exists |
| **Fluffy bathrobe** | morning coffee | pastel pink, fluffy, maybe a hood with little bunny ears, hair in a loose clip | 1 |
| **Workout set** | workout | sports bra and leggings in pastel lavender/pink, high ponytail, a sweatband | 1 |
| **Snow coat** | snow | fluffy white or pastel coat with a fur-trimmed hood, earmuffs, scarf, mittens | 1 |
| **Nightgown** | night sleep | silky pink nightgown with white lace | 1 |
| **Bikini** | hot sunny days | ruffled pastel bikini with little bows, sunglasses pushed up on her head | 1 |

## Day parts and weather

Night comes from `OWL_AVATAR_NIGHT` as today (22:00–07:00 by default). The day between is split into:

| Part | Default hours |
|---|---|
| morning | 07:00–11:00 |
| midday | 11:00–14:00 |
| afternoon | 14:00–18:00 |
| evening | 18:00–22:00 |

The weather comes from Home Assistant's default weather entity, read over its REST API
(`/api/states/<entity>`) every 10 minutes:

- **Which entity:** `weather.openweathermap` (checked 2026-12-08: OpenWeatherMap, reporting in °F). HA also has
  `weather.forecast_home` (met.no). `OWL_AVATAR_WEATHER` overrides the choice. If the chosen entity is missing, the
  app falls back to the first `weather.*` entity and logs which one it uses.
- **Access:** the same Home Assistant access Hermes uses: `HASS_URL` (http://192.168.1.172:8123) and `HASS_TOKEN` in
  `~/.hermes/.env` (the user's choice). At deploy, `install.sh` copies the two values into `~/.config/owl-avatar.env`
  on parliament as `OWL_AVATAR_HA_URL` and `OWL_AVATAR_HA_TOKEN`. That file is readable only by its owner (mode 600),
  and the token is never printed or logged. With no token, or with HA unreachable, the weather counts as plain and the
  weather scenes stay off.
- **What counts:**

  | Weather | When |
  |---|---|
  | rain | the state is `rainy`, `pouring` or `lightning-rainy` |
  | snow | the state is `snowy` or `snowy-rainy` |
  | hot and sunny | the state is `sunny`, and the entity's `temperature` is at least `OWL_AVATAR_HOT` (default 28 °C, or 82 °F when the entity's `temperature_unit` is °F) |

## The scenes

Each one: what she's doing, when, the loop, the wake reaction, and the pictures to draw. Times are in seconds.

### 1. Morning coffee (bathrobe)
- **When:** morning. The first scene of the day is coffee when it's morning.
- **Loop:** she holds the mug at her chest with a soft smile while steam curls up. Every 6–10 s, a slow sip with her
  eyes closed (1.5 s).
- **Wake:** her eyes pop open over the rim mid-sip (0.3 s), then she lowers the mug and smiles at you (0.4 s).
- **Draw (3):** `coffee-hold` mug at her chest, soft smile, eyes on the mug · `coffee-sip` mug at her lips, eyes
  closed · `coffee-wake` mug at her lips, eyes wide on the viewer. Plus the bathrobe standing picture.

### 2. Reading (everyday)
- **When:** any time of day (morning, midday, afternoon, evening).
- **Loop:** book open at chest height, eyes down. The build shifts her irises left and right as she reads. Every
  12–20 s she turns a page (0.6 s), with a tiny sparkle.
- **Wake:** she peeks over the top of the book at you (0.35 s), then hugs it closed to her chest (0.4 s).
- **Draw (3):** `read` book open, eyes down, small smile · `read-page` one hand turning a page · `read-wake` book
  raised to her nose, eyes up on the viewer.

### 3. Music (everyday + headphones)
- **When:** morning, afternoon, evening.
- **Loop:** cute over-ear headphones, eyes closed, a happy smile. Her head tilts left and right to the beat (about
  0.6 s each) while music notes drift up.
- **Wake:** one eye opens (0.25 s), then she slides one headphone cup off her ear toward you (0.4 s).
- **Draw (3):** `music-left` head tilted left · `music-right` head tilted right · `music-wake` hand pulling a cup
  off, eyes on the viewer, small "o" mouth.

### 3b. Dancing (in the music scene)
- **When:** during a music scene. After the first minute, there's a 1-in-3 chance she breaks into a dance for 20–40
  s, then goes back to bopping. Pose to pose, like an idol dance: each pose holds about 0.45 s to the beat, with extra
  notes and sparkles.
- **Wake:** caught mid-dance. She freezes and blushes with a sweat drop (0.35 s), then plays the music wake.
- **Draw (5):** `dance-1` hips swayed left, arms loose · `dance-2` hips swayed right, one hand up · `dance-3` a
  twirl, hair flying, one arm up · `dance-4` the finishing pose, a wink and a peace sign by her eye ·
  `dance-caught` frozen mid-pose, wide eyes, blushing.

### 4. Snack (everyday)
- **When:** midday, afternoon, evening.
- **Loop:** looking happily at a rice ball held at her chest. Every 5–8 s she takes a happy bite (1.2 s), with a few
  crumbs.
- **Wake:** caught mid-bite, cheeks full, eyes wide, blushing (0.5 s), then a quick swallow into listening.
- **Draw (3):** `snack-hold` · `snack-bite` biting, eyes closed in delight · `snack-wake` cheeks puffed, eyes wide on
  the viewer, blushing.
- **Two snacks:** the user chose a banana (`snack-*`) and celery (`celery-*`) over a rice ball: two scenes with half
  the weight each, so one of them plays at random as often as one snack scene would.

### 5. Dozing off (everyday + owl plushie)
- **When:** after lunch (13:00–16:00) and late evening. It's more likely in the last half hour before night.
- **Loop:** hugging an owl plushie, eyes closed, a small zzz. Her head sinks slowly, then jerks up a little (about
  every 6 s).
- **Wake:** she startles awake with a little "!" and squeezes the plushie (0.4 s).
- **Draw (3):** `doze` plushie hugged at her chest, eyes closed, head tilted · `doze-deep` head lower, lips parted ·
  `doze-wake` eyes wide on the viewer, plushie squeezed, blushing.

### 6. Sketching (everyday)
- **When:** morning, afternoon, evening.
- **Loop:** sketchbook at chest height, pencil working, eyes down. Every 8–12 s she holds it out to judge it, pencil
  on her chin (2 s).
- **Wake:** she turns the sketchbook around to show you an owl doodle, with a proud grin (0.6 s).
- **Draw (3):** `sketch` · `sketch-judge` · `sketch-wake` sketchbook facing the viewer with the doodle, grin.

### 7. Phone (everyday)
- **When:** midday, evening.
- **Loop:** scrolling her phone held at chest height, eyes down. Every 8–12 s she giggles with her eyes closed (1.5
  s) and little hearts pop from the screen.
- **Wake:** she glances up (0.3 s), then presses the phone face-down to her chest and smiles (0.4 s).
- **Draw (3):** `phone` · `phone-giggle` · `phone-wake` eyes up on the viewer.

### 8. Bubble gum (everyday)
- **When:** midday, afternoon.
- **Loop:** chewing with a cheeky look. Every 10–15 s she purses her lips and a pink bubble grows in front of her
  mouth. The build draws the bubble and grows it smoothly over about 3 s. Then it shrinks back, or now and then
  pops.
- **Wake:** your tap pops the bubble (a "pop" burst). She's left with gum on her nose and cheeks, flustered (0.6 s).
- **Draw (3):** `gum-chew` · `gum-blow` lips pursed, no bubble · `gum-wake` gum on her nose and cheeks, flustered,
  eyes on the viewer.

### 9. Workout (workout set)
- **When:** morning, afternoon.
- **Loop:** small pastel hand weights, curling down and up (about 1 s each), determined. A sweat drop now and then,
  plus sparkles.
- **Wake:** she stops and wipes her brow with her wrist, "phew", smiling at you (0.5 s).
- **Draw (3):** `workout-down` weights down · `workout-up` one arm curled, determined face · `workout-wake` weights
  lowered, wrist at her brow, eyes on the viewer. Plus the workout standing picture.

### 10. Rain (everyday + umbrella)
- **When:** any day part while it's raining. It comes about every other scene.
- **Loop:** a frilly pastel umbrella resting on her shoulder, canopy behind her head (its top may run off the
  screen), looking up at the rain with a smile while drops fall around her. Every 8–12 s she holds out a hand to catch
  a drop (2 s).
- **Wake:** she tilts the umbrella back and peeks out at you (0.4 s).
- **Draw (3):** `rain` · `rain-catch` hand out, palm up · `rain-wake` umbrella tilted back, eyes on the viewer.

### 11. Snow (snow coat)
- **When:** any day part while it's snowing. It comes about every other scene.
- **Loop:** bundled up, catching a snowflake on her mitten while flakes drift down. Every 6–10 s she blows warm breath
  into her mittens with her eyes closed (1.5 s), and a puff of breath rises.
- **Wake:** she tugs her scarf down from her chin and smiles with rosy cheeks (0.4 s).
- **Draw (3):** `snow` · `snow-breath` · `snow-wake`. Plus the snow coat standing picture.

### 12. Sunny and hot (bikini + parasol)
- **When:** midday and afternoon while it's hot and sunny. It comes about every other scene.
- **Loop:** in her bikini, a frilly white lace parasol on her shoulder for shade (its top may run off the screen),
  sipping an iced fruity drink with a bendy straw. Sunbeam sparkles glint around her, and the ice clinks. Every 8–12 s
  she fans herself with her free hand, cheeks a little pink from the heat (2 s).
- **Wake:** she tips her sunglasses down her nose and peeks at you over them with a wink (0.5 s).
- **Draw (3):** `sun-sip` sipping, eyes closed, content · `sun-fan` fanning herself, drink lowered ·
  `sun-wake` sunglasses down her nose, a wink at the viewer. Plus the bikini standing picture.

### 13. Night sleep (nightgown)
- **When:** night. It replaces today's asleep screensaver and dims the same way.
- **Loop:** hugging a pillow, head resting on it, eyes closed, a soft zzz. It breathes between two pictures every 3 s.
- **Wake** (a tap at night): she rubs one eye with a fist, sleepy, one eye open (0.6 s). She stays in her nightgown,
  dimmed, through the conversation.
- **Draw (3):** `sleep` · `sleep-deep` head sunk a little deeper · `sleep-wake` rubbing an eye, the other open on the
  viewer. Plus the nightgown standing picture.

**All in all:** 44 scene pictures plus 5 standing pictures, 49 pictures, at 1500×2000. Each outfit gets about 46
conversation frames built from its standing picture, the same as the everyday body. Loading every outfit at once
would take about 250 MB on parliament. So the app loads only the outfit she's wearing, swapping it during the sparkle
twirl. The scenes' pictures all stay loaded: about 55 MB, and parliament has 8 GB.

### Full body only (the phone, 2026-12-10)

Drawn head to toe for nyx-phone (`art/gemini_full.py`, `art/build_full.py`); parliament has no waist-up pictures of
them, so it never picks them.

- **Lollipop**: thoughtfully enjoying a big swirl lollipop (`lolly-think`), now and then savouring it (`lolly-savor`),
  a smile at you when woken (`lolly-wake`).
- **Jumping jacks** (workout set, hot pink sneakers): `jj-open`, `jj-closed`; the workout scene's variant, like music
  turning into dancing.
- **Posing** (everyday, red stilettos): three fashion poses (`pose-1..3`), caught (`pose-wake`).

## The top ribbon

A thin band across the top of the screen with a few helpful details. It's the one place with on-screen text outside
an animation.

| Where | What | Example |
|---|---|---|
| left | a weather icon and the temperature | ☁ 36° |
| centre | the time, 12-hour to go with °F (`OWL_AVATAR_CLOCK=24h` switches) | 3:42 |
| right | her mood: a small icon and one word (later, see below) | ♡ cozy |

- **Look.** About 40 px tall on the 480×640 screen. A soft translucent band a shade darker than the backdrop, with a
  thin pastel pink line along its bottom edge. A round font (URW Gothic, which Raspberry Pi OS ships) in soft
  white. The weather icons are small pastel drawings made by the build: sun, moon and stars (clear night), sun behind
  a cloud, cloud, rain, thunder, snow, fog, wind. HA's `exceptional` shows no icon.
- **Behind her, in front of nothing else.** Drawing order: backdrop, ribbon, Nyx, effects. In today's frames her hair
  starts about 122 px down, so she normally sits clear of it. Tall things like the umbrella and parasol tops, dancing
  arms and a twirl's flying hair pass in front of it. Every effect (music notes, the thought bubble, listening arcs,
  sparkles) draws over it too.
- **How.** Since 2026-12-10 her pictures are cutouts in front of a painted setting (README, "Settings"): the app
  draws the setting, the ribbon, her, then the effects. (Before, the frames were whole JPEGs with the backdrop baked
  in, and the build wrote a cutout of each picture's top strip to lay back over the ribbon; the app still does that
  for a set that isn't cut out.)
- **Cheap.** The ribbon is drawn once and kept. It's redrawn only when the minute, the weather or the mood changes.
- **Temperature.** The weather entity's `temperature`, rounded, shown with ° only. If the weather is unavailable or
  more than an hour old, the left side stays empty.
- **Night.** The ribbon dims along with her.
- **Mood (later).** The right side stays empty until the mood system exists. The hook it'll use is
  `OWL_AVATAR_MOOD_ENTITY`: a Home Assistant entity (an `input_select` or a sensor), read every 30 s along with the
  weather. Its state picks an icon and a word from a small table in the app: happy, cozy, sleepy, playful, shy,
  excited, bored. A state that isn't in the table shows as the word alone. What sets her mood, and how it changes her
  face and scenes, gets a plan of its own.

## How scenes rotate

- **Right after a conversation** she stands attentive for 1–2 min, as she does today: blinks and flourishes.
- **Then a scene.** It loops for 3–6 min, then she stands for 30–90 s (maybe with a flourish) before the next. A
  scene fades in and out over about 0.6 s, so it reads as her settling in. An outfit change adds the sparkle twirl.
- **Picking the next scene.** A weighted pick from the scenes allowed in this day part. The last two scenes played are
  left out, so nothing repeats right away. Rain or snow gets about half the weight while it's falling, and Sunny and
  hot does too on a hot sunny day. Dozing gets more likely in the last half hour before night.
- **A wake reaction** plays on a tap or when the wake word starts listening. It lasts at most about 0.8 s, then she's
  listening. After the conversation she goes back to standing in the same outfit; the scene doesn't resume.
- **Night.** When night starts, she sparkle-twirls into the nightgown and falls asleep. After night she stands in the
  nightgown until the first scene of the morning.
- **Drowsy** (wake word turned off) stays as it is.

## Building it

`art/scene-prompts.md` has a Gemini prompt for every picture (editing a reference picture of her, so her face,
style and distance stay the same). Finished pictures are saved in `~/Desktop/Avatar-images/scenes/` under the names
above. `art/build_scenes.py --import` copies them to `art/source/scenes/`, fits each one to her usual distance, and
builds `assets/frames-scenes/`. The standing pictures go in `art/source/outfits/<outfit>-stand.jpg`. Building each
outfit's conversation frames from its standing picture comes with the first one (build_body.py's face laying, with
that picture as the body). The scenes are data in `director.py`: outfit, day parts, weight, loop steps, wake steps and effects.

Order:
1. **The rotation engine** with placeholder scenes made from today's frames plus effects (the closed-eye frame plus
   music notes for Music, for example), to tune the timing on parliament before any art exists. The weather feed, the
   top ribbon (with the top-strip cutouts of today's frames) and the sparkle twirl come in here too.
2. **Morning coffee** plus the bathrobe standing picture: the first scene end to end, outfit and all.
3. **Music** and then **Dancing**.
4. **Night sleep** plus the nightgown.
5. **Bubble gum**.
6. **Reading**, **Snack**, **Dozing off**.
7. **Workout** plus the workout set.
8. **Rain**, then **Snow** plus the snow coat, then **Sunny and hot** plus the bikini.
9. **Sketching**, **Phone**.

Each scene can ship as soon as its pictures are drawn: the rotation only picks scenes whose pictures exist.
