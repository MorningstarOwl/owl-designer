# A 3D Nyx: plan (2026-12-12, draft for the user)

## Why

The user wants much more detailed animations: K-pop style dances, Nyx pacing the room, twirls while softly dancing
to music in headphones. Her face today is drawn pictures (Gemini art, picked by the user) with small moves and spring
physics laid over them. That can't carry real choreography: a 30-second dance is about 720 full-body pictures that
would have to match one another exactly, which Gemini can't do, and they wouldn't fit in the phone's memory.

A rigged 3D Nyx can: one model, a skeleton, and motion played on it. Any motion (motion capture, a dance video
turned into motion, hand-made in Blender) plays on every outfit, from any angle, at 60 fps; her hair, clothes,
chest and earrings swing on spring bones; props (headphones, a mug, a book) ride on her hands and head; her face
has expressions and lip shapes for talking.

The price is her look: a toon-shaded 3D character (the VTuber look), not the soft painted pictures. Her painted
settings stay as the backdrops.

## What the lab proved (app v0.8.21-lab, `nyx-phone/lab3d/`)

- three.js + three-vrm in a web view inside the app draw a VRM character (pixiv's sample: 70k triangles, 13
  materials, 22 spring chains) at **120 fps at the screen's full 1080x2340**, about 2 ms of work a frame.
- Motion capture (Bandai Namco Research BVH) retargets cleanly onto a VRM skeleton with our own code: two dances, a
  feminine walk with turns at the ends of the room, a procedural twirl, a softer dance with headphones (a prop).
- The 3D character sits well in front of her painted room (a level camera; the floor at the picture's floor).
- Memory: about **450 MB** more in use (1.71 GB available -> 1.25 GB with her brain and voice loaded). No heat change
  over a few minutes, plugged in. A cap of 30-60 fps (it ran at 120) will cut the power a lot.

## Shape

```
  ┌──────────── the phone's screen ────────────┐
  │ ribbon (native, as now)                    │  FaceView, transparent, on top
  │ captions (native, as now)                  │
  │ ┌────────────────────────────────────────┐ │
  │ │ web view: her painted setting, her in  │ │  three.js + three-vrm, the page in the APK
  │ │ 3D (VRM), props, weather particles     │ │
  │ └────────────────────────────────────────┘ │
  └────────────────────────────────────────────┘
        ▲ commands (state, mood, scene, outfit, dance, say...)   ▼ stats, ready, crashed
  Conductor / brain ──> FaceView.command ──> Director3D (Java) ──> the page (evaluateJavascript)
```

- **Her model**: one VRM 1.0 file per outfit (about 10-20 MB each, one loaded at a time; the twirl's sparkle veil
  hides the swap, as now). Spring bones for hair, chest, skirt hems, the bunny on the bathrobe and the gold hoops.
  Face: blink, joy, angry, sorrow, surprised, relaxed, the five vowels (aa ih ou ee oh) for talking, look-at.
- **Motion library**: every clip baked once on WiseOwl onto her skeleton (our retargeting, from BVH, Mixamo FBX or
  MMD VMD) into a small file per clip; the page plays and blends them. Sources:
  - Mixamo (free, needs the user's Adobe account): idles, walks, turns, gestures, sitting, drinking, texting...
  - K-pop dances: MMD motions on BOOTH (most are free or about 100 yen; each has its own terms, usually credit and no
    redistribution, fine for a private screen), or a dance video turned into motion (open tools such as GVHMR need a
    GPU we don't have free; hosted services have free tiers).
  - Bandai Namco Research's motion dataset (CC BY-NC): walks in many styles, two dances.
  - Hand-made or touched up in Blender (on WiseOwl, scripted): the small ones, like a hand to her ear for listening.
- **Director3D** (Java, replacing Director's frame choice): the same states and moods (wake, idle, listening,
  processing, responding, happy, oops, perk, offline, asleep) and the same idle scenes and day parts, each mapped to
  clips: a few idle loops with weight shifts and glances, listening (lean in), thinking, talking gestures with lip
  sync from her voice's loudness (later the TTS's phoneme timings), a happy bounce, an oops. Physics.java's job goes to
  the spring bones.
- **Stays native**: the ribbon, the captions, touch (quick tap to talk, long press for her playful reaction, the escape
  corner), night brightness. The night's blue dimming moves into the page.
- **Fallback**: if the web view's renderer dies or can't start, the 2D face comes back by itself.

## Decisions for the user

1. **How we get her model** (the big one):
   - a. **VRoid Studio, made by us** (free). pixiv's anime character maker: sliders, hair drawn in strands, painted
     textures, outfits, custom accessories; it exports VRM with the face expressions and spring hair built in. Runs on
     Windows, macOS or an iPad; on Linux through Steam's Proton or CrossOver (reported "runs well"), which WiseOwl could
     try, though it's memory-tight next to its model. Her hair (pink, white and light blue waves, the bangs over one
     eye), the gold necklace and hoops, the tee and jeans are all within VRoid's reach; the stilettos, bunny slippers,
     the bathrobe's shoulder bunny and fur boots need Blender touches. The user picks every look, as with the Gemini
     art. Takes the most of the user's time.
   - b. **A VRoid commission** (roughly $30-150 for a VRoid-based model, a few days; prices vary by seller), from the
     Gemini pictures and the 8-direction views as the brief. Cheap, fast; quality depends on the artist.
   - c. **A custom 3D commission** (roughly $300-2,500 for a VRM, 2-8 weeks): an artist models her in Blender. The best
     match to her art, the most money.
   - d. **AI image-to-VRM** (Neural4D AnimeArt, Threedium; tens of dollars): from her pictures in minutes, but their
     faces and hair are the weakest of these; worth one try only as a quick look.
   Whichever: one outfit first (everyday), approved on her screen, before the other five.
2. **Her look**: is the toon-shaded 3D look acceptable as the new Nyx (the 2D art kept only as the fallback)? MToon
   (VRM's shader) has outlines, rim light and shade colours to bring it near her art; the lab used the sample's own.
3. **Parliament** (the living-room hub, Pi 5): 3D too (Chromium in kiosk mode on the Pi; its GPU needs measuring with
   the lab page first), or it stays 2D and the two Nyxes differ for now.
4. **The first dances**: which K-pop songs and choreographies, and whether she plays the music on her own speaker
   when asked to dance (fine at home; the brain gets a "dance" tool).
5. **Mixamo**: OK to use the user's Adobe account (the user signs in; Claude never handles the password).

## Milestones (each its own app version, ending in something to see)

### M0, v0.8.21-lab: the lab (done 2026-12-12)
A sample VRM, motion capture, the twirl and headphones on the phone; measured. `nyx face lab on|off|CMD`.

### M1: her model, everyday outfit
By the route the user picks. The 8-direction reference views of the first plan come free here: renders of her from
front, back, both sides and the four diagonals, in every outfit. Checked in her room on the phone; the user approves
her face, hair and proportions (shown standing, walking, dancing and twirling with the lab's clips).
Exit: the user says "that's Nyx".

### M2: the motion pipeline and first library
A baking tool on WiseOwl (Node or Blender, scripted): BVH (done), Mixamo FBX, MMD VMD -> her skeleton -> a clip file,
with foot locking (no sliding) and loop points. First library: 3-4 idles, listening, thinking, 3-4 talking gestures,
happy, oops, wave, perk, walk and pacing, turn, twirl, a soft headphone dance, one K-pop dance.
Exit: a gallery page that plays every clip on her, for the user to pass or fail each.

### M3: the 3D face becomes her face
Director3D drives the page from the voice loop's states and moods; lip sync; blinks and glances; idle variety; the
ribbon and captions over it; the night's dimming and sleep; fps capped (30 at rest, 60 while she moves); memory and
heat watched (`face status` reports them); the 2D fallback. Taps work as now.
Exit: a full day and night of her living on the phone with the voice loop, the user happy with it.

### M4: outfits, props and the idle scenes
The other five outfits (each approved), the outfit twirl, headphones, earrings; props (mug, book, sketchbook, phone,
lollipop, gum, dumbbells, celery, snacks); the idle scenes redone with Mixamo and hand-made clips in their painted
places (coffee in the kitchen, reading on the living-room sofa, jumping jacks in the gym...). Each setting gets its
floor and camera worked out once, so she stands, sits and lies where the painting says (the bed for sleep).
Exit: every scene the 2D Nyx has, in 3D.

### M5: dancing
The K-pop set the user picked; "Nyx, dance" (and "dance to ...") through her brain; the music on her speaker if the
user wants it, the dance's tempo matched to it; the headphone dance as a daytime idle scene with music notes.
Exit: she dances on request, and now and then on her own.

### M6: parliament
The lab page measured on the Pi 5; then 3D there too (owl-avatar becomes a browser kiosk) or not, per decision 3.

## Costs and risks

- **Money**: decision 1 is the only real one ($0 to a few thousand); motions free to a few dollars each; the software
  is free (three.js, three-vrm, Blender, VRoid).
- **Memory**: about 450 MB on the phone for the lab; her model with props should be similar. Her brain and voice keep
  running; if memory gets tight, the web view's resolution drops first (2x instead of 2.8x is hard to tell apart).
- **Power and heat**: a 24/7 kiosk drawing 3D. The fps cap, a still-frame mode when nobody's there (her pose held, the
  springs settled), and the night's sleep keep it down; M3 measures a whole day.
- **Her likeness**: the risk that no 3D version feels like her. M1 is cheap to stop at: the lab and everything else
  stay usable with any VRM.
- **Motion terms**: every K-pop motion's own terms are read and kept with it (most allow private use with credit).
- **Retargeting quality**: fingers and fine hand poses aren't in the BVH set; Mixamo and MMD motions have fingers.
  Sliding feet and hands through her body are fixed in baking (foot locks, small corrections), clip by clip.
- **The style split**: during M3-M4 some scenes are 3D and some still 2D; keep that short, or keep her 3D-only with
  fewer scenes until M4 is done.

## Sources

- VRoid Studio platforms and Linux reports: https://forest.watch.impress.co.jp/library/software/vroidstudio/,
  https://www.codeweavers.com/compatibility/crossover/vroid-studio, VRoid 2.14.0:
  https://www.moguravr.com/vroid-studio-v2-14-0-ipad-ads-vroid-plus-en/
- Commission prices: https://news.viverse.com/post/vtuber-model-pricing-2026, https://fuku368.carrd.co,
  https://kru8ty.carrd.co/, https://nerdbot.com/2026/11/10/how-much-does-a-vtuber-model-cost-in-2026-2d-3d-and-rigging-prices-compared/
- AI image-to-VRM: https://www.neural4d.com/features/animeart, https://threedium.io/create/3d-models/avatars/vrm
- MMD motions and terms: https://booth.pm/en/items/3598971, https://cs.wellesley.edu/~cs307/threejs/r80/examples/models/mmd/Readme.txt
- VMD and VRMA: https://vrm.dev/en/vrma/, https://github.com/butaixianran/Blender-Vmd-Retargeting
- Video to motion: https://alphasignal.ai/news/rgb-mocap-turns-phone-video-into-3d-animation-without-cloud-services,
  https://github.com/PozzettiAndrea/ComfyUI-MotionCapture
