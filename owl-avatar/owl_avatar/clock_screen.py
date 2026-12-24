"""The clock screen: the corner button, the screen it opens with tabs across the top (Alarms, Timers, Stopwatch), and
the big Stop card while an alarm rings. Drawn over her; it gets taps first. Not on the ribbon.

The button (bottom left) shows the running stopwatch, else the next alarm's time, and opens the screen on the tab it
was last on. A tap on a countdown card (timers.py) opens it on Timers. Beside the card, or Done, closes it; so does
45 s without a tap (not while the stopwatch runs on its tab). While the alarm block plays, the Stop card covers
everything. For an alarm it has Snooze and Stop, and a tap anywhere but on Stop snoozes (as does "Hey Nyx"; "stop" or
"I'm up" ends it, and so does the Voice PE's button). When a voice timer ran out and the engine plays the alarm block
for it (owl-node's timer_alarm), the card says "Time's up!" and the timer's name, and a tap anywhere stops it.

The tabs: alarms.py (AlarmsTab), timer_panel.py (TimersTab), stopwatch.py (StopwatchTab). Each draws below the tab
bar, registers its buttons through hit(rect, action), and gets those actions back in tap(action, now).
"""
import math, time

import pygame

from .fx import _font
from .alarms import CARD, INK, PALE, PINK, SHADE, SNOOZE_MIN, SOFT, AlarmsTab, _clock_icon, _rrect, _text
from .skin import RIM
from .stopwatch import StopwatchTab, fmt_sw
from .timer_panel import TimersTab

IDLE_S = 45
TABS = ("alarms", "timers", "stopwatch")
WHITE = (255, 255, 255)


def _stopwatch_icon(surf, cx, cy, r, color, width=2):
    pygame.draw.circle(surf, CARD, (int(cx), int(cy)), int(r))
    pygame.draw.circle(surf, color, (int(cx), int(cy)), int(r), width)
    pygame.draw.line(surf, color, (cx - r * 0.3, cy - r * 1.3), (cx + r * 0.3, cy - r * 1.3), width + 1)
    pygame.draw.line(surf, color, (cx, cy - r * 1.3), (cx, cy - r), width)
    pygame.draw.line(surf, color, (cx, cy), (cx + r * 0.45, cy - r * 0.45), width)


class ClockScreen:
    def __init__(self, book, control, clock24=False, get_timers=None):
        self.book = book
        self.timers = []                                     # the engine's voice timers, set by the app each frame
        self.tabs = {"alarms": AlarmsTab(book, clock24), "stopwatch": StopwatchTab(),
                     "timers": TimersTab(control, get_timers or (lambda: self.timers))}
        self.tab, self.open, self.opened_at = "alarms", False, 0.0
        self.corner = True                                   # the corner button (not over the alarm clock)
        self.timer_ring = False                              # this ringing is (or was) a voice timer's
        self.hits = []                                       # (rect, action) for the last frame drawn
        self.timer = None                 # the finished voice timer the alarm block rings for ("" = unnamed), or None

    @property
    def watch(self):
        return self.tabs["stopwatch"].watch

    def show(self, tab, now):
        if tab != self.tab:
            self.tabs[self.tab].reset()
        self.tab, self.open, self.opened_at = tab, True, now

    def close(self):
        self.open = False
        for t in self.tabs.values():
            t.reset()

    def _button_label(self, now):
        if self.watch.running:
            return "watch", fmt_sw(self.watch.elapsed(now), tenths=False)
        a = self.book.next()
        return "alarm", (self.tabs["alarms"].fmt(a["at"]) if a else None)

    def key(self, now):
        alarms, ringing, ok = self.book.snapshot()
        return (self.open, self.tab, self.corner, ringing, self.snoozable(), self.timer, self._button_label(now),
                self.tabs[self.tab].key(now) if self.open else None, int(now * 2) if ringing else 0)

    def ringing(self):
        return self.book.snapshot()[1]

    def snoozable(self):
        """An alarm rings (not a voice timer, nor a sound someone plays)."""
        return self.timer is None and not self.timer_ring and self.book.ringing_alarm()

    def busy(self, now=None):
        now = time.time() if now is None else now
        return self.ringing() or (self.open and self.tabs[self.tab].busy(now))

    def tick(self, now):
        self.timer_ring = self.ringing() and (self.timer_ring or self.timer is not None)
        if self.open and now - self.opened_at > IDLE_S and not self.tabs[self.tab].keep_open(now):
            self.close()

    # ---- drawing
    def draw(self, surf, now, night=False):
        self.hits = []
        W, H = surf.get_size()
        if self.corner:
            self._button(surf, H, now, night)
        if self.ringing():
            self._ringing(surf, now, W, H)
        elif self.open:
            self._screen(surf, now, W, H)

    def _button(self, surf, H, now, night):
        r, cx, cy = 26, 40, H - 40
        kind, label = self._button_label(now)
        tw = _font(20).size(label)[0] + 18 if label else 0
        rect = pygame.Rect(cx - r, cy - r, 2 * r + tw, 2 * r)
        a = 170 if night else 225
        ink = INK if not night else SOFT
        _rrect(surf, CARD, rect, r, a)
        _rrect(surf, PINK if label or self.open else RIM, rect, r, a, width=2)
        if kind == "watch":
            _stopwatch_icon(surf, cx, cy + 3, 10, PINK, 2)
        else:
            _clock_icon(surf, cx, cy + 1, 12, ink, 2)
        if label:
            _text(surf, label, 20, ink, left=(cx + r - 4, cy))
        self.hits.append((rect.inflate(16, 16), "button"))

    def _shade(self, surf, W, H):
        s = pygame.Surface((W, H), pygame.SRCALPHA)
        s.fill((*tuple(SHADE)[:3], 176))
        surf.blit(s, (0, 0))

    def _screen(self, surf, now, W, H):
        self._shade(surf, W, H)
        card = pygame.Rect(24, 50, W - 48, H - 130)
        pygame.draw.rect(surf, CARD, card, border_radius=24)
        self.hits.append((card, "inside"))
        self.hits.append((surf.get_rect(), "close"))         # beside the card: closes it (checked last)
        bar = pygame.Rect(card.left + 14, card.top + 14, card.width - 28, 48)
        pygame.draw.rect(surf, PALE, bar, border_radius=24)
        tw = bar.width // len(TABS)
        for i, name in enumerate(TABS):
            seg = pygame.Rect(bar.left + i * tw, bar.top, tw, bar.height)
            on = name == self.tab
            if on:
                pygame.draw.rect(surf, PINK, seg.inflate(-6, -6), border_radius=21)
            _text(surf, self.tabs[name].title, 20, WHITE if on else INK, center=seg.center)
            self.hits.insert(0, (seg, ("tab", name)))
        tab = self.tabs[self.tab]
        tab.draw(surf, card, card.top + 76, now, lambda rect, action: self.hits.insert(0, (rect, (tab, action))))

    def _ringing(self, surf, now, W, H):
        self._shade(surf, W, H)
        snooze = self.snoozable()
        card = pygame.Rect(40, 110 if snooze else 130, W - 80, 440 if snooze else 360)
        pygame.draw.rect(surf, CARD, card, border_radius=28)
        pulse = 0.5 + 0.5 * math.sin(now * math.pi * 2 * 1.2)
        pygame.draw.rect(surf, PINK, card, 3 + int(4 * pulse), border_radius=28)
        _clock_icon(surf, card.centerx, card.top + 85, 38, PINK, 5)
        if self.timer is not None:                          # a voice timer ran out: the engine plays the alarm for it
            _text(surf, "Time's up!", 52, INK, center=(card.centerx, card.top + 185))
            name = self.timer.strip()
            _text(surf, (name[:1].upper() + name[1:])[:24] if name else "Timer", 24, SOFT,
                  center=(card.centerx, card.top + 232), bold=False)
        else:
            fmt = self.tabs["alarms"].fmt
            _text(surf, fmt(now), 56, INK, center=(card.centerx, card.top + 185))
            _text(surf, "Alarm", 24, SOFT, center=(card.centerx, card.top + 232), bold=False)
        stop = pygame.Rect(0, 0, card.width - 90, 70)
        stop.midtop = (card.centerx, card.top + 265)
        pygame.draw.rect(surf, PINK, stop, border_radius=35)
        _text(surf, f"Snooze {SNOOZE_MIN} min" if snooze else "Stop", 30 if snooze else 34, WHITE, center=stop.center)
        self.hits = [(surf.get_rect(), "snooze" if snooze else "stop")]      # anywhere
        if snooze:
            end = stop.move(0, 84)
            pygame.draw.rect(surf, PALE, end, border_radius=35)
            _text(surf, "Stop", 30, INK, center=end.center)
            self.hits.insert(0, (end, "end"))

    # ---- taps
    def tap(self, pos, now):
        """A tap at pos: True if it was ours (then it's not a tap on her)."""
        for rect, action in self.hits:
            if not rect.collidepoint(pos):
                continue
            self.opened_at = now
            if action == "stop":
                self.book.hush()
            elif action == "snooze":
                self.book.snooze()
            elif action == "end":
                self.book.end()
            elif action == "button":
                if self.open:
                    self.close()
                else:
                    self.show(self.tab, now)
            elif action == "close":
                self.close()
            elif action == "inside":
                pass
            elif action[0] == "tab":
                self.show(action[1], now)
            elif action[0] in self.tabs.values():
                if action[0].tap(action[1], now) == "close":
                    self.close()
            return True
        return False

