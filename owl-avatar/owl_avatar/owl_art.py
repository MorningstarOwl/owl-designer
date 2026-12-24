"""The alarm clock's little owl, in line art: the phone's drawing (nyx-phone face/Owl.java, docs/alarm-clock-owl.svg) in
its own units, about 200 by 200, its branch running on to x = BRANCH_END. pygame has no smooth thick lines, so each pose
is drawn once at SS times its size, scaled down and kept."""
import re

import pygame

BRANCH_END, FEET, LINE, SS = 330, 199, 5.5, 4
LEFT, HEIGHT = 8, 206                       # room left of x = 0 (the branch's tip) and the drawing's height

BODY = ("M43,60 C39,46 40,32 47,22 C58,24 70,31 80,38 C93,35 107,35 120,38 C130,31 142,24 153,22 "
        "C160,32 161,46 157,60 C184,88 186,142 160,170 C138,191 62,191 40,170 C14,142 16,88 43,60 Z "
        "M93,108 Q100,103 107,108 Q105,117 100,121 Q95,117 93,108 Z "
        "M25,118 C44,126 52,146 42,168 M175,118 C156,126 148,146 158,168 "
        "M100,167 C82,155 80,139 90,137 C96,136 99,140 100,145 C101,140 104,136 110,137 C120,139 118,155 100,167 Z "
        "M70,187 Q76,200 82,188 Q88,201 94,188 M106,188 Q112,201 118,188 Q124,200 130,187 "
        "M-4,199 C60,192 120,204 330,190 M34,197 C22,196 12,186 10,174 C24,174 34,184 34,197 "
        "M212,198 C214,184 226,176 240,176 C238,190 228,198 212,198")
LIDS = "M50,90 Q72,112 94,90 M106,90 Q128,112 150,90"
ZZ = "M168,40 L183,40 L168,57 L183,57 M190,12 L201,12 L190,25 L201,25"


def _lines(d, steps=14):
    """SVG path data with absolute M, L, Q, C and Z, as lists of points."""
    out, cur, p = [], [], (0, 0)
    for cmd, args in re.findall(r"([MLQCZ])([^MLQCZ]*)", d):
        v = [float(x) for x in re.findall(r"-?[\d.]+", args)]
        pts = list(zip(v[::2], v[1::2]))
        if cmd == "M":
            cur = [pts[0]]
            out.append(cur)
        elif cmd == "Z":
            cur.append(cur[0])
        elif cmd == "L":
            cur.append(pts[0])
        else:
            q = [p] + pts
            for i in range(1, steps + 1):
                layer, t = q, i / steps
                while len(layer) > 1:                       # de Casteljau
                    layer = [(a[0] + (b[0] - a[0]) * t, a[1] + (b[1] - a[1]) * t) for a, b in zip(layer, layer[1:])]
                cur.append(layer[0])
        p = cur[-1]
    return out


class Owl:
    def __init__(self):
        self.kept = {}

    def draw(self, dst, right, feet, scale, color, asleep=False, blinking=False):
        """Her branch ends at x = right, her feet are at y = feet."""
        key = (round(scale, 3), tuple(color)[:3], "asleep" if asleep else "blink" if blinking else "awake")
        pic = self.kept.get(key)
        if pic is None:
            if len(self.kept) > 12:
                self.kept.clear()
            pic = self.kept[key] = self._paint(scale, color, asleep, blinking)
        dst.blit(pic, (round(right - (LEFT + BRANCH_END) * scale), round(feet - FEET * scale)))

    @staticmethod
    def _paint(scale, color, asleep, blinking):
        k = scale * SS
        w, h = int((LEFT + BRANCH_END) * scale) + 1, int(HEIGHT * scale) + 1
        big = pygame.Surface((w * SS, h * SS), pygame.SRCALPHA)
        big.fill((*tuple(color)[:3], 0))

        def stroke(d, width):
            r = width * k / 2
            for pts in _lines(d):
                p = [((x + LEFT) * k, y * k) for x, y in pts]
                for a, b in zip(p, p[1:]):                   # round pens: a dot every pixel or so along each piece
                    n = max(1, int(max(abs(b[0] - a[0]), abs(b[1] - a[1])) / max(1.0, r / 3)))
                    for i in range(n + 1):
                        pygame.draw.circle(big, color, (a[0] + (b[0] - a[0]) * i / n, a[1] + (b[1] - a[1]) * i / n), r)

        def disc(x, y, r, c, width=0):
            pygame.draw.circle(big, c, ((x + LEFT) * k, y * k), r * k, round(width * k))
        stroke(BODY, LINE)
        if asleep or blinking:
            stroke(LIDS, LINE)
            if asleep:
                stroke(ZZ, 4.5)
        else:
            for x, pupil in ((71, 75), (129, 125)):
                disc(x, 88, 28 + LINE / 2, color, LINE)
                disc(pupil, 90, 17, color)
                disc(pupil + 6, 83, 6, (0, 0, 0))
                disc(pupil - 5, 97, 3, (0, 0, 0))
        return pygame.transform.smoothscale(big, (w, h))
