"""Her alarms: this Nyx's own list (hermes-timers on WiseOwl, the jobs that ring here through the Owl hub's Sound player
block), and the clock screen's Alarms tab (clock_screen.py has the corner button, the tabs and the ringing card).

  OWL_AVATAR_TIMERS       hermes-timers' address (default http://192.168.1.212:8654)
  OWL_AVATAR_ALARM_BLOCK  the hub's alarm Sound player block (default alarm1)

The Alarms tab: each alarm with a switch and an x; a tap on its time, or "+ Add", opens the picker (hour, minutes, AM/PM,
the days it repeats on; Set or Back).

Snoozing (snooze) stops the ringing and sets a one-time alarm named "Snooze" SNOOZE_MIN from now. An alarm that rang out
with nobody answering (hermes-timers stops it after 10 minutes) snoozes itself, UNANSWERED_MAX times in a row: those are
named "Snooze 1" to "Snooze 3", so an avatar that restarts knows where it was. Fired ones are cleared away.
"""
import datetime, json, threading, time, urllib.request

import pygame

from . import cron, skin
from .fx import _font
from .skin import CARD, INK, PALE, PINK, SHADE, SOFT

POLL_S, RING_POLL_S, IDLE_S = 10, 1, 45
SNOOZE_MIN, UNANSWERED_MAX = 9, 3
SNOOZE = "Snooze"
RING_MAX_S = 15 * 60                     # an "it's ringing" older than this was left behind by a restart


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
        self.ring_job = None                                  # the alarm job ringing now (None: not one of these)
        self.ring_since = self._quiet_until = 0.0             # quiet: just told to stop, don't believe the block yet
        self._watch = None                                    # (job, until): it stopped, was it answered?
        self._ops = threading.Lock()                          # changes one after another

    # ---- HTTP
    def _call(self, url, method="GET", body=None, timeout=5):
        req = urllib.request.Request(url, method=method, data=None if body is None else json.dumps(body).encode(),
                                     headers={"Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=timeout) as r:
            raw = r.read()
        return json.loads(raw) if raw else {}

    @staticmethod
    def _epoch(iso):
        try:
            return datetime.datetime.fromisoformat(iso).timestamp()
        except (TypeError, ValueError):
            return None

    def _jobs(self):
        return [j for j in self._call(self.timers + "/api/jobs").get("jobs", []) if j.get("action_type") == "alarm"]

    def _list(self):
        now = time.time()
        out, ring, old = [], None, []
        for j in self._jobs():
            at, last, result = self._epoch(j.get("next_run")), self._epoch(j.get("last_run")), j.get("last_result") or ""
            on, name = bool(j.get("enabled")), j.get("name") or ""
            if result.startswith("ok: alarm ringing") and last and now - last < RING_MAX_S:
                if ring is None or last > ring["last"]:
                    ring = {"id": j["id"], "name": name, "last": last}
            if self._watch and self._watch[0]["id"] == j["id"]:
                self._answered(result, now)
            snooze = name.split(" ")[0] == SNOOZE
            if snooze and not on:
                if last and now - last > RING_MAX_S:
                    old.append(j["id"])
                continue
            repeats = j.get("kind") == "cron"
            if at is None or not (on or repeats or at > now or not last):
                continue                                      # rang once, long ago
            when = cron.parse(j.get("schedule")) if repeats else None
            t = time.localtime(at)
            out.append({"id": j["id"], "at": at, "kind": j.get("kind"), "schedule": j.get("schedule", ""), "on": on,
                        "days": when[2] if when else 0, "hour": when[0] if when else t.tm_hour,
                        "minute": when[1] if when else t.tm_min, "odd": repeats and when is None, "snooze": snooze})
        out.sort(key=lambda a: (not a["on"], a["at"] if a["on"] else a["hour"] * 60 + a["minute"]))
        with self.lock:
            look = [(a["id"], a["on"], a["at"]) for a in out]
            changed = self.ok is not True or look != [(a["id"], a["on"], a["at"]) for a in self.alarms]
            self.alarms, self.ok = out, True
            self.ring_job = ring if self.ringing else None
        if changed:
            live = [a for a in out if a["on"]]
            self.log(f"alarms: {len(live)} set" + (f", next {time.strftime('%a %H:%M', time.localtime(live[0]['at']))}"
                                                   if live else "")
                     + (f", {len(out) - len(live)} switched off" if len(out) > len(live) else ""))
        for job_id in old:
            self._call(f"{self.timers}/api/jobs/{job_id}", "DELETE")

    def _answered(self, result, now):
        """An alarm stopped ringing by itself or was stopped: hermes-timers says which, a moment later."""
        job, until = self._watch
        if "gave up" in result:
            self._watch = None
            n = int(job["name"].split(" ")[1]) if job["name"][len(SNOOZE) + 1:].isdigit() else 0
            if n < UNANSWERED_MAX:
                self.log(f"alarm: nobody answered, snoozing it ({n + 1} of {UNANSWERED_MAX})")
                self.snooze(SNOOZE_MIN, f"{SNOOZE} {n + 1}")
            else:
                self.log("alarm: nobody answered, giving up")
        elif not result.startswith("ok: alarm ringing") or now > until:
            self._watch = None

    def _ring_state(self):
        playing = self._call(f"http://{self.engine}/api/dsp/sounds", timeout=3).get("playing") or {}
        with self.lock:
            was, self.ringing = self.ringing, self.block in playing and time.time() >= self._quiet_until
            job = self.ring_job
            if self.ringing and not was:
                self.ring_job, self.ring_since = None, time.time()
        if self.ringing != was:
            self.log("alarm: ringing" if self.ringing else "alarm: stopped")
            self._last_list = 0                               # it fired: the list changed
            if not self.ringing and job:
                self._watch = (job, time.time() + 15)
        if self._watch or (self.ringing and job is None and time.time() - self.ring_since < 20):
            self._last_list = 0                               # which alarm it is, or how it ended: look again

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

    def next(self):
        """The next alarm that will ring, or None."""
        with self.lock:
            return next((a for a in self.alarms if a["on"]), None)

    def ringing_alarm(self):
        """Whether it's one of these alarms that rings (it can be snoozed), not a sound someone plays. hermes-timers
        can take a few seconds to say so: until then it counts as one."""
        with self.lock:
            return self.ringing and (self.ring_job is not None or time.time() - self.ring_since < 20)

    # ---- changes (from the UI, each in its own thread so drawing never waits)
    def _later(self, what, fn):
        def go():
            try:
                with self._ops:
                    fn()
                self.log(f"alarms: {what}")
            except (OSError, ValueError) as e:
                self.log(f"alarms: couldn't {what}: {e}")
            self._last_list = 0
            self._wake.set()
        threading.Thread(target=go, daemon=True).start()

    def add(self, hour, minute, days=0):
        sched = cron.schedule(hour, minute, days)
        self._later(f"set one for {sched}", lambda: self._call(self.timers + "/api/jobs", "POST", {
            "name": "Alarm", "schedule": sched, "action_type": "alarm", "action_arg": ""}))

    def change(self, job_id, hour, minute, days=0):
        sched = cron.schedule(hour, minute, days)
        self._later(f"changed {job_id} to {sched}", lambda: self._call(
            f"{self.timers}/api/jobs/{job_id}", "PUT", {"schedule": sched, "enabled": True}))

    def switch(self, job_id):
        self._later(f"switched {job_id}", lambda: self._call(f"{self.timers}/api/jobs/{job_id}/toggle", "POST"))

    def remove(self, job_id):
        self._later(f"cancelled {job_id}", lambda: self._call(f"{self.timers}/api/jobs/{job_id}", "DELETE"))

    def _stop_sound(self):
        self._call(f"http://{self.engine}/api/dsp/controls/set", "POST", {
            "key": f"{self.block}.stop", "source": "owl-avatar"})

    def _drop_snoozes(self):
        for j in self._jobs():
            if (j.get("name") or "").split(" ")[0] == SNOOZE and j.get("enabled"):
                self._call(f"{self.timers}/api/jobs/{j['id']}", "DELETE")

    def _quiet(self):
        with self.lock:
            was, self.ringing, self.ring_job, self._quiet_until = self.ringing, False, None, time.time() + 3
        return was

    def hush(self):
        self._quiet()
        self._later("stopped the ringing", self._stop_sound)

    def snooze(self, minutes=SNOOZE_MIN, name=SNOOZE):
        """Quiet now, and ring again in this many minutes; it replaces a snooze already running."""
        was = self._quiet()

        def go():
            # the new one first: if hermes-timers can't be reached, the alarm must keep ringing
            before = [j["id"] for j in self._jobs() if (j.get("name") or "").split(" ")[0] == SNOOZE and j.get("enabled")]
            self._call(self.timers + "/api/jobs", "POST", {
                "name": name, "schedule": f"{minutes}m", "action_type": "alarm", "action_arg": ""})
            for job_id in before:
                self._call(f"{self.timers}/api/jobs/{job_id}", "DELETE")
            if was:
                self._stop_sound()
        self._later(f"snoozed for {minutes} min", go)

    def end(self):
        """Up: no more ringing and no snooze to come."""
        self._quiet()

        def go():
            self._stop_sound()
            self._drop_snoozes()
        self._later("done for today", go)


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
    pygame.draw.rect(s, (*tuple(color)[:3], alpha), s.get_rect(), width, border_radius=int(radius))
    surf.blit(s, rect.topleft)


def _pill(surf, rect, label, fill, ink, size=22, dim=False):
    """A rounded button; dim = greyed out (busy or not possible)."""
    if dim:
        fill = tuple(int(c * 0.55 + (0 if skin.dark() else 255) * 0.45) for c in tuple(fill)[:3])
    pygame.draw.rect(surf, fill, rect, border_radius=rect.h // 2)
    _text(surf, label, size, ink, center=rect.center)


def _text(surf, t, size, color, center=None, left=None, bold=True):
    img = _font(size, bold).render(t, True, color)
    r = img.get_rect()
    if center:
        r.center = center
    else:
        r.midleft = left
    surf.blit(img, r)
    return r


class AlarmsTab:
    """The clock screen's Alarms tab: the list, and the picker for a new one."""
    title = "Alarms"

    def __init__(self, book, clock24=False):
        self.book, self.clock24 = book, clock24
        self.picking, self.hour, self.minute = False, 7, 0
        self.days, self.editing = 0, None                   # editing: the id of the alarm being changed

    def fmt(self, at):
        t = time.localtime(at)
        if self.clock24:
            return time.strftime("%H:%M", t)
        return f"{(t.tm_hour % 12) or 12}:{t.tm_min:02d} {'AM' if t.tm_hour < 12 else 'PM'}"

    def reset(self):
        self.picking = False

    def key(self, now):
        alarms, _, ok = self.book.snapshot()
        return (self.picking, self.hour, self.minute, self.days, ok,
                tuple((a["id"], a["at"], a["on"], a["days"]) for a in alarms), int(now // 60))

    def busy(self, now):
        return False

    def keep_open(self, now):
        return False

    def draw(self, surf, card, top, now, hit):
        if self.picking:
            return self._picker(surf, card, top, hit)
        alarms, _, ok = self.book.snapshot()
        x = card.left + 28
        _text(surf, "in the living room: they ring here", 17, SOFT, left=(x, top + 14), bold=False)
        y, row = top + 36, 72
        bottom = card.bottom - 84
        if ok is False:
            _text(surf, "Can't reach the alarm list right now.", 19, SOFT, left=(x, y + 30), bold=False)
        elif not alarms:
            _text(surf, "No alarms set.", 22, SOFT, left=(x, y + 30), bold=False)
        fit = max(0, (bottom - y) // row)
        for i, a in enumerate(alarms[:fit]):
            ry = y + i * row
            if i:
                pygame.draw.line(surf, PALE, (x, ry), (card.right - 28, ry), 2)
            on = a["on"]
            at = time.mktime((2026, 1, 5, a["hour"], a["minute"], 0, 0, 0, -1)) if a["days"] or not on else a["at"]
            _text(surf, self.fmt(at), 34, INK if on else SOFT, left=(x, ry + 28))
            day = cron.day_name(a["at"], now)
            if a["snooze"]:
                sub = "Snoozing"
            elif a["days"]:
                sub = cron.say(a["days"]) + (f" · next {day if day[0] != "T" or day[:3] in cron.NAMES else day.lower()}" if on else " · off")
            else:
                sub = ("Repeats · " if a["odd"] else "") + (day if on else "Off")
            _text(surf, sub[:36], 16, SOFT, left=(x, ry + 57), bold=False)
            cx, cy = card.right - 48, ry + 30
            pygame.draw.circle(surf, PALE, (cx, cy), 21)
            for d in (-1, 1):
                pygame.draw.line(surf, INK, (cx - 7, cy - 7 * d), (cx + 7, cy + 7 * d), 3)
            hit(pygame.Rect(x, ry, card.right - 28 - x, row), ("edit", a["id"]))
            hit(pygame.Rect(cx - 30, ry, 60, row), ("remove", a["id"]))
            if not a["snooze"]:
                sw = pygame.Rect(0, 0, 64, 36)
                sw.center = (cx - 74, cy)
                switch(surf, sw, on)
                hit(pygame.Rect(sw.left - 8, ry, sw.w + 14, row), ("switch", a["id"]))
        if len(alarms) > fit:
            _text(surf, f"and {len(alarms) - fit} more", 16, SOFT, left=(x, y + fit * row + 12), bold=False)
        add, done = _two_buttons(card)
        _pill(surf, add, "+ Add", PINK, (255, 255, 255), 24)
        _pill(surf, done, "Done", PALE, INK, 24)
        hit(add, "add")
        hit(done, "close")

    def _picker(self, surf, card, top, hit):
        _text(surf, "Change alarm" if self.editing else "New alarm", 24, INK, center=(card.centerx, top + 12))
        cy = top + 132
        cols = [("hour", card.centerx - 120), ("minute", card.centerx), ("ampm", card.centerx + 120)]
        if self.clock24:
            cols = [("hour", card.centerx - 70), ("minute", card.centerx + 70)]
        for what, cx in cols:
            _stepper(surf, cx, cy, what, hit, gap=36)
            if what == "hour":
                v = f"{self.hour:02d}" if self.clock24 else str((self.hour % 12) or 12)
            elif what == "minute":
                v = f"{self.minute:02d}"
            else:
                v = "AM" if self.hour < 12 else "PM"
            _text(surf, v, 54 if what != "ampm" else 40, INK, center=(cx, cy))
        if not self.clock24:
            _text(surf, ":", 54, INK, center=(card.centerx - 60, cy - 4))
        x, w = card.left + 22, card.width - 44
        pw = (w - 3 * 6) // 4
        for i, (label, days) in enumerate((("Once", cron.ONCE), ("Weekdays", cron.WEEKDAYS),
                                           ("Weekends", cron.WEEKENDS), ("Daily", cron.EVERY_DAY))):
            r = pygame.Rect(x + i * (pw + 6), top + 240, pw, 40)
            on = self.days == days
            _pill(surf, r, label, PINK if on else PALE, (255, 255, 255) if on else INK, 16)
            hit(r, ("days", days))
        for i, name in enumerate(cron.NAMES):
            c = (round(x + (i + 0.5) * w / 7), top + 316)
            on = bool(self.days >> i & 1)
            pygame.draw.circle(surf, PINK if on else PALE, c, 23)
            _text(surf, name[:2], 17, (255, 255, 255) if on else INK, center=c)
            hit(pygame.Rect(c[0] - 27, c[1] - 27, 54, 54), ("day", i))
        back, ok = _two_buttons(card)
        _pill(surf, back, "Back", PALE, INK, 24)
        _pill(surf, ok, "Set", PINK, (255, 255, 255), 24)
        hit(back, "back")
        hit(ok, "set")

    def tap(self, action, now):
        """An action from a hit; returns "close" to close the screen."""
        if action == "close":
            return "close"
        if action == "add":
            mine = [a for a in self.book.snapshot()[0] if not a["snooze"]]
            if mine:
                self.hour, self.minute = mine[-1]["hour"], mine[-1]["minute"]
            self.picking, self.editing, self.days = True, None, 0
        elif action == "back":
            self.picking = False
        elif action == "set":
            if self.editing:
                self.book.change(self.editing, self.hour, self.minute, self.days)
            else:
                self.book.add(self.hour, self.minute, self.days)
            self.picking = False
        elif action[0] == "edit":
            a = next((a for a in self.book.snapshot()[0] if a["id"] == action[1]), None)
            if a and not a["snooze"] and not a["odd"]:      # an odder repeat is changed where it was made
                self.picking, self.editing = True, a["id"]
                self.hour, self.minute, self.days = a["hour"], a["minute"], a["days"]
        elif action[0] == "switch":
            self.book.switch(action[1])
        elif action[0] == "days":
            self.days = action[1]
        elif action[0] == "day":
            self.days ^= 1 << action[1]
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
        return None


def switch(surf, rect, on):
    """An on/off switch."""
    pygame.draw.rect(surf, PINK if on else PALE, rect, border_radius=rect.h // 2)
    r = rect.h // 2 - 4
    x = rect.right - rect.h // 2 if on else rect.left + rect.h // 2
    pygame.draw.circle(surf, (255, 255, 255) if on or not skin.dark() else SOFT, (x, rect.centery), r)


def _two_buttons(card):
    """The two buttons along a tab's bottom (left, right)."""
    bw = (card.width - 56 - 16) // 2
    left = pygame.Rect(card.left + 28, card.bottom - 72, bw, 56)
    return left, pygame.Rect(left.right + 16, left.top, bw, 56)


def _stepper(surf, cx, cy, what, hit, gap=46):
    """Up and down arrows above and below a value centred at (cx, cy); taps give ("step", what, +1/-1)."""
    up = pygame.Rect(0, 0, 84, 52)
    up.midbottom = (cx, cy - gap)
    dn = pygame.Rect(0, 0, 84, 52)
    dn.midtop = (cx, cy + gap)
    for rect, sign in ((up, 1), (dn, -1)):
        pygame.draw.rect(surf, PALE, rect, border_radius=18)
        tip = rect.centery - 10 * sign
        pygame.draw.polygon(surf, INK, [(rect.centerx, tip), (rect.centerx - 14, tip + 18 * sign),
                                        (rect.centerx + 14, tip + 18 * sign)])
        hit(rect, ("step", what, sign))
