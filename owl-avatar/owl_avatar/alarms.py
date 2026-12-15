"""Her alarms on the screen: this Nyx's own list (hermes-timers on WiseOwl, the jobs that ring here through the Owl
hub's Sound player block), a corner button, the alarm screen, and a big Stop card while one rings. Not on the ribbon.

  OWL_AVATAR_TIMERS       hermes-timers' address (default http://192.168.1.212:8654)
  OWL_AVATAR_ALARM_BLOCK  the hub's alarm Sound player block (default alarm1)

The button (bottom left) shows the next alarm's time and opens the alarm screen: each alarm with an x to cancel it,
"+ Add" opens a time picker (hour, minutes, AM/PM; Set or Back). While the alarm block plays, a Stop card covers the
screen: a tap anywhere stops it (as do the Voice PE's button and "Hey Nyx, stop"). When a voice timer ran out and the
engine plays the alarm block for it (owl-node's timer_alarm), the card says "Time's up!" and the timer's name instead.
"""
import datetime, json, math, threading, time, urllib.request

import pygame

from .fx import _font

POLL_S, RING_POLL_S, IDLE_S = 10, 1, 45
INK, SOFT, CARD, PINK, PALE, SHADE = (58, 49, 80), (138, 127, 153), (255, 244, 250), (224, 122, 176), (237, 230, 242), (20, 16, 32)


class AlarmBook(threading.Thread):
    """hermes-timers' alarms that ring here, and whether the hub's alarm block is playing; both polled."""

    def __init__(self, timers, engine, block="alarm1", log=print):
        super().__init__(daemon=True, name="alarms")
        self.timers, self.engine, self.block, self.log = timers.rstrip("/"), engine, block, log
        self.lock = threading.Lock()
        self.alarms, self.ringing, self.ok = [], False, None
        self._stop = threading.Event()
        self._wake = threading.Event()
        self._last_list = 0.0

    # ---- HTTP
    def _call(self, url, method="GET", body=None, timeout=5):
        req = urllib.request.Request(url, method=method, data=None if body is None else json.dumps(body).encode(),
                                     headers={"Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=timeout) as r:
            raw = r.read()
        return json.loads(raw) if raw else {}

    def _list(self):
        jobs = self._call(self.timers + "/api/jobs").get("jobs", [])
        out = []
        for j in jobs:
            if j.get("action_type") != "alarm" or not j.get("enabled") or not j.get("next_run"):
                continue
            try:
                at = datetime.datetime.fromisoformat(j["next_run"]).timestamp()
            except ValueError:
                continue
            out.append({"id": j["id"], "at": at, "kind": j.get("kind"), "schedule": j.get("schedule", "")})
        out.sort(key=lambda a: a["at"])
        with self.lock:
            changed = self.ok is not True or [a["id"] for a in out] != [a["id"] for a in self.alarms]
            self.alarms, self.ok = out, True
        if changed:
            self.log(f"alarms: {len(out)} set" + (f", next {time.strftime('%a %H:%M', time.localtime(out[0]['at']))}" if out else ""))

    def _ring_state(self):
        playing = self._call(f"http://{self.engine}/api/dsp/sounds", timeout=3).get("playing") or {}
        with self.lock:
            was, self.ringing = self.ringing, self.block in playing
        if self.ringing != was:
            self.log("alarm: ringing" if self.ringing else "alarm: stopped")
            self._last_list = 0                               # it fired: the list changed

    def run(self):
        while not self._stop.is_set():
            now = time.time()
            try:
                self._ring_state()
            except (OSError, ValueError):
                pass
            if now - self._last_list > POLL_S:
                self._last_list = now
                try:
                    self._list()
                except (OSError, ValueError) as e:
                    if self.ok is not False:
                        self.log(f"alarms: hermes-timers unreachable ({e})")
                    with self.lock:
                        self.ok = False
            self._wake.wait(RING_POLL_S)
            self._wake.clear()

    def stop(self):
        self._stop.set()
        self._wake.set()

    def snapshot(self):
        with self.lock:
            return list(self.alarms), self.ringing, self.ok

    # ---- changes (from the UI, each in its own thread so drawing never waits)
    def _later(self, what, fn):
        def go():
            try:
                fn()
                self.log(f"alarms: {what}")
            except (OSError, ValueError) as e:
                self.log(f"alarms: couldn't {what}: {e}")
            self._last_list = 0
            self._wake.set()
        threading.Thread(target=go, daemon=True).start()

    def add(self, hour, minute):
        h12, ap = (hour % 12) or 12, "am" if hour < 12 else "pm"
        sched = f"{h12}:{minute:02d}{ap}"
        self._later(f"set one for {sched}", lambda: self._call(self.timers + "/api/jobs", "POST", {
            "name": "Alarm", "schedule": sched, "action_type": "alarm", "action_arg": ""}))

    def remove(self, job_id):
        self._later(f"cancelled {job_id}", lambda: self._call(f"{self.timers}/api/jobs/{job_id}", "DELETE"))

    def hush(self):
        with self.lock:
            self.ringing = False
        self._later("stopped the ringing", lambda: self._call(f"http://{self.engine}/api/dsp/controls/set", "POST", {
            "key": f"{self.block}.stop", "source": "owl-avatar"}))


def _clock_icon(surf, cx, cy, r, color, width=3):
    """A little alarm clock: a face, two hands, two bells and feet."""
    for side in (-1, 1):
        bx, by = cx + side * r * 0.72, cy - r * 0.78
        pygame.draw.circle(surf, color, (int(bx), int(by)), max(2, int(r * 0.32)))
        pygame.draw.line(surf, color, (cx + side * r * 0.55, cy + r * 0.7), (cx + side * r * 0.85, cy + r * 1.05), width)
    pygame.draw.circle(surf, CARD, (int(cx), int(cy)), int(r))
    pygame.draw.circle(surf, color, (int(cx), int(cy)), int(r), width)
    pygame.draw.line(surf, color, (cx, cy), (cx, cy - r * 0.6), width)
    pygame.draw.line(surf, color, (cx, cy), (cx + r * 0.45, cy + r * 0.1), width)


def _rrect(surf, color, rect, radius, alpha=255, width=0):
    if alpha >= 255:
        pygame.draw.rect(surf, color, rect, width, border_radius=int(radius))
        return
    s = pygame.Surface(rect.size, pygame.SRCALPHA)
    pygame.draw.rect(s, (*color, alpha), s.get_rect(), width, border_radius=int(radius))
    surf.blit(s, rect.topleft)


def _text(surf, t, size, color, center=None, left=None, bold=True):
    img = _font(size, bold).render(t, True, color)
    r = img.get_rect()
    if center:
        r.center = center
    else:
        r.midleft = left
    surf.blit(img, r)
    return r


class AlarmScreen:
    """The button, the alarm screen and the picker, and the ringing card, drawn over her; it gets taps first."""

    def __init__(self, book, clock24=False):
        self.book, self.clock24 = book, clock24
        self.open, self.picking, self.opened_at = False, False, 0.0
        self.hour, self.minute = 7, 0
        self.hits = []                                        # (rect, action) for the last frame drawn
        self.timer = None                 # the finished voice timer the alarm block rings for ("" = unnamed), or None

    def _fmt(self, at):
        t = time.localtime(at)
        if self.clock24:
            return time.strftime("%H:%M", t)
        return f"{(t.tm_hour % 12) or 12}:{t.tm_min:02d} {'AM' if t.tm_hour < 12 else 'PM'}"

    @staticmethod
    def _day(at):
        d, today = datetime.date.fromtimestamp(at), datetime.date.today()
        if d == today:
            return "Today"
        if d == today + datetime.timedelta(days=1):
            return "Tomorrow"
        return d.strftime("%a %b %-d")

    def key(self, now):
        alarms, ringing, ok = self.book.snapshot()
        return (self.open, self.picking, self.hour, self.minute, ringing, ok, self.timer,
                tuple((a["id"], a["at"]) for a in alarms), int(now // 60) if self.open else 0)

    def busy(self):
        return self.book.snapshot()[1]

    def ringing(self):
        return self.book.snapshot()[1]

    def tick(self, now):
        if self.open and now - self.opened_at > IDLE_S:
            self.open = self.picking = False

    # ---- drawing
    def draw(self, surf, now, night=False):
        self.hits = []
        alarms, ringing, ok = self.book.snapshot()
        W, H = surf.get_size()
        self._button(surf, W, H, alarms[0] if alarms else None, night)
        if ringing:
            self._ringing(surf, now, W, H, alarms)
        elif self.open and self.picking:
            self._picker(surf, W, H)
        elif self.open:
            self._list(surf, W, H, alarms, ok)

    def _button(self, surf, W, H, nxt, night):
        r, cx, cy = 26, 40, H - 40
        label = self._fmt(nxt["at"]) if nxt else None
        tw = _font(20).size(label)[0] + 18 if label else 0
        rect = pygame.Rect(cx - r, cy - r, 2 * r + tw, 2 * r)
        a = 170 if night else 225
        _rrect(surf, CARD, rect, r, a)
        _rrect(surf, PINK if nxt or self.open else (232, 180, 208), rect, r, a, width=2)
        _clock_icon(surf, cx, cy + 1, 12, INK if not night else SOFT, 2)
        if label:
            _text(surf, label, 20, INK if not night else SOFT, left=(cx + r - 4, cy))
        self.hits.append((rect.inflate(16, 16), "button"))

    def _shade(self, surf, W, H):
        s = pygame.Surface((W, H), pygame.SRCALPHA)
        s.fill((*SHADE, 176))
        surf.blit(s, (0, 0))

    def _ringing(self, surf, now, W, H, alarms):
        self._shade(surf, W, H)
        card = pygame.Rect(40, 130, W - 80, 360)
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
            _text(surf, time.strftime("%H:%M") if self.clock24 else self._fmt(now), 56, INK, center=(card.centerx, card.top + 185))
            _text(surf, "Alarm", 24, SOFT, center=(card.centerx, card.top + 232), bold=False)
        stop = pygame.Rect(0, 0, card.width - 90, 70)
        stop.midtop = (card.centerx, card.top + 265)
        pygame.draw.rect(surf, PINK, stop, border_radius=35)
        _text(surf, "Stop", 34, (255, 255, 255), center=stop.center)
        self.hits = [(surf.get_rect(), "stop")]                 # anywhere stops it

    def _card(self, surf, W, H):
        self._shade(surf, W, H)
        card = pygame.Rect(24, 70, W - 48, H - 150)
        pygame.draw.rect(surf, CARD, card, border_radius=24)
        self.hits.append((card, "inside"))
        self.hits.append((surf.get_rect(), "close"))            # beside the card: closes it (checked last)
        return card

    def _list(self, surf, W, H, alarms, ok):
        card = self._card(surf, W, H)
        x = card.left + 28
        _clock_icon(surf, x + 14, card.top + 42, 14, INK, 3)
        _text(surf, "Alarms", 34, INK, left=(x + 40, card.top + 42))
        _text(surf, "in the living room: they ring here", 17, SOFT, left=(x, card.top + 80), bold=False)
        y, row = card.top + 110, 72
        bottom = card.bottom - 92
        if ok is False:
            _text(surf, "Can't reach the alarm list right now.", 19, SOFT, left=(x, y + 30), bold=False)
        elif not alarms:
            _text(surf, "No alarms set.", 22, SOFT, left=(x, y + 30), bold=False)
        fit = max(0, (bottom - y) // row)
        for i, a in enumerate(alarms[:fit]):
            ry = y + i * row
            if i:
                pygame.draw.line(surf, PALE, (x, ry), (card.right - 28, ry), 2)
            _text(surf, self._fmt(a["at"]), 36, INK, left=(x, ry + 28))
            sub = self._day(a["at"]) + (" · repeats" if a.get("kind") not in (None, "once") else "")
            _text(surf, sub, 16, SOFT, left=(x, ry + 57), bold=False)
            cx, cy = card.right - 52, ry + row // 2
            pygame.draw.circle(surf, PALE, (cx, cy), 22)
            for d in (-1, 1):
                pygame.draw.line(surf, INK, (cx - 8, cy - 8 * d), (cx + 8, cy + 8 * d), 3)
            self.hits.insert(0, (pygame.Rect(cx - 34, cy - 34, 68, 68), ("remove", a["id"])))
        if len(alarms) > fit:
            _text(surf, f"and {len(alarms) - fit} more", 16, SOFT, left=(x, y + fit * row + 12), bold=False)
        bw = (card.width - 56 - 16) // 2
        add = pygame.Rect(x, card.bottom - 80, bw, 58)
        done = pygame.Rect(add.right + 16, add.top, bw, 58)
        pygame.draw.rect(surf, PINK, add, border_radius=29)
        pygame.draw.rect(surf, PALE, done, border_radius=29)
        _text(surf, "+ Add", 24, (255, 255, 255), center=add.center)
        _text(surf, "Done", 24, INK, center=done.center)
        self.hits.insert(0, (add, "add"))
        self.hits.insert(0, (done, "close"))

    def _picker(self, surf, W, H):
        card = self._card(surf, W, H)
        _text(surf, "New alarm", 30, INK, center=(card.centerx, card.top + 44))
        cy = card.top + 220
        cols = [("hour", card.centerx - 120), ("minute", card.centerx), ("ampm", card.centerx + 120)]
        if self.clock24:
            cols = [("hour", card.centerx - 70), ("minute", card.centerx + 70)]
        for what, cx in cols:
            up = pygame.Rect(0, 0, 84, 56)
            up.midbottom = (cx, cy - 46)
            dn = pygame.Rect(0, 0, 84, 56)
            dn.midtop = (cx, cy + 46)
            for rect, sign in ((up, 1), (dn, -1)):
                pygame.draw.rect(surf, PALE, rect, border_radius=18)
                tip = rect.centery - 10 * sign
                pygame.draw.polygon(surf, INK, [(rect.centerx, tip), (rect.centerx - 14, tip + 18 * sign),
                                                (rect.centerx + 14, tip + 18 * sign)])
                self.hits.insert(0, (rect, ("step", what, sign)))
            if what == "hour":
                v = f"{self.hour:02d}" if self.clock24 else str((self.hour % 12) or 12)
            elif what == "minute":
                v = f"{self.minute:02d}"
            else:
                v = "AM" if self.hour < 12 else "PM"
            _text(surf, v, 54 if what != "ampm" else 40, INK, center=(cx, cy))
        if not self.clock24:
            _text(surf, ":", 54, INK, center=(card.centerx - 60, cy - 4))
        bw = (card.width - 56 - 16) // 2
        back = pygame.Rect(card.left + 28, card.bottom - 80, bw, 58)
        ok = pygame.Rect(back.right + 16, back.top, bw, 58)
        pygame.draw.rect(surf, PALE, back, border_radius=29)
        pygame.draw.rect(surf, PINK, ok, border_radius=29)
        _text(surf, "Back", 24, INK, center=back.center)
        _text(surf, "Set", 24, (255, 255, 255), center=ok.center)
        self.hits.insert(0, (back, "back"))
        self.hits.insert(0, (ok, "set"))

    # ---- taps
    def tap(self, pos, now):
        """A tap at pos: True if it was ours (then it's not a tap on her)."""
        for rect, action in self.hits:
            if not rect.collidepoint(pos):
                continue
            self.opened_at = now
            if action == "stop":
                self.book.hush()
            elif action == "button":
                self.open, self.picking = not self.open, False
            elif action == "close":
                self.open = self.picking = False
            elif action == "add":
                alarms = self.book.snapshot()[0]
                if alarms:
                    t = time.localtime(alarms[-1]["at"])
                    self.hour, self.minute = t.tm_hour, t.tm_min
                self.picking = True
            elif action == "back":
                self.picking = False
            elif action == "set":
                self.book.add(self.hour, self.minute)
                self.picking = False
            elif action[0] == "remove":
                self.book.remove(action[1])
            elif action[0] == "step":
                _, what, sign = action
                if what == "hour":
                    self.hour = (self.hour + sign) % 24 if self.clock24 else (self.hour // 12) * 12 + ((self.hour % 12) + sign) % 12
                elif what == "minute":
                    self.minute = (self.minute + 5 * sign) % 60 if self.minute % 5 == 0 else (self.minute + sign) % 60
                else:
                    self.hour = (self.hour + 12) % 24
            return True                                     # "inside" too: a tap on the card does nothing
        return False
