"""Nyx's idle scenes (docs/idle-scenes.md): what she does while nobody talks to her, as data for the Director.

A scene loops a few frames (loop), now and then plays a short action (every, action), draws its effects (fx, while
it plays; action_fx, during the action), and has a wake reaction (wake) for when someone taps or says the wake word.
Effects are names of fx.EMITTERS at a point on the 480x640 screen. Frames are the user's pictures, named as in the
plan (coffee-hold, coffee-sip, ...); until a picture is drawn, PLACEHOLDERS shows one of today's frames instead.
"""
from dataclasses import dataclass, replace

# where things are on the screen in today's standing pictures (480x640): her mouth, her chest (where props are held),
# her head, the space beside it
MOUTH, CHEST, HEAD = (238, 302), (240, 405), (240, 235)
GUM = (228, 295)        # her pursed lips in gum-blow (the bubble grows from there): a little up and left of MOUTH
LEFT_OF_HEAD, RIGHT_OF_HEAD = (120, 220), (360, 220)

# the day between the night hours (minutes after midnight, local time)
PARTS = (("morning", 7 * 60, 11 * 60), ("midday", 11 * 60, 14 * 60), ("afternoon", 14 * 60, 18 * 60),
         ("evening", 18 * 60, 22 * 60))


def day_part(minute):
    for name, a, b in PARTS:
        if a <= minute < b:
            return name
    return None


# her dance (phone only): a K-pop dance cover's 47 seconds, one picture per pose of the video's dancer
# (166: her poses on the beats and halfway between, from owl-avatar/art/dance_ref.py's stick figures),
# each held until the next
BESTIE = (
    ("bestie-01-1", 0.33), ("bestie-01b-1", 0.5), ("bestie-01-2", 0.33), ("bestie-01b-2", 0.34),
    ("bestie-01-3", 0.16), ("bestie-01b-3", 0.34), ("bestie-01-4", 0.16), ("bestie-01b-4", 0.34),
    ("bestie-01-5", 0.16), ("bestie-01b-5", 0.34), ("bestie-02-1", 0.16), ("bestie-02b-1", 0.34),
    ("bestie-02-2", 0.16), ("bestie-02b-2", 0.34), ("bestie-02-3", 0.16), ("bestie-02b-3", 0.34),
    ("bestie-02-4", 0.16), ("bestie-02b-4", 0.34), ("bestie-02-5", 0.16), ("bestie-02b-5", 0.34),
    ("bestie-03-1", 0.16), ("bestie-03b-1", 0.34), ("bestie-03-2", 0.16), ("bestie-03b-2", 0.34),
    ("bestie-03-3", 0.16), ("bestie-03b-3", 0.34), ("bestie-03-4", 0.16), ("bestie-03b-4", 0.34),
    ("bestie-03-5", 0.33), ("bestie-03b-5", 0.5), ("bestie-04-1", 0.17), ("bestie-04b-1", 0.33),
    ("bestie-04-2", 0.17), ("bestie-04b-2", 0.33), ("bestie-04-3", 0.17), ("bestie-04b-3", 0.33),
    ("bestie-04-4", 0.17), ("bestie-04b-4", 0.33), ("bestie-04-5", 0.17), ("bestie-04b-5", 0.33),
    ("bestie-05-1", 0.17), ("bestie-05b-1", 0.33), ("bestie-05-2", 0.17), ("bestie-05b-2", 0.33),
    ("bestie-05-3", 0.33), ("bestie-05b-3", 0.5), ("bestie-05-4", 0.34), ("bestie-05b-4", 0.5),
    ("bestie-05-5", 0.16), ("bestie-05b-5", 0.34), ("bestie-06-1", 0.16), ("bestie-06b-1", 0.34),
    ("bestie-06-2", 0.16), ("bestie-06b-2", 0.34), ("bestie-06-3", 0.16), ("bestie-06b-3", 0.34),
    ("bestie-06-4", 0.16), ("bestie-06b-4", 0.34), ("bestie-06-5", 0.16), ("bestie-06b-5", 0.34),
    ("bestie-07-1", 0.16), ("bestie-07b-1", 0.34), ("bestie-07-2", 0.33), ("bestie-07b-2", 0.33),
    ("bestie-07-3", 0.17), ("bestie-07b-3", 0.33), ("bestie-07-4", 0.17), ("bestie-07b-4", 0.33),
    ("bestie-07-5", 0.17), ("bestie-07b-5", 0.33), ("bestie-08-1", 0.34), ("bestie-08b-1", 0.5),
    ("bestie-08-2", 0.33), ("bestie-08b-2", 0.5), ("bestie-08-3", 0.33), ("bestie-08b-3", 0.34),
    ("bestie-08-4", 0.16), ("bestie-08b-4", 0.34), ("bestie-08-5", 0.16), ("bestie-08b-5", 0.34),
    ("bestie-09-1", 0.33), ("bestie-09b-1", 0.33), ("bestie-09-2", 0.34), ("bestie-09b-2", 0.33),
    ("bestie-09-3", 0.17), ("bestie-09b-3", 0.33), ("bestie-09-4", 0.17), ("bestie-09b-4", 0.33),
    ("bestie-09-5", 0.17), ("bestie-09b-5", 0.33), ("bestie-10-1", 0.33), ("bestie-10b-1", 0.34),
    ("bestie-10-2", 0.16), ("bestie-10b-2", 0.34), ("bestie-10-3", 0.16), ("bestie-10b-3", 0.34),
    ("bestie-10-4", 0.16), ("bestie-10b-4", 0.34), ("bestie-10-5", 0.33), ("bestie-10b-5", 0.5),
    ("bestie-11-1", 0.33), ("bestie-11b-1", 0.34), ("bestie-11-2", 0.16), ("bestie-11b-2", 0.34),
    ("bestie-11-3", 0.33), ("bestie-11b-3", 0.33), ("bestie-11-4", 0.17), ("bestie-11b-4", 0.33),
    ("bestie-11-5", 0.34), ("bestie-11b-5", 0.33), ("bestie-12-1", 0.33), ("bestie-12b-1", 0.34),
    ("bestie-12-2", 0.16), ("bestie-12b-2", 0.34), ("bestie-12-3", 0.16), ("bestie-12b-3", 0.34),
    ("bestie-12-4", 0.16), ("bestie-12b-4", 0.34), ("bestie-12-5", 0.16), ("bestie-12b-5", 0.34),
    ("bestie-13-1", 0.16), ("bestie-13b-1", 0.34), ("bestie-13-2", 0.33), ("bestie-13b-2", 0.33),
    ("bestie-13-3", 0.17), ("bestie-13b-3", 0.33), ("bestie-13-4", 0.17), ("bestie-13b-4", 0.33),
    ("bestie-13-5", 0.17), ("bestie-13b-5", 0.33), ("bestie-14-1", 0.17), ("bestie-14b-1", 0.33),
    ("bestie-14-2", 0.34), ("bestie-14b-2", 0.5), ("bestie-14-3", 0.16), ("bestie-14b-3", 0.34),
    ("bestie-14-4", 0.16), ("bestie-14b-4", 0.34), ("bestie-14-5", 0.16), ("bestie-14b-5", 0.34),
    ("bestie-15-1", 0.33), ("bestie-15b-1", 0.5), ("bestie-15-2", 0.17), ("bestie-15b-2", 0.33),
    ("bestie-15-3", 0.17), ("bestie-15b-3", 0.33), ("bestie-15-4", 0.17), ("bestie-15b-4", 0.33),
    ("bestie-15-5", 0.17), ("bestie-15b-5", 0.33), ("bestie-16-1", 0.17), ("bestie-16b-1", 0.33),
    ("bestie-16-2", 0.17), ("bestie-16b-2", 0.33), ("bestie-16-3", 0.33), ("bestie-16b-3", 0.34),
    ("bestie-16-4", 0.16), ("bestie-16b-4", 0.34), ("bestie-16-5", 0.16), ("bestie-16b-5", 0.34),
    ("bestie-17-1", 0.16), ("bestie-17b-1", 0.34), ("bestie-17-2", 0.16), ("bestie-17b-2", 0.34),
    ("bestie-17-3", 0.16), ("bestie-17b-3", 0.34),
)

# Between some of a scene's pictures: RIFE's in-betweens (art/inbetween.py), where her move is small enough for it to
# draw (her arms and legs smear on the big ones, which stay a quick cut). A move (from, to) here gets INBETWEEN_FPS
# in-betweens a second of its from's hold, named inbetween(from, to, k), the hold shared out evenly among them.
# Chosen by their ghost score (under 0.03: how much of her RIFE draws half-clear) and by eye: the dance 2026-12-14.
INBETWEEN_FPS = 12
INBETWEEN = frozenset({
    ("bestie-01-1", "bestie-01b-1"), ("bestie-01-2", "bestie-01b-2"), ("bestie-01-3", "bestie-01b-3"),
    ("bestie-01-4", "bestie-01b-4"), ("bestie-01-5", "bestie-01b-5"), ("bestie-01b-2", "bestie-01-3"),
    ("bestie-01b-3", "bestie-01-4"), ("bestie-01b-4", "bestie-01-5"), ("bestie-02-1", "bestie-02b-1"),
    ("bestie-02-2", "bestie-02b-2"), ("bestie-02-3", "bestie-02b-3"), ("bestie-02-4", "bestie-02b-4"),
    ("bestie-02-5", "bestie-02b-5"), ("bestie-03-1", "bestie-03b-1"), ("bestie-03-2", "bestie-03b-2"),
    ("bestie-03-3", "bestie-03b-3"), ("bestie-03-4", "bestie-03b-4"), ("bestie-03-5", "bestie-03b-5"),
    ("bestie-03b-1", "bestie-03-2"), ("bestie-03b-2", "bestie-03-3"), ("bestie-03b-3", "bestie-03-4"),
    ("bestie-03b-4", "bestie-03-5"), ("bestie-04-2", "bestie-04b-2"), ("bestie-04-4", "bestie-04b-4"),
    ("bestie-04-5", "bestie-04b-5"), ("bestie-04b-1", "bestie-04-2"), ("bestie-05-1", "bestie-05b-1"),
    ("bestie-05-2", "bestie-05b-2"), ("bestie-05-3", "bestie-05b-3"), ("bestie-05-4", "bestie-05b-4"),
    ("bestie-05-5", "bestie-05b-5"), ("bestie-05b-3", "bestie-05-4"), ("bestie-06-1", "bestie-06b-1"),
    ("bestie-06-2", "bestie-06b-2"), ("bestie-06-3", "bestie-06b-3"), ("bestie-06-4", "bestie-06b-4"),
    ("bestie-06-5", "bestie-06b-5"), ("bestie-07-1", "bestie-07b-1"), ("bestie-07-2", "bestie-07b-2"),
    ("bestie-07-3", "bestie-07b-3"), ("bestie-07-4", "bestie-07b-4"), ("bestie-07-5", "bestie-07b-5"),
    ("bestie-07b-1", "bestie-07-2"), ("bestie-07b-2", "bestie-07-3"), ("bestie-07b-3", "bestie-07-4"),
    ("bestie-08-4", "bestie-08b-4"), ("bestie-08-5", "bestie-08b-5"), ("bestie-08b-3", "bestie-08-4"),
    ("bestie-08b-4", "bestie-08-5"), ("bestie-08b-5", "bestie-09-1"), ("bestie-09-1", "bestie-09b-1"),
    ("bestie-09-2", "bestie-09b-2"), ("bestie-09-3", "bestie-09b-3"), ("bestie-09-4", "bestie-09b-4"),
    ("bestie-09-5", "bestie-09b-5"), ("bestie-10-1", "bestie-10b-1"), ("bestie-10-2", "bestie-10b-2"),
    ("bestie-10-3", "bestie-10b-3"), ("bestie-10-4", "bestie-10b-4"), ("bestie-10-5", "bestie-10b-5"),
    ("bestie-10b-5", "bestie-11-1"), ("bestie-11-1", "bestie-11b-1"), ("bestie-11-3", "bestie-11b-3"),
    ("bestie-11-4", "bestie-11b-4"), ("bestie-12-2", "bestie-12b-2"), ("bestie-12-3", "bestie-12b-3"),
    ("bestie-12-4", "bestie-12b-4"), ("bestie-12-5", "bestie-12b-5"), ("bestie-13-3", "bestie-13b-3"),
    ("bestie-13-4", "bestie-13b-4"), ("bestie-13-5", "bestie-13b-5"), ("bestie-13b-2", "bestie-13-3"),
    ("bestie-13b-4", "bestie-13-5"), ("bestie-14-2", "bestie-14b-2"), ("bestie-14-3", "bestie-14b-3"),
    ("bestie-14-4", "bestie-14b-4"), ("bestie-14-5", "bestie-14b-5"), ("bestie-15-1", "bestie-15b-1"),
    ("bestie-15-3", "bestie-15b-3"), ("bestie-15-4", "bestie-15b-4"), ("bestie-15-5", "bestie-15b-5"),
    ("bestie-15b-1", "bestie-15-2"), ("bestie-16-1", "bestie-16b-1"), ("bestie-16-2", "bestie-16b-2"),
    ("bestie-16-3", "bestie-16b-3"), ("bestie-16-4", "bestie-16b-4"), ("bestie-16-5", "bestie-16b-5"),
    ("bestie-16b-3", "bestie-16-4"), ("bestie-17-1", "bestie-17b-1"), ("bestie-17-2", "bestie-17b-2"),
    ("bestie-17-3", "bestie-17b-3")})


# her soft dance in her headphones (its loop)
PHONES = (("phones-1", 0.8), ("phones-2", 0.8), ("phones-3", 0.7), ("phones-5", 0.8), ("phones-3", 0.7),
          ("phones-4", 0.6))

# the sequences in-betweens can be made for (art/inbetween.py): scene -> (its steps, whether they loop)
SMOOTHABLE = {"bestie": (BESTIE, False), "headphones": (PHONES, True)}

# Moves too big for all their in-betweens (her arms swing, a leg kicks: the middle ones smear): only the clean ones by
# each end, picked by eye, k -> inbetween(from, to, k). An ease out of one picture and into the next, with a cut
# between, each one an in-between's share of the hold (the from picture held the rest). The headphones loop,
# 2026-12-14 (its ghost scores don't help: they're high even where she's clean).
EASE = {("phones-1", "phones-2"): (1, 8, 9), ("phones-2", "phones-3"): (1, 9), ("phones-3", "phones-5"): (1, 2, 6, 7),
        ("phones-5", "phones-3"): (1, 2, 8, 9), ("phones-3", "phones-4"): (7,), ("phones-4", "phones-1"): (1, 6)}


def inbetweens(hold):
    """How many in-betweens a picture held this long gets."""
    return max(0, round(hold * INBETWEEN_FPS) - 1)


def inbetween(a, b, k):
    """The name of the k-th in-between from picture a to picture b: a, then b without its scene's prefix (phones-3,
    phones-5 -> phones-3-5-i1): a picture can move to more than one other in a loop."""
    return f"{a}-{b.split('-', 1)[1]}-i{k}"


def moves(steps, loop=False):
    """A sequence's moves: (from, to, how many in-betweens it would get); a loop's last one goes round to the first."""
    n = len(steps)
    return [(f, steps[(i + 1) % n][0], inbetweens(d)) for i, (f, d) in enumerate(steps) if loop or i < n - 1]


def picked(a, b, n):
    """The in-betweens (k) a move (a, b) with n of them uses: all (INBETWEEN), the ends (EASE) or none."""
    return tuple(range(1, n + 1)) if (a, b) in INBETWEEN else tuple(k for k in EASE.get((a, b), ()) if k <= n)


def smoothed(steps, loop=False):
    """steps with the in-betweens of their moves put in (picked)."""
    out = []
    for (f, d), (_, to, n) in zip(steps, moves(steps, loop) + [(None, None, 0)]):
        ks = picked(f, to, n) if to else ()
        u = round(d / (n + 1), 4)                    # one in-between's share of the hold
        out += [(f, round(d - u * len(ks), 4))] + [(inbetween(f, to, k), u) for k in ks]
    return tuple(out)


@dataclass(frozen=True)
class Scene:
    name: str
    outfit: str = "everyday"
    parts: tuple = ()             # the day parts it plays in
    hours: tuple = ()             # or these (from, to) minute windows
    weight: float = 1.0           # 0: never picked on its own (a variant of another scene)
    weather: str = None           # "rain" | "snow" | "hot": only in that weather
    loop: tuple = ()              # (frame, seconds) steps, looped
    every: tuple = None           # (lo, hi) seconds between actions
    action: tuple = ()            # (frame, seconds) steps played now and then
    wake: tuple = ()              # the wake reaction; its last frame looks at the viewer
    fx: tuple = ()                # (effect, (x, y)) while it plays
    action_fx: tuple = ()         # (effect, (x, y)) during the action
    wake_fx: tuple = ()           # (effect, (x, y)) bursts as the wake reaction starts
    tilt: float = 0.0             # pixels the picture sways left and right with the loop (stand-ins for head tilts)
    variant: str = None           # a scene it sometimes turns into for a while (music -> dance)
    bubble: bool = False          # the gum bubble grows during the action

    @property
    def frames(self):
        return {f for f, _ in self.loop + self.action + self.wake}


# the phone's emote button (phone only): scenes to play on demand, in the menu's order, each with its label there. A
# scene with an action plays it once (after a moment of its loop); one without plays a while (EMOTE_S); then she goes
# back to what she was doing. A new dance: draw it as a scene, then list it here.
EMOTES = (("bestie", "BESTie dance"), ("dance", "Groove"), ("headphones", "Headphones"), ("posing", "Strike a pose"),
          ("jumping", "Jumping jacks"), ("gum", "Bubble gum"))
EMOTE_S = 15.0

SCENES = [
    Scene("coffee", outfit="bathrobe", parts=("morning",),
          loop=(("coffee-hold", 9),), every=(6, 10), action=(("coffee-sip", 1.5),),
          wake=(("coffee-wake", 0.3), ("coffee-hold", 0.4)),
          fx=(("steam", (250, 372)),), wake_fx=(("sparkle-pop", HEAD),)),
    Scene("reading", parts=("morning", "midday", "afternoon", "evening"),
          loop=(("read", 9),), every=(12, 20), action=(("read-page", 0.6),),
          wake=(("read-wake", 0.35), ("read-wake", 0.4)),
          action_fx=(("sparkle-pop", (300, 420)),)),
    Scene("music", parts=("morning", "afternoon", "evening"),
          loop=(("music-left", 0.6), ("music-right", 0.6)), tilt=4,
          wake=(("music-right", 0.25), ("music-wake", 0.45)),
          fx=(("notes", HEAD),), variant="dance"),
    Scene("dance", weight=0,
          loop=(("dance-1", 0.45), ("dance-2", 0.45), ("dance-3", 0.45), ("dance-4", 0.45)), tilt=8,
          wake=(("dance-caught", 0.35), ("music-wake", 0.45)),
          fx=(("notes-lots", HEAD), ("sparkles", CHEST)), wake_fx=(("sweat", RIGHT_OF_HEAD),)),
    Scene("snack", weight=0.5, parts=("midday", "afternoon", "evening"),
          loop=(("snack-hold", 9),), every=(5, 8), action=(("snack-bite", 1.2),),
          wake=(("snack-wake", 0.5),),
          action_fx=(("crumbs", (245, 330)), ("hearts", RIGHT_OF_HEAD))),
    Scene("celery", weight=0.5, parts=("midday", "afternoon", "evening"),
          loop=(("celery-hold", 9),), every=(5, 8), action=(("celery-bite", 1.2),),
          wake=(("celery-wake", 0.5),),
          action_fx=(("crumbs", (245, 330)), ("hearts", RIGHT_OF_HEAD))),
    Scene("dozing", hours=((13 * 60, 16 * 60), (20 * 60, 22 * 60)),
          loop=(("doze", 4.5), ("doze-deep", 1.5)),
          wake=(("doze-wake", 0.4),),
          fx=(("zzz", RIGHT_OF_HEAD),), wake_fx=(("bang", RIGHT_OF_HEAD),)),
    Scene("sketching", parts=("morning", "afternoon", "evening"),
          loop=(("sketch", 9),), every=(8, 12), action=(("sketch-judge", 2.0),),
          wake=(("sketch-wake", 0.6),),
          action_fx=(("sparkle-pop", (330, 400)),), wake_fx=(("sparkle-pop", CHEST),)),
    Scene("phone", parts=("midday", "evening"),
          loop=(("phone", 9),), every=(8, 12), action=(("phone-giggle", 1.5),),
          wake=(("phone", 0.3), ("phone-wake", 0.4)),
          action_fx=(("hearts", (250, 390)),)),
    Scene("gum", parts=("midday", "afternoon"),
          loop=(("gum-chew", 9),), every=(10, 15), action=(("gum-blow", 3.6),), bubble=True,
          wake=(("gum-wake", 0.6),),
          wake_fx=(("pop", MOUTH),)),
    Scene("workout", outfit="workout", parts=("morning", "afternoon"),
          loop=(("workout-down", 1.0), ("workout-up", 1.0)),
          wake=(("workout-wake", 0.5),),
          fx=(("sparkles", CHEST), ("sweat", RIGHT_OF_HEAD)), variant="jumping"),
    # full body only (the phone): jumping jacks in her hot pink sneakers, now and then instead of the dumbbells
    Scene("jumping", outfit="workout", weight=0,
          loop=(("jj-open", 0.35), ("jj-closed", 0.35)),
          wake=(("jj-closed", 0.25), ("workout-wake", 0.5)),
          fx=(("sparkles", CHEST), ("sweat", RIGHT_OF_HEAD))),
    # full body only (the phone): thoughtfully enjoying a lollipop
    Scene("lollipop", parts=("midday", "afternoon", "evening"),
          loop=(("lolly-think", 9),), every=(7, 12), action=(("lolly-savor", 2.0),),
          wake=(("lolly-wake", 0.5),),
          action_fx=(("hearts", RIGHT_OF_HEAD),)),
    # full body only (the phone): fashion poses in her red stilettos
    Scene("posing", parts=("afternoon", "evening"),
          loop=(("pose-1", 2.2), ("pose-2", 2.2), ("pose-3", 2.2)),
          wake=(("pose-wake", 0.5),),
          fx=(("sparkles", CHEST),), wake_fx=(("sweat", RIGHT_OF_HEAD),)),
    # full body only (the phone): bopping to the music, now and then the whole dance
    Scene("bestie", parts=("afternoon", "evening"),
          loop=(("bestie-01-1", 0.45), ("bestie-01b-1", 0.45)), tilt=3, every=(20, 45),
          action=smoothed(BESTIE),
          wake=(("bestie-17-1", 0.6),),
          fx=(("notes", HEAD),), action_fx=(("notes-lots", HEAD),), wake_fx=(("sparkle-pop", HEAD),)),
    # full body only (the phone): softly dancing to the music in her pink headphones, eyes closed
    Scene("headphones", parts=("morning", "afternoon", "evening"),
          loop=smoothed(PHONES, loop=True), tilt=3,
          wake=(("phones-6", 0.6),),
          fx=(("notes", HEAD),), wake_fx=(("sweat", RIGHT_OF_HEAD),)),
    Scene("rain", parts=("morning", "midday", "afternoon", "evening"), weather="rain",
          loop=(("rain", 9),), every=(8, 12), action=(("rain-catch", 2.0),),
          wake=(("rain-wake", 0.4),),
          fx=(("rain", (240, 0)),)),
    Scene("snow", outfit="snowcoat", parts=("morning", "midday", "afternoon", "evening"), weather="snow",
          loop=(("snow", 9),), every=(6, 10), action=(("snow-breath", 1.5),),
          wake=(("snow-wake", 0.4),),
          fx=(("snow", (240, 0)),), action_fx=(("breath", (240, 300)),)),
    Scene("sunny", outfit="bikini", parts=("midday", "afternoon"), weather="hot",
          loop=(("sun-sip", 9),), every=(8, 12), action=(("sun-fan", 2.0),),
          wake=(("sun-wake", 0.5),),
          fx=(("sunglints", (240, 200)),), wake_fx=(("sparkle-pop", HEAD),)),
]
BY_NAME = {s.name: s for s in SCENES}

# the night: asleep in her nightgown (it replaces the asleep screensaver's frame once drawn)
SLEEP = Scene("sleep", outfit="nightgown", weight=0,
              loop=(("sleep", 3.0), ("sleep-deep", 3.0)),
              wake=(("sleep-wake", 0.6),))

# Her gothic look's own scenes and bed (the phone that stays only; clips only, made by art/gemini_motion.py's GOTH_SCENES).
# There are no stills of them: without their clips she just stands. Calm effects only: her look has no notes, hearts or sparkles.
_DAY = ("morning", "midday", "afternoon", "evening")


def _goth(name, **k):
    return Scene("goth-" + name, outfit="goth", loop=(("goth-" + name, 9),), action=() if name == "sleep" else (("goth-" + name, 5),), **k)


GOTH = [
    _goth("coffee", parts=("morning",), every=(9, 15)),
    _goth("reading", parts=_DAY, every=(12, 20)),
    _goth("wine", parts=("evening",), every=(12, 20)),
    _goth("tarot", parts=("afternoon", "evening"), every=(9, 15)),
    _goth("journal", parts=("morning", "midday", "afternoon"), every=(9, 15)),
    _goth("cat", parts=_DAY, every=(8, 14)),
    _goth("music", parts=("midday", "afternoon", "evening"), every=(12, 20)),
    _goth("rain", parts=_DAY, weather="rain", every=(9, 15), fx=(("rain", (240, 0)),)),
    _goth("snow", parts=_DAY, weather="snow", every=(9, 15), fx=(("snow", (240, 0)),)),
    _goth("fan", parts=("midday", "afternoon"), weather="hot", every=(9, 15)),
    _goth("sleep", weight=0),
]
GOTH_EMOTES = (("goth-cat", "Her cat"), ("goth-tarot", "Tarot cards"), ("goth-wine", "Glass of wine"), ("goth-music", "Slow music"))

# The animated scenes (art/clip_frames.py): a scene whose clips a Nyx has plays them in place of its pictures. Its loop
# clip loops, its action clip is its action, now and then (each forward and back when its ends don't meet), its wake clip
# its wake reaction, played whole (up to CLIP_WAKE_MAX, then her listening face). A clip's frames are "clip:<scene>:
# <kind>:<n>" (n from 1), each held 1/fps; the device keeps them on disk and loads them as they come. The weather and
# her other effects are still drawn live over them; the gum's pop isn't (its wake clip bursts the bubble itself), nor
# the drawn bubble, nor the stills' sway (tilt).
CLIP_WAKE_MAX = 4.0
CLIP_DRAWS = {"pop"}            # wake bursts the clips draw themselves


def clip_id(scene, kind, n):
    return f"clip:{scene}:{kind}:{n}"


def is_clip(fid):
    return bool(fid) and fid.startswith("clip:")


def clip_steps(scene, kind, c):
    """A clip's steps: its frames, each 1/fps; there and back again when c says "pingpong"."""
    n, hold = c["frames"], round(1.0 / c["fps"], 5)
    order = list(range(1, n + 1))
    if c.get("pingpong") and n > 2:
        order += list(range(n - 1, 1, -1))
    return tuple((clip_id(scene, kind, i), hold) for i in order)


def with_clips(sc, clips):
    """sc played from its clips (kind -> {"frames", "fps", "pingpong"}), or sc as it is without a loop clip."""
    if not clips or "loop" not in clips:
        return sc
    action = clip_steps(sc.name, "action", clips["action"]) if "action" in clips else ()
    wake = clip_steps(sc.name, "wake", clips["wake"]) if "wake" in clips else sc.wake
    wake_fx = tuple(e for e in sc.wake_fx if e[0] not in CLIP_DRAWS) if "wake" in clips else sc.wake_fx
    return replace(sc, loop=clip_steps(sc.name, "loop", clips["loop"]), action=action,
                   every=sc.every if action else None, wake=wake, wake_fx=wake_fx, tilt=0.0, bubble=False)


# Today's frames standing in for pictures not drawn yet (frame -> frame). The rotation uses a scene whose pictures
# are missing only when stand-ins are switched on (OWL_AVATAR_PLACEHOLDERS=1); the night always falls back.
PLACEHOLDERS = {
    "coffee-hold": "neutral-1", "coffee-sip": "neutral-3", "coffee-wake": "surprised-1",
    "read": "neutral-2", "read-page": "neutral-2", "read-wake": "happy-1",
    "music-left": "happy-2", "music-right": "happy-2", "music-wake": "surprised-1",
    "dance-1": "happy-3", "dance-2": "happy-4", "dance-3": "excited-3", "dance-4": "wink-4",
    "dance-caught": "surprised-1",
    "snack-hold": "neutral-1", "snack-bite": "happy-3", "snack-wake": "surprised-1",
    "celery-hold": "neutral-1", "celery-bite": "happy-3", "celery-wake": "surprised-1",
    "doze": "neutral-3", "doze-deep": "neutral-3", "doze-wake": "surprised-1",
    "sketch": "neutral-2", "sketch-judge": "thinking-1", "sketch-wake": "excited-4",
    "phone": "neutral-2", "phone-giggle": "happy-3", "phone-wake": "happy-1",
    "gum-chew": "smug-3", "gum-blow": "surprised-1", "gum-wake": "confused-4",
    "workout-down": "neutral-1", "workout-up": "excited-1", "workout-wake": "happy-4",
    "rain": "neutral-1", "rain-catch": "happy-2", "rain-wake": "happy-1",
    "snow": "neutral-1", "snow-breath": "neutral-3", "snow-wake": "happy-1",
    "sun-sip": "neutral-3", "sun-fan": "smug-3", "sun-wake": "wink-4",
    "sleep": "neutral-3", "sleep-deep": "neutral-3", "sleep-wake": "neutral-2",
    "jj-open": "excited-1", "jj-closed": "neutral-1",
    "lolly-think": "thinking-1", "lolly-savor": "happy-2", "lolly-wake": "happy-1",
    "pose-1": "wink-4", "pose-2": "smug-3", "pose-3": "happy-1", "pose-wake": "surprised-1",
}
