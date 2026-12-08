#!/usr/bin/env python3
"""Draws Nyx, the living room assistant's avatar (an original character), as one layered SVG: art/avatar.svg.

Every top-level <g> is a layer (Inkscape sees them as layers). The fixed layers are bg, bg-night, hair-back, body, head
and hair-front; the rest are variants the app swaps: eyes-*, brows-*, mouth-*, blush-*, fx-*. build.py renders each
layer to a trimmed PNG for the app. The canvas is the Whisplay screen: 480x640.

This script is just the drawing tool: once someone edits avatar.svg by hand, keep the layer ids and stop running it.
"""
import os

W, H = 480, 640
LINE = "#3e2b47"          # outline (deep plum)
SKIN, SKIN_SH, SKIN_SH2, SKIN_LINE = "#fbe6da", "#f0c3b3", "#e3a898", "#c98272"
PINK, PINK_SH, PINK_DK, PINK_HI = "#f4abc8", "#df86aa", "#c56b92", "#fcd5e4"
BLUE, BLUE_SH = "#9ed8f5", "#69b5e0"
WHITE, WHITE_SH = "#fffafd", "#e2d6ec"
KNIT, KNIT_SH, KNIT_HI = "#5d5f9c", "#474984", "#7577b4"
BROW = "#a75a7c"
LIP, MOUTH, TONGUE = "#e58fa3", "#9b3a55", "#ee8a9e"
GOLD, GOLD_SH = "#f6d58a", "#d6a94e"

CX = 240                  # face centre line


def layer(lid, body, hidden=False):
    style = ' style="display:none"' if hidden else ""
    return f'<g id="{lid}" inkscape:groupmode="layer" inkscape:label="{lid}"{style}>\n{body}\n</g>\n'


def mirror(svg):
    """The same drawing reflected about the face centre line (the right-hand eye or brow)."""
    return f'<g transform="translate({2 * CX},0) scale(-1,1)">{svg}</g>'


def star(x, y, r, fill, stroke=None, sw=1.5):
    """A soft four-point sparkle."""
    s = f' stroke="{stroke}" stroke-width="{sw}"' if stroke else ""
    return (f'<path d="M {x} {y - r} Q {x + r * .18} {y - r * .18} {x + r} {y} Q {x + r * .18} {y + r * .18} {x} {y + r} '
            f'Q {x - r * .18} {y + r * .18} {x - r} {y} Q {x - r * .18} {y - r * .18} {x} {y - r} Z" fill="{fill}"{s}/>')


# ----------------------------------------------------------------------------------------------------------- shapes
FACE = ("M 165 226 C 163 178, 198 142, 240 142 C 282 142, 317 178, 315 226 C 315 262, 311 291, 300 316 "
        "C 287 345, 263 372, 247 381 Q 240 385, 233 381 C 217 372, 193 345, 180 316 C 169 291, 165 262, 165 226 Z")
NECK = "M 222 344 C 223 380, 221 412, 216 442 L 264 442 C 259 412, 257 380, 258 344 Z"
CHEST = "M 112 472 C 150 452, 196 444, 218 428 L 262 428 C 284 444, 330 452, 368 472 L 368 540 L 112 540 Z"
SWEATER = "M 26 640 C 30 576, 52 510, 116 464 C 162 496, 318 496, 364 464 C 428 510, 450 576, 454 640 Z"
HAIRBACK = ("M 240 90 C 158 88, 118 146, 120 226 C 122 300, 96 356, 92 430 C 88 500, 66 560, 80 626 "
            "C 100 612, 122 610, 140 616 C 150 570, 170 520, 186 494 L 294 494 C 310 520, 330 570, 340 616 "
            "C 358 610, 380 612, 400 626 C 414 560, 392 500, 388 430 C 384 356, 358 300, 360 226 "
            "C 362 146, 322 88, 240 90 Z")

DEFS = f"""
<defs>
  <radialGradient id="bgGrad" cx="50%" cy="40%" r="78%">
    <stop offset="0" stop-color="#fff7f0"/><stop offset="0.55" stop-color="#f8e6f0"/><stop offset="1" stop-color="#dfdcf4"/>
  </radialGradient>
  <linearGradient id="nightGrad" x1="0" y1="0" x2="0" y2="1">
    <stop offset="0" stop-color="#262b66"/><stop offset="1" stop-color="#47387a"/>
  </linearGradient>
  <linearGradient id="pinkGrad" x1="0" y1="0" x2="0" y2="1">
    <stop offset="0" stop-color="{PINK_HI}"/><stop offset="0.35" stop-color="{PINK}"/><stop offset="1" stop-color="{PINK_SH}"/>
  </linearGradient>
  <linearGradient id="backGrad" gradientUnits="userSpaceOnUse" x1="0" y1="90" x2="0" y2="630">
    <stop offset="0" stop-color="{PINK}"/><stop offset="0.55" stop-color="{PINK_SH}"/><stop offset="0.8" stop-color="{BLUE}"/>
    <stop offset="1" stop-color="{BLUE_SH}"/>
  </linearGradient>
  <linearGradient id="lockGrad" gradientUnits="userSpaceOnUse" x1="0" y1="210" x2="0" y2="580">
    <stop offset="0" stop-color="{PINK}"/><stop offset="0.5" stop-color="{PINK}"/><stop offset="0.78" stop-color="{BLUE}"/>
    <stop offset="1" stop-color="{BLUE_SH}"/>
  </linearGradient>
  <linearGradient id="whiteGrad" gradientUnits="userSpaceOnUse" x1="0" y1="200" x2="0" y2="580">
    <stop offset="0" stop-color="#ffffff"/><stop offset="0.7" stop-color="{WHITE_SH}"/><stop offset="1" stop-color="{BLUE}"/>
  </linearGradient>
  <linearGradient id="irisGrad" x1="0" y1="0" x2="0" y2="1">
    <stop offset="0" stop-color="#26346f"/><stop offset="0.45" stop-color="#4f7fca"/><stop offset="0.78" stop-color="#93c3ee"/>
    <stop offset="1" stop-color="#f0a5c8"/>
  </linearGradient>
  <linearGradient id="knitGrad" x1="0" y1="0" x2="0" y2="1">
    <stop offset="0" stop-color="{KNIT_HI}"/><stop offset="0.5" stop-color="{KNIT}"/><stop offset="1" stop-color="{KNIT_SH}"/>
  </linearGradient>
  <filter id="soft" x="-50%" y="-50%" width="200%" height="200%"><feGaussianBlur stdDeviation="5"/></filter>
  <filter id="soft2" x="-50%" y="-50%" width="200%" height="200%"><feGaussianBlur stdDeviation="2"/></filter>
  <clipPath id="faceClip"><path d="{FACE}"/></clipPath>
  <clipPath id="neckClip"><path d="{NECK}"/></clipPath>
  <clipPath id="chestClip"><path d="{CHEST}"/></clipPath>
  <clipPath id="sweaterClip"><path d="{SWEATER}"/></clipPath>
  <clipPath id="hairBackClip"><path d="{HAIRBACK}"/></clipPath>
</defs>
"""


# ----------------------------------------------------------------------------------------------------- backgrounds
def background():
    dots = []
    for x, y, r, c, o in [(70, 110, 46, "#f7c6dc", .45), (420, 80, 34, "#bfe6fa", .5), (440, 330, 56, "#f9d9e8", .45),
                          (36, 420, 38, "#c9ecfb", .45), (400, 560, 30, "#f7c6dc", .4), (80, 600, 26, "#bfe6fa", .4),
                          (250, 36, 18, "#ffffff", .7)]:
        dots.append(f'<circle cx="{x}" cy="{y}" r="{r}" fill="{c}" opacity="{o}" filter="url(#soft)"/>')
    stars = [star(x, y, s, "#ffffff") for x, y, s in [(404, 150, 7), (56, 330, 6), (444, 470, 5), (118, 64, 5)]]
    return f'<rect width="{W}" height="{H}" fill="url(#bgGrad)"/>\n' + "\n".join(dots + stars)


def background_night():
    """The night sky (the app also darkens the whole frame at night, so this is drawn bright)."""
    stars = [f'<circle cx="{x}" cy="{y}" r="{r}" fill="#fff6d8"/>' for x, y, r in
             [(60, 80, 2.5), (130, 40, 1.8), (210, 60, 2), (300, 30, 1.6), (440, 130, 2.2), (30, 230, 1.8),
              (455, 260, 1.6), (54, 380, 2), (446, 420, 2.2), (22, 520, 1.6), (462, 560, 1.8), (160, 110, 1.4),
              (360, 64, 1.4), (100, 300, 1.4)]]
    stars += [star(x, y, s, "#fff6d8") for x, y, s in [(96, 160, 6), (420, 330, 5)]]
    moon = ('<circle cx="400" cy="74" r="36" fill="#fff3c4" opacity="0.25" filter="url(#soft)"/>'
            '<path d="M 400 44 A 30 30 0 1 0 428 90 A 24 24 0 1 1 400 44 Z" fill="#fff3c4"/>')
    return f'<rect width="{W}" height="{H}" fill="url(#nightGrad)"/>' + "".join(stars) + moon


# ------------------------------------------------------------------------------------------------------ hair back
def hair_back():
    waves = "".join(
        f'<path d="{d}" fill="none" stroke="{c}" stroke-width="2.2" stroke-linecap="round" opacity="0.9"/>' for d, c in [
            ("M 128 260 C 116 330, 104 400, 108 470 C 110 520, 98 570, 100 610", PINK_DK),
            ("M 352 260 C 364 330, 376 400, 372 470 C 370 520, 382 570, 380 610", PINK_DK),
            ("M 146 380 C 136 440, 130 500, 140 560", "#ffffff"),
            ("M 336 380 C 346 440, 350 500, 344 560", "#ffffff")])
    return f"""
<path d="{HAIRBACK}" fill="url(#backGrad)"/>
<g clip-path="url(#hairBackClip)">
  <path d="M 120 150 C 150 240, 120 380, 150 620 L 100 640 C 86 440, 100 280, 120 150 Z" fill="url(#whiteGrad)" opacity="0.95"/>
  <path d="M 380 520 C 360 540, 350 580, 356 640 L 420 640 L 420 500 Z" fill="{BLUE}" opacity="0.8"/>
  <ellipse cx="240" cy="440" rx="70" ry="60" fill="{PINK_DK}" opacity="0.7" filter="url(#soft)"/>
</g>
<path d="{HAIRBACK}" fill="none" stroke="{LINE}" stroke-width="2.6" stroke-linejoin="round"/>
{waves}
"""


# ----------------------------------------------------------------------------------------------------------- body
def owl_pin(x, y):
    return f"""
<g transform="translate({x},{y}) scale(0.85)">
  <path d="M -13 -8 L -15 -19 L -6 -12 Q 0 -14 6 -12 L 15 -19 L 13 -8 Q 16 4 10 12 Q 0 18 -10 12 Q -16 4 -13 -8 Z"
        fill="#f3e3c8" stroke="{LINE}" stroke-width="2" stroke-linejoin="round"/>
  <circle cx="-6" cy="-3" r="5" fill="#ffffff" stroke="{LINE}" stroke-width="1.5"/>
  <circle cx="6" cy="-3" r="5" fill="#ffffff" stroke="{LINE}" stroke-width="1.5"/>
  <circle cx="-5.5" cy="-2.5" r="2.4" fill="{LINE}"/><circle cx="6.5" cy="-2.5" r="2.4" fill="{LINE}"/>
  <path d="M -2 3 L 2 3 L 0 7 Z" fill="#f0a64a"/>
</g>"""


def body():
    ribs = "".join(f'<path d="M {x} 520 C {x + 2} 560, {x - 2} 600, {x} 640" fill="none" stroke="{KNIT_SH}" '
                   f'stroke-width="2" opacity="0.55"/>' for x in range(70, 420, 26))
    return f"""
<path d="{CHEST}" fill="{SKIN}"/>
<g clip-path="url(#chestClip)">
  <path d="M 112 472 C 150 452, 196 444, 218 428 L 218 450 C 190 470, 150 480, 112 490 Z" fill="{SKIN_SH}" opacity="0.6"/>
  <path d="M 368 472 C 330 452, 284 444, 262 428 L 262 450 C 290 470, 330 480, 368 490 Z" fill="{SKIN_SH}" opacity="0.6"/>
</g>
<path d="M 112 472 C 150 452, 196 444, 218 428" fill="none" stroke="{LINE}" stroke-width="2.6" stroke-linecap="round"/>
<path d="M 368 472 C 330 452, 284 444, 262 428" fill="none" stroke="{LINE}" stroke-width="2.6" stroke-linecap="round"/>
<path d="M 190 460 C 204 467, 220 466, 232 462" fill="none" stroke="{SKIN_LINE}" stroke-width="2" stroke-linecap="round"/>
<path d="M 290 460 C 276 467, 260 466, 248 462" fill="none" stroke="{SKIN_LINE}" stroke-width="2" stroke-linecap="round"/>
<path d="{NECK}" fill="{SKIN}"/>
<g clip-path="url(#neckClip)">
  <path d="M 214 340 L 266 340 L 266 372 C 250 394, 230 394, 214 372 Z" fill="{SKIN_SH}"/>
  <path d="M 222 380 C 226 404, 226 424, 220 442 L 214 442 L 214 380 Z" fill="{SKIN_SH}" opacity="0.6"/>
</g>
<path d="M 222 344 C 223 380, 221 412, 216 442" fill="none" stroke="{LINE}" stroke-width="2.6" stroke-linecap="round"/>
<path d="M 258 344 C 257 380, 259 412, 264 442" fill="none" stroke="{LINE}" stroke-width="2.6" stroke-linecap="round"/>
<path d="M 210 452 C 222 474, 258 474, 270 452" fill="none" stroke="{GOLD_SH}" stroke-width="1.4"/>
{star(240, 476, 5.5, GOLD, GOLD_SH, 1.2)}
<path d="{SWEATER}" fill="url(#knitGrad)"/>
<g clip-path="url(#sweaterClip)">
  {ribs}
  <path d="M 26 640 C 34 580, 58 520, 112 474 C 100 540, 104 600, 112 640 Z" fill="{KNIT_SH}" opacity="0.7"/>
  <path d="M 454 640 C 446 580, 422 520, 368 474 C 380 540, 376 600, 368 640 Z" fill="{KNIT_SH}" opacity="0.7"/>
  <path d="M 116 464 C 162 496, 318 496, 364 464 L 368 482 C 320 516, 160 516, 112 482 Z" fill="{KNIT_HI}"/>
  <path d="M 114 473 C 160 506, 320 506, 366 473" fill="none" stroke="{KNIT}" stroke-width="2" stroke-dasharray="3 5"/>
</g>
<path d="{SWEATER}" fill="none" stroke="{LINE}" stroke-width="2.8" stroke-linejoin="round"/>
<path d="M 112 482 C 160 516, 320 516, 368 482" fill="none" stroke="{LINE}" stroke-width="2" opacity="0.7"/>
{owl_pin(324, 566)}
"""


# ----------------------------------------------------------------------------------------------------------- head
def head():
    return f"""
<path d="{FACE}" fill="{SKIN}"/>
<g clip-path="url(#faceClip)">
  <path d="M 150 196 C 200 226, 290 226, 330 190 L 330 234 C 290 252, 200 252, 150 236 Z" fill="{SKIN_SH}" opacity="0.7"/>
  <path d="M 165 250 C 168 300, 196 350, 236 382 C 206 352, 184 310, 178 250 Z" fill="{SKIN_SH}" opacity="0.55"/>
</g>
<path d="{FACE}" fill="none" stroke="{LINE}" stroke-width="2.6" stroke-linejoin="round"/>
<path d="M 314 258 C 328 248, 338 266, 334 284 C 331 298, 322 306, 312 302" fill="{SKIN}" stroke="{LINE}" stroke-width="2.4"
      stroke-linejoin="round"/>
<path d="M 318 268 C 326 266, 328 280, 322 290" fill="none" stroke="{SKIN_LINE}" stroke-width="1.8" stroke-linecap="round"/>
<g transform="translate(326,306)">
  <circle cx="0" cy="0" r="2.6" fill="{GOLD}" stroke="{GOLD_SH}" stroke-width="1"/>
  <path d="M 0 2 L 0 9" stroke="{GOLD_SH}" stroke-width="1.4"/>
  <path d="M -2 9 A 9 9 0 1 0 8 22 A 7 7 0 1 1 -2 9 Z" fill="{GOLD}" stroke="{GOLD_SH}" stroke-width="1.2"/>
</g>
<path d="M 244 298 C 246 306, 247 312, 243 316" fill="none" stroke="{SKIN_LINE}" stroke-width="2" stroke-linecap="round"/>
<path d="M 236 318 Q 240 321 245 318" fill="none" stroke="{SKIN_SH2}" stroke-width="1.6" stroke-linecap="round"/>
"""


# ----------------------------------------------------------------------------------------------------------- eyes
# The viewer's left eye: outer corner at the left (x 176), inner at the right (x 228); the right eye is its mirror.
SCLERA = ("M 178 272 C 183 260, 197 253, 212 254 C 221 255, 227 262, 228 270 C 222 280, 210 285, 198 284 "
          "C 188 283, 180 279, 178 272 Z")
LID_UP = ("M 230 268 C 225 257, 214 250, 200 250 C 187 250, 177 257, 171 267 L 162 262 L 168 269 L 161 272 L 173 274 "
          "C 180 262, 189 256, 201 256 C 213 256, 221 262, 226 271 Z")
CREASE = "M 180 251 C 191 243, 212 242, 226 250"
LID_LOW = "M 188 283 Q 205 290 222 281"
LOWER_LASH = "M 180 276 L 176 280"


def eye_left(dx=0, dy=0, iris_scale=1.0, sparkle=False, tag="o"):
    """dx/dy: the gaze in screen terms (the mirrored right eye is drawn with -dx)."""
    ix, iy = 204 + dx, 270 + dy
    rx, ry = 12.5 * iris_scale, 15.5 * iris_scale
    cid = f"scl{tag}"
    extra = star(ix + 6, iy - 9, 3.5, "#ffffff") if sparkle else ""
    return f"""
<clipPath id="{cid}"><path d="{SCLERA}"/></clipPath>
<path d="{SCLERA}" fill="#ffffff"/>
<g clip-path="url(#{cid})">
  <path d="M 176 250 L 230 250 L 230 266 C 210 258, 190 258, 176 268 Z" fill="#c9bfdc" opacity="0.6"/>
  <ellipse cx="{ix}" cy="{iy}" rx="{rx}" ry="{ry}" fill="url(#irisGrad)"/>
  <ellipse cx="{ix}" cy="{iy}" rx="{rx}" ry="{ry}" fill="none" stroke="#1f2552" stroke-width="1.6"/>
  <ellipse cx="{ix}" cy="{iy - 1}" rx="{5 * iris_scale}" ry="{7 * iris_scale}" fill="#1c1f45"/>
  <path d="M 176 250 L 230 250 L 230 264 C 212 259, 192 259, 176 270 Z" fill="#1f2552" opacity="0.35"/>
  <ellipse cx="{ix - 4}" cy="{iy - 6}" rx="{3.6 * iris_scale}" ry="{4.6 * iris_scale}" fill="#ffffff"/>
  <circle cx="{ix + 5}" cy="{iy + 7}" r="{1.8 * iris_scale}" fill="#ffffff" opacity="0.9"/>
  {extra}
</g>
<path d="{LID_UP}" fill="{LINE}" stroke="{LINE}" stroke-width="0.8" stroke-linejoin="round"/>
<path d="{CREASE}" fill="none" stroke="{SKIN_LINE}" stroke-width="1.6" stroke-linecap="round"/>
<path d="{LID_LOW}" fill="none" stroke="{LINE}" stroke-width="1.4" stroke-linecap="round" opacity="0.65"/>
<path d="{LOWER_LASH}" stroke="{LINE}" stroke-width="1.4" stroke-linecap="round" opacity="0.7"/>
"""


EYE_SCALE = 'transform="translate(203,270) scale(1.1) translate(-203,-270)"'


def eye_pair(dx=0, dy=0, name="c", **kw):
    return eyes2(eye_left(dx, dy, tag=f"L{name}", **kw), eye_left(-dx, dy, tag=f"R{name}", **kw))


def eyes2(left, right):
    return f'<g {EYE_SCALE}>{left}</g>' + mirror(f'<g {EYE_SCALE}>{right}</g>')


def eye_half_left(tag):
    sclera = "M 178 274 C 192 266, 214 265, 228 271 C 222 280, 210 285, 198 284 C 188 283, 180 279, 178 274 Z"
    return f"""
<clipPath id="scl{tag}"><path d="{sclera}"/></clipPath>
<path d="{sclera}" fill="#ffffff"/>
<g clip-path="url(#scl{tag})">
  <ellipse cx="204" cy="272" rx="12.5" ry="15.5" fill="url(#irisGrad)" stroke="#1f2552" stroke-width="1.6"/>
  <ellipse cx="204" cy="271" rx="5" ry="7" fill="#1c1f45"/>
  <path d="M 176 262 L 230 262 L 230 274 C 212 270, 192 270, 176 278 Z" fill="#1f2552" opacity="0.35"/>
  <circle cx="209" cy="279" r="1.8" fill="#ffffff"/>
</g>
<path d="M 230 271 C 214 264, 190 264, 171 274 L 162 270 L 168 276 L 161 279 L 174 280 C 190 271, 212 270, 226 274 Z"
      fill="{LINE}" stroke="{LINE}" stroke-width="0.8" stroke-linejoin="round"/>
<path d="M 180 258 C 192 252, 212 251, 226 257" fill="none" stroke="{SKIN_LINE}" stroke-width="1.6" stroke-linecap="round"/>
<path d="{LID_LOW}" fill="none" stroke="{LINE}" stroke-width="1.4" stroke-linecap="round" opacity="0.65"/>
"""


def eye_closed_left():
    return f"""
<path d="M 176 272 Q 202 286 229 271" fill="none" stroke="{LINE}" stroke-width="3.6" stroke-linecap="round"/>
<path d="M 178 274 L 168 272 M 182 278 L 174 282 M 188 281 L 183 286" stroke="{LINE}" stroke-width="1.8" stroke-linecap="round"/>
<path d="M 182 258 C 194 254, 212 254, 226 259" fill="none" stroke="{SKIN_LINE}" stroke-width="1.6" stroke-linecap="round"/>
"""


def eye_happy_left():
    return f"""
<path d="M 180 278 Q 203 256 227 276" fill="none" stroke="{LINE}" stroke-width="3.8" stroke-linecap="round"/>
<path d="M 182 275 L 172 272" stroke="{LINE}" stroke-width="2" stroke-linecap="round"/>
"""


# ---------------------------------------------------------------------------------------------------------- brows
def brow(d):
    return f'<path d="{d}" fill="none" stroke="{BROW}" stroke-width="3" stroke-linecap="round"/>'


BROWS = {
    "neutral": ("M 180 238 Q 200 229 226 234",) * 2,
    "up": ("M 180 230 Q 200 219 226 226",) * 2,
    "worried": ("M 180 238 Q 202 234 226 224",) * 2,
    "think": ("M 180 238 Q 200 229 226 234", "M 180 228 Q 200 217 226 224"),
    "soft": ("M 182 240 Q 202 234 226 237",) * 2,
}


# ---------------------------------------------------------------------------------------------------------- mouth
def mouth_open(top, bottom, half_w, tongue=True):
    l, r = CX - half_w, CX + half_w
    d = f"M {l} {top} Q {CX} {top - 1.5} {r} {top} Q {r - 1.5} {bottom} {CX} {bottom} Q {l + 1.5} {bottom} {l} {top} Z"
    t = (f'<clipPath id="mclip{top}{bottom}{half_w}"><path d="{d}"/></clipPath>'
         f'<ellipse cx="{CX}" cy="{bottom}" rx="{half_w * 0.75}" ry="{(bottom - top) * 0.45}" fill="{TONGUE}" '
         f'clip-path="url(#mclip{top}{bottom}{half_w})"/>') if tongue else ""
    return (f'<path d="{d}" fill="{MOUTH}"/>{t}<path d="{d}" fill="none" stroke="{LINE}" stroke-width="2" '
            f'stroke-linejoin="round"/><path d="M {CX - 4} {bottom + 4} Q {CX} {bottom + 6} {CX + 4} {bottom + 4}" '
            f'fill="none" stroke="{LIP}" stroke-width="1.8" stroke-linecap="round" opacity="0.7"/>')


LOWER_LIP = (f'<path d="M 235 349 Q 240 352 245 349" fill="none" stroke="{LIP}" stroke-width="2" stroke-linecap="round" '
             f'opacity="0.75"/>')
MOUTHS = {
    "smile": f'<path d="M 229 340 Q 240 347 251 340" fill="none" stroke="{LINE}" stroke-width="2.2" stroke-linecap="round"/>' + LOWER_LIP,
    "cat": (f'<path d="M 228 339 Q 234 346 240 341 Q 246 346 252 339" fill="none" stroke="{LINE}" stroke-width="2.2" '
            f'stroke-linecap="round" stroke-linejoin="round"/>' + LOWER_LIP),
    "small": mouth_open(339, 345, 6, tongue=False),
    "mid": mouth_open(338, 350, 8),
    "wide": mouth_open(337, 354, 10),
    "o": f'<ellipse cx="{CX}" cy="344" rx="5" ry="6.5" fill="{MOUTH}" stroke="{LINE}" stroke-width="2"/>',
    "grin": mouth_open(337, 352, 12),
    "wavy": (f'<path d="M 230 344 q 3.3 -4 6.6 0 t 6.6 0 t 6.6 0" fill="none" stroke="{LINE}" stroke-width="2.1" '
             f'stroke-linecap="round" stroke-linejoin="round"/>'),
    "sleep": f'<path d="M 235 342 Q 240 345 245 342" fill="none" stroke="{LINE}" stroke-width="2" stroke-linecap="round"/>' + LOWER_LIP,
}


# ---------------------------------------------------------------------------------------------------------- blush
def blush(strength):
    o = 0.28 if strength == "soft" else 0.55
    hatch = "" if strength == "soft" else "".join(
        f'<path d="M {x} 300 l -4 9" stroke="#e46a8f" stroke-width="1.6" stroke-linecap="round" opacity="0.6"/>'
        for x in (190, 197, 204, 276, 283, 290))
    return (f'<ellipse cx="196" cy="306" rx="17" ry="7" fill="#ff8fb3" opacity="{o}" filter="url(#soft2)"/>'
            f'<ellipse cx="284" cy="306" rx="17" ry="7" fill="#ff8fb3" opacity="{o}" filter="url(#soft2)"/>{hatch}')


# ----------------------------------------------------------------------------------------------------- hair front
CROWN = ("M 164 250 C 150 168, 190 110, 244 110 C 302 110, 342 160, 336 232 C 334 262, 328 292, 320 312 "
         "C 318 286, 312 262, 300 240 C 280 206, 232 192, 204 198 C 188 202, 176 220, 168 252 Z")


def strand(root, tip, width, bow, fill, inner=None):
    """A lock of fringe from root to tip: a leaf shape bowed sideways by bow (px), outlined."""
    import math
    (rx, ry), (tx, ty) = root, tip
    dx, dy = tx - rx, ty - ry
    L = math.hypot(dx, dy)
    nx, ny = -dy / L, dx / L                      # the normal, to the left of root->tip
    def p(t, off):
        return f"{rx + dx * t + nx * off:.1f} {ry + dy * t + ny * off:.1f}"
    d = (f"M {rx} {ry} C {p(0.35, width / 2 + bow)}, {p(0.8, width * 0.3 + bow * 0.7)}, {tx} {ty} "
         f"C {p(0.75, -width * 0.2 + bow * 0.5)}, {p(0.35, -width / 2 + bow)}, {rx} {ry} Z")
    out = f'<path d="{d}" fill="{fill}" stroke="{LINE}" stroke-width="2.2" stroke-linejoin="round"/>'
    if inner:
        out += (f'<path d="M {p(0.15, bow * 0.4)} C {p(0.45, bow * 0.9)}, {p(0.7, bow * 0.7)}, {p(0.88, bow * 0.3)}" '
                f'fill="none" stroke="{inner}" stroke-width="1.6" stroke-linecap="round"/>')
    return out


def fringe():
    # back to front: the outer pieces first, the big sweep last
    return "".join([
        strand((298, 140), (336, 300), 44, -12, "url(#pinkGrad)", PINK_SH),
        strand((266, 132), (304, 262), 52, -16, "url(#pinkGrad)", PINK_SH),
        strand((240, 130), (272, 240), 52, -12, "url(#pinkGrad)", PINK_SH),
        strand((216, 132), (240, 228), 46, -8, "url(#pinkGrad)", PINK_SH),
        strand((206, 138), (174, 256), 40, 8, "url(#whiteGrad)", WHITE_SH),
        strand((214, 136), (200, 234), 36, 4, "url(#whiteGrad)", WHITE_SH),
    ])


LOCK_L = ("M 168 210 C 150 268, 160 330, 152 392 C 144 452, 120 506, 132 578 C 142 548, 162 506, 174 452 "
          "C 184 400, 184 330, 182 280 C 180 248, 176 228, 168 210 Z")


def hair_front():
    return f"""
<path d="M 322 240 C 336 244, 344 256, 346 268 C 342 262, 334 256, 326 254 Z" fill="{PINK}" stroke="{LINE}"
      stroke-width="2" stroke-linejoin="round"/>
<path d="{LOCK_L}" fill="url(#lockGrad)" stroke="{LINE}" stroke-width="2.6" stroke-linejoin="round"/>
<path d="M 172 250 C 168 320, 168 400, 150 480 C 146 500, 144 520, 146 540" fill="none" stroke="#ffffff"
      stroke-width="5" stroke-linecap="round" opacity="0.85"/>
<path d="M 160 300 C 156 360, 150 420, 140 480" fill="none" stroke="{PINK_DK}" stroke-width="1.8" stroke-linecap="round"/>
<path d="{CROWN}" fill="url(#pinkGrad)"/>
<clipPath id="crownClip"><path d="{CROWN}"/></clipPath>
<g clip-path="url(#crownClip)">
  <path d="M 318 150 C 336 190, 340 240, 330 320 L 360 320 L 360 150 Z" fill="{BLUE}" opacity="0.85"/>
</g>
<path d="{CROWN}" fill="none" stroke="{LINE}" stroke-width="2.6" stroke-linejoin="round"/>
{fringe()}
<path d="M 176 160 C 204 140, 276 138, 320 160" fill="none" stroke="#ffffff" stroke-width="5" stroke-linecap="round"
      stroke-dasharray="20 10" opacity="0.65"/>
<path d="M 214 112 Q 218 124 212 136" fill="none" stroke="{LINE}" stroke-width="2" stroke-linecap="round"/>
<path d="M 240 110 C 252 92, 272 86, 284 96 C 270 96, 258 102, 250 112" fill="url(#pinkGrad)" stroke="{LINE}"
      stroke-width="2.2" stroke-linejoin="round"/>
<g transform="translate(184,176) rotate(-20)">
  {star(0, 0, 11, GOLD, GOLD_SH, 1.6)}
  <rect x="2" y="-3" width="22" height="6" rx="3" fill="{GOLD}" stroke="{GOLD_SH}" stroke-width="1.4"/>
</g>
"""


# ------------------------------------------------------------------------------------------------------------- fx
def z_glyph(x, y, s, o):
    return (f'<path d="M {x} {y} l {s} 0 l {-s} {s} l {s} 0" fill="none" stroke="#8a7fc4" stroke-width="{max(2.5, s / 6)}" '
            f'stroke-linecap="round" stroke-linejoin="round" opacity="{o}"/>')


def fx():
    out = {}
    out["fx-zzz"] = z_glyph(334, 150, 13, .6) + z_glyph(356, 112, 19, .75) + z_glyph(386, 64, 27, .9)
    dots = [(346, 176, 5), (362, 146, 8), (386, 108, 13)]
    for n in (1, 2, 3):
        out[f"fx-think-{n}"] = "".join(
            f'<circle cx="{x}" cy="{y}" r="{r}" fill="#ffffff" stroke="#8a7fc4" stroke-width="2.4"/>' for x, y, r in dots[:n])
    arcs = []
    for i, r in enumerate((14, 26, 38)):
        arcs.append(f'<path d="M {136 - r * 0.5} {272 - r} A {r} {r} 0 0 0 {136 - r * 0.5} {272 + r}" fill="none" '
                    f'stroke="{PINK}" stroke-width="3.6" stroke-linecap="round" opacity="{0.9 - i * 0.2}"/>')
        arcs.append(f'<path d="M {354 + r * 0.5} {272 - r} A {r} {r} 0 0 1 {354 + r * 0.5} {272 + r}" fill="none" '
                    f'stroke="{BLUE}" stroke-width="3.6" stroke-linecap="round" opacity="{0.9 - i * 0.2}"/>')
    out["fx-listen"] = "".join(arcs)
    out["fx-sweat"] = (f'<path d="M 152 196 C 145 210, 141 219, 148 226 C 155 232, 164 225, 161 214 C 159 208, 156 203, 152 196 Z" '
                       f'fill="#bfe8fb" stroke="#5aa8d8" stroke-width="1.8"/>'
                       f'<ellipse cx="149" cy="219" rx="2" ry="3.5" fill="#ffffff"/>')
    out["fx-heart"] = (f'<path d="M 372 176 C 372 166, 386 162, 390 172 C 394 162, 408 166, 408 176 C 408 188, 392 196, 390 200 '
                       f'C 388 196, 372 188, 372 176 Z" fill="{PINK}" stroke="#d0608c" stroke-width="2"/>'
                       + star(96, 214, 9, "#ffffff", BLUE_SH, 1.4))
    out["fx-question"] = (f'<circle cx="388" cy="150" r="24" fill="#ffffff" stroke="#8a7fc4" stroke-width="3"/>'
                          f'<path d="M 380 142 C 380 131, 397 131, 397 142 C 397 150, 388 151, 388 159" fill="none" '
                          f'stroke="#8a7fc4" stroke-width="4.2" stroke-linecap="round"/>'
                          f'<circle cx="388" cy="167" r="2.6" fill="#8a7fc4"/>')
    return out


# ---------------------------------------------------------------------------------------------------------- write
def build():
    parts = [("bg", background()), ("bg-night", background_night()), ("hair-back", hair_back()), ("body", body()),
             ("head", head())]
    parts += [("blush-soft", blush("soft")), ("blush-strong", blush("strong"))]
    parts += [(f"mouth-{k}", v) for k, v in MOUTHS.items()]
    gazes = {"c": (0, 0), "l": (-5, 0), "r": (5, 0), "u": (0, -3), "d": (0, 3), "ul": (-4, -3), "ur": (4, -3)}
    parts += [(f"eyes-open-{k}", eye_pair(*v, name=k)) for k, v in gazes.items()]
    parts += [("eyes-wide", eye_pair(0, 0, name="w", iris_scale=0.92, sparkle=True)),
              ("eyes-half", eyes2(eye_half_left("HL"), eye_half_left("HR"))),
              ("eyes-closed", eyes2(eye_closed_left(), eye_closed_left())),
              ("eyes-happy", eyes2(eye_happy_left(), eye_happy_left()))]
    parts += [(f"brows-{k}", brow(a) + mirror(brow(b))) for k, (a, b) in BROWS.items()]
    parts += [("hair-front", hair_front())]
    parts += list(fx().items())
    fixed = {"bg", "hair-back", "body", "head", "hair-front", "blush-soft", "mouth-smile", "eyes-open-c", "brows-neutral"}
    body_svg = "".join(layer(lid, svg, hidden=lid not in fixed) for lid, svg in parts)
    doc = (f'<?xml version="1.0" encoding="UTF-8"?>\n'
           f'<svg xmlns="http://www.w3.org/2000/svg" xmlns:inkscape="http://www.inkscape.org/namespaces/inkscape" '
           f'width="{W}" height="{H}" viewBox="0 0 {W} {H}">\n<title>Nyx</title>\n{DEFS}\n{body_svg}</svg>\n')
    out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "avatar.svg")
    with open(out, "w") as f:
        f.write(doc)
    print(f"wrote {out}: {len(parts)} layers")


if __name__ == "__main__":
    build()
