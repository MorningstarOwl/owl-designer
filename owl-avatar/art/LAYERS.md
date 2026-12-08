# Nyx's art: the layers the app needs

The screen is **480×640, portrait**. Draw every layer on the same full canvas, at 480×640 or a larger
multiple of it: 960×1280 and 1920×2560 work well. Save each layer as a PNG named after it. Each PNG is
transparent wherever that layer has nothing, so the layers line up when they're stacked.

Then build the assets:

```bash
python3 owl-avatar/art/build.py --from-png ~/Desktop/nyx-layers
python3 owl-avatar/art/build.py --sheet /tmp/nyx-sheet.png
```

The first command scales each PNG down, trims it and writes `owl_avatar/assets/`. The second makes a contact
sheet of the moods so you can check them. To put the new art on parliament, run
`owl-avatar/install.sh` again.

## The stack, back to front

| Layer | Moves with | What it is |
|---|---|---|
| `bg` | nothing (fixed) | the daytime background, fully opaque |
| `bg-night` | nothing | the night background (optional; the app also darkens everything at night) |
| `hair-back` | the head, a little late (a soft sway) | hair behind the head and shoulders (optional) |
| `body` | the breath (±2 px) | neck, shoulders, clothes (optional) |
| `head` | the head (±3 px) | face, ears, nose, jewellery, everything on the head that never changes |
| `blush-*` | the head | `blush-soft` (always on), `blush-strong` (happy, flustered) |
| `mouth-*` | the head | see below |
| `eyes-*` | the head | see below; each image has both eyes |
| `brows-*` | the head | see below |
| `hair-front` | the head | fringe and front locks, on top of the face (optional) |
| `fx-*` | the head, with a bob | effects, see below (all optional) |

The head layers all move together. Small head motions of a few pixels read as breathing and nodding, so
don't add your own offsets between the head layers.

**Required:** `bg`, `head`, `eyes-open-c`, `eyes-closed`, `mouth-smile` and `mouth-mid`. Everything else
is optional. When a layer is missing, the app uses a stand-in (for example `eyes-half` → `eyes-closed`,
`mouth-o` → `mouth-mid`, `brows-*` → `brows-neutral`) or leaves it out.

## Variants

**Eyes** (both eyes in one image):

| Layer | Used for |
|---|---|
| `eyes-open-c` | looking ahead (the default) |
| `eyes-open-l`, `-r`, `-u`, `-d`, `-ul`, `-ur` | glances: left, right, up, down, up-left, up-right (screen directions) |
| `eyes-wide` | listening, perking up at a tap |
| `eyes-half` | the middle frame of a blink; drowsy |
| `eyes-closed` | the blink itself, asleep |
| `eyes-happy` | ^ ^ when a reply went well |

**Mouths:**

| Layer | Used for |
|---|---|
| `mouth-smile` | resting |
| `mouth-cat` | a small playful smile (idle now and then, thinking) |
| `mouth-small`, `mouth-mid`, `mouth-wide`, `mouth-o` | talking: the app cycles through them about 8 times a second; `mouth-small` while listening |
| `mouth-grin` | happy |
| `mouth-wavy` | oops, confused |
| `mouth-sleep` | asleep |

**Brows:** `brows-neutral`, `brows-up` (listening), `brows-worried` (oops, no connection), `brows-think`
(one raised), `brows-soft` (drowsy, asleep).

**Effects:**

| Layer | Used for |
|---|---|
| `fx-zzz` | asleep |
| `fx-listen` | sound arcs while listening (they pulse) |
| `fx-think-1`, `fx-think-2`, `fx-think-3` | thought dots, cycled one, two, three |
| `fx-heart` | happy |
| `fx-sweat` | oops |
| `fx-question` | no connection to the engine or Home Assistant |

## Which layers each mood uses

| Mood | When | Eyes | Brows | Mouth | Effect |
|---|---|---|---|---|---|
| calm | waiting for "Hey Mycroft" | open, glancing, blinking | neutral | smile, now and then cat | — |
| drowsy | wake word off | half | soft | smile | — |
| perk | just tapped | wide | up | o | — (blush strong) |
| listening | hearing a command | wide | up | small | listen |
| processing | waiting for Home Assistant | open-ur / open-ul | think | cat | think 1-3 |
| responding | speaking the reply | open-c, blinking | neutral | small/mid/wide/o cycling | — |
| happy | a reply finished | happy | up | grin | heart (blush strong) |
| oops | an error | open-d | worried | wavy | sweat |
| offline | engine or HA unreachable | open-ul | worried | wavy | question, now and then |
| asleep | night hours, quiet for 30 s | closed | soft | sleep | zzz (the screen goes dark) |

The placeholder drawing in `art/avatar.svg` has every layer. `art/make_svg.py` generated it. Open
it in Inkscape to see where each layer sits on the canvas.
