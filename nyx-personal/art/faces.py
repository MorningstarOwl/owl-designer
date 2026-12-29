#!/usr/bin/env python3
"""Head-and-shoulders pictures of the small Nyx, with Gemini: her thinking poses, and the whole gothic set.

  faces.py make SET NAME... [--n 2]    candidates (in parallel) in ~/Desktop/Avatar-images/nyx-phone-faces/SET/
  faces.py sheet SET [NAME...]         a contact sheet of them

SET is nyx or goth. Each picture is an edit of the set's base portrait on flat green, so that build.py can lay them over each other.
The key comes from GEMINI_API_KEY and is never written down.
"""
import concurrent.futures, glob, os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "../../owl-avatar/art"))
import gemini_scenes as G  # noqa: E402

HOME = os.path.expanduser("~/Desktop/Avatar-images/nyx-phone-faces")
KEEP = {
    "nyx": "her long wavy hair in pink, white and light blue with the bangs covering one eye, her blue eye, gold necklace, gold hoop earring, white t-shirt",
    "goth": "her straight black shoulder-length hair, blue eyes, dark red lipstick, black lace choker, silver earring, black lace high collar and velvet bodice",
}
SAME = ("Edit the attached picture of this adult woman, an anime assistant character. Change ONLY what is described next. {}\n\nEverything else stays exactly as it is: {}, the same "
        "face shape and proportions of a grown woman, the same art style, line work and shading, the same head-and-shoulders framing, size and position in the picture. "
        "Exactly two arms at most and five fingers on each hand. The background stays one flat pure green (#00FF00) with nothing in it: no shadow, no text, no hearts, sparkles, "
        "question marks or motion lines. Wholesome, warm and as cute as can be.")
FACE = " Her head, hair, shoulders and clothes do not move at all: only her eyes, eyebrows, cheeks and mouth change."
EDITS = {
    # thinking
    "chin": "She is thinking: one fingertip resting on her chin, head tilted a little, looking up to the side with a big shiny curious eye, a tiny thoughtful pout and rosy cheeks.",
    "hum": "She is thinking happily: eyes gently closed in soft downward-curved lashes, humming to herself with a small closed cat-like smile, head tilted a little to the side, one loosely curled hand under her chin, rosy cheeks.",
    "puff": "She is puzzling over something hard: adorably puffed-out cheeks, lips pressed in a tiny pout, eyebrows slightly knitted, looking to the side, strongly blushing cheeks. No hands in the picture.",
    "dream": "She is daydreaming over an answer: both hands cupping her own cheeks, looking up with big sparkling eyes, a small soft open-mouthed smile and blushing cheeks.",
    "ooh": "She is getting curious: the tip of one index finger touching her lower lip, eyebrows raised, eyes wide and bright and looking up, her mouth a tiny round 'o', rosy cheeks.",
    "idea": "She just got the answer: one index finger raised beside her face, a wink with one eye if both are visible, otherwise a bright wide sparkling eye, and a delighted open smile with rosy cheeks.",
    # the rest of a set
    "rest": "She is relaxed and content: big bright friendly eyes looking at the viewer, relaxed eyebrows, a small sweet closed smile, softly rosy cheeks." + FACE,
    "listen": "She listens to the viewer, friendly and attentive: bright wide eyes looking straight at the viewer, eyebrows slightly raised, a sweet closed smile." + FACE,
    "happy": "She laughs happily: eyes closed in upward curves, a big warm open smile, rosy cheeks." + FACE,
    "closed": "Mid-blink: both eyes fully closed, calm lashes. Eyebrows and mouth unchanged." + FACE,
    "half": "Mid-blink: both eyelids half lowered. Eyebrows and mouth unchanged." + FACE,
    "talk1": "She is speaking: mouth slightly open in a small relaxed shape, a hint of upper teeth." + FACE,
    "talk2": "She is speaking an 'ah': mouth open, medium size, friendly." + FACE,
    "talk3": "She is speaking softly: her lips just parted, a small relaxed opening in the middle of her mouth, not puckered, not a kiss, cheeks exactly as they are." + FACE,
    "talk4": "She is speaking an 'ee': mouth wide in a smiling shape with teeth just visible." + FACE,
}
JEWELS = {
    "jewel-moon": "Silver moon and stars: a small polished silver crescent-moon earring with a tiny star hanging inside it, and a fine silver chain over the lace collar with a crescent-moon pendant holding a small moonstone.",
    "jewel-garnet": "Victorian garnets: a deep-red teardrop garnet earring in an ornate antique-silver setting, and in the middle of her black choker an oval garnet brooch framed in silver filigree with one tiny garnet drop below it.",
    "jewel-cross": "Gothic silver cross: a slim ornate silver cross earring on a short chain, and a longer fine silver chain over the lace collar with a filigree cross pendant with a tiny black stone in its middle.",
    "jewel-chains": "Layered silver chains: three delicate silver chains of different lengths draped over the lace collar, the middle one with a small ring charm, a silver ear cuff joined by a fine chain to a small black stud in the earlobe.",
    "jewel-pearl": "Black pearls: an earring with one black pearl and a small silver cap and a tiny drop, and a double strand of small dark iridescent pearls along the choker with one larger pearl in the middle.",
    "jewel-bat": "Playful bats: a cute little polished silver bat earring with open wings, and a fine silver chain on the choker with a small silver bat pendant that has a tiny purple gemstone in its middle.",
}
JEWEL = (" Replace the silver drop earring she wears now with this jewelry, drawn crisply enough to read when the picture is small. The jewelry is the only difference: her expression, face, hair, "
         "the black lace high collar, the choker underneath and the velvet bodice are untouched, and the lace still covers her chest.")
EDITS["nochain"] = ("Remove the thin silver chains that hang from her ear, both strands completely, and show the black hair that is behind them. The silver ear cuff on the edge of her ear and the "
                    "small black stud in her earlobe stay exactly where they are. The necklaces stay too. Nothing else changes.")
EDITS |= {k: v + JEWEL for k, v in JEWELS.items()}
BASE = ("Draw a new head-and-shoulders portrait of the woman from the first picture (number 04 of a character style sheet): a confident, charming grown woman in her late twenties with straight black "
        "shoulder-length hair parted at the side and tucked behind one ear, blue eyes, dark red lipstick, a black lace choker, a silver drop earring, and a black lace high collar over a black velvet bodice "
        "with short off-shoulder lace sleeves. The lace collar covers her whole chest up to the neck. She faces the viewer with a calm, sweet closed smile. "
        "Take ONLY the framing, scale and drawing style from the second picture (another character): head and hair fill the upper two thirds, shoulders at the bottom edge, crisp dark outlines, soft cel shading. "
        "The background is one flat pure green (#00FF00) with nothing in it. No hands, no text, no effects. Black hair with soft blue-violet highlights so it reads on dark and light backgrounds. Elegant, warm and cute.")


def path(s, n):
    return next(iter(sorted(glob.glob(os.path.join(HOME, "refs", f"{s}-{n}.*")))), None)


def make(s, names, n):
    key = G.api_key()
    work = []
    for name in names:
        have = [int(re.search(r"-(\d+)\.", p).group(1)) for p in glob.glob(os.path.join(HOME, s, name + "-*"))]
        os.makedirs(os.path.join(HOME, s), exist_ok=True)
        work += [(name, max(have, default=0) + 1 + i) for i in range(n)]

    def one(w):
        name, k = w
        refs, prompt = ([path("goth", "figure"), path("nyx", "base")], BASE) if name == "base" else ([path(s, "rest" if name.startswith("jewel") else "chains" if name == "nochain" else "base")], SAME.format(EDITS[name], KEEP[s]))
        err = ""
        for _ in range(3):
            try:
                data, ext, _u = G.generate(key, "gemini-3-pro-image", refs, prompt, "1K", "1:1")
                with open(os.path.join(HOME, s, f"{name}-{k}{ext}"), "wb") as f:
                    f.write(data)
                return f"{s} {name}-{k} ok"
            except Exception as e:
                err = str(e)
        return f"{s} {name}-{k} FAILED {err[:200]}"

    with concurrent.futures.ThreadPoolExecutor(8) as ex:
        for line in ex.map(one, work):
            print(line, flush=True)


def sheet(s, names):
    from PIL import Image, ImageDraw, ImageFont
    font, w = ImageFont.load_default(size=22), 300
    rows = [(n, sorted(glob.glob(os.path.join(HOME, s, n + "-*")), key=lambda p: int(re.search(r"-(\d+)\.", p).group(1)))) for n in names]
    rows = [r for r in rows if r[1]]
    cells = [(n, p) for n, ps in rows for p in ps]
    cols = 4
    im = Image.new("RGB", (cols * w, (len(cells) + cols - 1) // cols * (w + 30)), "white")
    d = ImageDraw.Draw(im)
    for i, (n, p) in enumerate(cells):
        x, y = i % cols * w, i // cols * (w + 30)
        im.paste(Image.open(p).convert("RGB").resize((w, w)), (x, y))
        d.text((x + 6, y + w + 2), os.path.basename(p).rsplit(".", 1)[0], fill="black", font=font)
    out = os.path.join(HOME, f"{s}-sheet.jpg")
    im.save(out, quality=88)
    print(out)


if __name__ == "__main__":
    a = sys.argv[1:]
    n = int(a.pop(a.index("--n") + 1)) if "--n" in a else 2
    a = [x for x in a if x != "--n"]
    if len(a) < 2 or a[1] not in KEEP:
        sys.exit(__doc__)
    if a[0] == "make":
        make(a[1], a[2:], n)
    else:
        sheet(a[1], a[2:] or ["base"] + list(EDITS))
