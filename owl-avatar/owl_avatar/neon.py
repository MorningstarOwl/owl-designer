"""Her "I'm listening", as on the phone (nyx-phone face/NeonBorder.java, app 0.8.40): the screen's edge flashes neon
pink the moment she hears "Hey Nyx" (or a tap), with a burst of sparkles all the way round, then keeps a soft
breathing glow and two running glints while she listens, and fades when she stops. Silent, so it can't talk over you.

Drawn last, over everything, in screen pixels, following the panel's rounded corners. The glow is painted once into
four edge strips (numpy) and only blended each frame; the sparkles and glints are small pre-drawn sprites, so a frame
costs a couple of milliseconds on the Pi 5.
"""
import math, random

import numpy as np
import pygame

HOT, NEON, SOFT, WHITE, VIOLET = (0xFF, 0x2E, 0xC4), (0xFF, 0x5F, 0xD2), (0xFF, 0xA6, 0xE6), (255, 255, 255), (0xD0, 0x8C, 0xFF)
SPARK = (WHITE, WHITE, SOFT, NEON, HOT, VIOLET)
FADE_S = 0.45
CORNER = 28                     # the Whisplay panel's rounded corners (px at 480 wide)
SPRITE_R = 48                   # the sparkle sprites are drawn this big, then scaled


class NeonBorder:
    def __init__(self, rng=None):
        self.rng = rng or random.Random()
        self.since = self.until = -1.0
        self.last_spawn = 0.0
        self.sparks = []        # [at, life, where (0-1 round), inset, size, sprite index, spin]
        self.size = None
        self.stars = self.dots = None

    # the life cycle -----------------------------------------------------------------------------------------------
    def follow(self, listening, now):
        """Start or stop with the assistant's state (call every frame)."""
        if listening:
            self.start(now)
        else:
            self.stop(now)

    def start(self, now):
        """Listening began: the flash."""
        if self.since >= 0 and self.until < 0:
            return                                      # already listening
        self.since, self.until, self.last_spawn = now, -1.0, now
        burst = max(40, int(110 * self.length / 5800)) if self.size else 60
        for _ in range(burst):
            self._add(now + self.rng.random() * 0.3, 0.6 + self.rng.random() * 0.8)

    def stop(self, now):
        """Listening ended: the glow fades."""
        if self.since >= 0 and self.until < 0:
            self.until = now

    def active(self, now):
        return self.since >= 0 and (self.until < 0 or now - self.until < FADE_S + 1.2)

    # drawing ------------------------------------------------------------------------------------------------------
    def draw(self, dst, now, dim=0.0):
        """Over the finished frame. `dim` (0-1, the night's dimming) tones it down so it doesn't glare in the dark."""
        if dst.get_size() != self.size:
            self._layout(dst.get_size())
        if not self.active(now):
            if self.since >= 0 and self.until >= 0:
                self.since = -1.0
                self.sparks.clear()
            return
        s = self.s
        t = now - self.since
        # the envelope: a quick bright flash, settling to a breathing glow; then the fade
        env = t / 0.1 if t < 0.1 else 0.5 + 0.5 * math.exp(-(t - 0.1) / 0.28)
        if t > 0.8:
            env = 0.5 + 0.08 * math.sin((t - 0.8) * math.pi * 2 / 2.2)
        fade = max(0.0, 1 - (now - self.until) / FADE_S) if self.until >= 0 else 1.0
        tone = 1 - 0.6 * dim
        env *= fade * tone

        if env > 0.005:
            # the neon tube: a wide hot-pink halo falling off to a white-hot core
            a = _alpha(255 * env)
            for pic, pos in self.glow:
                pic.set_alpha(a)
                dst.blit(pic, pos)
            a = _alpha(255 * min(1.0, env * 1.6))
            for pic, pos in self.core:
                pic.set_alpha(a)
                dst.blit(pic, pos)
            # two glints running round in opposite directions, each with a short trail
            for d in (-1, 1):
                head = ((t / 2.6) * d % 1 + 1) % 1 * self.length + (self.length / 2 if d < 0 else 0)
                for k in range(10):
                    self._dot(dst, head - d * k * 14 * s, k, env * (1 - k / 10))

        # sparkles: the burst, then a steady few while she listens (as many per edge length as on the phone)
        if self.until < 0 and now - self.last_spawn > self.every:
            for _ in range(int((now - self.last_spawn) / self.every)):
                self._add(now, 0.5 + self.rng.random() * 0.6)
            self.last_spawn = now
        keep = []
        for p in self.sparks:
            u = (now - p[0]) / p[1]
            if u >= 1:
                continue
            keep.append(p)
            if u < 0:
                continue
            # a twinkle: up fast, down slow, with a flicker
            a = (u / 0.2 if u < 0.2 else 1 - (u - 0.2) / 0.8) * (0.75 + 0.25 * math.sin(now * 40 + p[2] * 60))
            size = p[4] * s * (0.6 + 0.6 * math.sin(u * math.pi))
            self._sparkle(dst, p[2] * self.length, p[3] * s, size, p[5], a * fade * tone, p[6] * u)
        self.sparks = keep

    def _add(self, at, life):
        r = self.rng
        self.sparks.append([at, life, r.random(), 4 + r.random() * 60, 16 + r.random() * 26,
                            r.randrange(len(SPARK)), (r.random() - 0.5) * 2])

    def _dot(self, dst, distance, k, alpha):
        if alpha <= 0.005:
            return
        x, y = self._at(distance, 0)
        pic = self.dots[k]
        pic.set_alpha(_alpha(255 * alpha))
        dst.blit(pic, (round(x - pic.get_width() / 2), round(y - pic.get_height() / 2)))

    def _sparkle(self, dst, distance, inset, size, which, alpha, turn):
        if alpha <= 0.005 or size < 1:
            return
        x, y = self._at(distance, inset)
        pic = pygame.transform.rotozoom(self.stars[which], -turn * 45, size / SPRITE_R)
        pic.set_alpha(_alpha(255 * alpha))
        dst.blit(pic, (round(x - pic.get_width() / 2), round(y - pic.get_height() / 2)))

    # the edge path: a rounded rectangle, clockwise from the top left --------------------------------------------
    def _at(self, distance, inset):
        """A point `distance` round the edge, `inset` px in from it."""
        d = distance % self.length
        for kind, a, b, ln in self.segs:
            if d <= ln:
                break
            d -= ln
        if kind == "line":
            (x0, y0), (dx, dy) = a, b
            x, y, tx, ty = x0 + dx * d, y0 + dy * d, dx, dy
        else:
            (cx, cy), th0 = a, b
            th = th0 + d / self.r
            c, sn = math.cos(th), math.sin(th)
            x, y, tx, ty = cx + self.r * c, cy + self.r * sn, -sn, c
        # the path runs clockwise (y down), so the inward normal is (-ty, tx)
        return x - ty * inset, y + tx * inset

    def _layout(self, size):
        w, h = self.size = size
        self.s = s = w / 1080
        inset = 1.5 * s
        x0, y0, x1, y1 = inset, inset, w - inset, h - inset
        r = self.r = max(1.0, CORNER * w / 480 - inset)
        q = math.pi / 2
        self.segs = [("line", (x0 + r, y0), (1, 0), x1 - x0 - 2 * r), ("arc", (x1 - r, y0 + r), -q, q * r),
                     ("line", (x1, y0 + r), (0, 1), y1 - y0 - 2 * r), ("arc", (x1 - r, y1 - r), 0, q * r),
                     ("line", (x1 - r, y1), (-1, 0), x1 - x0 - 2 * r), ("arc", (x0 + r, y1 - r), q, q * r),
                     ("line", (x0, y1 - r), (0, -1), y1 - y0 - 2 * r), ("arc", (x0 + r, y0 + r), 2 * q, q * r)]
        self.length = sum(sg[3] for sg in self.segs)
        self.every = 0.04 * 5800 / self.length          # the phone's sparkle rate per unit of edge
        # how far each pixel is from the edge line (a rounded box's distance field)
        ys, xs = np.mgrid[0:h, 0:w].astype(np.float32) + 0.5
        hx, hy = (x1 - x0) / 2, (y1 - y0) / 2
        qx = np.abs(xs - (x0 + hx)) - (hx - r)
        qy = np.abs(ys - (y0 + hy)) - (hy - r)
        dist = np.abs(np.hypot(np.maximum(qx, 0), np.maximum(qy, 0)) + np.minimum(np.maximum(qx, qy), 0) - r)
        # the tube: 16 strokes, widest and faintest first, each composited over the last (as on the phone)
        rgb, al = np.zeros((h, w, 3), np.float32), np.zeros((h, w), np.float32)
        n = 16
        for i in range(n):
            u = i / (n - 1)
            half = (4 + 120 * (1 - u) ** 1.6) * s / 2
            col = HOT if u < 0.6 else NEON if u < 0.85 else SOFT
            a = np.clip(half - dist + 0.5, 0, 1) * (0.05 + 0.10 * u)
            rgb = rgb * (1 - a[..., None]) + np.array(col, np.float32) * a[..., None]
            al = al * (1 - a) + a
        self.glow = _strips(rgb, al, int(math.ceil(62 * s + 3)))
        a = np.clip(max(1.25, 1.75 * s) - dist + 0.5, 0, 1)
        self.core = _strips(np.broadcast_to(np.array(WHITE, np.float32), (h, w, 3)) * a[..., None], a, 6)
        if self.stars is None:
            self.stars = [_star(c) for c in SPARK]
        self.dots = [_dot(max(1.0, (13 - k * 0.9) * s), WHITE if k == 0 else NEON) for k in range(10)]


def _alpha(a):
    return max(0, min(255, round(a)))


def _strips(rgb, al, m):
    """Premultiplied colour + alpha (h, w) -> four SRCALPHA edge strips [(surface, pos)], `m` px deep."""
    h, w = al.shape
    col = np.where(al[..., None] > 1e-4, rgb / np.maximum(al, 1e-4)[..., None], 0)
    out = []
    for (x, y, ww, hh) in ((0, 0, w, m), (0, h - m, w, m), (0, m, m, h - 2 * m), (w - m, m, m, h - 2 * m)):
        pic = pygame.Surface((ww, hh), pygame.SRCALPHA)
        px = pygame.surfarray.pixels3d(pic)
        px[...] = np.clip(col[y:y + hh, x:x + ww], 0, 255).astype(np.uint8).transpose(1, 0, 2)
        del px
        pa = pygame.surfarray.pixels_alpha(pic)
        pa[...] = np.clip(al[y:y + hh, x:x + ww] * 255, 0, 255).astype(np.uint8).T
        del pa
        out.append((pic, (x, y)))
    return out


def _star(color):
    """A four-point star with a pink halo and a white heart, SPRITE_R big (drawn at 4x, then smoothed down)."""
    k4, R = 4, SPRITE_R
    big = pygame.Surface(((2 * R + 4) * k4,) * 2, pygame.SRCALPHA)
    c = big.get_width() / 2
    pygame.draw.circle(big, HOT + (70,), (c, c), R * 0.75 * k4)
    pts = []
    for i in range(64):                                  # the phone's curved-in sides (quadratic arcs via the centre)
        side, f = divmod(i, 16)
        f /= 16
        ang0, ang1 = side * math.pi / 2 - math.pi / 2, side * math.pi / 2
        p0 = (math.cos(ang0) * R, math.sin(ang0) * R)
        p1 = (math.cos(ang1) * R, math.sin(ang1) * R)
        mid = (ang0 + ang1) / 2
        pc = (math.cos(mid) * R * 0.22 * 0.3 * math.sqrt(2), math.sin(mid) * R * 0.22 * 0.3 * math.sqrt(2))
        x = (1 - f) ** 2 * p0[0] + 2 * (1 - f) * f * pc[0] + f * f * p1[0]
        y = (1 - f) ** 2 * p0[1] + 2 * (1 - f) * f * pc[1] + f * f * p1[1]
        pts.append((c + x * k4, c + y * k4))
    pygame.draw.polygon(big, color + (255,), pts)
    pygame.draw.circle(big, WHITE + (255,), (c, c), R * 0.18 * k4)
    return pygame.transform.smoothscale(big, (2 * R + 4,) * 2)


def _dot(radius, color):
    """A glint: a solid dot in a faint hot-pink halo."""
    k4 = 4
    n = int(math.ceil(radius * 2.2)) * 2 + 2
    big = pygame.Surface((n * k4, n * k4), pygame.SRCALPHA)
    c = n * k4 / 2
    pygame.draw.circle(big, HOT + (90,), (c, c), radius * 2.2 * k4)
    pygame.draw.circle(big, color + (255,), (c, c), radius * k4)
    return pygame.transform.smoothscale(big, (n, n))
