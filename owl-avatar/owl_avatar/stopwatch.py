"""The clock screen's Stopwatch tab (clock_screen.py): a big running time in tenths, Start/Stop, Lap/Reset, and the
laps, newest first. It is this screen's own (kept in memory: an avatar restart resets it) and keeps running when the
screen closes; the corner button then shows it instead of the next alarm.
"""
import pygame

from .alarms import INK, PALE, PINK, SOFT, _pill, _text
from .fx import _font

WHITE = (255, 255, 255)


def fmt_sw(secs, tenths=True):
    """0:07.3, 12:04.9, 1:02:03.4 (without tenths: 0:07, 1:02:03)."""
    secs = max(0.0, secs)
    whole = int(secs)
    h, m, s = whole // 3600, whole // 60 % 60, whole % 60
    out = f"{h}:{m:02d}:{s:02d}" if h else f"{m}:{s:02d}"
    return out + f".{int((secs - whole) * 10)}" if tenths else out


class Stopwatch:
    def __init__(self):
        self.running, self.since, self.acc, self.laps = False, 0.0, 0.0, []   # laps: totals at each Lap

    def elapsed(self, now):
        return self.acc + (now - self.since if self.running else 0.0)

    def start(self, now):
        if not self.running:
            self.running, self.since = True, now

    def stop(self, now):
        if self.running:
            self.acc, self.running = self.elapsed(now), False

    def lap(self, now):
        if self.running:
            self.laps.append(self.elapsed(now))

    def reset(self):
        self.running, self.acc, self.laps = False, 0.0, []


class StopwatchTab:
    title = "Stopwatch"

    def __init__(self, watch=None):
        self.watch = watch or Stopwatch()

    def reset(self):
        pass

    def key(self, now):
        w = self.watch
        return (w.running, int(w.elapsed(now) * 10), len(w.laps))

    def busy(self, now):
        return self.watch.running                            # tenths: draw often while it runs

    def keep_open(self, now):
        return self.watch.running                            # someone may be watching it: don't close on idle

    def draw(self, surf, card, top, now, hit):
        w = self.watch
        x = card.left + 28
        t = w.elapsed(now)
        size = 68 if t < 3600 else 56
        _text(surf, fmt_sw(t), size, INK, center=(card.centerx, top + 74))
        bw = (card.width - 56 - 16) // 2
        go = pygame.Rect(x, top + 132, bw, 60)
        other = pygame.Rect(go.right + 16, go.top, bw, 60)
        _pill(surf, go, "Stop" if w.running else ("Resume" if t else "Start"), PINK, WHITE, 26)
        hit(go, "stop" if w.running else "start")
        if w.running:
            _pill(surf, other, "Lap", PALE, INK, 26)
            hit(other, "lap")
        else:
            _pill(surf, other, "Reset", PALE, INK, 26, dim=not t)
            if t:
                hit(other, "reset")
        y, row = top + 214, 30
        fit = max(0, (card.bottom - 84 - y) // row)
        laps = list(enumerate(w.laps, 1))[::-1]
        if laps and w.running:                               # the lap under way, on top
            laps = [(len(w.laps) + 1, t)] + laps
        for i, (n, total) in enumerate(laps[:fit]):
            ry = y + i * row
            split = total - (w.laps[n - 2] if n >= 2 else 0.0)
            ink = PINK if w.running and i == 0 else INK
            _text(surf, f"Lap {n}", 18, ink, left=(x, ry + 15), bold=False)
            st = fmt_sw(split)
            _text(surf, st, 20, ink, left=(card.centerx - _font(20).size(st)[0] // 2 + 10, ry + 15))
            tt = fmt_sw(total)
            _text(surf, tt, 18, SOFT, left=(card.right - 28 - _font(18, False).size(tt)[0], ry + 15), bold=False)
            pygame.draw.line(surf, PALE, (x, ry + row), (card.right - 28, ry + row), 1)
        if not laps:
            _text(surf, "Lap marks the time without stopping." if w.running else
                  "Keeps running when you close this.", 16, SOFT, center=(card.centerx, y + 20), bold=False)
        done = pygame.Rect(x, card.bottom - 72, card.width - 56, 56)
        _pill(surf, done, "Done", PALE, INK, 24)
        hit(done, "close")

    def tap(self, action, now):
        w = self.watch
        if action == "close":
            return "close"
        if action == "start":
            w.start(now)
        elif action == "stop":
            w.stop(now)
        elif action == "lap":
            w.lap(now)
        elif action == "reset":
            w.reset()
        return None
