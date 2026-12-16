"""The voice timers' countdown, at the bottom of the screen, over her body (her face stays clear).

The engine's voice status carries `timers` (owl-node voice.py): id, name, total_s, remaining_s, ends_at (epoch
seconds; the engine runs on this same machine, so the clocks agree), active (False = paused) and ringing (it ran out
and the alarm sounds). Each timer gets a card: a ring that empties as time runs out, its name, and the time left.
A finished one becomes a big flashing "Time's up!" card until the alarm is silenced (the wake word or a tap) and the
engine drops it. A tap on a counting card (or on "+ 2 more") opens the timer panel (timer_panel.py: pause, +1 min,
cancel). When the engine plays the hub's alarm music for it (owl-node's timer_alarm), alarms.py's Stop card
takes over and says "Time's up!" (app.py leaves the ringing timer out of these cards then). Drawn in code with pygame, like fx.py; the surface is redrawn only when what it shows changes
(once a second while counting, a few times a second while ringing).
"""
import math

import pygame

from .fx import PINK, ROSE, WHITE, _font

MAX_CARDS = 3
CARD_H, DONE_H, GAP, MARGIN = 62, 112, 8, 14
INK = (24, 30, 44)
FAINT = (88, 90, 112)                                  # the empty part of a ring
DIM = (185, 180, 196)                                  # a paused timer's ring and time


def remaining(t, now):
    """Seconds left on a timer, as of now (a paused one stands still)."""
    if t.get("ringing"):
        return 0
    if t.get("active", True) and t.get("ends_at"):
        return max(0, math.ceil(t["ends_at"] - now - 0.05))
    return max(0, int(t.get("remaining_s") or 0))


def fmt_left(secs):
    """4:05, 12:00, 1:02:03."""
    secs = max(0, int(secs))
    h, m, s = secs // 3600, secs // 60 % 60, secs % 60
    return f"{h}:{m:02d}:{s:02d}" if h else f"{m}:{s:02d}"


def title(t):
    name = (t.get("name") or "").strip()
    return name[:1].upper() + name[1:] if name else "Timer"


def order(timers, now):
    """Ringing first, then the soonest."""
    return sorted(timers or [], key=lambda t: (not t.get("ringing"), remaining(t, now)))


def _ring(dst, center, r, frac, color, width=6):
    """A ring: a faint full circle, then the part still left, clockwise from the top."""
    pygame.draw.circle(dst, FAINT, center, r, width)
    if frac <= 0:
        return
    if frac >= 0.999:
        pygame.draw.circle(dst, color, center, r, width)
        return
    n = max(2, int(64 * frac))
    pts = []
    for i in range(n + 1):
        a = -math.pi / 2 + 2 * math.pi * frac * i / n
        pts.append((center[0] + r * math.cos(a), center[1] + r * math.sin(a)))
    pygame.draw.lines(dst, color, False, pts, width)
    for p in (pts[0], pts[-1]):                       # round ends
        pygame.draw.circle(dst, color, (round(p[0]), round(p[1])), width // 2)


def _bell(dst, cx, cy, h, color):
    """A little bell, drawn in code."""
    w = h * 0.9
    pygame.draw.circle(dst, color, (cx, cy - h * 0.42), h * 0.08)
    body = [(cx - w * 0.12, cy - h * 0.36), (cx + w * 0.12, cy - h * 0.36), (cx + w * 0.32, cy + h * 0.1),
            (cx + w * 0.5, cy + h * 0.28), (cx - w * 0.5, cy + h * 0.28), (cx - w * 0.32, cy + h * 0.1)]
    pygame.draw.polygon(dst, color, body)
    pygame.draw.circle(dst, color, (cx, cy - h * 0.18), w * 0.28)
    pygame.draw.circle(dst, color, (cx, cy + h * 0.36), h * 0.1)


class TimerCards:
    """surface(now, timers) -> (a full-screen transparent overlay, or None when there are no timers). The same
    surface object comes back while nothing on it changed, so the app can tell when to redraw."""

    def __init__(self, size=(480, 640), bottom=MARGIN):
        self.size, self.bottom = size, bottom             # bottom: room kept free below the cards (the alarm button)
        self.key, self.surf = None, None
        self.rects = []                                   # (rect, timer id or None, ringing) for the cards shown

    def hit(self, pos):
        """The card at pos, as (timer id or None for "+ N more", ringing), or None."""
        if self.surf is None:
            return None
        for rect, tid, ringing in self.rects:
            if rect.collidepoint(pos):
                return tid, ringing
        return None

    @staticmethod
    def ringing(timers):
        return any(t.get("ringing") for t in timers or [])

    def surface(self, now, timers):
        if not timers:
            self.key, self.surf, self.rects = None, None, []
            return None
        ts = order(timers, now)
        flash = int(now * 2.5) % 2 if self.ringing(ts) else 0
        shown = ts[:MAX_CARDS]
        key = (tuple((t.get("id"), title(t), remaining(t, now), bool(t.get("active", True)), bool(t.get("ringing")),
                      int(t.get("total_s") or 0)) for t in shown), len(ts), flash)
        if key == self.key:
            return self.surf
        W, H = self.size
        s = pygame.Surface((W, H), pygame.SRCALPHA)
        rects = []
        y = H - self.bottom
        more = len(ts) - len(shown)
        if more:
            f = _font(18)
            txt = f.render(f"+ {more} more", True, WHITE)
            y -= txt.get_height() + 4
            pad = pygame.Rect(0, 0, txt.get_width() + 20, txt.get_height() + 4)
            pad.midtop = (W // 2, y - 2)
            pygame.draw.rect(s, (*INK, 190), pad, border_radius=12)
            s.blit(txt, (pad.x + 10, pad.y + 2))
            rects.append((pad.inflate(40, 16), None, False))
            y -= GAP
        for t in reversed(shown):                     # the first one ends up on top
            h = DONE_H if t.get("ringing") else CARD_H
            y -= h
            rect = pygame.Rect(MARGIN, y, W - 2 * MARGIN, h)
            if t.get("ringing"):
                self._done_card(s, rect, t, flash)
            else:
                self._card(s, rect, t, now)
            rects.append((rect, t.get("id"), bool(t.get("ringing"))))
            y -= GAP
        self.key, self.surf, self.rects = key, s, rects
        return s

    def _card(self, s, rect, t, now):
        active = bool(t.get("active", True))
        left = remaining(t, now)
        total = max(int(t.get("total_s") or 0), left, 1)
        pygame.draw.rect(s, (*INK, 205), rect, border_radius=18)
        pygame.draw.rect(s, (*PINK, 230), rect, 2, border_radius=18)
        r = rect.h // 2 - 11
        c = (rect.x + 14 + r, rect.centery)
        _ring(s, c, r, left / total, PINK if active else DIM)
        if not active:                                # pause bars in the ring
            for dx in (-6, 4):
                pygame.draw.rect(s, WHITE, (c[0] + dx, c[1] - 8, 4, 16), border_radius=2)
        x = c[0] + r + 14
        name = _font(20).render(title(t), True, WHITE)
        clock = _font(38).render(fmt_left(left), True, WHITE if active else DIM)
        room = rect.right - 16 - clock.get_width() - 10 - x
        if name.get_width() > room:
            name = name.subsurface((0, 0, max(1, room), name.get_height()))
        s.blit(name, (x, rect.centery - name.get_height() // 2 - 9))
        p = _font(15).render("paused · tap for options" if not active else "tap for options", True,
                             PINK if not active else DIM)
        if p.get_width() > room:
            p = p.subsurface((0, 0, max(1, room), p.get_height()))
        s.blit(p, (x, rect.centery + 4))
        s.blit(clock, (rect.right - 16 - clock.get_width(), rect.centery - clock.get_height() // 2))

    def _done_card(self, s, rect, t, flash):
        bg, ink = (ROSE, WHITE) if flash else (WHITE, ROSE)
        pygame.draw.rect(s, (*bg, 245), rect, border_radius=24)
        pygame.draw.rect(s, (*PINK, 255), rect, 3, border_radius=24)
        bh = rect.h - 40
        _bell(s, rect.x + 22 + bh // 2, rect.centery, bh, ink)
        x = rect.x + 44 + bh
        big = _font(42).render("Time's up!", True, ink)
        sub = _font(19).render(f"{title(t)} · tap to stop", True, ink)
        top = rect.centery - (big.get_height() + sub.get_height()) // 2
        s.blit(big, (x, top))
        s.blit(sub, (x, top + big.get_height()))


def frame_interval(timers):
    """How often the app must look again while timers show: the flash while ringing, else the next second."""
    if not timers:
        return None
    return 0.1 if TimerCards.ringing(timers) else 0.25


def demo(now):
    """Timers for --demo and --shots."""
    return [{"id": "a", "name": "pasta", "total_s": 600, "ends_at": now + 263.4, "active": True, "ringing": False},
            {"id": "b", "name": "", "total_s": 3900, "remaining_s": 3725, "ends_at": None, "active": False,
             "ringing": False}]

