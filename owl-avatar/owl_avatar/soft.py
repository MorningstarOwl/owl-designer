"""What of her moves on its own when she moves: her gold hoop (a pendulum from her earlobe), her hair and her chest
(springs that lag behind her body and overshoot). The phone's Physics.java (nyx-phone), in the waist-up 480x640
frames' pixels: she's drawn bigger here, so its distances are scaled by U.

Her body's motion is the anchor: where the director draws her (sway, breathing, the moods' bounces: Pose.at), plus the
scenes' own moves (MOVES: the dance's side steps, toe taps, a dip in each workout rep). Every change in the anchor's
velocity is an impulse on the soft parts, the other way: they stay where they were a moment longer. The director's
place jumps when her mood changes, so the anchor follows it through a short critically damped spring first.

Bend(...) draws them: each soft region of a picture (hung off her face's centre, art/soft.py's "heads") displaced by
its spring, her earring (drawn in the picture) swung about its top by the pendulum; her face never bends.
"""
import math

import numpy as np
import pygame

U = 1 / 0.722               # waist-up pixels per phone unit (the phone draws her at 0.722 of this size)

# a frame of a scene that moves her body: (dx, dy, hop height, hop time) in phone units, seconds
MOVES = {
    "jj-open": (0, -2, 9, 0.30), "jj-closed": (0, 1, 0, 0),
    "dance-1": (-5, 1, 3, 0.22), "dance-2": (5, 1, 3, 0.22), "dance-3": (-2, -2, 6, 0.28),
    "dance-4": (4, 0, 3, 0.22), "dance-caught": (0, -2, 5, 0.25),
    "music-left": (-2, 0, 2, 0.2), "music-right": (2, 0, 2, 0.2), "music-wake": (0, 0, 0, 0),
    "workout-up": (0, -1, 0, 0), "workout-down": (0, 1, 0, 0), "workout-wake": (0, 0, 0, 0),
    "pose-1": (-4, 0, 2, 0.25), "pose-2": (4, 1, 2, 0.25), "pose-3": (0, -1, 2, 0.25), "pose-wake": (0, 0, 0, 0),
}
NO_CHEST = {"pose-3", "pose-wake", "dance-caught"}      # her hands on her chest: it doesn't bounce under them

STEP = 1 / 120
FOLLOW, MOVE = 22.0, 13.0              # rad/s: the anchor following the director; her stepping to a move's place
HOOP_W, HOOP_Z, HOOP_L, HOOP_MAX, HOOP_TILT = 2 * math.pi * 2.0, 0.12, 15 * U, 0.45, 0.1


class Spring:
    """A damped spring holding a soft part to her body: its displacement from rest (x, y), in pixels."""

    def __init__(self, f, z, gx, gy, cap):
        self.w, self.z, self.gx, self.gy, self.cap = 2 * math.pi * f, z, gx, gy, cap * U
        self.x = self.y = self.vx = self.vy = 0.0

    def kick(self, dvx, dvy):
        self.vx -= dvx * self.gx
        self.vy -= dvy * self.gy

    def step(self, dt):
        w, z = self.w, self.z
        self.vx += (-w * w * self.x - 2 * z * w * self.vx) * dt
        self.vy += (-w * w * self.y - 2 * z * w * self.vy) * dt
        self.x = max(-self.cap, min(self.cap, self.x + self.vx * dt))
        self.y = max(-self.cap, min(self.cap, self.y + self.vy * dt))

    def still(self):
        return abs(self.x) < 0.2 and abs(self.y) < 0.2 and abs(self.vx) < 2 and abs(self.vy) < 2


class Physics:
    def __init__(self):
        self.chest = Spring(2.6, 0.22, 0.35, 0.8, 6)
        self.hair = Spring(1.5, 0.22, 1.0, 0.55, 13)
        self.theta = self.omega = 0.0          # the hoop: angle from hanging straight down (rad), its speed
        self.fx = self.fy = self.fvx = self.fvy = 0.0
        self.mx = self.my = self.mvx = self.mvy = self.tx = self.ty = 0.0
        self.hop_t0, self.hop_a, self.hop_t = -1e9, 0.0, 1.0
        self.last = None                       # (x, y, vx, vy) of the anchor
        self.last_t = None
        self.move = None
        self.sign = 1

    def frame(self, base, now):
        """The frame changed: her body goes where it goes in it (and hops if it does)."""
        if base == self.move:
            return
        self.move = base
        m = MOVES.get(base)
        self.tx, self.ty = (m[0] * U, m[1] * U) if m else (0.0, 0.0)
        if m and m[2] > 0:
            self.hop_t0, self.hop_a, self.hop_t = now, m[2] * U, m[3]

    def spun(self):
        """She just spun around: everything soft is still going round."""
        self.sign = -self.sign
        self.hair.vx += 110 * U * self.sign
        self.chest.vx += 35 * U * self.sign
        self.omega += 3.5 * self.sign

    def hop(self, now):
        t = (now - self.hop_t0) / self.hop_t
        return self.hop_a * math.sin(math.pi * t) if 0 <= t < 1 else 0.0

    def offset(self, now):
        """Her move's offset from where the director draws her (x, y): drawn with her."""
        return self.mx, self.my - self.hop(now)

    def update(self, now, ax, ay):
        """Advance to now; (ax, ay): where the director draws her."""
        if self.last_t is None or now - self.last_t > 0.5:      # the first frame, or after a still spell: at rest
            self.last_t, self.fx, self.fy, self.fvx, self.fvy = now, ax, ay, 0.0, 0.0
            self.last = (self.fx + self.mx, self.fy + self.my - self.hop(now), 0.0, 0.0)
            return
        n = max(1, min(30, math.ceil((now - self.last_t) / STEP)))
        dt = (now - self.last_t) / n
        lx, ly, lvx, lvy = self.last
        for i in range(1, n + 1):
            t = self.last_t + dt * i
            self.fvx += (FOLLOW * FOLLOW * (ax - self.fx) - 2 * FOLLOW * self.fvx) * dt
            self.fvy += (FOLLOW * FOLLOW * (ay - self.fy) - 2 * FOLLOW * self.fvy) * dt
            self.fx += self.fvx * dt
            self.fy += self.fvy * dt
            self.mvx += (MOVE * MOVE * (self.tx - self.mx) - 2 * MOVE * self.mvx) * dt
            self.mvy += (MOVE * MOVE * (self.ty - self.my) - 2 * MOVE * self.mvy) * dt
            self.mx += self.mvx * dt
            self.my += self.mvy * dt
            px, py = self.fx + self.mx, self.fy + self.my - self.hop(t)
            vx, vy = (px - lx) / dt, (py - ly) / dt
            dvx, dvy = vx - lvx, vy - lvy
            lx, ly, lvx, lvy = px, py, vx, vy
            for s in (self.chest, self.hair):
                s.kick(dvx, dvy)
                s.step(dt)
            # the hoop: the body's sideways jolts swing it, an up-down jolt a little (its hook isn't centred)
            self.omega -= (dvx * math.cos(self.theta) + dvy * math.sin(self.theta + HOOP_TILT)) / HOOP_L
            self.omega += (-HOOP_W * HOOP_W * math.sin(self.theta) - 2 * HOOP_Z * HOOP_W * self.omega) * dt
            self.theta = max(-HOOP_MAX, min(HOOP_MAX, self.theta + self.omega * dt))
        self.last, self.last_t = (lx, ly, lvx, lvy), now

    def moving(self, now):
        return (not self.chest.still() or not self.hair.still() or abs(self.theta) > 0.01 or abs(self.omega) > 0.05
                or abs(self.mx - self.tx) > 0.15 or abs(self.my - self.ty) > 0.15 or abs(self.mvx) > 0.7
                or abs(self.mvy) > 0.7 or self.hop(now) != 0)


_shapes = {}


def _shape(head, size, chest, earring):
    """Where each soft part is on a picture with her face at head: the pixels any of them covers (flat x, y) and,
    there, how much of the hair's, the chest's and the pendulum's displacement each takes. Cached: only her face's
    place changes them."""
    key = (head, size, chest, earring)
    if key in _shapes:
        return _shapes[key]
    hx, hy = head
    w, h = size
    x0, x1 = max(0, int(hx - 145)), min(w, int(hx + 145))
    y0, y1 = max(0, int(hy + 25)), min(h, int(hy + 290))
    X, Y = np.meshgrid(np.arange(x0, x1, dtype=np.float32), np.arange(y0, y1, dtype=np.float32), indexing="ij")

    def blob(cx, cy, rx, ry):
        q = ((X - cx) / rx) ** 2 + ((Y - cy) / ry) ** 2
        return np.where(q < 1, (1 - q) ** 2, 0).astype(np.float32)

    q = np.sqrt(((X - hx) / 71) ** 2 + ((Y - hy - 6) / 83) ** 2)          # her face stays as it is
    k = np.clip((q - 1) / 0.4, 0, 1)
    k = k * k * (3 - 2 * k)
    hair = (blob(hx - 92, hy + 117, 49, 80) + blob(hx + 86, hy + 105, 55, 80)) * k
    bust = blob(hx - 12, hy + 228, 92, 58) * k if chest else np.zeros_like(X)
    ear = np.zeros_like(X)
    if earring:                                                           # the earring, swung about its top
        ey = hy + 49
        e = ((X - hx - 62) / 28) ** 2 + ((Y - hy - 80) / 43) ** 2
        ear = np.where((e < 1) & (Y > ey), (1 - e) ** 2 * (Y - ey), 0).astype(np.float32)
    on = (hair > 1e-3) | (bust > 1e-3) | (ear > 1e-3)
    _shapes[key] = shape = (X[on].astype(np.int32), Y[on].astype(np.int32), X[on], Y[on], hair[on], bust[on], ear[on])
    return shape


def bend(surf, head, ph, chest=True, earring=True):
    """surf with her soft parts where the physics has them (a new surface), or surf itself when nothing is out of
    place enough to show. head: her face's centre on it (pixels)."""
    cdx, cdy, hdx, hdy = ph.chest.x, ph.chest.y, ph.hair.x, ph.hair.y
    th = ph.theta if earring else 0.0
    if max(abs(cdx) if chest else 0, abs(cdy) if chest else 0, abs(hdx), abs(hdy)) < 0.35 and abs(th) * 60 < 0.35:
        return surf
    w, h = surf.get_size()
    ix0, iy0, X, Y, hair, bust, ear = _shape(tuple(head), (w, h), chest, earring)
    if not len(X):
        return surf
    sx = np.clip(X - (hair * hdx + bust * cdx + ear * th), 0, w - 1.001)
    sy = np.clip(Y - (hair * hdy + bust * cdy), 0, h - 1.001)
    ix, iy = sx.astype(np.int32), sy.astype(np.int32)
    fx, fy = (sx - ix)[:, None], (sy - iy)[:, None]
    out = surf.copy()
    px = _pixels(surf)                                                  # (w * h, 3 or 4), contiguous
    i00 = ix * h + iy
    a, b, c, d = px[i00], px[i00 + h], px[i00 + 1], px[i00 + h + 1]
    top = a + (b - a) * fx
    v = (top + (c + (d - c) * fx - top) * fy).astype(np.uint8)
    dst = pygame.surfarray.pixels3d(out)
    dst[ix0, iy0] = v[:, :3]
    del dst
    if v.shape[1] == 4:                                                 # a cutout: her edge moves with her
        da = pygame.surfarray.pixels_alpha(out)
        da[ix0, iy0] = v[:, 3]
        del da
    return out


_px = {}


def _pixels(surf):
    """surf's pixels as a flat float32 array (x-major: index x * h + y), RGB or RGBA; the last few kept."""
    k = id(surf)
    if k in _px and _px[k][0] is surf:
        return _px[k][1]
    rgb = pygame.surfarray.array3d(surf)
    if surf.get_flags() & pygame.SRCALPHA:
        rgb = np.concatenate([rgb, pygame.surfarray.array_alpha(surf)[..., None]], axis=2)
    arr = rgb.reshape(-1, rgb.shape[2]).astype(np.float32)
    if len(_px) >= 6:
        _px.pop(next(iter(_px)))
    _px[k] = (surf, arr)
    return arr
