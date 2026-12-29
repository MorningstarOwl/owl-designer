"""What she looks like at each moment: the assistant's state, a few short moods set off by changes, and the small
life in between (breathing, blinks, glances, a talking mouth). Pure logic, no pygame: Director.pose(now, ...) -> Pose.

  assistant state          face
  wake (waiting)           calm: blinks, glances around, now and then a cat smile
  idle (wake word off)     drowsy: eyes half closed
  listening                eyes wide, brows up, little sound arcs, leans in (and app.py's neon border, neon.py)
  processing               looks up to the side, thought dots
  responding               thinking still, until her voice is there (heard()); then talking: the mouth moves
  a run that ended well    happy (^ ^, grin, a heart) for a moment
  an error                 oops (worried, wavy mouth, a sweat drop) for a moment
  a tap                    perks up until listening starts
  engine or HA unreachable puzzled, a question bubble
  night (quiet)            asleep: eyes closed, zzz, the screen dark

While calm she now and then goes into an idle scene (scenes.py, docs/idle-scenes.md): coffee, reading, music...
picked by the time of day and the weather, with its own outfit, effects and a wake reaction when someone taps or
says the wake word.

With her moves (moves.py: the frames on the hub) she turns to you, leans in, thinks and talks as filmed; without them, or
in an outfit that has none, the pictures below stand in. Her gothic look (look()) is one outfit for all she does, with
scenes and a bed of its own (scenes.GOTH).
"""
import math, random, time
from dataclasses import dataclass, field

from .moves import HAPPY, LISTEN, OOPS, REST, TALK, THINK, Moves, is_move
from .scenes import CLIP_WAKE_MAX, EMOTE_S, GOTH, GUM, MOUTH, SCENES, SLEEP, day_part, is_clip, with_clips

SCENE_AFTER_TALK = (60, 120)   # seconds of plain standing after a conversation, before a scene
SCENE_LEN = (180, 360)         # how long a scene plays
SCENE_GAP = (30, 90)           # plain standing between two scenes
SCENE_FADE = 0.6               # a scene fades in and out this slowly
WAKE_MAX = 0.8                 # a wake reaction before listening, at most
TWIRL_S = 1.2                  # the sparkle twirl over an outfit change
VARIANT_AFTER, VARIANT_CHANCE, VARIANT_LEN = 60, 1 / 3, (20, 40)     # music -> dancing
BURSTS = {"sparkle-pop", "pop", "bang"}                             # effects that are one-off puffs

ACTIVE = ("listening", "processing", "responding")
GOTH_LOOK, GOTH_BED = "goth", "goth-sleep"
# what her moves show in each mood ("calm" only while she stands: _doing)
DOING = {"listening": LISTEN, "processing": THINK, "responding": TALK, "happy": HAPPY, "oops": OOPS, "perk": REST, "drowsy": REST}


def heard(v):
    """Whether her voice is there yet: the hub says "responding" from the moment her answer is written, a second or two
    before the sound of it. (Without its times, as in the demo: yes. When a sound ends the hub leaves "responding" by itself,
    unless the next one is already playing: so "played" says nothing here.)"""
    t = v.get("timings")
    if not t:
        return True
    sound = t.get("reply_audio") or 0
    return sound > 0 and sound >= max(t.get("synthesize") or 0, t.get("detection") or 0)


@dataclass
class Pose:
    layers: dict = field(default_factory=dict)   # family -> layer id (or None): bg, blush, mouth, eyes, brows, fx
    head: tuple = (0, 0)
    body: tuple = (0, 0)
    hair: tuple = (0, 0)
    fx: tuple = (0, 0)
    fx_alpha: int = 255
    dim: float = 0.0          # 0 day .. 1 night (the frame is darkened by this much)
    asleep: bool = False
    dark: bool = False        # evening or night (18:00 to the morning, or the night hours): her room's night version
    fps: int = 20
    mood: str = "calm"
    frame: str = None         # frame mode (whole-picture art): the frame to show, e.g. "talking-3"
    scene: str = None         # the idle scene playing, if any
    place: str = None         # the scene whose place she is in: the one playing, or the one a tap or a talk cut short
    effects: tuple = ()       # (effect, (x, y)): particle emitters on now (fx.FX)
    bursts: tuple = ()        # (id, effect, (x, y)): one-off puffs (each id once)
    bubble: tuple = None      # (size 0..1, (x, y)): the gum bubble
    twirl: float = None       # 0..1 through the sparkle twirl of an outfit change
    outfit: str = "everyday"
    fade: float = None        # the cross-fade into this frame, when slower than usual (a scene starting or ending)
    lips: str = None          # in a talking move: which of her mouths shows ("talk1"..), and how far her head is from its place
    lips_at: tuple = (0, 0)
    at: tuple = (0.0, 0.0)    # where she's drawn (head x, body y), unrounded: for the physics (app.Soft)

    def key(self):
        return (tuple(sorted(self.layers.items(), key=lambda kv: kv[0])), self.head, self.body, self.hair, self.fx,
                self.fx_alpha // 16, round(self.dim, 2), self.frame, self.outfit, self.lips)


# Frame mode (whole-picture art cut from the expression sheets by art/slice_sheets.py): what each mood plays, as
# (frame, seconds) steps; the last step is held until the mood ends unless the mood loops. Frames named <base>.closed,
# <base>.half and neutral-1.talkN are made by the slicer (the eye or mouth patched onto one frame, so the hair holds
# still); the app shows the nearest frame a set has (talking-3 -> talking-1 -> neutral-1).
SEQUENCES = {
    "perk":       ([("surprised-1", 0.15), ("surprised-2", 9)], False),
    "processing": ([("thinking-1", 1.4), ("thinking-3", 0.7), ("thinking-1", 0.6), ("thinking-2", 1.4),
                    ("thinking-4", 0.6), ("thinking-2", 0.7)], True),
    "happy":      ([("happy-2", 0.25), ("happy-3", 1.0), ("happy-4", 9)], False),
    "wink":       ([("wink-1", 0.2), ("wink-2", 0.25), ("wink-3", 0.9), ("wink-4", 9)], False),
    "excited":    ([("excited-1", 0.2), ("excited-2", 0.2), ("excited-3", 0.5), ("excited-4", 9)], False),
    "oops":       ([("confused-1", 0.4), ("confused-2", 0.8), ("confused-3", 0.9), ("confused-4", 9)], False),
    "offline":    ([("error-1", 1.4), ("error-2", 0.1), ("error-3", 0.12), ("error-2", 0.08), ("error-4", 1.6),
                    ("sad-1", 2.5)], True),
    "asleep":     (list(SLEEP.loop), True),
    "drowsy":     ([("neutral-1.closed", 9)], False),
}
FLOURISHES = {   # now and then while calm: played once, then back to neutral
    "smug": [("smug-1", 0.3), ("smug-2", 0.4), ("smug-3", 1.4), ("smug-4", 0.5)],
    "wink": [("wink-1", 0.2), ("wink-2", 0.25), ("wink-3", 1.0), ("wink-4", 0.4)],
    "shy":  [("shy-1", 0.4), ("shy-2", 0.5), ("shy-3", 1.2), ("shy-4", 0.6)],
}
BLINK = [(".half", 0.05), (".closed", 0.09), (".half", 0.05)]       # a blink: modifiers on the frame shown
# the moods whose frames draw their own effects ("?", "!", sparkles): the overlay effects stay off then
OWN_FX = {"oops", "perk", "offline", "wake"}


class Director:
    def __init__(self, night=None, rng=None, weather=None, scene_ok=None, outfit_ok=None, clips=None, moves=None):
        self.night = night                       # callable(now) -> bool: night hours (.start: minute it begins)
        self.rng = rng or random.Random()
        self.weather = weather or (lambda now: None)          # callable(now) -> "rain" | "snow" | "hot" | None
        self.scene_ok = scene_ok or (lambda sc: True)          # callable(Scene) -> bool: may it play (art drawn)
        self.outfit_ok = outfit_ok or (lambda o: o == "everyday")   # callable(outfit) -> bool: its art exists
        clips = clips or {}                                   # scene -> kind -> its clip, the ones this Nyx has
        self.moves = moves if moves is not None else Moves()    # her filmed moves (none: the pictures alone)
        self.goth = False                                     # her gothic look
        self.formal = False                                   # the executive officer: a smile when she is done, never a wink or a heart
        self.scenes = [with_clips(sc, clips.get(sc.name)) for sc in SCENES + GOTH]
        self.by_name = {sc.name: sc for sc in self.scenes}
        self.sleep = with_clips(SLEEP, clips.get(SLEEP.name))
        self.scene, self.sub, self.scene_t0, self.scene_until, self.sub_t0, self.sub_until = None, None, 0, 0, 0, 0
        self.loop_t0, self.round = 0, -1                       # when her scene's loop (last) began, and which round of it she is in
        self.place = None                                     # a scene cut short (a tap, a talk): she stays in its place
        self.sub_checked, self.next_scene_at, self.recent, self.first_day = False, None, [], None
        self.action_t0, self.next_action, self.gum_pops, self.gum_popped = None, 0.0, False, False
        self.outfit, self.twirl_t0, self.twirl_to = "everyday", -1e9, None
        self.bursts, self.bid, self.fade_until = [], 0, -1e9
        self.wake_steps, self.perk_steps = None, None
        self.cur_effects, self.cur_bubble, self.cur_tilt = (), None, 0.0
        self.prev_state, self.prev_error, self.prev_ok = None, "", None
        self.mood, self.mood_until = None, 0.0
        self.tap_at = -1e9
        self.last_activity = -1e9
        self.next_blink, self.blink_at, self.double = 0.0, -1e9, False
        self.gaze, self.next_gaze = "c", 0.0
        self.mouth, self.next_mouth = "small", 0.0
        self.extra, self.next_extra, self.extra_until = None, 0.0, 0.0
        self.dim = 0.0
        self.last_now = None
        self.shown_mood, self.mood_since = None, 0.0
        self.happy_kind = "happy"
        self.flourish, self.flourish_at, self.next_flourish = None, 0.0, None
        self.talk_frame, self.next_talk = None, 0.0

    # ------------------------------------------------------------------ events
    def tapped(self, now):
        self.perk_steps = self._wake(now)
        self.tap_at = now
        self.last_activity = now

    def oops(self, now, secs=3.0):
        self._set_mood("oops", now, secs)

    def _set_mood(self, mood, now, secs):
        self.mood, self.mood_until = mood, now + secs
        self.last_activity = now

    def _observe(self, now, v, connected):
        st = v.get("state") if connected else None
        if st == "responding" and not heard(v):
            st = "processing"                        # her answer is written, not spoken yet: she doesn't talk in silence
        ok = bool(connected and v.get("ha") == "connected")
        err = v.get("last_error") or ""
        if st in ACTIVE:
            self.last_activity = now
        if err and err != self.prev_error and self.prev_state is not None:
            self._set_mood("oops", now, 3.0)
        elif self.prev_state in ("processing", "responding") and st in ("wake", "idle") and not err:
            self._set_mood("happy", now, 1.8)
        elif ok and self.prev_ok is False:
            self._set_mood("happy", now, 1.4)        # the engine or HA came back
        if st in ACTIVE and self.mood in ("happy", "oops"):
            self.mood = None                         # a new run takes over at once
        talk = st in ("processing", "responding")
        if self.mood == "wake" and (talk or st not in ACTIVE):
            self.mood = None                         # her reaction to being called is over
        if st not in ACTIVE and self.prev_state in ACTIVE:
            self.tap_at = -1e9                       # nor does the tap's go on after the turn
        if talk and self.prev_state not in ACTIVE:
            if self.scene:
                self._end_scene(now, after=None)     # an announcement: straight to her words
        elif st in ACTIVE and self.prev_state not in ACTIVE and now - self.tap_at > 4.0:
            steps = self._wake(now)                  # the wake word (not a tap): her reaction, then listening
            if steps:
                self.wake_steps = steps
                most = CLIP_WAKE_MAX if is_clip(steps[0][0]) else WAKE_MAX      # a clip's plays whole
                self._set_mood("wake", now, min(most, sum(d for _, d in steps)))
        self.prev_state, self.prev_error, self.prev_ok = st, err, ok
        return st, ok

    # ------------------------------------------------------------------ the pose
    def pose(self, now, v, connected):
        st, ok = self._observe(now, v or {}, connected)
        dt = 0.05 if self.last_now is None else max(0.0, min(0.5, now - self.last_now))
        self.last_now = now
        if self.mood and now >= self.mood_until:
            self.mood = None
        perk = now - self.tap_at < 4.0 and st not in ACTIVE

        if self.mood:
            mood = self.mood
        elif st in ACTIVE:
            mood = st
        elif perk:
            mood = "perk"
        elif not ok:
            mood = "offline"
        elif self.night and self.night(now) and now - self.last_activity > 30:
            mood = "asleep"
        elif st == "idle":
            mood = "drowsy"
        else:
            mood = "calm"

        night_now = bool(self.night and self.night(now))
        target_dim = 1.0 if mood == "asleep" else 0.45 if night_now else 0.0
        step = dt / 2.0                                   # two seconds from day to night
        self.dim = min(target_dim, self.dim + step) if target_dim > self.dim else max(target_dim, self.dim - step * 2)

        if mood != self.shown_mood:
            self.shown_mood, self.mood_since = mood, now
            if mood == "happy":
                self.happy_kind = "happy" if self.formal else self.rng.choices(["happy", "wink", "excited"], [6, 2, 2])[0]
        if mood != "calm" and self.scene:
            self._end_scene(now, after=None)                 # a conversation (or the night) ends the scene
        if mood == "asleep":
            self._dress(now, "nightgown")
        lt = time.localtime(now)
        p = Pose(mood=mood, dim=self.dim, asleep=mood == "asleep",
                 dark=night_now or day_part(lt.tm_hour * 60 + lt.tm_min) in ("evening", None))
        self.cur_effects, self.cur_bubble, self.cur_tilt = (), None, 0.0
        self.moves.stirs = mood == "calm" and self.flourish is None and not night_now     # (by night she keeps still)
        p.frame = self._frame(mood, now)
        moving = is_move(p.frame)
        if moving and mood == "responding" and self.moves.talking():
            p.lips, p.lips_at = self._lips(now), self.moves.head(now)
        p.scene = (self.sub or self.scene).name if self.scene else None
        if mood == "asleep":
            self.place = None                                 # asleep she is in bed
        p.place = p.scene or (GOTH_BED if p.asleep and self.goth else self.place)
        p.effects, p.bubble = tuple(self.cur_effects), self.cur_bubble
        self.bursts = [b for b in self.bursts if now - b[3] < 1.0]
        p.bursts = tuple(b[:3] for b in self.bursts)
        tw = (now - self.twirl_t0) / TWIRL_S
        if 0 <= tw <= 1:
            p.twirl = tw
            if tw >= 0.5:
                self.outfit = self.twirl_to                  # the new outfit swaps in under the flash
        p.outfit = self.outfit
        p.fade = SCENE_FADE if now < self.fade_until else None
        L = p.layers
        L["bg"] = "bg-night" if night_now else "bg"
        L["blush"], L["brows"], L["mouth"], L["eyes"], L["fx"] = "blush-soft", "brows-neutral", "mouth-smile", None, None

        breath_T = 6.0 if mood in ("asleep", "drowsy") else 4.2
        b = math.sin(2 * math.pi * now / breath_T)
        sway = math.sin(2 * math.pi * now / 7.3)
        hdx, hdy = 2.4 * sway, 2.2 * math.sin(2 * math.pi * now / breath_T - 0.5)
        bdy = 1.6 * b
        fxdy = 3 * math.sin(2 * math.pi * now / 2.2)

        if mood == "asleep":
            L.update(eyes="eyes-closed", mouth="mouth-sleep", brows="brows-soft", fx="fx-zzz")
            hdy += 4
            p.fx_alpha = int(150 + 100 * (0.5 + 0.5 * math.sin(2 * math.pi * now / 3)))
            p.fps = 8
        elif mood == "drowsy":
            L.update(eyes=self._blinking(now, "eyes-half"), brows="brows-soft")
            p.fps = 12
        elif mood == "calm":
            L.update(eyes=self._blinking(now, self._glancing(now)))
            L["mouth"] = self._idle_extra(now)
            p.fps = 20
        elif mood == "perk":
            L.update(eyes="eyes-wide", brows="brows-up", mouth="mouth-o", blush="blush-strong")
            hdy += 3
            p.fps = 30
        elif mood == "listening":
            L.update(eyes=self._blinking(now, "eyes-wide", slow=True), brows="brows-up", mouth="mouth-small",
                     fx="fx-listen")
            p.fx_alpha = int(140 + 115 * (0.5 + 0.5 * math.sin(2 * math.pi * now * 1.4)))
            hdy += 4
            fxdy = 0
            p.fps = 30
        elif mood == "processing":
            side = "eyes-open-ur" if int(now / 1.3) % 2 == 0 else "eyes-open-ul"
            t = now - self.mood_since                  # the bubble rises (1, 2, the cloud), then its dots fill in
            stage = 1 if t < 0.2 else 2 if t < 0.4 else 3 if t < 0.6 else (4, 5, 6, 3)[int((t - 0.6) / 0.35) % 4]
            L.update(eyes=self._blinking(now, side), brows="brows-think", mouth="mouth-cat", fx=f"fx-think-{stage}")
            hdx += 2
            p.fps = 30
        elif mood == "responding":
            L.update(eyes=self._blinking(now, "eyes-open-c"), mouth=self._talking(now))
            hdy += 1.6 * abs(math.sin(2 * math.pi * now * 1.1))
            p.fps = 30
        elif mood == "happy":
            L.update(eyes="eyes-happy", mouth="mouth-grin", blush="blush-strong", brows="brows-up", fx="fx-heart")
            hdy -= 3 * abs(math.sin(2 * math.pi * now * 1.5))
            p.fps = 30
        elif mood == "oops":
            L.update(eyes=self._blinking(now, "eyes-open-d"), brows="brows-worried", mouth="mouth-wavy", fx="fx-sweat")
            fxdy = 2 * ((now * 8) % 1)
            p.fps = 20
        elif mood == "offline":
            L.update(eyes=self._blinking(now, "eyes-open-ul"), brows="brows-worried", mouth="mouth-wavy")
            if int(now / 4) % 2 == 0:
                L["fx"] = "fx-question"
            p.fps = 10

        if self.goth and mood != "offline" or self.formal and mood == "happy":
            L["fx"] = None                                    # no hearts, dots or drops: too cute for her
        hdx += self.cur_tilt
        p.head = (round(hdx), round(hdy))
        p.body = (0, round(bdy))
        # her picture's place: still, but for the moods' and scenes' own moves (the idle sway and the breathing bob
        # moved her whole picture about, which the user found disorienting; 2026-12-11)
        p.at = (0.0 if moving else hdx - 2.4 * sway, 0.0)
        lag = now - 0.25
        p.hair = (round(2.4 * math.sin(2 * math.pi * lag / 7.3)), round(hdy * 0.8))
        p.fx = (p.head[0], p.head[1] + round(fxdy))
        return p

    # ------------------------------------------------------------------ frame mode
    @staticmethod
    def _play(steps, t, loop):
        total = sum(d for _, d in steps)
        if loop and total > 0:
            t %= total
        for f, d in steps:
            if t < d:
                return f
            t -= d
        return steps[-1][0]

    def _blink(self, now, frame, slow=False):
        """frame, or its blink variant while a blink is on (the same blink clock as the layered face)."""
        bt = now - self.blink_at
        if bt < sum(d for _, d in BLINK):
            return frame + self._play(BLINK, bt, False)
        if now >= self.next_blink:
            self.blink_at = now
            self.next_blink = now + self.rng.uniform(3.5, 7.0) * (1.5 if slow else 1.0)
        return frame

    def _frame(self, mood, now):
        t = now - self.mood_since
        if self.moves:
            doing = DOING.get(mood) if mood != "calm" else REST if self.scene is None or now < self.scene_t0 else None
            f = self.moves.frame(now, doing, self.outfit) if doing else self.moves.stop()
            if f:
                return f
        if mood == "wake":
            return self._play(self.wake_steps, t, False)
        if mood == "perk" and self.perk_steps:
            return self._play(self.perk_steps, t, False)
        if mood == "happy":
            steps, loop = SEQUENCES[self.happy_kind]
            return self._play(steps, t, loop)
        if mood == "processing":
            steps, loop = SEQUENCES[mood]
            return self._blink(now, self._play(steps, t, loop))
        bed = self.by_name[GOTH_BED] if self.goth else self.sleep
        if mood == "asleep" and is_clip(bed.loop[0][0]):     # her sleep as a clip
            return self._play(bed.loop, t, True)
        if mood == "asleep" and self.goth:
            return "neutral-1.closed"                        # (without it: on her feet, eyes shut)
        if mood in SEQUENCES:
            steps, loop = SEQUENCES[mood]
            return self._play(steps, t, loop)
        if mood == "responding":
            lips = self._lips(now)
            bt = now - self.blink_at
            closed = bt < sum(d for _, d in BLINK)
            if now >= self.next_blink:
                self.blink_at, self.next_blink = now, now + self.rng.uniform(3.5, 7.0)
            return "neutral-1" + (f".{lips}" if lips else "") + (".closed" if closed else "")
        if mood == "listening":
            return self._blink(now, "happy-1", slow=True)
        if mood == "calm":
            frame, into = self._scenes(now), None
            if self.moves and (self.scene is None or now < self.scene_t0):     # a scene begins or ends just now: her move into or
                into = self.moves.frame(now, REST, self.outfit)                # out of it, from this very picture on
            if into or frame:
                frame = into or frame
                return frame
            if self.next_flourish is None:
                self.next_flourish = now + self.rng.uniform(20, 45)
            if self.flourish is None and now >= self.next_flourish:
                self.flourish, self.flourish_at = self.rng.choice(["smug"] if self.formal else sorted(FLOURISHES)), now
            if self.flourish:
                steps = FLOURISHES[self.flourish]
                ft = now - self.flourish_at
                if ft < sum(d for _, d in steps):
                    return self._play(steps, ft, False)
                self.flourish, self.next_flourish = None, now + self.rng.uniform(25, 60)
        return self._blink(now, "neutral-1")

    def _lips(self, now):
        """Her mouth while she can be heard: talk1 (wide), talk2 (round), talk3 (a little), talk4 (teeth), or None (shut)."""
        if now >= self.next_talk:
            if self.rng.random() < 0.12:
                self.talk_frame, hold = None, self.rng.uniform(0.15, 0.3)    # a breath between words
            else:
                self.talk_frame = self.rng.choice([f for f in ("talk1", "talk2", "talk3", "talk4") if f != self.talk_frame])
                hold = self.rng.uniform(0.09, 0.16)
            self.next_talk = now + hold
        return self.talk_frame

    # ------------------------------------------------------------------ idle scenes
    def start_scene(self, name, now):
        """Play a scene now (the demo and the stills; the rotation picks its own)."""
        self._start_scene(self.by_name[name], now)

    def emote(self, name, now, secs=EMOTE_S):
        """Play a scene now for secs only (the menu's Emotes page). False when its art is not here."""
        sc = self.by_name.get(name)
        if sc is None or not self.mine(sc):
            return False
        self._start_scene(sc, now)
        self.scene_until = self.scene_t0 + secs
        if sc.every and is_clip(sc.loop[0][0]):
            self.next_action = self.scene_t0                 # (filmed: right as she gets there)
            act, loop = (sum(d for _, d in s) for s in (sc.action, sc.loop))
            if secs > act + loop:                            # and she leaves where the loop last comes round in that time
                self.scene_until = self.scene_t0 + act + (secs - act) // loop * loop - 0.1
        return True

    def stop_emote(self, now):
        """Back to standing now (the Emotes page's Stop): the rotation takes over as after any scene."""
        if self.scene is not None:
            self._end_scene(now)

    def twirl(self, now, outfit=None):
        """The sparkle twirl (into outfit, or into the same one: a test)."""
        self.twirl_t0, self.twirl_to = now, outfit or self.outfit

    def _burst(self, name, origin, now):
        self.bid += 1
        self.bursts.append((self.bid, name, tuple(origin), now))

    def _wears(self, want):
        """What she wears for a scene or the night: in her gothic look always that."""
        return GOTH_LOOK if self.goth else want if self.outfit_ok(want) else "everyday"

    def mine(self, sc):
        """This scene is there, and of the look she has now."""
        return (sc.outfit == GOTH_LOOK) == self.goth and self.scene_ok(sc)

    def look(self, goth, now, at_once=False):
        """Her other look, with the twirl (or at once: how she starts). False if there are no pictures of it."""
        if goth and not self.outfit_ok(GOTH_LOOK):
            return False
        if goth == self.goth:
            return True
        self.goth = goth
        if at_once:
            self.outfit = self._wears("everyday")
            return True
        if self.scene:
            self._end_scene(now, after=None)
        self.next_scene_at = self.place = self.flourish = self.perk_steps = None
        self.moves.stop()                                     # the sparkles hide the change
        self.last_activity = now                              # (at night too: awake for it)
        self._dress(now, "everyday")
        return True

    def _dress(self, now, outfit):
        """Change into outfit (with the twirl) when its art exists; otherwise into everyday clothes."""
        target = self._wears(outfit)
        busy = 0 <= now - self.twirl_t0 <= TWIRL_S
        if target != (self.twirl_to if busy else self.outfit):
            self.twirl(now, target)

    def _wake(self, now):
        """The wake reaction for what she's doing (its steps), and the scene ends; None if she isn't in a scene."""
        moves = self.moves and self.moves.dressed(self.outfit)
        if self.shown_mood == "asleep":
            if not moves and not self.goth:
                return list(self.sleep.wake)
            # colorful Nyx has no turn out of her sleep: a slow dissolve
            if not (self.goth and moves and self.moves.turn(GOTH_BED, now)):
                self.fade_until = now + 0.3
            return None
        if not self.scene:
            return None
        sc = self.sub or self.scene
        for name, origin in sc.wake_fx:
            self._burst(name, origin, now)
        self._end_scene(now, after=None)
        if moves:
            if not self.moves.turn(sc.name, now):
                self.fade_until = now + 0.3
            return None
        return list(sc.wake) or None

    def _start_scene(self, sc, now):
        self.scene, self.sub, self.sub_checked = sc, None, False
        self.place = None
        # she gets into it by her move, if she needn't change first (the twirl hides the change)
        change = self._wears(sc.outfit) != self.outfit or now - self.twirl_t0 <= TWIRL_S
        lead = self.moves.into(sc.name, now) if not change and self.moves and self.moves.dressed(self.outfit) else 0
        self.scene_t0 = self.loop_t0 = t0 = now + lead
        self.scene_until, self.round = t0 + self.rng.uniform(*SCENE_LEN), -1
        self.action_t0 = None
        self.next_action = t0 + self.rng.uniform(*sc.every) if sc.every else 0.0
        self.recent = (self.recent + [sc.name])[-2:]
        if not lead:
            self.fade_until = now + 0.3
        self.flourish = None
        self._dress(now, sc.outfit)

    def _end_scene(self, now, after=SCENE_GAP):
        """Back to standing: for a while (after) before the next scene, or (None) until things are calm again."""
        if self.scene and after:                              # it ran out: out of it by her move, or a dissolve
            out = now >= self.scene_t0 and self.moves and self.moves.dressed(self.outfit)
            if not (out and self.moves.turn((self.sub or self.scene).name, now)):
                self.fade_until = now + 0.3
        # cut short (a tap, a talk): she stays where she was until the next scene; it ran out: back to her room
        self.place = None if after else ((self.sub or self.scene).name if self.scene else self.place)
        self.scene = self.sub = None
        self.next_scene_at = now + self.rng.uniform(*after) if after else None

    def _pick(self, now):
        """The next scene: one that fits the time of day (and the weather), not one of the last two."""
        if self.night and self.night(now):
            return None
        lt = time.localtime(now)
        minute = lt.tm_hour * 60 + lt.tm_min
        part, kind = day_part(minute), self.weather(now)

        def fits(sc):
            return part in sc.parts or any(a <= minute < b for a, b in sc.hours)
        ok = [sc for sc in self.scenes if sc.weight > 0 and fits(sc) and self.mine(sc)]
        normal = [sc for sc in ok if not sc.weather]
        wx = [sc for sc in ok if sc.weather and sc.weather == kind]
        if self.first_day != lt.tm_yday:                     # the first scene of the morning is coffee
            self.first_day = lt.tm_yday
            coffee = self.by_name["goth-coffee" if self.goth else "coffee"]
            if part == "morning" and coffee in normal:
                return coffee
        fresh = [sc for sc in normal + wx if sc.name not in self.recent]
        if not fresh:
            fresh = [sc for sc in normal + wx if not self.recent or sc.name != self.recent[-1]]
        if not fresh:
            return None
        start = getattr(self.night, "start", None)
        before_night = start is not None and (start - minute) % 1440 <= 30
        w = {sc.name: sc.weight * (3 if sc.name == "dozing" and before_night else 1) for sc in fresh if not sc.weather}
        plain = sum(w.values()) or 1.0
        wxf = [sc for sc in fresh if sc.weather]
        for sc in wxf:                                       # the weather's scenes: about half the picks
            w[sc.name] = plain / len(wxf)
        return self.rng.choices(fresh, [w[sc.name] for sc in fresh])[0]

    def _scenes(self, now):
        """While calm: the scene's frame (and its effects in cur_*), or None for plain standing."""
        if self.scene is None:
            if self.next_scene_at is None:
                self.next_scene_at = now + self.rng.uniform(*SCENE_AFTER_TALK)
            if now >= self.next_scene_at and self.flourish is None and not self.moves.busy():
                sc = self._pick(now)
                if sc:
                    self._start_scene(sc, now)
                else:
                    self.next_scene_at = now + 60
            if self.scene is None:
                return None
        joint = self._joint(now, self.sub or self.scene, self.sub_t0 if self.sub else self.loop_t0)
        if now >= self.scene_until and self.action_t0 is None and joint:     # (an action plays to its end: the dance)
            self._end_scene(now)
            return None
        sc = self.scene
        if sc.variant and not self.sub_checked and now - self.scene_t0 >= VARIANT_AFTER:
            self.sub_checked = True
            v = self.by_name.get(sc.variant)
            if v and self.scene_ok(v) and self.rng.random() < VARIANT_CHANCE:
                self.sub, self.sub_t0 = v, now
                self.sub_until = min(self.scene_until, now + self.rng.uniform(*VARIANT_LEN))
        if self.sub and now >= self.sub_until:
            self.sub, self.loop_t0 = None, now
        cur = self.sub or sc
        t0 = self.sub_t0 if self.sub else self.loop_t0
        effects = [e for e in cur.fx if e[0] not in BURSTS]
        frame = None
        if cur.every:
            if self.action_t0 is None and now >= self.next_action and joint:
                self.action_t0, self.gum_pops, self.gum_popped = now, self.rng.random() < 0.3, False
                for name, origin in cur.action_fx:
                    if name in BURSTS:
                        self._burst(name, origin, now)
            if self.action_t0 is not None:
                at, total = now - self.action_t0, sum(d for _, d in cur.action)
                if at < total:
                    frame = self._play(cur.action, at, False)
                    effects += [e for e in cur.action_fx if e[0] not in BURSTS]
                    if cur.bubble:
                        self.cur_bubble = self._bubble(at, total, now)
                else:
                    self.action_t0, self.next_action, self.round = None, now + self.rng.uniform(*cur.every), 0
                    if self.sub is None:
                        t0 = self.loop_t0 = now               # (it ends where the loop begins)
        if frame is None:
            frame = self._play(cur.loop, now - t0, True)
        if cur.tilt:
            period = sum(d for _, d in cur.loop) or 1.0
            self.cur_tilt = cur.tilt * math.sin(2 * math.pi * (now - t0) / period)
        self.cur_effects = effects
        return frame if is_clip(frame) else self._blink(now, frame)     # a clip blinks by itself

    def _joint(self, now, sc, t0):
        """May she go on from her loop here: a filmed one only where it comes round, as all that follows starts from its
        first picture."""
        total = sum(d for _, d in sc.loop)
        if total <= 0 or not is_clip(sc.loop[0][0]):
            return True
        n = int((now - t0) // total)
        at, self.round = n != self.round and n >= 0, n
        return at

    def _bubble(self, at, total, now):
        """The gum bubble: grows, then shrinks back, or now and then pops (the gum left stuck over her lips)."""
        grow = total - 0.6
        if at < grow:
            return ((at / grow) ** 0.8, GUM)
        if self.gum_pops:
            if not self.gum_popped:
                self.gum_popped = True
                self._burst("gum-pop", GUM, now)
            return None
        return (max(0.0, 1 - (at - grow) / 0.6), GUM)

    # ------------------------------------------------------------------ the small life
    def _blinking(self, now, eyes, slow=False):
        if now >= self.next_blink:
            self.blink_at = now
            self.double = self.rng.random() < 0.15
            self.next_blink = now + self.rng.uniform(3.5, 7.0) * (1.5 if slow else 1.0)
        t = now - self.blink_at
        if self.double and 0.32 <= t < 0.56:
            t -= 0.32
        if t < 0.06 or 0.15 <= t < 0.22:
            return "eyes-half"
        if t < 0.15:
            return "eyes-closed"
        return eyes

    def _glancing(self, now):
        if now >= self.next_gaze:
            self.gaze = self.rng.choices(["c", "l", "r", "u", "d", "ul", "ur"], [6, 2, 2, 1, 1, 1, 1])[0]
            self.next_gaze = now + (self.rng.uniform(2.5, 6) if self.gaze == "c" else self.rng.uniform(0.8, 2.0))
        return f"eyes-open-{self.gaze}"

    def _idle_extra(self, now):
        if now >= self.next_extra:
            self.extra = self.rng.choice(["mouth-cat", "mouth-cat", "mouth-small"])
            self.extra_until = now + self.rng.uniform(1.0, 2.5)
            self.next_extra = now + self.rng.uniform(8, 20)
        return self.extra if now < self.extra_until else "mouth-smile"

    def _talking(self, now):
        if now >= self.next_mouth:
            if self.rng.random() < 0.12:
                self.mouth, hold = "smile", self.rng.uniform(0.15, 0.35)     # a breath between words
            else:
                self.mouth = self.rng.choice([m for m in ("small", "mid", "wide", "o", "mid") if m != self.mouth])
                hold = self.rng.uniform(0.08, 0.16)
            self.next_mouth = now + hold
        return f"mouth-{self.mouth}"


def night_hours(spec):
    """'22:00-07:00' -> callable(now) -> bool, in local time; 'off' or '' -> None."""
    import time as _t
    if not spec or spec.strip().lower() in ("off", "none", "0"):
        return None
    a, b = spec.split("-")
    ah, am = (int(x) for x in a.split(":"))
    bh, bm = (int(x) for x in b.split(":"))
    start, end = ah * 60 + am, bh * 60 + bm

    def is_night(now):
        lt = _t.localtime(now)
        m = lt.tm_hour * 60 + lt.tm_min
        return (start <= m < end) if start < end else (m >= start or m < end)
    is_night.start, is_night.end = start, end
    return is_night
