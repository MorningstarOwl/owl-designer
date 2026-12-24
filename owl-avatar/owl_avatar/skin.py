"""The colours of her pages (the corner menu, the clock screen): the pastel day ones, and the alarm clock's own, pink
on black (the phone's face/Skin.java has the same two). They are pygame.Colors changed in place by use(), so a module
that imported PINK keeps drawing with whichever set is on."""
import pygame

DAY = {"INK": (58, 49, 80), "SOFT": (138, 127, 153), "CARD": (255, 244, 250), "PINK": (224, 122, 176),
       "PALE": (237, 230, 242), "SHADE": (20, 16, 32), "PAGE": (247, 238, 245), "TILE": (255, 255, 255),
       "EDGE": (240, 223, 236), "PICKED": (250, 205, 226), "RIM": (232, 180, 208)}
CLOCK = {"INK": (255, 198, 222), "SOFT": (185, 139, 163), "CARD": (23, 18, 26), "PINK": (184, 92, 140),
         "PALE": (42, 32, 39), "SHADE": (0, 0, 0), "PAGE": (0, 0, 0), "TILE": (23, 18, 26),
         "EDGE": (51, 38, 47), "PICKED": (74, 42, 59), "RIM": (110, 68, 92)}

INK, SOFT, CARD, PINK, PALE, SHADE, PAGE, TILE, EDGE, PICKED, RIM = (
    pygame.Color(*DAY[k]) for k in ("INK", "SOFT", "CARD", "PINK", "PALE", "SHADE", "PAGE", "TILE", "EDGE", "PICKED",
                                    "RIM"))
_dark = False


def dark():
    return _dark


def use(clock):
    """The alarm clock's colours (True) or the day's, from the next thing drawn on."""
    global _dark
    clock = bool(clock)
    if clock != _dark:
        _dark = clock
        for k, v in (CLOCK if clock else DAY).items():
            globals()[k].update(*v)
