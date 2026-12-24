#!/usr/bin/env python3
"""Draw the little white icons for the landscape panel's app bubbles (transparent PNGs).

Run: python3 tools/make-panel-icons.py. The output goes to app/res/drawable-nodpi/ and is committed, so the
plain-Java build does not need Pillow. Icons are drawn at 4x and downsampled for clean edges.
"""
from pathlib import Path
from PIL import Image, ImageDraw

OUT = Path(__file__).resolve().parent.parent / "app" / "res" / "drawable-nodpi"
S = 4
N = 256


def canvas():
    im = Image.new("RGBA", (N * S, N * S), (0, 0, 0, 0))
    return im, ImageDraw.Draw(im)


def line(d, pts, width=12, fill=(255, 255, 255, 255)):
    d.line([(x * S, y * S) for x, y in pts], fill=fill, width=width * S, joint="curve")


def ellipse(d, box, fill=None, outline=None, width=12):
    d.ellipse(tuple(v * S for v in box), fill=fill, outline=outline,
              width=width * S if outline else 1)


def save(im, name):
    im = im.resize((N, N), Image.Resampling.LANCZOS)
    OUT.mkdir(parents=True, exist_ok=True)
    im.save(OUT / name)


def emotes():
    im, d = canvas()
    ellipse(d, (38, 38, 218, 218), outline=(255, 255, 255, 255), width=12)
    ellipse(d, (84, 96, 104, 116), fill=(255, 255, 255, 255))
    ellipse(d, (152, 96, 172, 116), fill=(255, 255, 255, 255))
    d.arc(tuple(v * S for v in (78, 102, 178, 182)), 20, 160, fill=(255, 255, 255, 255), width=12 * S)
    line(d, [(206, 40), (206, 70)], 10)
    line(d, [(191, 55), (221, 55)], 10)
    save(im, "ic_nyx_emotes.png")


def music():
    im, d = canvas()
    d.polygon([(88 * S, 66 * S), (180 * S, 46 * S), (180 * S, 82 * S), (88 * S, 106 * S)],
              fill=(255, 255, 255, 255))
    line(d, [(90, 88), (90, 174)], 14)
    line(d, [(178, 70), (178, 164)], 14)
    ellipse(d, (48, 156, 118, 202), fill=(255, 255, 255, 255))
    ellipse(d, (136, 146, 206, 192), fill=(255, 255, 255, 255))
    save(im, "ic_nyx_music.png")


def alarm():
    im, d = canvas()
    ellipse(d, (48, 54, 208, 214), outline=(255, 255, 255, 255), width=12)
    line(d, [(128, 132), (128, 86)], 12)
    line(d, [(128, 132), (164, 154)], 12)
    d.pieslice(tuple(v * S for v in (44, 20, 114, 90)), 180, 320, fill=(255, 255, 255, 255))
    d.pieslice(tuple(v * S for v in (142, 20, 212, 90)), 220, 360, fill=(255, 255, 255, 255))
    line(d, [(78, 212), (62, 232)], 12)
    line(d, [(178, 212), (194, 232)], 12)
    line(d, [(112, 34), (144, 34)], 12)
    save(im, "ic_nyx_alarm.png")


def timer():
    im, d = canvas()
    line(d, [(66, 42), (190, 42)], 14)
    line(d, [(66, 214), (190, 214)], 14)
    line(d, [(80, 48), (112, 124), (80, 208)], 12)
    line(d, [(176, 48), (144, 124), (176, 208)], 12)
    d.polygon([(94 * S, 72 * S), (162 * S, 72 * S), (138 * S, 116 * S), (118 * S, 116 * S)],
              fill=(255, 255, 255, 255))
    d.polygon([(116 * S, 142 * S), (140 * S, 142 * S), (160 * S, 196 * S), (96 * S, 196 * S)],
              fill=(255, 255, 255, 255))
    save(im, "ic_nyx_timer.png")


def stopwatch():
    im, d = canvas()
    ellipse(d, (46, 60, 210, 224), outline=(255, 255, 255, 255), width=12)
    d.rounded_rectangle(tuple(v * S for v in (106, 26, 150, 58)), radius=8 * S,
                        fill=(255, 255, 255, 255))
    line(d, [(128, 56), (128, 76)], 12)
    line(d, [(128, 142), (162, 112)], 12)
    ellipse(d, (120, 134, 136, 150), fill=(255, 255, 255, 255))
    line(d, [(192, 76), (210, 58)], 12)
    line(d, [(128, 72), (128, 84)], 8)
    save(im, "ic_nyx_stopwatch.png")


def chat():
    im, d = canvas()
    d.rounded_rectangle(tuple(v * S for v in (32, 44, 224, 172)), radius=44 * S,
                        outline=(255, 255, 255, 255), width=12 * S)
    d.polygon([(78 * S, 166 * S), (70 * S, 214 * S), (132 * S, 172 * S)], fill=(255, 255, 255, 255))
    # heart
    ellipse(d, (94, 90, 128, 124), fill=(255, 255, 255, 255))
    ellipse(d, (128, 90, 162, 124), fill=(255, 255, 255, 255))
    d.polygon([(96 * S, 110 * S), (160 * S, 110 * S), (128 * S, 150 * S)], fill=(255, 255, 255, 255))
    save(im, "ic_nyx_chat.png")


def menu():
    im, d = canvas()
    for x, y in ((52, 52), (138, 52), (52, 138), (138, 138)):
        d.rounded_rectangle(tuple(v * S for v in (x, y, x + 66, y + 66)), radius=22 * S,
                            fill=(255, 255, 255, 255))
    save(im, "ic_nyx_menu.png")


def heart():
    im, d = canvas()
    ellipse(d, (48, 44, 130, 126), fill=(255, 255, 255, 255))
    ellipse(d, (126, 44, 208, 126), fill=(255, 255, 255, 255))
    d.polygon([(52 * S, 104 * S), (204 * S, 104 * S), (128 * S, 210 * S)], fill=(255, 255, 255, 255))
    save(im, "ic_nyx_heart.png")


def owl():
    """The clock's owl, small: its face, ears and eyes."""
    im, d = canvas()
    d.rounded_rectangle(tuple(v * S for v in (46, 62, 210, 216)), radius=72 * S, fill=(255, 255, 255, 255))
    d.polygon([(48 * S, 34 * S), (112 * S, 68 * S), (48 * S, 128 * S)], fill=(255, 255, 255, 255))
    d.polygon([(208 * S, 34 * S), (144 * S, 68 * S), (208 * S, 128 * S)], fill=(255, 255, 255, 255))
    for x in (92, 164):
        ellipse(d, (x - 31, 91, x + 31, 153), fill=(0, 0, 0, 0))
        ellipse(d, (x - 16, 106, x + 16, 138), fill=(255, 255, 255, 255))
    d.polygon([(118 * S, 150 * S), (138 * S, 150 * S), (128 * S, 170 * S)], fill=(0, 0, 0, 0))
    save(im, "ic_nyx_owl.png")


for fn in (emotes, music, alarm, timer, stopwatch, chat, menu, heart, owl):
    fn()
print("wrote icons to", OUT)
