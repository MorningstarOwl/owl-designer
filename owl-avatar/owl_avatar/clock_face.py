"""Alarm clock mode, as on the phone (nyx-phone docs/alarm-clock-plan.md): in place of her, big pink digits on black, a
quiet line or two (the date, the next alarm, a running timer) and a little owl in the corner. A tap splits the screen:
the clock above, a dark menu below. She still hears "Hey Nyx" and answers in words under the time.

  ClockMode   whether the clock is on and split, its settings (kept in STATE, so a restart comes back as the clock),
              the automatic times, and the picture; app.py feeds it taps and what was heard

The automatic clock acts on two moments, not on the hours between them: at the first the clock comes on, at the second
she comes back, and what anyone chooses in between stands until the next one. Off to begin with.

This panel's backlight is only on or off, so at night the clock dims by colour; it lights up a step while someone
touches it, talks to it or an alarm rings. It's an LCD: nothing burns in, so nothing needs to move.
"""
import json, os, random, time

import pygame

from . import skin
from .cron import say_minute
from .fx import _font
from .menu import COLOURS, ICONS, clock_icon_small
from .owl_art import Owl

STATE = os.path.expanduser(os.environ.get("OWL_AVATAR_CLOCK_STATE", "~/.config/owl-avatar-clock.json"))
FONTS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "assets", "fonts")
SPLIT_S = 30                    # the menu closes by itself after this long untouched
AWAKE_S = 20                    # after a touch or a word, the night's dimming waits this long
CAPTION_S = 5                   # her last words stay this long after she's done
NEVER = -1
SPLIT_H = 214                   # the clock's share of the screen beside the menu
DIGITS = ((255, 198, 222), (201, 143, 171), (143, 95, 120))        # by day, at night awake, at night
QUIET = ((185, 139, 163), (142, 99, 120), (107, 74, 91))
RUNNING = ("listening", "processing", "responding")
TILES = [("alarms", "Alarms"), ("timers", "Timers"), ("music", "Music"), ("stopwatch", "Stopwatch"),
         ("chat", "Chat"), ("nyx", "Nyx")]

_FREDOKA = {}


def fredoka(size, bold=True):
    """The clock's font (assets/fonts, OFL), or the pages' own when it can't be read."""
    key = (size, bold)
    if key not in _FREDOKA:
        try:
            _FREDOKA[key] = pygame.font.Font(
                os.path.join(FONTS, "Fredoka-Medium.ttf" if bold else "Fredoka-Regular.ttf"), size)
        except (OSError, pygame.error):
            _FREDOKA[key] = _font(size, bold)
    return _FREDOKA[key]


def at_minute(now, minute, days=0):
    """The epoch of a minute after midnight, `days` from now's day."""
    t = time.localtime(now)
    return time.mktime((t.tm_year, t.tm_mon, t.tm_mday + days, minute // 60, minute % 60, 0, 0, 0, -1))


class Schedule:
    """When the clock comes on by itself, and when she comes back (`to` may be NEVER: the clock stays)."""

    def __init__(self):
        self.on, self.start, self.to, self.handled = False, 22 * 60, 7 * 60, 0.0

    def changed(self, now):
        self.handled = now                       # only moments still ahead count: no flip under a finger

    @staticmethod
    def _last(minute, now):
        if minute == NEVER:
            return float("-inf")
        t = at_minute(now, minute)
        return t if t <= now else at_minute(now, minute, -1)

    @staticmethod
    def _next(minute, now):
        if minute == NEVER:
            return float("inf")
        t = at_minute(now, minute)
        return t if t > now else at_minute(now, minute, 1)

    def due(self, now):
        """What the latest moment not acted on yet asks for: True the clock, False her, None nothing."""
        clock, nyx = self._last(self.start, now), self._last(self.to, now)
        if not self.on or self.start == self.to or max(clock, nyx) <= self.handled:
            return None
        return clock > nyx

    def next(self, now):
        """The next moment ahead, as (epoch, True for the clock)."""
        clock, nyx = self._next(self.start, now), self._next(self.to, now)
        return (clock, True) if clock <= nyx else (nyx, False)


class ClockMode:
    def __init__(self, clock24=False, path=STATE, log=print):
        self.clock24, self.path, self.log = clock24, path, log
        self.on, self.split, self.touched, self.awake = False, False, 0.0, -1e9
        self.schedule = Schedule()
        self.offer()
        self.hits, self.pic, self.drawn = [], None, None
        self.owl, self.rng = Owl(), random.Random()
        self.next_blink, self.blink_until = 0.0, 0.0
        self.level, self.lines, self.said = 0, (), ("", "")
        self.said_until = 0.0
        self.night_run = False                   # good night was said: the clock when she's done answering
        self._load()

    def offer(self, music=True, chat=True, auto=True):
        """Which of the corner menu's pages there are (music, chat and the automatic times live in it)."""
        self.tiles = [(k, v) for k, v in TILES if (k != "music" or music) and (k != "chat" or chat)]
        self.menu = auto

    # ---- settings
    def _load(self):
        try:
            with open(self.path) as f:
                d = json.load(f)
            s = d.get("auto") or {}
            self.on = bool(d.get("on"))
            q = self.schedule
            q.on, q.handled = bool(s.get("on")), float(s.get("handled") or 0)
            q.start, q.to = int(s.get("start", q.start)) % 1440, int(s.get("to", q.to))
            q.to = NEVER if q.to < 0 else q.to % 1440
        except FileNotFoundError:
            pass
        except (OSError, ValueError, TypeError, AttributeError) as e:
            self.log(f"clock: settings not read ({e})")

    def save(self):
        s = self.schedule
        try:
            os.makedirs(os.path.dirname(self.path), exist_ok=True)
            with open(self.path + ".new", "w") as f:
                json.dump({"on": self.on, "auto": {"on": s.on, "start": s.start, "to": s.to, "handled": s.handled}}, f)
            os.replace(self.path + ".new", self.path)
        except OSError as e:
            self.log(f"clock: settings not saved ({e})")

    # ---- on, off, split
    def set(self, on, now, why=""):
        self.split, self.night_run = False, False
        if on != self.on:
            self.on = on
            self.save()
            self.log(("clock: on" if on else "clock: off, Nyx is back") + (f" ({why})" if why else ""))

    def open_split(self, now):
        self.split, self.touched, self.awake = True, now, now

    def auto(self, step, now):
        """A change on the Automatic clock page: ("on",), ("start", +-minutes), ("to", +-minutes) or ("never",)."""
        s = self.schedule
        if step[0] == "on":
            s.on = not s.on
        elif step[0] == "never":
            s.to = 7 * 60 if s.to == NEVER else NEVER
        elif step[0] == "start":
            s.start = (s.start + step[1]) % 1440
        elif s.to != NEVER:
            s.to = (s.to + step[1]) % 1440
        s.changed(now)
        self.save()

    def auto_text(self, now):
        s = self.schedule
        if not s.on:
            return "Off: it comes on when you ask."
        if s.start == s.to:
            return "Both times are the same, so nothing happens."
        at, clock = s.next(now)
        when = say_minute(time.localtime(at).tm_hour * 60 + time.localtime(at).tm_min, self.clock24)
        return f"Next: {'the clock' if clock else 'Nyx'} at {when}"

    # ---- each frame
    def tick(self, now, night=False, state=None, heard="", reply="", busy=False, lines=()):
        """`busy`: someone is using the screen, she's talking or something rings, so the automatic times wait.
        `lines`: what the quiet lines say."""
        if state in RUNNING:
            self.split = False
            self.awake = now
            self.said, self.said_until = (heard or "", reply or ""), now + CAPTION_S
        elif now > self.said_until:
            self.said = ("", "")
        if self.night_run and state not in RUNNING and now > self.said_until - CAPTION_S + 1:
            self.set(True, now, "good night")
        if self.split and now - self.touched > SPLIT_S:
            self.split = False
        if not busy and not self.split and now - self.awake > AWAKE_S:
            due = self.schedule.due(now)
            if due is not None:
                self.schedule.changed(now)
                if due != self.on:
                    self.set(due, now, "automatic")
                else:
                    self.save()
        self.level = 0 if not night else 1 if self.split or busy or now - self.awake < AWAKE_S else 2
        self.lines = tuple(x for x in lines if x)
        if self.level == 2:
            self.blink_until = 0.0
        elif now >= self.next_blink:
            if self.next_blink:
                self.blink_until = now + 0.15
            self.next_blink = now + 5 + self.rng.random() * 9

    def key(self, now):
        return (self.on, self.split, self.level, self.lines, self.said, int(now // 60), now < self.blink_until,
                self.schedule.on, self.schedule.start, self.schedule.to)

    # ---- the picture
    def time_text(self, now):
        t = time.localtime(now)
        if self.clock24:
            return time.strftime("%H:%M", t), ""
        return f"{t.tm_hour % 12 or 12}:{t.tm_min:02d}", "AM" if t.tm_hour < 12 else "PM"

    def _digits(self, surf, text, center, width, tall):
        """The time, each digit in a slot of its own width so it stands still when a narrow 1 comes or goes."""
        def measure(size):
            f = fredoka(size)
            return max(f.size(d)[0] for d in "0123456789"), round(f.size(":")[0] * 1.1)
        slot, colon = measure(200)
        size = int(min(200 * width / (4 * slot + colon), tall * 200 / 140))
        slot, colon = measure(size)
        f = fredoka(size)
        cells = [colon if ch == ":" else slot for ch in text]
        x = center[0] - sum(cells) / 2
        for ch, w in zip(text, cells):
            img = f.render(ch, True, DIGITS[self.level])
            surf.blit(img, img.get_rect(center=(round(x + w / 2), center[1])))
            x += w
        return size

    def _line(self, surf, text, size, color, center, width, bold=False):
        img = fredoka(size, bold).render(text, True, color)
        if img.get_width() > width:
            img = pygame.transform.smoothscale(img, (width, round(img.get_height() * width / img.get_width())))
        surf.blit(img, img.get_rect(center=center))

    @staticmethod
    def _wrap(text, font, width):
        out, cur = [], ""
        for word in text.split():
            t = (cur + " " + word).strip()
            if cur and font.size(t)[0] > width:
                out.append(cur)
                cur = word
            else:
                cur = t
        return out + [cur] if cur else out

    def draw(self, surf, now):
        """Painted when something on it changed, and only laid down again in between (under the listening border)."""
        key = (self.key(now), surf.get_size())
        if self.pic is None or self.pic.get_size() != surf.get_size():
            self.pic, self.drawn = pygame.Surface(surf.get_size()).convert(), None
        if key != self.drawn:
            self._paint(self.pic, now)
            self.drawn = key
        surf.blit(self.pic, (0, 0))

    def _paint(self, surf, now):
        W, H = surf.get_size()
        self.hits = []
        surf.fill((0, 0, 0))
        text, half = self.time_text(now)
        asleep, blink = self.level == 2, now < self.blink_until
        if self.split:
            self._digits(surf, text, (W // 2, 92), W - 70, 128)
            line = " · ".join(([half] if half else []) + list(self.lines[:1] + self.lines[1:][-1:]))
            self._line(surf, line, 22, QUIET[self.level], (W // 2, 184), W - 40)
            self.hits.append((pygame.Rect(0, 0, W, SPLIT_H), "face"))
            self._menu(surf, W, H)
            return
        self._digits(surf, text, (W // 2, 176), W - 56, 230)
        heard, reply = self.said
        if heard or reply:
            self._caption(surf, heard, reply, pygame.Rect(28, 270, W - 56, 170))
        else:
            first = " · ".join(([half] if half else []) + list(self.lines[:1]))
            y = 302
            for i, line in enumerate((first,) + self.lines[1:4]):
                self._line(surf, line, 30 if i == 0 else 26, QUIET[self.level], (W // 2, y), W - 40)
                y += 40
        self.owl.draw(surf, W + 4, H - 14, 0.92, QUIET[self.level], asleep, blink)
        self.hits.append((surf.get_rect(), "open"))

    def _caption(self, surf, heard, reply, box):
        """What you said, quieter, over what she says; a long answer shows its latest lines."""
        rows = [(line, 22, QUIET[self.level]) for line in self._wrap(heard, fredoka(22, False), box.w)[-2:]]
        room = (box.h - 28 * len(rows)) // 32
        said = self._wrap(reply, fredoka(26, False), box.w)
        rows += [(line, 26, DIGITS[self.level]) for line in (said[-room:] if room > 0 else [])]
        y = box.top + 14
        for line, size, color in rows:
            self._line(surf, line, size, color, (box.centerx, y), box.w)
            y += 28 if size == 22 else 32

    def _menu(self, surf, W, H):
        gap, left = 10, 14
        rows = (len(self.tiles) + 1) // 2
        strip = 54 if self.menu else 0
        h = (H - SPLIT_H - 14 - strip - gap * rows) // rows
        w = (W - 2 * left - gap) // 2
        for i, (key, label) in enumerate(self.tiles):
            r = pygame.Rect(left + (i % 2) * (w + gap), SPLIT_H + (i // 2) * (h + gap), w, h)
            pygame.draw.rect(surf, skin.TILE, r, border_radius=22)
            pygame.draw.rect(surf, skin.EDGE, r, 2, border_radius=22)
            c = (r.left + 46, r.centery)
            shade = tuple(round(v * 0.72) for v in COLOURS[key])
            pygame.draw.circle(surf, shade, c, 28)
            ICONS[key](surf, c[0], c[1], 14, (255, 255, 255), 3)
            room = r.right - 12 - (c[0] + 40)
            img = fredoka(25).render(label, True, skin.INK)
            if img.get_width() > room:
                img = pygame.transform.smoothscale(img, (room, round(img.get_height() * room / img.get_width())))
            surf.blit(img, img.get_rect(midleft=(c[0] + 40, r.centery)))
            self.hits.append((r, ("tile", key)))
        if self.menu:
            r = pygame.Rect(left, H - 14 - strip, W - 2 * left, strip)
            pygame.draw.rect(surf, skin.PALE, r, border_radius=strip // 2)
            clock_icon_small(surf, r.left + 32, r.centery, skin.INK)
            s = self.schedule
            now = f"{say_minute(s.start, self.clock24)} to {'never' if s.to == NEVER else say_minute(s.to, self.clock24)}"
            self._line(surf, "Automatic clock: " + (now if s.on else "off"), 21, skin.INK, (r.centerx + 16, r.centery),
                       r.w - 76, True)
            self.hits.append((r, ("tile", "auto")))

    # ---- taps
    def tap(self, pos, now):
        """A press on the clock: opens or closes the split by itself, or returns the tile pressed ("alarms", ...)."""
        self.touched = self.awake = now
        for rect, action in self.hits:
            if rect.collidepoint(pos):
                if action == "open":
                    self.open_split(now)
                elif action == "face":
                    self.split = False
                else:
                    return action[1]
                return None
        return None
