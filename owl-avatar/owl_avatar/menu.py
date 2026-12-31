"""The menu: a second corner button (bottom right) that opens a full-screen page of pastel launcher tiles —
the phone's launcher (nyx-phone LandscapePanel.buildMenu), on one 480x640 screen.

  Emotes      a page of the scenes this screen can play (scenes.EMOTES filtered by what the art has), each
              playing 15 s (director.emote), with Stop while one plays
  Music       now playing and transport for the room's Music Assistant player, through Home Assistant
              (menu.MusicFeed; the phone embeds MA's web UI, a pygame screen cannot)
  Alarms      hands off to the clock screen on its Alarms tab (clock_screen.py)
  Timers      the same, Timers tab
  Stopwatch   the same, Stopwatch tab
  Chat        her last exchange: the engine's status carries last_text/last_reply and nothing older
  Clock       the alarm clock in place of her (clock_face.py)
  Auto clock  a page to set when that comes on by itself, and when she comes back
  Voice       which voice she speaks with (voices.py); only when Home Assistant can be asked
  Personality how she talks (tone.py); the same

The alarm clock's own split menu opens the same pages, in its colours (skin.py); "back" then leads to the split.

The buttons and the page are drawn in the clock button's own style (alarms.py's helpers). A page covers her,
so it takes every tap while open: app.py offers taps to ClockScreen first, then here, then to her. It closes
on 45 s without a tap (ClockScreen.IDLE_S), on "‹ Nyx", when a tile hands off to the clock screen, when an
alarm starts ringing (the Stop card outranks everything) and when a voice run starts (she is behind the page,
so the owner would not see her answer).

  OWL_AVATAR_MENU=0            no button at all (the frame is then as it was before)
  OWL_AVATAR_MENU_MUSIC=0      no Music tile, and nothing polls Home Assistant
  OWL_AVATAR_MENU_CHAT=0       no Chat tile
  OWL_AVATAR_MENU_VOICE=0      no Voice tile
  OWL_AVATAR_MENU_PERSONALITY=0  no Personality tile, and she doesn't change it when asked
  OWL_AVATAR_MEDIA_ENTITY      the player (default media_player.living_room_speaker)
"""
import io, json, math, threading, time, urllib.error, urllib.request

import pygame

from . import skin
from .alarms import CARD, INK, PALE, PINK, SOFT, _clock_icon, _pill, _rrect, _text, switch
from .clock_screen import IDLE_S, _stopwatch_icon
from .cron import say_minute
from .fx import _font
from .scenes import EMOTES, GOTH_EMOTES
from .skin import EDGE, PAGE, PICKED, RIM, TILE
from .tone import ABOUT

WHITE = (255, 255, 255)
SHADOW = (120, 90, 130, 26)
HEADER_H = 88
TILE_W, TILE_H, GAP, MARGIN, TOP = 218, 120, 10, 16, 92
FADE_S = 0.18
PRESS_GAP_S = 0.25              # one press per press (SDL may deliver a finger and a mouse event)
MUSIC_POLL_S = 2.0

# the phone's launcher colours
COLOURS = {"emotes": (242, 155, 192), "music": (185, 160, 227), "alarms": (255, 171, 130),
           "timers": (127, 201, 187), "stopwatch": (128, 185, 232), "chat": (231, 140, 173),
           "clock": (201, 143, 214), "auto": (160, 150, 226), "nyx": (242, 155, 192), "look": (104, 78, 126), "voice": (226, 128, 128),
           "personality": (236, 160, 92)}
TILES = [("emotes", "Emotes", "faces & poses"), ("music", "Music", "listen together"),
         ("alarms", "Alarms", "wake up gently"), ("timers", "Timers", "count it down"),
         ("stopwatch", "Stopwatch", "lap the moment"), ("chat", "Chat", "our conversation"),
         ("clock", "Clock", "big pink numbers"), ("auto", "Auto clock", "on by itself"), ("voice", "Voice", "how I sound"),
         ("personality", "Personality", "how I talk")]
LOOK = {False: ("look", "Gothic look", "black velvet & lace"), True: ("look", "Colorful look", "pink, blue & bright")}
TAB = {"alarms": "alarms", "timers": "timers", "stopwatch": "stopwatch"}
RUNNING = ("listening", "processing", "responding")


def log(*a):
    print(time.strftime("%H:%M:%S"), *a, flush=True)


def emote_choices(director):
    """The emotes this screen can play: the phone's list, filtered by what the art (or a clip) has."""
    out = []
    for name, label in GOTH_EMOTES if director.goth else EMOTES:
        sc = director.by_name.get(name)
        if sc is not None and director.mine(sc):
            out.append((name, label))
    return out


def _clock_text(now, clock24=False):
    t = time.localtime(now)
    if clock24:
        return time.strftime("%H:%M", t)
    return f"{(t.tm_hour % 12) or 12}:{t.tm_min:02d} {'AM' if t.tm_hour < 12 else 'PM'}"


def _right(surf, text, size, color, right, cy, bold=True):
    img = _font(size, bold).render(text, True, color)
    r = img.get_rect(midright=(right, cy))
    surf.blit(img, r)
    return r


def _wrap(text, size, width, bold=False):
    """Lines of text no wider than width (words kept whole)."""
    f = _font(size, bold)
    lines, cur = [], ""
    for word in (text or "").split():
        t = (cur + " " + word).strip()
        if cur and f.size(t)[0] > width:
            lines.append(cur)
            cur = word
        else:
            cur = t
    if cur:
        lines.append(cur)
    return lines


# ---------------------------------------------------------------------------- icons

def _smiley(surf, cx, cy, r, color, w=3):
    pygame.draw.circle(surf, color, (int(cx), int(cy)), int(r), w)
    for dx in (-0.32, 0.32):
        pygame.draw.circle(surf, color, (int(cx + dx * r), int(cy - 0.22 * r)), max(2, int(r * 0.1)))
    arc = [(cx + r * 0.52 * math.cos(a), cy + r * 0.18 + r * 0.42 * math.sin(a))
           for a in (-0.4 + 2.3 * i / 12 for i in range(13))]
    pygame.draw.lines(surf, color, False, arc, w)


def _note(surf, cx, cy, r, color, w=4):
    pygame.draw.ellipse(surf, color, (cx - r * 0.85, cy + r * 0.35, r * 0.85, r * 0.62))
    pygame.draw.line(surf, color, (cx - r * 0.1, cy + r * 0.55), (cx - r * 0.1, cy - r * 0.85), w)
    pygame.draw.line(surf, color, (cx - r * 0.1, cy - r * 0.85), (cx + r * 0.6, cy - r * 0.45), w)


def _hourglass(surf, cx, cy, r, color, w=4):
    pygame.draw.polygon(surf, color, [(cx - r * 0.62, cy - r * 0.8), (cx + r * 0.62, cy - r * 0.8),
                                      (cx + r * 0.1, cy), (cx + r * 0.62, cy + r * 0.8),
                                      (cx - r * 0.62, cy + r * 0.8), (cx - r * 0.1, cy)], w)


def _bubble(surf, cx, cy, r, color, w=3):
    box = pygame.Rect(0, 0, int(r * 1.9), int(r * 1.4))
    box.center = (int(cx), int(cy - r * 0.12))
    pygame.draw.rect(surf, color, box, w, border_radius=int(r * 0.45))
    pygame.draw.polygon(surf, color, [(cx - r * 0.3, box.bottom - 1), (cx + r * 0.05, box.bottom - 1),
                                      (cx - r * 0.5, box.bottom + r * 0.4)], w)


def _clock(surf, cx, cy, r, color, w=3):
    _clock_icon(surf, cx, cy + 1, r, color, w)


def _watch(surf, cx, cy, r, color, w=3):
    _stopwatch_icon(surf, cx, cy + 2, r * 0.72, color, w)


def _heart(surf, cx, cy, r, color, w=3):
    """Nyx's own tile."""
    pts = []
    for i in range(41):
        a = math.pi * 2 * i / 40
        pts.append((cx + r * 1.05 * math.sin(a) ** 3,
                    cy - r * (0.85 * math.cos(a) - 0.33 * math.cos(2 * a) - 0.13 * math.cos(3 * a) - 0.07 * math.cos(4 * a))))
    pygame.draw.polygon(surf, color, pts)


def _dial(surf, cx, cy, r, color, w=3):
    """A plain clock face."""
    pygame.draw.circle(surf, color, (int(cx), int(cy)), int(r * 1.1), w)
    pygame.draw.line(surf, color, (cx, cy), (cx, cy - r * 0.68), w)
    pygame.draw.line(surf, color, (cx, cy), (cx + r * 0.5, cy + r * 0.25), w)


def _dial_auto(surf, cx, cy, r, color, w=3):
    """The same with an arrow round it: by itself."""
    box = pygame.Rect(0, 0, int(r * 2.6), int(r * 2.6))
    box.center = (int(cx), int(cy))
    pygame.draw.arc(surf, color, box, math.radians(20), math.radians(320), w)
    ex, ey = cx + r * 1.3 * math.cos(math.radians(20)), cy - r * 1.3 * math.sin(math.radians(20))
    pygame.draw.polygon(surf, color, [(ex - r * 0.45, ey - r * 0.1), (ex + r * 0.42, ey - r * 0.1), (ex, ey + r * 0.5)])
    pygame.draw.line(surf, color, (cx, cy), (cx, cy - r * 0.62), w)
    pygame.draw.line(surf, color, (cx, cy), (cx + r * 0.45, cy + r * 0.2), w)


def clock_icon_small(surf, cx, cy, color):
    _dial_auto(surf, cx, cy, 10, color, 2)


def _mask(surf, cx, cy, r, color, w=3):
    """Her personality: a theatre mask that smiles."""
    pygame.draw.rect(surf, color, (cx - r, cy - r, 2 * r, 2 * r + 2), w, border_top_left_radius=4, border_top_right_radius=4,
                     border_bottom_left_radius=r, border_bottom_right_radius=r)
    for s in (-1, 1):
        pygame.draw.circle(surf, color, (cx + s * r * 0.42, cy - r * 0.25), max(1.6, r * 0.17))
    pygame.draw.arc(surf, color, (cx - r * 0.5, cy - r * 0.35, r, r), math.pi * 1.1, math.pi * 1.9, max(2, w - 1))


def _moon(surf, cx, cy, r, color, w=3):
    """Her other look: a crescent moon."""
    n = int(r * 8)                                        # (drawn four times as big, for a clean edge)
    big = pygame.Surface((n, n), pygame.SRCALPHA)
    pygame.draw.circle(big, color, (n // 2, n // 2), n * 0.42)
    pygame.draw.circle(big, (0, 0, 0, 0), (n * 0.68, n * 0.38), n * 0.36)
    pic = pygame.transform.smoothscale(big, (n // 3, n // 3))
    surf.blit(pic, pic.get_rect(center=(cx, cy)))


def _wave(surf, cx, cy, r, color, w=3):
    """Her voice: five bars of sound."""
    for i, h in enumerate((0.35, 0.8, 1.15, 0.6, 0.3)):
        x = cx + (i - 2) * r * 0.5
        pygame.draw.line(surf, color, (x, cy - r * h), (x, cy + r * h), w)


ICONS = {"clock": _dial, "auto": _dial_auto, "nyx": _heart, "emotes": _smiley, "music": _note, "alarms": _clock, "timers": _hourglass,
         "stopwatch": _watch, "chat": _bubble, "look": _moon, "voice": _wave, "personality": _mask}


# ---------------------------------------------------------------------------- the room's music

class MusicFeed(threading.Thread):
    """The room's Music Assistant player, from Home Assistant: its state every MUSIC_POLL_S, the cover fetched
    when it changes (as bytes; pygame loads it on the main thread), and transport/volume as HA services.

    OWL_AVATAR_HA_URL / OWL_AVATAR_HA_TOKEN are the weather's (weather.py); OWL_AVATAR_MEDIA_ENTITY the player.
    """

    def __init__(self, url, token, entity="media_player.living_room_speaker", log=log, poll_s=MUSIC_POLL_S):
        super().__init__(daemon=True, name="music")
        self.url, self.token, self.entity = (url or "").rstrip("/"), token or "", entity
        self.log, self.poll_s = log, poll_s
        self.lock = threading.Lock()
        self.data = {"ok": None}
        self.cover_id, self._cover_bytes = "", None
        self._cover, self._cover_for = None, ""
        self._wake = threading.Event()
        self._stop = threading.Event()

    def available(self):
        return bool(self.url and self.token)

    def _call(self, path, method="GET", body=None, timeout=6):
        req = urllib.request.Request(self.url + path, method=method,
                                     data=None if body is None else json.dumps(body).encode(),
                                     headers={"Authorization": f"Bearer {self.token}",
                                              "Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=timeout) as r:
            raw = r.read()
            return r.headers.get("content-type", ""), raw

    def _poll(self):
        ctype, raw = self._call(f"/api/states/{self.entity}")
        st = json.loads(raw)
        a = st.get("attributes") or {}
        pic = a.get("entity_picture_local") or a.get("entity_picture") or ""
        with self.lock:
            was_ok = self.data.get("ok") is True
            self.data = {"ok": True, "state": st.get("state"), "title": a.get("media_title") or "",
                         "artist": a.get("media_artist") or "", "album": a.get("media_album_name") or "",
                         "volume": a.get("volume_level"), "muted": a.get("is_volume_muted", False),
                         "duration": a.get("media_duration"), "position": a.get("media_position"),
                         "source": a.get("source") or "", "id": pic,
                         "friendly": a.get("friendly_name") or "", "fetched_at": time.time()}
            want = pic if pic and pic != self.cover_id else ""
        if want:
            try:
                if want.startswith("/"):
                    _, data = self._call(want)
                else:
                    data = urllib.request.urlopen(want, timeout=8).read()
                with self.lock:
                    self.cover_id, self._cover_bytes = want, data
                self.log(f"music: cover {len(data) // 1024} kB")
            except (OSError, ValueError) as e:
                self.log(f"music: no cover ({type(e).__name__}: {e})")
        if not was_ok:
            self.log(f"music: following {self.entity} ({st.get('state')})")

    def run(self):
        while not self._stop.is_set():
            try:
                self._poll()
            except (OSError, ValueError) as e:
                with self.lock:
                    was = self.data.get("ok")
                    self.data = {"ok": False}
                if was is not False:
                    self.log(f"music: Home Assistant unreachable ({type(e).__name__}: {e})")
            self._wake.wait(self.poll_s)
            self._wake.clear()

    def stop(self):
        self._stop.set()
        self._wake.set()

    def snapshot(self, now=None):
        """What the page draws: the state, and where the track is as of now."""
        with self.lock:
            d = dict(self.data)
        d["now"] = time.time() if now is None else now
        return d

    def cover(self):
        """The cover as a Surface (main thread), or None: loaded from the bytes the poller fetched."""
        with self.lock:
            want, raw = self.cover_id, self._cover_bytes
        if not want or raw is None:
            return None
        if want != self._cover_for:
            try:
                self._cover = pygame.image.load(io.BytesIO(raw)).convert()
                self._cover_for = want
            except pygame.error:
                return None
        return self._cover

    def act(self, what):
        """play_pause, next, prev, vol_up, vol_down: in its own thread, so drawing never waits."""
        threading.Thread(target=self._act, args=(what,), daemon=True, name=f"music-{what}").start()

    def _act(self, what):
        if what == "play_pause":
            path, body = "/api/services/media_player/media_play_pause", {"entity_id": self.entity}
        elif what == "next":
            path, body = "/api/services/media_player/media_next_track", {"entity_id": self.entity}
        elif what == "prev":
            path, body = "/api/services/media_player/media_previous_track", {"entity_id": self.entity}
        else:
            vol = self.snapshot().get("volume")
            vol = 0.5 if not isinstance(vol, (int, float)) else vol
            vol = min(1.0, vol + 0.1) if what == "vol_up" else max(0.0, vol - 0.1)
            path, body = "/api/services/media_player/volume_set", {"entity_id": self.entity,
                                                                   "volume_level": round(vol, 2)}
        try:
            self._call(path, "POST", body)
            self.log(f"music: {what}" + (f" to {body.get('volume_level')}" if "volume_level" in body else ""))
        except (OSError, ValueError, urllib.error.HTTPError) as e:
            self.log(f"music: couldn't {what}: {e}")
        self._wake.set()                                   # redraw with the new state at once


# ---------------------------------------------------------------------------- the menu

class Menu:
    """The corner button and the page it opens. app.py: draw it after ClockScreen and before the neon border,
    offer it taps after ClockScreen, and give it key()/busy() to the redraw gate."""

    def __init__(self, clock, director, emotes=None, media=None, chat=True, clock24=False, log=log, face=None, voices=None, tones=None):
        self.voices = voices                              # voices.Voices, or None: no Voice tile
        self.tones = tones                                # tone.Tones, or None: no Personality tile
        self.clock, self.director, self.media = clock, director, media
        self.emotes = emotes if emotes is not None else (lambda: emote_choices(director))
        self.chat = bool(chat)
        self.face = face                                  # the alarm clock (clock_face.ClockMode), or None
        self.clock24 = clock24
        self.log = log
        self.open, self.page, self.opened_at, self.fade_t0 = False, "grid", 0.0, -1e9
        self.hits = []                                    # (rect, action) for the last frame drawn
        self.pressed_at = -1e9
        self.source = "tap"                               # app.py sets "command" for shell-driven opens
        self.status = {}                                  # the engine's voice status, set by app.py each frame
        self.change_look = None                           # app.py's: to her other look (now)
        self.played = (None, 0.0)                         # (emote name, until) for the Emotes page's Stop
        self._page_surf = None                            # the page drawn once, and what was on it
        self._page_drawn, self._page_hits = None, []

    # ---- state
    def tiles(self):
        out = []
        for key, label, caption in TILES:
            if key == "music" and self.media is None:
                continue
            if key == "chat" and not self.chat:
                continue
            if key == "voice" and self.voices is None or key == "personality" and self.tones is None:
                continue
            if key in ("clock", "auto") and self.face is None:
                continue
            if key == "emotes" and not self.emotes():
                continue
            out.append((key, label, caption))
            if key == "emotes" and self.can_change():
                out.append(LOOK[self.director.goth])
        return out

    def can_change(self):
        return self.change_look is not None and self.director.outfit_ok("goth")

    def show(self, page, now):
        if not self.open:
            self.fade_t0 = now
            self.opened_at = now
            self.log(f"menu: open ({self.source} → {page})")
        elif page != self.page:
            self.log(f"menu: {page}")
        if page == "voice" and self.voices is not None:
            self.voices.refresh()
        if page == "personality" and self.tones is not None:
            self.tones.refresh()
        self.open, self.page, self.opened_at = True, page, now

    def close(self, now=None, why=""):
        if self.open:
            self.open = False
            self.fade_t0 = time.time() if now is None else now
            self.log("menu: close" + (f" ({why})" if why else ""))

    def tick(self, now):
        if self.open and now - self.opened_at > IDLE_S:
            self.close(now, "idle")

    def key(self, now):
        """What the page shows, for app.py's redraw gate (None when it is closed: the button is cheap)."""
        if not self.open:
            return (False, self.page, self.played[0] if now < self.played[1] else None)
        page = self.page
        fading = now - self.fade_t0 < FADE_S
        k = [True, page, skin.dark(), int(now // 60), int((now - self.fade_t0) / FADE_S * 4) if fading else 0]   # a few steps through the fade
        if page == "grid":
            k.append(self.director.goth)
        elif page == "emotes":
            k.append(tuple(n for n, _ in self.emotes()))
            k.append(self.played[0] if now < self.played[1] else None)
        elif page == "auto":
            k.append(self.face.auto_text(now) + str(vars(self.face.schedule)))
        elif page == "voice" and self.voices is not None:
            k.append(str(self.voices.snapshot()))
        elif page == "personality" and self.tones is not None:
            k.append(str(self.tones.snapshot()))
        elif page == "chat":
            k.append((self.status.get("last_text"), self.status.get("last_reply")))
        elif page == "music" and self.media is not None:
            d = self.media.snapshot(now)
            k += [d.get("ok"), d.get("state"), d.get("title"), d.get("artist"), d.get("volume"),
                  getattr(self.media, "cover_id", ""), int(now) if d.get("state") == "playing" else 0]
        return tuple(k)

    def busy(self, now):
        return self.open and now - self.fade_t0 < FADE_S + 0.05

    # ---- drawing
    def draw(self, surf, now, night=False):
        """The page while it is open (it replaces the corner button: it has its own back pill), else the button."""
        self.hits = []
        if self.open:
            self._page(surf, now)                              # sets self.hits: the page's own targets
            self.hits.append((surf.get_rect(), ("inside",)))   # the page swallows taps (checked last)
        else:
            self._button(surf, now, night)

    def _button(self, surf, now, night):
        W, H = surf.get_size()
        r, cx, cy = 26, W - 40, H - 40
        rect = pygame.Rect(cx - r, cy - r, 2 * r, 2 * r)
        a = 170 if night else 225
        ink = SOFT if night else INK
        _rrect(surf, CARD, rect, r, a)
        _rrect(surf, PINK if self.open else RIM, rect, r, a, width=2)
        for gx in (-1, 1):
            for gy in (-1, 1):
                pygame.draw.rect(surf, ink, (cx + gx * 13 - 5, cy + gy * 13 - 5, 10, 10), border_radius=3)
        self.hits.append((rect.inflate(16, 16), ("button",)))

    def _page(self, surf, now):
        """The page, drawn once per change (she keeps moving behind it, and app.py redraws her): only the blit
        and the fade are per frame."""
        W, H = surf.get_size()
        if self._page_surf is None or self._page_surf.get_size() != (W, H):
            self._page_surf, self._page_drawn = pygame.Surface((W, H)).convert(), None
        drawn = (self.page, self.key(now))
        if drawn != self._page_drawn:
            page = self._page_surf
            page.fill(PAGE)
            self.hits = []
            getattr(self, "_" + self.page)(page, now, W, H)
            self._page_hits, self._page_drawn = list(self.hits), drawn
        self.hits = list(self._page_hits)                  # the targets that go with the page drawn
        k = min(1.0, (now - self.fade_t0) / FADE_S)
        if k < 1:
            self._page_surf.set_alpha(int(255 * k))
            surf.blit(self._page_surf, (0, 0))
            self._page_surf.set_alpha(None)
        else:
            surf.blit(self._page_surf, (0, 0))

    def _header(self, surf, W, title, back=None, right=True, now=None):
        if back:
            pill = pygame.Rect(MARGIN, 24, 108, 42)
            pygame.draw.rect(surf, PALE, pill, border_radius=21)
            _text(surf, "‹ " + back, 20, PINK, center=pill.center)
            self.hits.insert(0, (pill, ("back",)))
        _text(surf, title, 30, INK, left=(140 if back else MARGIN + 4, HEADER_H // 2))
        if right:
            _right(surf, _clock_text(time.time() if now is None else now, self.clock24), 20, SOFT,
                   W - MARGIN - 2,
                   HEADER_H // 2 - 2, bold=False)

    def _grid(self, surf, now, W, H):
        self._header(surf, W, "Menu", back="Nyx", now=now)
        tiles = self.tiles()
        full = len(tiles) > 8                              # a fifth row: lower tiles
        flat = len(tiles) > 10                             # and a sixth: flat ones, the icon beside the words
        tile_h = 78 if flat else 94 if full else TILE_H
        for i, (key, label, caption) in enumerate(tiles):
            x = MARGIN + (i % 2) * (TILE_W + GAP)
            y = TOP + (i // 2) * (tile_h + (8 if full else GAP))
            w = 2 * TILE_W + GAP if i == len(tiles) - 1 and i % 2 == 0 else TILE_W     # (the odd one out: as wide as two)
            rect = pygame.Rect(x, y, w, tile_h)
            sh = pygame.Surface((w + 8, tile_h + 8), pygame.SRCALPHA)
            pygame.draw.rect(sh, SHADOW, (6, 8, w, tile_h), border_radius=26)
            surf.blit(sh, (x - 4, y - 4))
            pygame.draw.rect(surf, TILE, rect, border_radius=26)
            pygame.draw.rect(surf, EDGE, rect, 2, border_radius=26)
            cx, cy = (rect.left + 38, rect.centery) if flat else (rect.centerx, rect.top + (26 if full else 36))
            pygame.draw.circle(surf, COLOURS[key], (cx, cy), 20 if full else 27)
            ICONS[key](surf, cx, cy, 11 if full else 14, WHITE, 3)
            if flat:
                _text(surf, label, 21, INK, left=(rect.left + 68, rect.top + 29))
                _text(surf, caption, 14, SOFT, left=(rect.left + 68, rect.top + 53), bold=False)
            else:
                _text(surf, label, 22 if full else 24, INK, center=(cx, rect.top + (60 if full else 80)))
                _text(surf, caption, 14, SOFT, center=(cx, rect.top + (80 if full else 103)), bold=False)
            self.hits.insert(0, (rect, ("tile", key)))
        _text(surf, f"{IDLE_S} s with no tap closes it", 17, SOFT, center=(W // 2, H - 14), bold=False)

    def _up(self):
        """What "back" leads to from a page."""
        return "Clock" if self.face is not None and self.face.on else "Menu"

    def _auto(self, surf, now, W, H):
        """When the alarm clock comes on by itself, and when she comes back."""
        self._header(surf, W, "Auto clock", back=self._up(), now=now)
        f, x = self.face, MARGIN
        s, w = f.schedule, W - 2 * MARGIN
        r = pygame.Rect(x, TOP, w, 66)
        pygame.draw.rect(surf, TILE, r, border_radius=22)
        pygame.draw.rect(surf, EDGE, r, 2, border_radius=22)
        _text(surf, "Come on by itself", 23, INK, left=(r.left + 20, r.centery))
        sw = pygame.Rect(0, 0, 74, 42)
        sw.midright = (r.right - 16, r.centery)
        switch(surf, sw, s.on)
        self.hits.insert(0, (r, ("auto", ("on",))))
        y = r.bottom + 12
        for what, title, minute in (("start", "The clock comes on", s.start), ("to", "Nyx comes back", s.to)):
            r = pygame.Rect(x, y, w, 190 if what == "to" else 134)
            pygame.draw.rect(surf, TILE, r, border_radius=22)
            pygame.draw.rect(surf, EDGE, r, 2, border_radius=22)
            _text(surf, title, 20, SOFT, center=(r.centerx, r.top + 24), bold=False)
            live = minute >= 0
            _text(surf, say_minute(minute, self.clock24) if live else "Never", 40, INK if s.on and live else SOFT,
                  center=(r.centerx, r.top + 82))
            if live:
                for sign in (-1, 1):
                    b = pygame.Rect(0, 0, 68, 60)
                    b.center = (r.centerx + sign * 170, r.top + 82)
                    pygame.draw.rect(surf, PALE, b, border_radius=20)
                    pygame.draw.line(surf, INK, (b.centerx - 11, b.centery), (b.centerx + 11, b.centery), 4)
                    if sign > 0:
                        pygame.draw.line(surf, INK, (b.centerx, b.centery - 11), (b.centerx, b.centery + 11), 4)
                    self.hits.insert(0, (b.inflate(12, 16), ("auto", (what, 15 * sign))))
            if what == "to":
                b = pygame.Rect(0, 0, 250, 44)
                b.center = (r.centerx, r.top + 156)
                _pill(surf, b, "Pick a time" if not live else "Never: keep the clock", PALE, INK, 18)
                self.hits.insert(0, (b, ("auto", ("never",))))
            y = r.bottom + 12
        _text(surf, f.auto_text(now), 18, SOFT, center=(W // 2, min(H - 22, y + 14)), bold=False)

    def _emotes(self, surf, now, W, H):
        self._header(surf, W, "Emotes", back=self._up(), now=now)
        items = list(self.emotes())
        playing = self.played[0] if now < self.played[1] and self.director.scene is not None else None
        y = TOP - 8
        if playing:
            r = pygame.Rect(MARGIN, y, W - 2 * MARGIN, 64)
            pygame.draw.rect(surf, PALE, r, border_radius=20)
            _text(surf, "■  Stop " + dict(items).get(playing, playing), 24, INK, left=(r.left + 24, r.centery))
            self.hits.insert(0, (r, ("stop_emote",)))
            y += 74
        for name, label in items:
            r = pygame.Rect(MARGIN, y, W - 2 * MARGIN, 64)
            pygame.draw.rect(surf, PICKED if name == playing else TILE, r, border_radius=20)
            pygame.draw.rect(surf, EDGE, r, 2, border_radius=20)
            _text(surf, ("♪  " if name == playing else "") + label, 24, INK, left=(r.left + 24, r.centery))
            self.hits.insert(0, (r, ("emote", name)))
            y += 74
        if not items:
            _text(surf, "No scenes have pictures on this screen yet.", 20, SOFT, center=(W // 2, TOP + 40),
                  bold=False)
        _text(surf, "15 s, then back to what she was doing", 17, SOFT, center=(W // 2, min(H - 24, y + 20)),
              bold=False)

    def _voice(self, surf, now, W, H):
        self._header(surf, W, "Voice", back=self._up(), now=now)
        d = self.voices.snapshot()
        self._pick(surf, W, H, d, d["voices"], "voice", "Tap one and she says hello in it.")

    def _personality(self, surf, now, W, H):
        self._header(surf, W, "Personality", back=self._up(), now=now)
        d = self.tones.snapshot()
        self._pick(surf, W, H, d, [(o, o, ABOUT.get(o, "")) for o in d["all"]], "personality",
                   "Until midnight, as you asked her." if d["until"] else "Or tell her: “be sweet”, “always be sweet”.")

    def _pick(self, surf, W, H, d, choices, what, hint):
        """One of a few, from Home Assistant: up to five as tall as they like, more of them lower, so that eight fit."""
        choices = choices[:8]
        y, step = TOP, min(92, (H - 48 - TOP) // max(1, len(choices)))
        h = step - (10 if step == 92 else 8)
        mid = h / 82
        if not choices:
            _text(surf, "Home Assistant is not answering." if d["ok"] is False else "One moment...", 21, SOFT, center=(W // 2, TOP + 40), bold=False)
            return
        for key, name, about in choices:
            on = key == (d["wanted"] or d["chosen"])
            r = pygame.Rect(MARGIN, y, W - 2 * MARGIN, h)
            pygame.draw.rect(surf, PICKED if on else TILE, r, border_radius=22)
            pygame.draw.rect(surf, PINK if on else EDGE, r, 2, border_radius=22)
            _text(surf, name, 25 if h > 60 else 22, INK, left=(r.left + 24, r.top + round((30 if about else 41) * mid)))
            if about:
                _text(surf, about, 17 if h > 60 else 15, SOFT, left=(r.left + 24, r.top + round(58 * mid)), bold=False)
            if on:
                c = (r.right - 38, r.centery)
                pygame.draw.circle(surf, PALE if d["wanted"] else PINK, c, 17)
                if not d["wanted"]:
                    pygame.draw.lines(surf, WHITE, False, [(c[0] - 8, c[1]), (c[0] - 2, c[1] + 6), (c[0] + 8, c[1] - 6)], 4)
            self.hits.insert(0, (r, (what, key)))
            y += step
        _text(surf, d["note"] or hint, 17, INK if d["note"] else SOFT, center=(W // 2, min(H - 24, y + 16)), bold=False)

    def _chat(self, surf, now, W, H):
        self._header(surf, W, "Chat", back=self._up(), now=now)
        heard, reply = self.status.get("last_text"), self.status.get("last_reply")
        x, y, width = MARGIN + 8, TOP - 4, W - 2 * MARGIN - 32
        if not heard and not reply:
            _text(surf, "Nothing yet: say “Hey Nyx”", 21, SOFT, center=(W // 2, TOP + 40), bold=False)
            _text(surf, "or tap her to talk.", 21, SOFT, center=(W // 2, TOP + 72), bold=False)
        for who, words, pale in (("You", heard, True), ("Nyx", reply, False)):
            if not words:
                continue
            lines = _wrap(words, 20, width)
            lines = lines[:6]
            h = 46 + 26 * len(lines)
            box = pygame.Rect(x, y, W - 2 * MARGIN - 16, h)
            pygame.draw.rect(surf, PALE if pale else TILE, box, border_radius=18)
            _text(surf, who, 14, SOFT, left=(box.left + 14, box.top + 18), bold=False)
            for i, line in enumerate(lines):
                _text(surf, line, 20, INK, left=(box.left + 14, box.top + 52 + 26 * i), bold=False)
            y += h + 10
        _text(surf, "the last thing she heard; the phone keeps the chat", 16, SOFT,
              center=(W // 2, H - 24), bold=False)

    def _music(self, surf, now, W, H):
        self._header(surf, W, "Music", back=self._up(), now=now)
        if self.media is None:
            return
        d = self.media.snapshot(now)
        if d.get("ok") is False:
            _text(surf, "Home Assistant is not answering.", 21, SOFT, center=(W // 2, TOP + 40), bold=False)
            return
        art = pygame.Rect(0, 0, 208, 208)
        art.midtop = (W // 2, TOP)
        pygame.draw.rect(surf, PALE, art, border_radius=20)
        cover = self.media.cover()
        if cover is not None:
            surf.blit(pygame.transform.smoothscale(cover, (art.w - 8, art.h - 8)), (art.left + 4, art.top + 4))
        else:
            _note(surf, art.centerx, art.centery - 4, 32, SOFT, 5)
        idle = d.get("state") in (None, "idle", "off", "standby", "unavailable")
        title = d.get("title") or ("Nothing playing" if idle else "")
        artist = d.get("artist") or ""
        _text(surf, title[:26], 26, INK, center=(W // 2, art.bottom + 34))
        _text(surf, artist[:30], 18, SOFT, center=(W // 2, art.bottom + 62), bold=False)
        vol = d.get("volume")
        who = d.get("friendly") or getattr(self.media, "entity", "")
        _text(surf, who, 15, SOFT, center=(W // 2, art.bottom + 88), bold=False)
        cy = art.bottom + 140
        for dx, what in ((-112, "prev"), (0, "play_pause"), (112, "next")):
            big = what == "play_pause"
            r = 40 if big else 34
            pygame.draw.circle(surf, PINK if big else PALE, (W // 2 + dx, cy), r)
            c = WHITE if big else INK
            if big and d.get("state") == "playing":
                pygame.draw.rect(surf, c, (W // 2 + dx - 13, cy - 16, 9, 32), border_radius=2)
                pygame.draw.rect(surf, c, (W // 2 + dx + 4, cy - 16, 9, 32), border_radius=2)
            elif big:
                pygame.draw.polygon(surf, c, [(W // 2 + dx - 12, cy - 17), (W // 2 + dx - 12, cy + 17),
                                              (W // 2 + dx + 17, cy)])
            else:
                sign = 1 if what == "next" else -1
                cx = W // 2 + dx
                for k in (0, 14):                     # two chevrons (prev: pointing left)
                    tip = cx + sign * (k - 2)
                    pygame.draw.polygon(surf, c, [(tip - sign * 12, cy - 12), (tip - sign * 12, cy + 12),
                                                  (tip + sign * 2, cy)])
            self.hits.insert(0, (pygame.Rect(W // 2 + dx - r - 8, cy - r - 8, 2 * r + 16, 2 * r + 16),
                                 ("music", what)))
        bar = pygame.Rect(44, cy + 62, W - 88, 8)
        pygame.draw.rect(surf, PALE, bar, border_radius=4)
        dur = d.get("duration") or 0
        pos = d.get("position") or 0
        if d.get("state") == "playing":                    # HA's position is as of the poll
            pos = pos + max(0.0, now - (d.get("fetched_at") or now))
        if dur:
            frac = max(0.0, min(1.0, pos / dur))
            pygame.draw.rect(surf, PINK, pygame.Rect(bar.left, bar.top, int(bar.width * frac), bar.height),
                             border_radius=4)
            _text(surf, f"{int(pos) // 60}:{int(pos) % 60:02d} / {int(dur) // 60}:{int(dur) % 60:02d}",
                  15, SOFT, center=(W // 2, bar.bottom + 18), bold=False)
        for dx, what in ((-1, "vol_down"), (1, "vol_up")):
            r = pygame.Rect(0, 0, 46, 46)
            r.center = (W // 2 + dx * 74, bar.bottom + 54)
            pygame.draw.rect(surf, PALE, r, border_radius=16)
            _text(surf, "−" if what == "vol_down" else "+", 26, INK, center=r.center)
            self.hits.insert(0, (r.inflate(10, 10), ("music", what)))
        _text(surf, f"{round(vol * 100):d}%" if isinstance(vol, (int, float)) else "", 20, SOFT,
              center=(W // 2, bar.bottom + 54), bold=False)

    # ---- taps
    @staticmethod
    def button(pos, size=(480, 640)):
        """Whether pos is on the corner button (it stays live over the clock screen's card, which would otherwise
        take that press as a tap beside itself and close)."""
        W, H = size
        return pygame.Rect(W - 40 - 26, H - 40 - 26, 52, 52).inflate(16, 16).collidepoint(pos)

    def tap(self, pos, now):
        """True if the press was the menu's (then it is not a tap on her)."""
        if now - self.pressed_at < PRESS_GAP_S:
            return True
        for rect, action in self.hits:
            if not rect.collidepoint(pos):
                continue
            self.pressed_at = now
            self._do(action, now)
            return True
        if self.open:
            self.pressed_at = now
            return True                                   # the page swallows it; nothing behind it
        return False

    def _do(self, action, now):
        what = action[0]
        if what == "button":
            if self.open:
                self.close(now, "button")
            else:
                self.source = "tap"
                self.show("grid", now)
        elif what == "back":
            if self.face is not None and self.face.on:
                self.close(now, "back")
                self.face.open_split(now)
            elif self.page == "grid":
                self.close(now, "back")
            else:
                self.show("grid", now)
        elif what == "inside":
            pass
        elif what == "tile":
            key = action[1]
            if key == "look":
                self.close(now, key)                      # (she changes in sight)
                self.change_look(now)
            elif key == "clock":
                self.close(now, key)
                self.face.set(True, now, "menu")
            elif key in TAB:
                self.close(now, key)
                self.clock.show(TAB[key], now)
            else:
                self.show(key, now)
        elif what == "auto":
            self.face.auto(action[1], now)
        elif what == "voice":
            self.opened_at = now
            self.voices.choose(action[1])
        elif what == "personality":
            self.opened_at = now
            self.tones.choose(action[1])
        elif what == "emote":
            name = action[1]
            if self.director.emote(name, now):
                self.played = (name, now + 15.0)
                self.log(f"emote: {name}")
                self.close(now, "emote")
            else:
                self.log(f"emote: {name} can't play")
        elif what == "stop_emote":
            self.director.stop_emote(now)
            self.played = (None, 0.0)
            self.log("emote: stopped")
        elif what == "music":
            if self.media is not None:
                self.media.act(action[1])
