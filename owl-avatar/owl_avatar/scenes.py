"""Nyx's idle scenes (docs/idle-scenes.md): what she does while nobody talks to her, as data for the Director.

A scene loops a few frames (loop), now and then plays a short action (every, action), draws its effects (fx, while
it plays; action_fx, during the action), and has a wake reaction (wake) for when someone taps or says the wake word.
Effects are names of fx.EMITTERS at a point on the 480x640 screen. Frames are the user's pictures, named as in the
plan (coffee-hold, coffee-sip, ...); until a picture is drawn, PLACEHOLDERS shows one of today's frames instead.
"""
from dataclasses import dataclass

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
