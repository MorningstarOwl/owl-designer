#!/usr/bin/env python3
"""Candidates for the places Nyx stands in on the phone (the painted settings behind her), with Gemini. Same workflow
as gemini_full.py: Claude makes candidates and a contact sheet, the user picks one per setting.

  python3 art/gemini_settings.py NAME... [--n 3]        generate n candidates of each (in parallel)
  python3 art/gemini_settings.py --pick NAME K          keep candidate K (copied to picks/NAME.<ext>)
  python3 art/gemini_settings.py --fix NAME K "CHANGE"  n new candidates: candidate K with only CHANGE made

Folders: ~/Desktop/Avatar-images/settings/candidates/<name>/<name>-<k>.<ext>, picks/. build_full.py makes the phone's
pictures from the picks (art-full/settings/). Her standing picture goes along as the style reference only.
"""
import glob, os, shutil, sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gemini_full as GF  # noqa: E402

HOME = os.path.expanduser("~/Desktop/Avatar-images/settings")
GF.CAND, GF.PICKS = os.path.join(HOME, "candidates"), os.path.join(HOME, "picks")
STYLE_REF = os.path.expanduser("~/Desktop/Avatar-images/full/picks/stand.jpg")

COMMON = (
    "The attached picture is only a reference for the art style: draw a background in exactly that anime art style, "
    "line work and soft shading, with nobody in it (no people, no characters, no animals, no text). Portrait, 9:16. "
    "It's the backdrop for a character who will be drawn standing in front of it, so: the camera at the eye level of "
    "a standing adult, looking straight ahead; the floor or ground fills the bottom third of the picture, flat and "
    "level, seen in gentle perspective, and meets the back wall (or the far distance) about 60 percent of the way "
    "down; the bottom centre of the picture, where she will stand, is open floor with nothing on it; the middle of the "
    "picture is calm and uncluttered (she covers it), the interest at the sides and the top. Colours a little soft and "
    "muted, a touch darker than a character drawn in front of it, so she stands out. No drawn effects: no falling "
    "rain or snow, no sparkles, no motion lines."
)

SETTINGS = {
    "room": "Nyx's cozy room in the daytime: a large window on one side with soft daylight and sheer curtains, a "
            "bookshelf with plants and fairy lights, a small desk with a lamp, pastel pink and lavender accents, a "
            "light wooden floor with a round fluffy rug in front.",
    "bedroom": "Nyx's cozy bedroom at night: a bed with soft pillows and a blanket against the back wall, moonlight "
               "through a window, a small warm bedside lamp glowing, deep blue night tones, a wooden floor.",
    "rain": "A quiet city park path on a rainy evening: wet paving stones with shallow puddles reflecting warm street "
            "lamps, trees and a bench in the distance, an overcast grey-blue sky. The ground is wet and shiny.",
    "snow": "A snowy park at dusk: snow-covered ground in front, snowy trees and an old-fashioned lamp post with a "
            "warm glow, soft blue evening light, snow lying on benches and branches.",
    "beach": "A sunny beach in summer: pale warm sand in front, the calm sea and a clear blue sky with a few soft "
             "clouds, a palm tree at one side, gentle waves at the shore, bright summer light.",
}


def main():
    a = sys.argv[1:]
    n = int(a[a.index("--n") + 1]) if "--n" in a else 3
    if "--n" in a:
        i = a.index("--n")
        del a[i:i + 2]
    if a[:1] == ["--pick"]:
        name, k = a[1], a[2]
        src = glob.glob(os.path.join(GF.CAND, name, f"{name}-{k}.*"))[0]
        os.makedirs(GF.PICKS, exist_ok=True)
        for old in glob.glob(os.path.join(GF.PICKS, name + ".*")):
            os.remove(old)
        dst = os.path.join(GF.PICKS, name + os.path.splitext(src)[1])
        shutil.copy(src, dst)
        print(dst)
    elif a[:1] == ["--fix"]:
        name, k, change = a[1], a[2], a[3]
        src = glob.glob(os.path.join(GF.CAND, name, f"{name}-{k}.*"))[0]
        prompt = f"Edit the attached picture. Change only this, keep everything else exactly the same: {change}."
        GF.run([(name, [src], prompt)], n, "gemini-3-pro-image", "2K")
    else:
        names = a or list(SETTINGS)
        GF.run([(nm, [STYLE_REF], " ".join((SETTINGS[nm] + " " + COMMON).split())) for nm in names], n,
               "gemini-3-pro-image", "2K")


if __name__ == "__main__":
    main()
