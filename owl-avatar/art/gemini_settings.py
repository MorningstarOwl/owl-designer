#!/usr/bin/env python3
"""Candidates for the places Nyx stands in on the phone (the painted settings behind her), with Gemini. Same workflow
as gemini_full.py: Claude makes candidates and a contact sheet, the user picks one per setting.

  python3 art/gemini_settings.py NAME... [--n 3]        generate n candidates of each (in parallel)
  python3 art/gemini_settings.py --pick NAME K          keep candidate K (copied to picks/NAME.<ext>)
  python3 art/gemini_settings.py --fix NAME K "CHANGE" [--as NEW]
                                                        n new candidates: candidate K with only CHANGE made (of NEW:
                                                        e.g. kitchen-night, the kitchen in the evening)

Folders: ~/Desktop/Avatar-images/settings/candidates/<name>/<name>-<k>.<ext>, picks/. build_full.py makes the phone's
pictures from the picks (art-full/settings/). Her standing picture goes along as the style reference only, and a
size guide (her silhouette where and as big as the phone draws her) so the room is drawn to her scale.
"""
import glob, os, shutil, sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gemini_full as GF  # noqa: E402

HOME = os.path.expanduser("~/Desktop/Avatar-images/settings")
GF.CAND, GF.PICKS = os.path.join(HOME, "candidates"), os.path.join(HOME, "picks")
STYLE_REF = os.path.expanduser("~/Desktop/Avatar-images/full/picks/stand.jpg")
GUIDE = os.path.join(HOME, "size-guide.png")
HER = os.path.join(HERE, "..", "..", "nyx-phone", "app", "art-full", "full-body", "stand.webp")
SIZE_NOTE = (
    "The second attached picture is a size guide, not part of the picture: the dark grey figure shows exactly where a "
    "woman about 165 cm tall will stand in front of this background, and how big she is. Draw everything at the right "
    "scale for her: a kitchen counter top at the height of her hips, a sofa seat at her knees and its back below her "
    "waist, a door a little taller than her, a ceiling about one and a half times her height, a yoga mat a little "
    "longer than she is tall. The camera is at her eye level, so the horizon line of the room is at the height of "
    "her eyes. Do not draw the figure or any person."
)


def size_guide():
    """A 1536x2752 (Gemini's 9:16) picture with her silhouette where and as big as the phone draws her: the phone
    crops a setting to its 1080x2340 screen by height (build_full.build_settings), and draws her standing picture
    (1080x1920) at its own size, 422 px down the screen (measured on a screenshot)."""
    from PIL import Image
    W, H = 1536, 2752
    k = 2340 / H                                    # source px -> screen px
    crop_x = (W * k - 1080) / 2
    her = Image.open(HER).convert("RGBA")
    s = 1.0 / k
    her = her.resize((round(her.width * s), round(her.height * s)))
    sil = Image.new("RGBA", her.size, (70, 70, 78, 255))
    g = Image.new("RGBA", (W, H), (236, 236, 240, 255))
    g.paste(sil, (round(crop_x / k), round(422 / k)), her.getchannel("A"))
    g.convert("RGB").save(GUIDE)
    return GUIDE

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
    "kitchen": "Nyx's small cozy kitchen in the morning: soft morning light through a window over the sink, pastel "
               "cabinets and a counter along the back wall with a coffee maker, mugs, a fruit bowl and a few potted "
               "herbs, a light tiled floor.",
    "living": "Nyx's cozy living room in the afternoon: a soft sofa with cushions and a throw blanket against the "
              "back wall, tall bookshelves full of books at one side, a floor lamp and a plant, a window with warm "
              "light, a wooden floor with a soft rug.",
    "gym": "A bright home workout corner: a pastel yoga mat lying flat on the floor in front, a few dumbbells and a "
           "water bottle on a low rack at one side, a large mirror and a window with daylight on the back wall, a "
           "plant, a light wooden floor.",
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
        out = a[a.index("--as") + 1] if "--as" in a else name      # --as NEW: the edits as candidates of NEW
        src = glob.glob(os.path.join(GF.CAND, name, f"{name}-{k}.*"))[0]
        prompt = f"Edit the attached picture. Change only this, keep everything else exactly the same: {change}."
        GF.run([(out, [src], prompt)], n, "gemini-3-pro-image", "2K")
    else:
        names = a or list(SETTINGS)
        guide = size_guide()
        GF.run([(nm, [STYLE_REF, guide], " ".join((SETTINGS[nm] + " " + COMMON + " " + SIZE_NOTE).split()))
                for nm in names], n, "gemini-3-pro-image", "2K")


if __name__ == "__main__":
    main()
