"""Her moves in a conversation (art/motion_frames.py's videos, cut to this screen by art/living_frames.py), and which frame
of them shows now. The phone's Moves.java, in Python: change both. No pygame (tests/test_moves.py).

The director says what she is doing (frame()); this finds the way there. Every move starts and ends in her outfit's standing
picture, or in a pose that an "-in" move leads to from there, so the way out of a pose is its "-in" backwards, faster the
more it hurries. What can't be joined that way is dissolved (app.Rig does that wherever one video follows another).
"""
import math
import random
from collections import deque

TICK = 1 / 24.0
REST, LISTEN, THINK, TALK, HAPPY, OOPS = "rest", "listen", "think", "talk", "happy", "oops"
ROOT = "moves/"                       # her frames among the clips: clip:moves/body:think:12 is clips/moves/body/think/0012.webp
# the longest she takes, in seconds: turning to you, getting into a pose, and out of one again
TURN_S, IN_S, OUT_S, OUT_TO_TALK_S, OUT_CALM_S = 1.0, 1.6, 0.35, 0.25, 0.9
FASTEST = 2.0                         # in a turn: faster than this looks like a jump
STILL_S = (3, 8)                      # just standing: how long she is her still picture between two stirs


class Seg:
    """Frames a..b of a move (backwards if b < a), `stride` frames a tick."""

    def __init__(self, key, a, b, stride):
        self.key, self.a, self.b, self.stride = key, a, b, stride
        self.ticks = max(1, math.ceil((abs(b - a) + 1) / stride - 1e-6))

    def frame(self, tick):
        d = min(abs(self.b - self.a), math.floor(max(0, tick) * self.stride + 0.5))
        return self.a + d if self.b >= self.a else self.a - d

    def id(self, tick):
        return "clip:" + ROOT + self.key.replace("/", ":") + ":" + str(self.frame(tick))


def is_move(fid):
    return bool(fid) and fid.startswith("clip:" + ROOT)


def _tick(now):
    return math.floor(now / TICK + 1e-6)


class Moves:
    def __init__(self, manifest=None, rng=None):
        self.all = dict(manifest or {})     # "body/think" -> {"frames", "use" (from, to), "head" ([x], [y]), "one_way"}
        self.rng = rng or random.Random()
        self.line, self.t0 = deque(), 0
        self.goal, self.set = REST, ""
        self.longer = False                 # which of the two ways of thinking, or of talking, comes next
        self.stirs = True                   # just standing, she may stir now and then ("idle")
        self.stir_at = None

    def __bool__(self):
        return bool(self.all)

    @staticmethod
    def set_of(outfit):
        return "body" if outfit == "everyday" else outfit

    def dressed(self, outfit):
        """She has her moves in this outfit: at least a way to listen, think and talk."""
        s = self.set_of(outfit)
        return all(f"{s}/{k}" in self.all for k in ("listen", "talk")) and (f"{s}/think" in self.all or f"{s}/think-long" in self.all)

    def _use(self, key):
        m = self.all[key]
        return m.get("use") or (1, m["frames"])

    def _whole(self, key, back, most):
        """Move `key` whole, one way or the other, in at most `most` seconds."""
        a, b = self._use(key)
        stride = max(1, (b - a + 1) / (most / TICK))
        return Seg(key, b, a, stride) if back else Seg(key, a, b, stride)

    def _start(self, seg, now):
        self.line.clear()
        self.line.append(seg)
        self.t0 = _tick(now)

    def _advance(self, now):
        """Drop what's over, and with nothing left go on with what she's doing."""
        t = _tick(now)
        while self.line and t - self.t0 >= self.line[0].ticks:
            if len(self.line) == 1:
                nxt = self._more()
                if nxt is None:
                    if self.goal == REST:
                        self.line.clear()           # standing again: her still picture takes over
                    return                          # (a reaction: its last frame, until her mood is over)
                self.line.append(nxt)
            self.t0 += self.line.popleft().ticks

    def _more(self):
        """What comes after the line's last, for as long as she goes on with it."""
        s = self.set
        if self.goal == LISTEN:
            k = s + "/listen"
        elif self.goal == TALK:
            k = s + ("/talk-more" if self.longer and s + "/talk-more" in self.all else "/talk")
            self.longer = not self.longer
        elif self.goal == THINK:
            a, b = s + "/think", s + "/think-long"
            k = a if b not in self.all or a in self.all and not self.longer else b
            self.longer = not self.longer
        else:
            return None
        return Seg(k, 1, self.all[k]["frames"], 1) if k in self.all else None

    def _in(self, g):
        """The way in to what she wants to do, from standing; None if there is none (then it's dissolved to)."""
        k = self.set + "/" + g + ("-in" if g in (LISTEN, THINK) else "")
        if g in (REST, TALK) or k not in self.all:
            return None
        return self._whole(k, False, {HAPPY: 1.8, OOPS: 2.6}.get(g, IN_S))

    def frame(self, now, g, outfit):
        """The frame that shows her doing `g` (REST, LISTEN...) in this outfit at `now`, or None when that is just standing
        (or there are no moves for it)."""
        s = self.set_of(outfit)
        if s != self.set:                               # other clothes: the twirl hides it
            if not (self.line and self.line[0].key.startswith("turn/")):
                self.line.clear()
            self.set = s
        if g != REST and not self.dressed(outfit):
            self.line.clear()
            self.goal = g
            return None
        self._advance(now)
        if g != self.goal:
            self._change(now, g)
        elif not self.line and g != REST:
            self._begin(now, g)
        self._advance(now)
        if self.line:
            self.stir_at = None
        else:
            self._stir(now)
        return self.line[0].id(_tick(now) - self.t0) if self.line else None

    def _stir(self, now):
        """Standing there: after a while she looks about her, once."""
        k = self.set + "/idle"
        if not self.stirs or self.goal != REST or k not in self.all:
            self.stir_at = None
        elif self.stir_at is None:
            self.stir_at = now + self.rng.uniform(*STILL_S)
        elif now >= self.stir_at:
            self.stir_at = None
            self._start(Seg(k, 1, self.all[k]["frames"], 1), now)

    def _begin(self, now, g):
        self.goal, self.longer = g, False
        first = self._in(g) or self._more()
        if first is None:
            self.line.clear()
        else:
            self._start(first, now)

    def _change(self, now, g):
        if not self.line:
            self._begin(now, g)
            return
        c, self.goal = self.line[0], g
        i, entry = c.frame(_tick(now) - self.t0), f"{self.set}/{g}-in"
        if c.key.startswith("turn/"):
            # turning to you: it plays out before she listens or stands, and gives way to thinking and talking
            if g in (LISTEN, REST):
                if c.b < c.a:                               # getting into a scene: back
                    self._start(Seg(c.key, i, max(i, self._use(c.key)[1]), max(1, c.stride)), now)
                while len(self.line) > 1:
                    self.line.pop()
                nxt = self._in(g)
                if nxt is not None:
                    self.line.append(nxt)
                return
            self._begin(now, g)
            return
        if c.key == entry:                                  # on the way out of it: in again, from here
            self._start(Seg(entry, i, max(i, self._use(entry)[1]), 1), now)
            return
        way = (c.key if c.key.endswith("-in") else self.set + "/listen-in" if c.key.endswith("/listen")
               else self.set + "/think-in" if c.key.endswith(("/think", "/think-long")) else None)
        if way not in self.all:                             # talking, or a reaction: near enough to standing
            self._begin(now, g)
            return
        a, b = self._use(way)
        at = i if c.key == way else b
        most = OUT_TO_TALK_S if g in (TALK, OOPS) else OUT_CALM_S if g == REST else OUT_S
        out = Seg(way, at, min(at, a), max(1, max(1, at - a + 1) / (most / TICK)))
        self._begin(now, g)                                 # the way in, if there is one
        rest = list(self.line)
        self._start(out, now)
        self.line.extend(rest)

    # ------------------------------------------------------------------ into and out of a scene
    def turn(self, scene, now):
        """She turns from the scene to you. False if there is no such move (then she's dissolved)."""
        k = "turn/" + scene
        if k not in self.all:
            return False
        self._advance(now)
        a, b = self._use(k)
        self.goal = REST
        if self.line and self.line[0].key == k:             # she was still getting into the scene: back from here
            c = self.line[0]
            i = c.frame(_tick(now) - self.t0)
            self._start(Seg(k, i, max(i, b), c.stride), now)
        else:                                               # a long one (headphones off) may take longer than TURN_S
            self._start(self._whole(k, False, TURN_S * max(1, (b - a + 1) * TICK / FASTEST / TURN_S)), now)
        return True

    def into(self, scene, now):
        """The turn backwards: from standing into the scene. How long it takes, or 0 if there is no such move."""
        k = "turn/" + scene
        if k not in self.all or self.all[k].get("one_way"):
            return 0
        self.goal = REST
        s = self._whole(k, True, 1.6)
        self._start(s, now)
        return s.ticks * TICK

    def busy(self):
        return bool(self.line)

    def stop(self):
        self.line.clear()
        self.goal = REST

    def talking(self):
        """She's in her talking move, standing towards you: her mouth can move."""
        return bool(self.line) and self.line[0].key.endswith(("/talk", "/talk-more"))

    def head(self, now):
        """How far her head is from its place on the standing picture, in this frame of hers."""
        m = self.all.get(self.line[0].key) if self.line else None
        if not m or "head" not in m:
            return 0, 0
        i = self.line[0].frame(_tick(now) - self.t0) - 1
        xs, ys = m["head"]
        return (xs[i], ys[i]) if i < len(xs) else (0, 0)
