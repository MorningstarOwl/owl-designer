# Gemini prompts for Nyx's scene pictures

One prompt per picture in `docs/idle-scenes.md`. Each one asks Gemini to **edit** a picture of Nyx rather than draw
her from scratch, which keeps her face, hair, jewelry, art style and distance the same.

## How

1. In Gemini, attach the reference picture the prompt names, paste the prompt, and add the **style lock** below at
   the end.
2. For the second and third picture of a scene, attach **the first picture you kept for that scene** instead. Then
   the mug, the book or the headphones stay the same from frame to frame.
3. Save each picture you like under the name in **bold**, in `~/Desktop/Avatar-images/scenes/` (outfits in
   `~/Desktop/Avatar-images/outfits/`), and tell Claude. Any 3:4 size is fine. Claude copies them into
   `art/source/scenes/` and `art/source/outfits/`, then runs `art/build_scenes.py`. That script lines them up with
   her standing pictures and makes the frames.

**Reference pictures** (in `owl-avatar/art/source/body/`):
- `down-worried.jpg`: standing, arms down. Use it for outfits and most scenes.
- `hand-on-head.jpg`: one hand in her hair. Use it when a hand comes up near her head.

**Style lock** (add to every prompt):

> Keep everything else about her exactly as in the attached picture: her face, her long wavy hair in pink, white and
> light blue with the bangs covering one eye, her blue eye, the thin gold necklace with a small ring pendant, the gold
> hoop earring, the same anime art style, line work and soft shading. Keep the same camera distance and framing: from
> a little above the top of her head down to her hips, her head the same size and in the same place in the picture.
> Plain, flat, dark slate-blue background (#333F4F) with nothing else in it: no room, no furniture, no scenery, no
> text. Portrait, 3:4. Cute and feminine.

**Tips**
- **Props.** Keep them in front of her chest, between her chin and her waist. The screen cuts off at her hips, so
  anything in her lap won't show.
- **Wake pictures.** The last picture of each wake reaction (`…-wake`) must have her looking straight at the viewer.
  It fades into her listening face.
- **Effects.** If Gemini adds steam, notes, sparkles, rain or hearts, ask it to take them out. Claude draws those so
  they can move.
- **Retries.** If her head comes out much bigger or smaller, or shifted, ask again ("same framing as the attached
  picture"). The build fixes small differences.

## Outfits: one standing picture each

Reference: `down-worried.jpg`. Start every outfit prompt with: *"Edit the attached picture: change only her clothes,
keep her pose, face, expression, hair, jewelry and the background exactly as they are."*

- **bathrobe-stand**: …a fluffy pastel pink bathrobe, tied at the waist, with a soft hood resting behind her neck
  (little bunny ears on the hood).
- **workout-stand**: …a pastel lavender sports bra and matching high-waisted leggings, her hair in a high ponytail with
  a pink scrunchie, a thin white sweatband on one wrist.
- **snowcoat-stand**: …a fluffy white winter coat with a fur-trimmed hood down, pink earmuffs, a soft pink knitted
  scarf and white mittens.
- **nightgown-stand**: …a silky pink nightgown with thin straps and white lace trim at the neckline.
- **bikini-stand**: …a cute pastel pink bikini with soft ruffles along the edges of the top and the bottoms, plain
  with no bows or other decorations, sunglasses pushed up on top of her head.

## The scenes

### Morning coffee (in her bathrobe)
Reference: **bathrobe-stand** once you have it, else `down-worried.jpg` with "in a fluffy pastel pink bathrobe" added.
- **coffee-hold**: She holds a cute pastel mug with both hands in front of her chest, a soft sleepy smile, eyes
  looking down at the mug.
- **coffee-sip**: The same, but the mug is at her lips and her eyes are closed, enjoying a slow sip.
- **coffee-wake**: The same, mug still at her lips mid-sip, but her eye is wide open, looking straight at the viewer
  in surprise.

### Reading
Reference: `down-worried.jpg`.
- **read**: She holds an open book in both hands in front of her chest: a cute pastel pink hardcover with a little
  heart on the cover and a ribbon bookmark. Her head tilted slightly down, her visible eye looking down at the
  pages (not at the viewer), a small content smile.
- **read-page**: The same, but one hand is lifting a page to turn it. She has exactly two arms and two hands.
- **read-wake**: She has raised the same open book up to just below her eyes and peeks over the top of it at the
  viewer, a little surprised.

### Music (everyday clothes + headphones)
Reference: `down-worried.jpg`.
- **music-left**: Cute pastel pink over-ear headphones on her head, eyes closed, a happy smile, her head tilted a
  little to the left as if bopping to the beat.
- **music-right**: The same, her head tilted a little to the right.
- **music-wake**: The same headphones, one hand sliding one ear cup off her ear, her eye open looking straight at the
  viewer, a small "o" mouth.

### Dancing (with the headphones)
Reference: **music-left** for every picture. The screen shows her from the head to the hips, so each dance pose has
to show in her upper body: leaning, shoulders tilted, arms out. Keep her arms and hands inside the picture.
- **dance-1**: Dancing happily: her whole upper body leans to the left with her shoulders tilted, her left arm swung
  out to the side with the elbow bent, her right hand near her waist, eyes closed, a big smile. Her head leans with her
  body.
- **dance-2**: Dancing, leaning the other way, to the right, shoulders tilted, her right hand raised to shoulder height
  snapping her fingers, her other arm swinging low, eyes closed, smiling.
- **dance-3**: Mid-twirl: her body turned a little to one side, her long hair flying out in a swirl, one arm raised up
  above her shoulder, a joyful open smile.
- **dance-4**: The finishing pose, facing the viewer: a wink and a peace sign held next to her eye, her other hand on
  her hip, a cheeky grin.
- **dance-caught**: Frozen mid-dance with both arms still out to the sides, eye wide, blushing deeply, embarrassed,
  looking straight at the viewer.

### Snack: a banana (the snack scene, half the time)
Reference: `down-worried.jpg`.
- **snack-hold**: She holds a peeled yellow banana, half unpeeled with the peel folded down, in front of her chest,
  looking at it happily.
- **snack-bite**: The same banana, a little shorter now, held just below her mouth as she chews a small bite, eyes
  closed in delight, cheeks happy. She has exactly two arms and two hands.
- **snack-wake**: Cheeks puffed full from a bite, the same banana held just below her mouth, eye wide, blushing,
  looking at the viewer.

### Snack: celery (the celery scene, the other half)
Reference: `down-worried.jpg`.
- **celery-hold**: She holds a crisp green celery stick in front of her chest, looking at it happily.
- **celery-bite**: Taking a crunchy bite from the end of the same celery stick, eyes closed in delight. She has exactly
  two arms and two hands.
- **celery-wake**: Cheeks puffed full from a bite, the same celery stick held just below her mouth, eye wide, blushing,
  looking at the viewer.

### Dozing off (with an owl plushie)
Reference: `down-worried.jpg`.
- **doze**: She hugs a soft round owl plushie to her chest, eyes closed, head tilted to one side, dozing peacefully.
- **doze-deep**: The same, her head sunk a little lower and tilted further to one side, lips slightly parted, fast
  asleep. Her eyes stay closed.
- **doze-wake**: Startled awake, her visible eye wide open, squeezing the same owl plushie tighter, blushing,
  looking at the viewer. She has exactly two arms and two hands.

### Sketching
Reference: `down-worried.jpg`.
- **sketch**: She holds a cute pastel lavender spiral sketchbook with little star stickers on its cover in front of
  her chest with one hand, and draws with a pink pencil in the other. Her head tilted slightly down, her visible
  eye looking down at the page (not at the viewer), a small focused smile, the tip of her tongue poking out in
  concentration. She has exactly two arms and two hands.
- **sketch-judge**: She holds the same sketchbook out a little to judge it, the pink pencil tip resting on her
  chin, thinking. She has exactly two arms and two hands.
- **sketch-wake**: She turns the same sketchbook around to show the viewer a cute doodle of a round owl, with a
  proud grin.

### Phone
Reference: `down-worried.jpg`.
- **phone**: She holds a phone in a cute pastel pink case with little bunny ears on top in both hands in front of
  her chest, scrolling with her thumb. Her head tilted slightly down, her visible eye looking down at the screen
  (not at the viewer), a small amused smile. She has exactly two arms and two hands.
- **phone-giggle**: The same phone held in one hand, giggling with her eyes closed and her other hand near her
  mouth. She has exactly two arms and two hands.
- **phone-wake**: The same phone, her eye looking up at the viewer with a smile.

### Bubble gum
Reference: `down-worried.jpg`.
- **gum-chew**: Chewing gum with her mouth closed, one cheek a little puffed out from the gum, a cheeky, playful look,
  hands relaxed. No bubble and no gum visible outside her mouth.
- **gum-blow**: Lips pursed into a small round "o" as if starting to blow a bubble, eyes looking a little up.
  No bubble and no gum visible: the bubble is added separately.
- **gum-wake**: A popped pink gum bubble stuck on her nose and cheeks, flustered and blushing, looking at the
  viewer.

### Workout (in her workout set)
Reference: **workout-stand** once you have it.
- **workout-down**: Holding a small pastel pink dumbbell in each hand, arms down, a determined little smile.
- **workout-up**: The same, but she curls both dumbbells up to her shoulders, elbows tucked in, a determined face.
  She has exactly two arms and two hands.
- **workout-wake**: One dumbbell lowered at her side; her other hand, still holding its dumbbell, lifted so her
  wrist wipes her brow, a relieved smile at the viewer. She has exactly two arms and two hands.

### Rain (everyday clothes + umbrella)
Reference: `down-worried.jpg`.
- **rain**: She rests a frilly pastel pink umbrella on her shoulder, the canopy behind her head, looking up with a
  gentle smile. (No raindrops.)
- **rain-catch**: The same umbrella, her free hand held out palm up as if catching a drop.
- **rain-wake**: Noticing the viewer: the same umbrella on her shoulder, her eye open wide and bright looking
  straight at the viewer, a happy open-mouthed smile, her free hand raised beside her face in a little wave.

### Snow (in her snow coat)
Reference: **snowcoat-stand** once you have it.
- **snow**: Holding up one mittened hand to catch a snowflake, smiling at it. (No snowflakes.)
- **snow-breath**: Both mittens cupped in front of her mouth, eyes closed, warming her hands.
- **snow-wake**: Tugging her scarf down from her chin with rosy cheeks, smiling at the viewer.

### Sunny and hot (in her bikini)
Reference: **bikini-stand** once you have it.
- **sun-sip**: A frilly white lace parasol resting on her shoulder behind her head, sipping an iced fruity drink with a
  bendy straw, eyes closed, content.
- **sun-fan**: Her one hand still holds the same parasol by its handle. Her other hand has set the drink aside
  and fans her face with quick little waves, cheeks a little pink from the heat.
  She has exactly two arms and two hands.
- **sun-wake**: The same parasol in the same hand and the same drink in her other hand, her sunglasses pulled
  down from her head onto her nose, winking at the viewer over them with a playful smile. She has exactly two arms
  and two hands.

### Night sleep (in her nightgown)
Reference: **nightgown-stand** once you have it.
- **sleep**: Hugging a soft white pillow to her chest, her cheek resting on it, eyes closed, sleeping peacefully.
- **sleep-deep**: The same, sunk a little deeper into the pillow.
- **sleep-wake**: Just woken up. Her head lifted off the pillow. One of her two arms has let go of the pillow and is
  raised, rubbing her eye with a loose fist; her other arm alone still holds the pillow against her side. She has
  exactly two arms and two hands. Sleepy, her visible eye half open looking at the viewer.
