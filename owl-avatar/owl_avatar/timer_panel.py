"""The clock screen's Timers tab (clock_screen.py): the voice timers, each with Pause/Resume, +1 min and Cancel;
"+ New" (a picker: presets, or hours, minutes and seconds) and "Cancel all". A tap on a countdown card (timers.py)
opens the clock screen on this tab.

Home Assistant keeps the voice timers ("Hey Nyx, set a 10 minute timer" is HA's own intent), so the tab changes
them the way a spoken command would: HA's intent API (POST /api/intent/handle: HassStartTimer, HassCancelTimer,
HassPauseTimer, HassUnpauseTimer, HassIncreaseTimer) with the timer's satellite as device_id. HassTimerStatus first
gives HA's own list, whose ids are the ones the engine's voice status carries, so a tap acts on exactly that timer:
it is named by its satellite alone when it is that satellite's only timer, else by its name and the duration it was
started with (HA's intents have no id: two unnamed timers of the same length can't be told apart).

  OWL_AVATAR_HA_URL, OWL_AVATAR_HA_TOKEN   the same Home Assistant address and token as the weather (weather.py)
  OWL_AVATAR_TIMER_DEVICE                  the satellite a timer started here rings on (HA device id; default the
                                           living room's Owl DSP satellite)
"""
import json, math, threading, time, urllib.error, urllib.request

import pygame

from .alarms import INK, PALE, PINK, SOFT, _pill, _stepper, _text, _two_buttons
from .fx import _font
from .timers import fmt_left, order, remaining, title

LIVING_ROOM_SATELLITE = "f68f1436f4c3a404b5e4705c91ca6fee"   # assist_satellite.living_room_owl_dsp_living_room
NOTE_S = 4
WHITE = (255, 255, 255)
RED = (214, 84, 110)
INTENTS = {"cancel": "HassCancelTimer", "pause": "HassPauseTimer", "resume": "HassUnpauseTimer",
           "add": "HassIncreaseTimer"}
DONE_WORDS = {"cancel": "Cancelled", "pause": "Paused", "resume": "Resumed", "add": "Added a minute"}
PRESETS = (60, 300, 600, 900, 1800)


class TimerControl:
    """Changes HA's voice timers through its intent API. act() runs in its own thread so drawing never waits."""

    def __init__(self, url, token, device_id="", log=print):
        self.url, self.token, self.log = (url or "").rstrip("/"), token or "", log
        self.device_id = device_id or ""                     # the satellite a timer started here belongs to
        self.lock = threading.Lock()
        self.busy = set()                                    # timer ids with a change on its way
        self.note = None                                     # (text, until, error?) shown on the panel

    def available(self):
        return bool(self.url and self.token)

    def _intent(self, name, data=None, device_id=None):
        body = {"name": name, "data": data or {}}
        if device_id:
            body["device_id"] = device_id
        req = urllib.request.Request(self.url + "/api/intent/handle", data=json.dumps(body).encode(), method="POST",
                                     headers={"Authorization": f"Bearer {self.token}",
                                              "Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=8) as r:
                out = json.loads(r.read() or b"{}")
        except urllib.error.HTTPError as e:
            raise RuntimeError(f"Home Assistant said HTTP {e.code}") from None
        if out.get("response_type") == "error":
            said = ((out.get("speech") or {}).get("plain") or {}).get("speech") or "Home Assistant refused"
            if said == "Multiple timers matched":                # HA's intents have no id: twins can't be told apart
                said = "two timers look the same to HA"
            raise RuntimeError(said)
        return out

    def timers(self):
        """HA's own list: id, name, device_id, start_hours/minutes/seconds, is_active, total_seconds_left."""
        return (self._intent("HassTimerStatus").get("speech_slots") or {}).get("timers") or []

    def change(self, action, tid, minutes=1):
        """One change to one timer, by its id (blocking)."""
        ts = self.timers()
        t = next((x for x in ts if x.get("id") == tid), None)
        if t is None:
            raise LookupError("that timer is already gone")
        dev = t.get("device_id") or None
        slots = {}
        if not dev or sum(1 for x in ts if x.get("device_id") == t.get("device_id")) > 1:
            if t.get("name"):
                slots["name"] = t["name"]
            for k in ("start_hours", "start_minutes", "start_seconds"):
                if t.get(k):
                    slots[k] = int(t[k])
        if action == "add":
            slots["minutes"] = int(minutes)
        self._intent(INTENTS[action], slots, dev)

    def start(self, secs):
        """Start a timer of secs on this screen's satellite, in the background."""
        h, m, s = secs // 3600, secs // 60 % 60, secs % 60
        slots = {k: v for k, v in (("hours", h), ("minutes", m), ("seconds", s)) if v}
        with self.lock:
            self.note = ("Starting…", time.time() + 10, False)

        def go():
            try:
                self._intent("HassStartTimer", slots, self.device_id or None)
                self.log(f"timers: started {secs} s")
                note = (f"Started {fmt_left(secs)}", time.time() + NOTE_S, False)
            except (OSError, ValueError, RuntimeError) as e:
                self.log(f"timers: couldn't start {secs} s: {e}")
                note = (f"Couldn't: {e}"[:44], time.time() + NOTE_S + 2, True)
            with self.lock:
                self.note = note
        threading.Thread(target=go, daemon=True, name="timer-start").start()

    def act(self, action, tids, done=None):
        """Change these timers in the background; the panel shows how it went."""
        tids = [t for t in tids if t]
        with self.lock:
            self.busy |= set(tids)
            self.note = ("Cancelling…" if action == "cancel" else "One moment…", time.time() + 10, False)

        def go():
            err = None
            for tid in tids:
                try:
                    self.change(action, tid)
                    self.log(f"timers: {action} {tid}")
                except (OSError, ValueError, RuntimeError, LookupError) as e:
                    err = str(e)
                    self.log(f"timers: couldn't {action} {tid}: {e}")
            with self.lock:
                self.busy -= set(tids)
                word = DONE_WORDS[action] if action != "cancel" or len(tids) == 1 else f"Cancelled {len(tids)} timers"
                self.note = ((f"Couldn't: {err}"[:44], time.time() + NOTE_S + 2, True) if err
                             else (word, time.time() + NOTE_S, False))
            if done:
                done()
        threading.Thread(target=go, daemon=True, name="timer-change").start()

    def snapshot(self, now):
        with self.lock:
            note = self.note if self.note and self.note[1] > now else None
            return set(self.busy), note


def ring(surf, center, r, frac, color, width=5):
    pygame.draw.circle(surf, PALE, center, r, width)
    if frac <= 0:
        return
    n = max(2, int(48 * frac))
    pts = [(center[0] + r * math.cos(-math.pi / 2 + 2 * math.pi * frac * i / n),
            center[1] + r * math.sin(-math.pi / 2 + 2 * math.pi * frac * i / n)) for i in range(n + 1)]
    pygame.draw.lines(surf, color, False, pts, width)


class TimersTab:
    title = "Timers"

    def __init__(self, control, get_timers):
        self.control, self.get_timers = control, get_timers  # get_timers(): the engine's voice timers, this frame
        self.picking, self.secs = False, 600

    def shown(self, now):
        return [t for t in order(self.get_timers(), now) if not t.get("ringing")]

    def reset(self):
        self.picking = False

    def key(self, now):
        busy, note = self.control.snapshot(now)
        return (self.picking, self.secs, tuple((t.get("id"), title(t), remaining(t, now), bool(t.get("active", True)))
                                               for t in self.shown(now)), tuple(sorted(busy)), note and note[0])

    def busy(self, now):
        return False

    def keep_open(self, now):
        return False

    def _note(self, surf, x, y, now, default):
        busy, note = self.control.snapshot(now)
        if note:
            _text(surf, note[0], 18, RED if note[2] else PINK, left=(x, y))
        elif not self.control.available():
            _text(surf, "No Home Assistant token: use your voice.", 16, SOFT, left=(x, y), bold=False)
        else:
            _text(surf, default, 17, SOFT, left=(x, y), bold=False)
        return busy

    def draw(self, surf, card, top, now, hit):
        if self.picking:
            return self._picker(surf, card, top, now, hit)
        x = card.left + 28
        busy = self._note(surf, x, top + 14, now, "in the living room")
        ts = self.shown(now)
        can = self.control.available()
        y, row = top + 34, 104
        fit = max(1, (card.bottom - 84 - y) // row)
        if not ts:
            _text(surf, "No timers running.", 22, SOFT, left=(x, y + 34), bold=False)
        for i, t in enumerate(ts[:fit]):
            ry = y + i * row
            if i:
                pygame.draw.line(surf, PALE, (x, ry), (card.right - 28, ry), 2)
            active = bool(t.get("active", True))
            left = remaining(t, now)
            total = max(int(t.get("total_s") or 0), left, 1)
            ring(surf, (x + 16, ry + 26), 14, left / total, PINK if active else SOFT)
            name = title(t) + ("" if active else " · paused")
            _text(surf, name[:22], 20, INK if active else SOFT, left=(x + 42, ry + 26))
            clock = fmt_left(left)
            _text(surf, clock, 34, INK if active else SOFT, left=(card.right - 28 - _font(34).size(clock)[0], ry + 26))
            tid = t.get("id")
            dim = tid in busy or not can
            bw, gap = (card.width - 56 - 2 * 10) // 3, 10
            b1 = pygame.Rect(x, ry + 48, bw, 42)
            b2 = pygame.Rect(b1.right + gap, b1.top, bw, 42)
            b3 = pygame.Rect(b2.right + gap, b1.top, bw, 42)
            _pill(surf, b1, "Pause" if active else "Resume", PALE, INK, 20, dim=dim)
            _pill(surf, b2, "+1 min", PALE, INK, 20, dim=dim)
            _pill(surf, b3, "Cancel", PINK, WHITE, 20, dim=dim)
            if not dim:
                hit(b1, ("pause" if active else "resume", tid))
                hit(b2, ("add", tid))
                hit(b3, ("cancel", tid))
        if len(ts) > fit:
            _text(surf, f"and {len(ts) - fit} more", 16, SOFT, left=(x, y + fit * row + 8), bold=False)
        if len(ts) > 1:                                      # + New, Cancel all, Done
            bw = (card.width - 56 - 20) // 3
            new = pygame.Rect(x, card.bottom - 72, bw, 56)
            every = pygame.Rect(new.right + 10, new.top, bw, 56)
            done = pygame.Rect(every.right + 10, new.top, bw, 56)
            _pill(surf, every, "Cancel all", PINK, WHITE, 20, dim=bool(busy) or not can)
            if not busy and can:
                hit(every, "cancel_all")
        else:
            new, done = _two_buttons(card)
        _pill(surf, new, "+ New", PINK, WHITE, 22, dim=not can)
        _pill(surf, done, "Done", PALE, INK, 22)
        if can:
            hit(new, "new")
        hit(done, "close")

    def _picker(self, surf, card, top, now, hit):
        x = card.left + 28
        self._note(surf, x, top + 14, now, "New timer")
        cw, gap = (card.width - 56 - 4 * 8) // 5, 8
        for i, secs in enumerate(PRESETS):
            r = pygame.Rect(x + i * (cw + gap), top + 34, cw, 40)
            _pill(surf, r, f"{secs // 60}m", PINK if secs == self.secs else PALE, WHITE if secs == self.secs else INK, 19)
            hit(r, ("preset", secs))
        cy = top + 196
        h, m, s = self.secs // 3600, self.secs // 60 % 60, self.secs % 60
        for what, cx, v in (("h", card.centerx - 120, str(h)), ("m", card.centerx, f"{m:02d}"),
                            ("s", card.centerx + 120, f"{s:02d}")):
            _stepper(surf, cx, cy, what, hit, gap=42)
            _text(surf, v, 52, INK, center=(cx, cy))
        for dx in (-60, 60):
            _text(surf, ":", 52, INK, center=(card.centerx + dx, cy - 4))
        for what, cx in (("hours", card.centerx - 120), ("min", card.centerx), ("sec", card.centerx + 120)):
            _text(surf, what, 14, SOFT, center=(cx, cy + 106), bold=False)
        back, go = _two_buttons(card)
        _pill(surf, back, "Back", PALE, INK, 24)
        _pill(surf, go, "Start", PINK, WHITE, 24, dim=self.secs <= 0)
        hit(back, "back")
        if self.secs > 0:
            hit(go, "start")

    def tap(self, action, now):
        if action == "close":
            return "close"
        if action == "new":
            self.picking = True
        elif action == "back":
            self.picking = False
        elif action == "start":
            self.control.start(self.secs)
            self.picking = False
        elif action == "cancel_all":
            self.control.act("cancel", [t.get("id") for t in self.shown(now)])
        elif action[0] == "preset":
            self.secs = action[1]
        elif action[0] == "step":
            _, what, sign = action
            h, m, s = self.secs // 3600, self.secs // 60 % 60, self.secs % 60
            if what == "h":
                h = (h + sign) % 24
            elif what == "m":                              # by 1 up to 10 minutes, then by 5
                if sign > 0:
                    m = (m + 1 if m < 10 else (m // 5 + 1) * 5) % 60
                else:
                    m = m - 1 if 0 < m <= 10 else (m - 1) // 5 * 5 if m else 55
            else:                                          # by 5 seconds
                s = (s // 5 + 1) * 5 % 60 if sign > 0 else (s - 1) // 5 * 5 if s else 55
            self.secs = h * 3600 + m * 60 + s
        else:
            self.control.act(action[0], [action[1]])
        return None
