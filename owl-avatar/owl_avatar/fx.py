"""Nyx's little effects and the ribbon at the top of the screen, all drawn in code with pygame (no image files):
music notes, steam, sparkles, hearts, crumbs, rain, snow, sun glints, a sweat drop, zzz, a "!", the gum bubble and
its pop, and the sparkle twirl that hides an outfit change. Sprites are drawn four times larger and scaled down, for
soft edges. Particles live a few seconds; FX.live says whether any are still on screen (the app then keeps
redrawing).
"""
import math, os, random, time

import pygame

PINK, ROSE, BLUE, LAVENDER = (255, 172, 206), (255, 128, 178), (160, 205, 255), (205, 180, 255)
WHITE, GOLD, CREAM, TAN = (255, 250, 252), (255, 224, 140), (255, 240, 225), (214, 170, 120)
PASTELS = (PINK, BLUE, LAVENDER)
SS = 4                                                       # supersampling


def _sprite(w, h, draw):
    big = pygame.Surface((w * SS, h * SS), pygame.SRCALPHA)
    draw(big, SS)
    return pygame.transform.smoothscale(big, (w, h))


def _star(r, color):
    def d(s, k):
        c = s.get_width() / 2
        R, q = c * 0.98, c * 0.22
        pts = []
        for i in range(8):
            a = math.pi / 4 * i - math.pi / 2
            rr = R if i % 2 == 0 else q
            pts.append((c + rr * math.cos(a), c + rr * math.sin(a)))
        pygame.draw.polygon(s, color, pts)
        pygame.draw.circle(s, WHITE, (c, c), q * 0.9)
    return _sprite(2 * r, 2 * r, d)


def _heart(w, color):
    def d(s, k):
        W = s.get_width()
        r = W * 0.26
        pygame.draw.circle(s, color, (W * 0.29, W * 0.32), r)
        pygame.draw.circle(s, color, (W * 0.71, W * 0.32), r)
        pygame.draw.polygon(s, color, [(W * 0.05, W * 0.40), (W * 0.95, W * 0.40), (W * 0.5, W * 0.92)])
        pygame.draw.circle(s, WHITE, (W * 0.26, W * 0.26), W * 0.07)
    return _sprite(w, w, d)


def _note(w, color, double=False):
    def d(s, k):
        W, H = s.get_size()
        heads = [(W * 0.28, H * 0.80)] + ([(W * 0.78, H * 0.70)] if double else [])
        for hx, hy in heads:
            pygame.draw.ellipse(s, color, (hx - W * 0.2, hy - H * 0.1, W * 0.4, H * 0.2))
            pygame.draw.line(s, color, (hx + W * 0.17, hy), (hx + W * 0.17, hy - H * 0.62), max(2, int(W * 0.08)))
        if double:
            x1, x2 = heads[0][0] + W * 0.17, heads[1][0] + W * 0.17
            pygame.draw.polygon(s, color, [(x1, H * 0.18), (x2, H * 0.08), (x2, H * 0.2), (x1, H * 0.3)])
        else:
            x = heads[0][0] + W * 0.17
            pygame.draw.polygon(s, color, [(x, H * 0.18), (x + W * 0.36, H * 0.38), (x + W * 0.3, H * 0.46),
                                           (x, H * 0.3)])
    return _sprite(w if not double else int(w * 1.4), int(w * 1.6), d)


def _blob(r, color, alpha):
    def d(s, k):
        c = s.get_width() / 2
        for i in range(6, 0, -1):
            pygame.draw.circle(s, (*color, int(alpha * 0.32)), (c, c), c * i / 6)
    return _sprite(2 * r, 2 * r, d)


def _drop(w, color):
    def d(s, k):
        W, H = s.get_size()
        pygame.draw.circle(s, color, (W / 2, H * 0.68), W * 0.42)
        pygame.draw.polygon(s, color, [(W / 2, 0), (W * 0.1, H * 0.62), (W * 0.9, H * 0.62)])
        pygame.draw.circle(s, WHITE, (W * 0.38, H * 0.66), W * 0.12)
    return _sprite(w, int(w * 1.5), d)


def _streak(h, color):
    def d(s, k):
        W, H = s.get_size()
        pygame.draw.line(s, color, (W / 2, 0), (W / 2, H), max(1, W // 2))
    return _sprite(3, h, d)


def _flake(r):
    def d(s, k):
        c = s.get_width() / 2
        pygame.draw.circle(s, WHITE, (c, c), c * 0.55)
        for i in range(6):
            a = math.pi / 3 * i
            pygame.draw.line(s, WHITE, (c, c), (c + c * math.cos(a), c + c * math.sin(a)), max(2, int(k * 0.8)))
    return _sprite(2 * r, 2 * r, d)


def _ripple(w, h, color):
    """A flat ring on the ground."""
    return _sprite(w, h, lambda s, k: pygame.draw.ellipse(s, color, s.get_rect(), max(1, round(k * 2.2))))


def _dot(r, color):
    return _sprite(2 * r, 2 * r, lambda s, k: pygame.draw.circle(s, color, (s.get_width() / 2,) * 2, s.get_width() / 2))


SPLAT_LOBES = ((-0.30, -0.10, 0.16), (0.30, -0.05, 0.15), (-0.18, 0.25, 0.14), (0.20, 0.27, 0.13), (0.0, -0.28, 0.12), (-0.40, 0.15, 0.09), (0.42, 0.18, 0.08))     # (dx, dy, r) x its width


SPLAT_DRIPS = ((-0.17, 0.62, 0.055), (0.13, 0.48, 0.045))      # (dx x W, length x H, half width x W)


def _splat(w, h):
    """Burst gum stuck over her lips, goopy: a glossy film (a middle and lobes round it) in the top part, two drips
    hanging from it, a darker edge, a shine. Its film's middle is at 0.28 of its height."""
    def d(s, k):
        W, H = s.get_size()
        cx, cy = W / 2, H * 0.28
        fh = W * 0.73
        parts = [(0.0, 0.0, 0.32)] + list(SPLAT_LOBES)
        for col, grow in (((235, 112, 170, 225), W * 0.035), ((255, 165, 208, 215), 0)):
            for dx, dy, r in parts:
                pygame.draw.circle(s, col, (cx + dx * W, cy + dy * fh), r * W + grow)
            for dx, ln, hw in SPLAT_DRIPS:
                x, y1 = cx + dx * W, cy + ln * H
                pygame.draw.rect(s, col, (x - hw * W - grow, cy, 2 * (hw * W + grow), y1 - cy))
                pygame.draw.circle(s, col, (x, y1), hw * W * 1.5 + grow)
        pygame.draw.ellipse(s, (255, 240, 248, 210), (cx - W * 0.22, cy - fh * 0.28, W * 0.18, fh * 0.12))
    return _sprite(w, h, d)


def _bang(h, color):
    def d(s, k):
        W, H = s.get_size()
        pygame.draw.rect(s, color, (W * 0.3, 0, W * 0.4, H * 0.66), border_radius=int(W * 0.2))
        pygame.draw.circle(s, color, (W / 2, H * 0.87), W * 0.22)
    return _sprite(int(h * 0.4), h, d)


def _text(t, size, color, bold=True):
    return _font(size, bold).render(t, True, color)


_FONTS = {}
FONT_FILES = ("/usr/share/fonts/opentype/urw-base35/URWGothic-Demi.otf",
              "/usr/share/fonts/opentype/urw-base35/URWGothic-Book.otf")


def _font(size, bold=True):
    """A round, friendly font: URW Gothic (on Raspberry Pi OS), else DejaVu Sans."""
    key = (size, bold)
    if key not in _FONTS:
        files = FONT_FILES if bold else FONT_FILES[::-1]
        path = next((p for p in files if os.path.exists(p)), None) or pygame.font.match_font("dejavusans", bold=bold)
        _FONTS[key] = pygame.font.Font(path, size)
    return _FONTS[key]


class P:
    """One particle: a sprite moving from (x, y) by (vx, vy) px/s plus gravity and sway, fading in and out."""
    __slots__ = ("img", "x", "y", "vx", "vy", "g", "t0", "life", "sway", "sf", "grow", "alpha", "pop", "fade",
                 "stuck", "fall", "back", "depth")

    def __init__(self, img, x, y, t0, life, vx=0.0, vy=0.0, g=0.0, sway=0.0, sf=0.6, grow=(1.0, 1.0), alpha=255,
                 pop=False, fade=0.25, stuck=False):
        self.img, self.x, self.y, self.t0, self.life = img, x, y, t0, life
        self.vx, self.vy, self.g, self.sway, self.sf, self.grow = vx, vy, g, sway, sf, grow
        self.alpha, self.pop, self.fade, self.stuck = alpha, pop, fade, stuck   # stuck: there at once, fades out
        self.fall, self.back, self.depth = -1.0, False, 1.0   # lands this long after t0 (-1: never), behind her, 0 far..1 near

    def draw(self, dst, now, off):
        a = (now - self.t0)
        u = a / self.life
        if 0 <= self.fall <= a:                              # landed: a flake lying on the ground, melting
            x = self.x + self.vx * self.fall + self.sway * math.sin(2 * math.pi * self.sf * self.fall + self.x)
            y = self.y + self.vy * self.fall
            k = 1 - (a - self.fall) / SETTLE_S
            sc = 0.5 + 0.5 * self.depth
            w, h = self.img.get_size()
            img = pygame.transform.smoothscale(self.img, (max(1, int(w * sc)), max(1, int(h * sc))))
            img.set_alpha(int(self.alpha * max(0.0, k)))
            dst.blit(img, (x - img.get_width() / 2 + off[0], y - img.get_height() / 2 + off[1]))
            return
        x = self.x + self.vx * a + self.sway * math.sin(2 * math.pi * self.sf * a + self.x)
        y = self.y + self.vy * a + 0.5 * self.g * a * a
        if self.pop:                                         # twinkle: grow in, shrink out
            sc = math.sin(math.pi * min(1.0, u)) * self.grow[1]
            k = 1.0
        else:
            sc = self.grow[0] + (self.grow[1] - self.grow[0]) * u
            f = self.fade
            k = min(1.0, u / f if f and not self.stuck else 1.0, (1 - u) / f if f else 1.0)
        if sc <= 0.05 or k <= 0:
            return
        img = self.img
        if abs(sc - 1.0) > 0.03:
            w, h = img.get_size()
            img = pygame.transform.smoothscale(img, (max(1, int(w * sc)), max(1, int(h * sc))))
        al = int(self.alpha * max(0.0, k))
        if al < 255:
            img = img.copy() if img is self.img else img
            img.set_alpha(al)
        dst.blit(img, (x - img.get_width() / 2 + off[0], y - img.get_height() / 2 + off[1]))


SETTLE_S = 7          # a snowflake lies on the ground this long, melting
IN_FRONT = 0.4        # of the rain, this much falls past the screen's bottom in front of her (her feet are below it)


class FX:
    """The particles. update(now, effects, bursts) each frame: effects are (name, (x, y)) emitters on now, bursts
    (id, name, (x, y)) one-off puffs (each id spawns once)."""

    RATE = {"steam": 0.45, "notes": 0.75, "notes-lots": 0.28, "sparkles": 0.35, "hearts": 0.35, "crumbs": 0.12,
            "rain": 0.018, "snow": 0.14, "sunglints": 0.12, "sweat": 2.6, "zzz": 1.3, "breath": 0.35}

    def __init__(self, rng=None):
        self.rng = rng or random.Random()
        self.parts, self.next, self.seen, self._spr = [], {}, set(), {}
        self.side = 1
        self.gkind, self.gy0 = None, None

    def ground(self, kind, far):
        """The setting's ground ("wet", "snow", ...; None: none the weather lands on) and its far edge's y. On
        parliament's waist-up screen her feet are below the bottom, so everything landing on it is behind her."""
        self.gkind, self.gy0 = kind, far

    def _lands(self, p, H=640):
        if self.gkind is None or self.gy0 is None or self.gy0 >= H or self.rng.random() < IN_FRONT:
            return
        land = self.gy0 + (H - self.gy0) * math.sqrt(self.rng.random())      # nearer ground: more of the screen
        p.fall, p.back, p.depth = (land - p.y) / p.vy, True, (land - self.gy0) / max(1, H - self.gy0)

    def _splash(self, d, now):
        """A raindrop hitting the ground: a ripple spreading on it and a couple of droplets jumping up."""
        x, y = d.x + d.vx * d.fall, d.y + d.vy * d.fall
        sz = 0.45 + 0.75 * d.depth
        r = P(self.spr(("ripple", 30, 9, (225, 240, 255))), x, y, now, 0.5, grow=(0.3 * sz, 1.3 * sz), alpha=220,
              fade=0.5)
        r.back = True
        self.parts.append(r)
        for _ in range(2):
            q = P(self.spr(("dot", 2, (225, 240, 255))), x + self.rng.uniform(-4, 4) * sz, y, now, 0.3,
                  vx=self.rng.uniform(-40, 40) * sz, vy=self.rng.uniform(-70, -40) * sz, g=520, alpha=200, fade=0.3)
            q.back = True
            self.parts.append(q)

    def spr(self, key):
        if key not in self._spr:
            name, *a = key
            self._spr[key] = {"star": _star, "heart": _heart, "note": _note, "blob": _blob, "drop": _drop,
                              "streak": _streak, "flake": _flake, "dot": _dot, "bang": _bang, "splat": _splat,
                              "text": _text, "ripple": _ripple}[name](*a)
        return self._spr[key]

    @property
    def live(self):
        return bool(self.parts)

    def clear(self):
        self.parts.clear()
        self.next.clear()

    def update(self, now, effects=(), bursts=()):
        on = set()
        for name, origin in effects:
            key = (name, tuple(origin))
            on.add(key)
            if now >= self.next.get(key, 0.0):
                self._emit(name, origin, now)
                r = self.RATE.get(name, 1.0)
                self.next[key] = now + r * self.rng.uniform(0.7, 1.3)
        for key in list(self.next):
            if key not in on:
                del self.next[key]
        for bid, name, origin in bursts:
            if bid not in self.seen:
                self.seen.add(bid)
                self._burst(name, origin, now)
        if len(self.seen) > 200:
            self.seen = set(list(self.seen)[-50:])
        splashed = [p for p in self.parts if p.fall >= 0 and p.life < 2 and now - p.t0 >= p.fall]   # rain landed
        self.parts = [p for p in self.parts if now - p.t0 < p.life and not (p.fall >= 0 and p.life < 2
                                                                             and now - p.t0 >= p.fall)]
        for p in splashed:
            self._splash(p, now)

    def draw(self, dst, now, off=(0, 0), back=False):
        """The particles in front of her, or (back) behind her: the weather landing on the ground."""
        for p in self.parts:
            if p.back == back:
                p.draw(dst, now, off)

    # ------------------------------------------------------------------ the effects
    def _emit(self, name, o, now):
        R, ox, oy = self.rng, o[0], o[1]
        add = self.parts.append
        if name == "steam":
            add(P(self.spr(("blob", 16, (236, 240, 255), 255)), ox + R.uniform(-8, 8), oy, now, 2.8, vy=-40, sway=8,
                  sf=0.5, grow=(0.6, 1.8), alpha=255, fade=0.35))
        elif name in ("notes", "notes-lots"):
            self.side = -self.side
            c = R.choice(PASTELS)
            img = self.spr(("note", 24, c, R.random() < 0.4))
            x = ox + self.side * R.uniform(100, 140)
            add(P(img, x, oy + R.uniform(-30, 40), now, 3.0, vx=self.side * 8, vy=-40, sway=8, sf=0.7,
                  grow=(0.8, 1.1)))
        elif name in ("sparkles", "sunglints"):
            c = R.choice((GOLD, WHITE, PINK)) if name == "sparkles" else R.choice((GOLD, GOLD, WHITE))
            w = 170 if name == "sparkles" else 230
            add(P(self.spr(("star", 9, c)), ox + R.uniform(-w, w), oy + R.uniform(-w * 0.8, w * 0.8), now,
                  R.uniform(0.7, 1.1), pop=True, grow=(1, R.uniform(0.6, 1.3))))
        elif name == "hearts":
            add(P(self.spr(("heart", 18, R.choice((PINK, ROSE)))), ox + R.uniform(-20, 20), oy, now, 1.6,
                  vx=R.uniform(-10, 10), vy=-50, sway=5, grow=(0.6, 1.1)))
        elif name == "crumbs":
            add(P(self.spr(("dot", 2, TAN)), ox + R.uniform(-12, 12), oy, now, 0.7, vx=R.uniform(-15, 15), vy=-10,
                  g=160, fade=0.2))
        elif name == "rain":
            p = P(self.spr(("streak", 26, (200, 228, 255))), R.uniform(0, 520), -30, now, 1.0, vx=-60, vy=720,
                  alpha=190, fade=0.05)
            self._lands(p)                                   # or on the ground, splashing
            add(p)
        elif name == "snow":
            p = P(self.spr(("flake", R.choice((3, 4, 5)))), R.uniform(0, 480), -10, now, 15, vy=R.uniform(38, 55),
                  sway=14, sf=0.25, alpha=230, fade=0.05)
            self._lands(p)
            if p.fall >= 0:
                p.life = p.fall + SETTLE_S                   # it lies on the ground a while, melting
            add(p)
        elif name == "sweat":
            add(P(self.spr(("drop", 12, (170, 215, 255))), ox, oy, now, 1.1, vy=18, alpha=230, fade=0.3))
        elif name == "zzz":
            add(P(self.spr(("text", "z", 26, LAVENDER)), ox, oy, now, 2.6, vx=22, vy=-30, sway=4, grow=(0.6, 1.3)))
        elif name == "breath":
            add(P(self.spr(("blob", 12, WHITE, 160)), ox + R.uniform(-5, 5), oy, now, 1.4, vy=-30, sway=4,
                  grow=(0.5, 1.5), alpha=180))

    def _burst(self, name, o, now):
        R, ox, oy = self.rng, o[0], o[1]
        add = self.parts.append
        if name == "sparkle-pop":
            for i in range(7):
                a = 2 * math.pi * i / 7 + R.uniform(-0.3, 0.3)
                add(P(self.spr(("star", 9, R.choice((GOLD, WHITE, PINK)))), ox + 30 * math.cos(a),
                      oy + 30 * math.sin(a), now, 0.8, vx=70 * math.cos(a), vy=70 * math.sin(a), pop=True,
                      grow=(1, 1.1)))
        elif name in ("pop", "gum-pop"):                       # gum-pop: the bubble, its gum left on her lips
            for i in range(10):
                a = 2 * math.pi * i / 10
                add(P(self.spr(("dot", 4, PINK)), ox, oy, now, 0.35, vx=170 * math.cos(a), vy=170 * math.sin(a),
                      fade=0.3))
            if name == "gum-pop":
                add(P(self.spr(("splat", 44, 56)), ox, oy + 14, now, 2.6, grow=(0.92, 1.0), fade=0.35, stuck=True))
            add(P(self.spr(("star", 22, WHITE)), ox, oy, now, 0.3, pop=True))
        elif name == "bang":
            add(P(self.spr(("bang", 34, ROSE)), ox, oy - 20, now, 0.9, pop=True, grow=(1, 1.2)))
        elif name == "sweat":
            self._emit("sweat", o, now)
        elif name == "hearts":
            for _ in range(3):
                self._emit("hearts", o, now)


def draw_bubble(dst, origin, s, off=(0, 0)):
    """The gum bubble at her lips, s = 0..1 of its full size."""
    if s <= 0.02:
        return
    r = 5 + 38 * s
    d = int(2 * r + 4)
    big = pygame.Surface((d * 2, d * 2), pygame.SRCALPHA)
    c = d
    pygame.draw.circle(big, (255, 150, 200, 215), (c, c), r * 2)
    pygame.draw.circle(big, (255, 190, 222, 255), (c, c), r * 2, max(2, int(r * 0.18)))
    pygame.draw.ellipse(big, (255, 255, 255, 190), (c - r * 1.2, c - r * 1.35, r * 0.75, r * 0.5))
    img = pygame.transform.smoothscale(big, (d, d))
    dst.blit(img, (origin[0] - d / 2 + off[0], origin[1] - d / 2 + r * 0.3 + off[1]))   # hangs a little below her lips


def draw_twirl(dst, p, center=(240, 400), stars=None):
    """The sparkle twirl over an outfit change, p = 0..1: sparkles spiral in around her and a soft pink flash peaks
    halfway (when the new outfit swaps in)."""
    if not 0 <= p <= 1:
        return
    flash = math.sin(math.pi * p) ** 3
    if flash > 0.02:
        veil = pygame.Surface(dst.get_size(), pygame.SRCALPHA)
        veil.fill((255, 214, 236, int(215 * flash)))
        dst.blit(veil, (0, 0))
    n = 16
    for i in range(n):
        a = 2 * math.pi * i / n + p * 2 * math.pi * 1.4
        rr = 1 - 0.55 * p
        x = center[0] + 175 * rr * math.cos(a)
        y = center[1] + 250 * rr * math.sin(a) * 0.9
        tw = 0.6 + 0.4 * math.sin(p * 25 + i * 1.7)
        img = stars[i % len(stars)]
        if tw < 0.98:
            w, h = img.get_size()
            img = pygame.transform.smoothscale(img, (max(1, int(w * tw)), max(1, int(h * tw))))
        dst.blit(img, (x - img.get_width() / 2, y - img.get_height() / 2))


def twirl_stars(fx):
    return [fx.spr(("star", 16, c)) for c in (GOLD, WHITE, PINK, LAVENDER)]


# ---------------------------------------------------------------------- the ribbon
RIBBON_H = 40


def _icon(kind, night=False, w=30):
    """A small pastel weather or mood icon."""
    def sun(s, k, cx, cy, r):
        for i in range(8):
            a = math.pi / 4 * i
            pygame.draw.line(s, GOLD, (cx + r * 1.35 * math.cos(a), cy + r * 1.35 * math.sin(a)),
                             (cx + r * 1.75 * math.cos(a), cy + r * 1.75 * math.sin(a)), 2 * k)
        pygame.draw.circle(s, GOLD, (cx, cy), r)

    def moon(s, k, cx, cy, r, bg=None):
        pygame.draw.circle(s, (255, 236, 170), (cx, cy), r)
        pygame.draw.circle(s, (0, 0, 0, 0), (cx + r * 0.55, cy - r * 0.35), r * 0.85)

    def cloud(s, k, cx, cy, r, col=(232, 236, 250)):
        pygame.draw.circle(s, col, (cx - r * 0.55, cy + r * 0.15), r * 0.55)
        pygame.draw.circle(s, col, (cx + r * 0.1, cy - r * 0.2), r * 0.72)
        pygame.draw.circle(s, col, (cx + r * 0.7, cy + r * 0.2), r * 0.5)
        pygame.draw.rect(s, col, (cx - r * 0.55, cy + r * 0.1, r * 1.25, r * 0.6), border_radius=int(r * 0.3))

    def d(s, k):
        W = s.get_width()
        c = W / 2
        if kind == "sunny":
            sun(s, k, c, c, W * 0.22)
        elif kind == "clear-night":
            moon(s, k, c, c, W * 0.34)
            pygame.draw.circle(s, WHITE, (W * 0.85, W * 0.2), W * 0.04)
            pygame.draw.circle(s, WHITE, (W * 0.78, W * 0.7), W * 0.03)
        elif kind == "partlycloudy":
            if night:
                moon(s, k, W * 0.62, W * 0.35, W * 0.24)
            else:
                sun(s, k, W * 0.62, W * 0.35, W * 0.16)
            cloud(s, k, W * 0.42, W * 0.6, W * 0.32)
        elif kind in ("cloudy", "fog", "windy", "rainy", "lightning", "snowy"):
            top = kind in ("rainy", "lightning", "snowy")
            col = (205, 212, 232) if top else (232, 236, 250)
            if kind == "fog":
                for i, y in enumerate((0.35, 0.55, 0.75)):
                    pygame.draw.line(s, (220, 226, 240), (W * (0.12 + 0.08 * i), W * y), (W * (0.88 - 0.06 * i), W * y),
                                     3 * k)
            elif kind == "windy":
                for y, l in ((0.35, 0.75), (0.55, 0.9), (0.75, 0.6)):
                    pygame.draw.line(s, BLUE, (W * 0.1, W * y), (W * l, W * y), 3 * k)
                    pygame.draw.arc(s, BLUE, (W * l - W * 0.1, W * y - W * 0.2, W * 0.2, W * 0.2), -math.pi / 2,
                                    math.pi, 3 * k)
            else:
                cloud(s, k, W * 0.5, W * (0.38 if top else 0.5), W * 0.36, col)
            if kind == "rainy":
                for x in (0.3, 0.5, 0.7):
                    pygame.draw.line(s, BLUE, (W * x, W * 0.72), (W * (x - 0.06), W * 0.94), 3 * k)
            elif kind == "snowy":
                for x, y in ((0.3, 0.8), (0.5, 0.9), (0.7, 0.8)):
                    pygame.draw.circle(s, WHITE, (W * x, W * y), W * 0.06)
            elif kind == "lightning":
                pygame.draw.polygon(s, GOLD, [(W * 0.55, W * 0.62), (W * 0.38, W * 0.82), (W * 0.5, W * 0.82),
                                              (W * 0.42, W * 1.0), (W * 0.66, W * 0.74), (W * 0.53, W * 0.74)])
        elif kind == "heart":
            pygame.draw.circle(s, PINK, (W * 0.33, W * 0.38), W * 0.2)
            pygame.draw.circle(s, PINK, (W * 0.67, W * 0.38), W * 0.2)
            pygame.draw.polygon(s, PINK, [(W * 0.15, W * 0.46), (W * 0.85, W * 0.46), (W * 0.5, W * 0.86)])
        elif kind == "star":
            pts = [(c + (W * 0.45 if i % 2 == 0 else W * 0.2) * math.cos(math.pi / 5 * i - math.pi / 2),
                    c + (W * 0.45 if i % 2 == 0 else W * 0.2) * math.sin(math.pi / 5 * i - math.pi / 2))
                   for i in range(10)]
            pygame.draw.polygon(s, GOLD, pts)
        elif kind == "sparkle":
            pts = [(c + (W * 0.48 if i % 2 == 0 else W * 0.12) * math.cos(math.pi / 4 * i - math.pi / 2),
                    c + (W * 0.48 if i % 2 == 0 else W * 0.12) * math.sin(math.pi / 4 * i - math.pi / 2))
                   for i in range(8)]
            pygame.draw.polygon(s, GOLD, pts)
        elif kind == "cup":
            pygame.draw.rect(s, CREAM, (W * 0.2, W * 0.35, W * 0.48, W * 0.45), border_radius=int(W * 0.1))
            pygame.draw.circle(s, CREAM, (W * 0.72, W * 0.55), W * 0.12, 3 * k)
            for x in (0.35, 0.52):
                pygame.draw.arc(s, (255, 255, 255), (W * x, W * 0.08, W * 0.1, W * 0.22), -math.pi / 2, math.pi / 2,
                                2 * k)
        elif kind == "moon":
            moon(s, k, c, c, W * 0.34)
        elif kind == "cloud":
            cloud(s, k, c, c, W * 0.36)
    return _sprite(w, w, d)


# HA's weather states -> icon
WEATHER_ICON = {"sunny": "sunny", "clear-night": "clear-night", "partlycloudy": "partlycloudy", "cloudy": "cloudy",
                "fog": "fog", "rainy": "rainy", "pouring": "rainy", "lightning": "lightning",
                "lightning-rainy": "lightning", "snowy": "snowy", "snowy-rainy": "snowy", "hail": "snowy",
                "windy": "windy", "windy-variant": "windy"}
# her mood (a word) -> icon
MOOD_ICON = {"happy": "heart", "cozy": "cup", "sleepy": "moon", "playful": "star", "shy": "heart",
             "excited": "sparkle", "bored": "cloud"}


class Ribbon:
    """The band across the top: the weather on the left, the time in the middle, her mood on the right. Drawn once
    and kept until the minute, the weather or the mood changes."""

    def __init__(self, clock24=False):
        self.clock24 = clock24
        self.key, self.surf, self.icons = None, None, {}

    def _ic(self, kind, night=False):
        k = (kind, night)
        if k not in self.icons:
            self.icons[k] = _icon(kind, night)
        return self.icons[k]

    def surface(self, now, weather=None, mood=None, night=False):
        lt = time.localtime(now)
        if self.clock24:
            clock = f"{lt.tm_hour:02d}:{lt.tm_min:02d}"
        else:
            clock = f"{(lt.tm_hour % 12) or 12}:{lt.tm_min:02d}"
        wkey = (weather.get("condition"), weather.get("temperature")) if weather else None
        key = (clock, wkey, mood, night)
        if key == self.key:
            return self.surf
        W, H = 480, RIBBON_H
        s = pygame.Surface((W, H), pygame.SRCALPHA)
        for y in range(H):                                   # a soft band, a little darker towards the top
            s.fill((24, 30, 44, int(175 - 40 * y / H)), (0, y, W, 1))
        s.fill((*PINK, 210), (0, H - 2, W, 2))
        txt = WHITE
        t = _font(24).render(clock, True, txt)
        s.blit(t, ((W - t.get_width()) / 2, (H - 2 - t.get_height()) / 2))
        if weather:
            x = 10
            icon = WEATHER_ICON.get(weather.get("condition"))
            if icon:
                ic = self._ic(icon, night)
                s.blit(ic, (x, (H - 2 - ic.get_height()) / 2))
                x += ic.get_width() + 6
            temp = weather.get("temperature")
            if isinstance(temp, (int, float)):
                t = _font(20).render(f"{round(temp)}°", True, txt)
                s.blit(t, (x, (H - 2 - t.get_height()) / 2))
        if mood:
            t = _font(18).render(mood, True, txt)
            x = W - 12 - t.get_width()
            s.blit(t, (x, (H - 2 - t.get_height()) / 2))
            icon = MOOD_ICON.get(mood.lower())
            if icon:
                ic = self._ic(icon)
                s.blit(ic, (x - 6 - ic.get_width(), (H - 2 - ic.get_height()) / 2))
        self.key, self.surf = key, s
        return s
