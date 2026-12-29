#!/usr/bin/env python3
"""Her conversation moves, with Gemini: the key pictures and the videos between them (the animation plan, 2026-12-28).

  python3 art/gemini_motion.py --list [NAME...]     what each needs and says, and what is still to make (no API call)
  python3 art/gemini_motion.py NAME... [--again]    make them (a name, or a start: "body-" is all of the everyday set)
  python3 art/gemini_motion.py --spent              what this has cost so far

Everything goes to ~/Desktop/Avatar-images/animation (outside git): stills/<set>-<pose>.jpg, video/<name>.mp4, and
costs.jsonl. An older take is kept as <name>~N.mp4. art/motion_frames.py makes the phone's frames from them.

Every move starts or ends in the set's standing picture, so any can follow any other. A video gets its first and last
picture; the way back is the same frames backwards. The style (the user): colorful Nyx as cute as can be, the
gothic one (goth-...) mature and sultry; she is drawn on green, and art/goth_set.py makes her still set.
"""
import base64, concurrent.futures, io, json, os, re, sys, threading, time, urllib.error, urllib.request

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, ".."))
import gemini_full as F  # noqa: E402
import gemini_scenes as G  # noqa: E402
from owl_avatar.scenes import SCENES, SLEEP  # noqa: E402

HOME = os.path.expanduser("~/Desktop/Avatar-images/animation")
STILLS, VIDEO, COSTS = os.path.join(HOME, "stills"), os.path.join(HOME, "video"), os.path.join(HOME, "costs.jsonl")
SAMPLES = os.path.expanduser("~/Desktop/Avatar-images/thinking-samples")
IMAGE, MOVIE = "gemini-3-pro-image", "gemini-omni-1.2-flash"
PER_IMAGE, PER_SECOND = 0.137, 0.073                # US dollars, 2K and 720p (ai.google.dev, 2026-12-28), rounded up
LIMIT = 80.0                                        # the user's limit for all of it (41 in the plan; 80 since 2026-12-28): never past it
OUTFITS = ["bathrobe", "nightgown", "workout", "snowcoat", "bikini"]
SETS = ["body"] + OUTFITS
_lock = threading.Lock()

POSES = {
    "chin": "She takes the pose and the expression of the woman in the second picture: one index finger resting lightly on "
            "her chin, her other arm folded across her waist holding that elbow, eyes looking up to one side, mouth closed "
            "in a small soft pout. Curious, sweet, thoughtful.",
    "lean": "She takes the pose and the expression of the woman in the second picture: both hands loosely together in front "
            "of her waist, attentive, eye wide open and looking straight at the viewer, mouth closed in a small smile.",
}
STILL = ("Edit the first picture of Nyx. Change only her arms' pose and her expression. She keeps the clothes, the hair, "
         "the shoes and everything she wears in the FIRST picture; nothing of the second picture's clothes. Same place and "
         "size in the frame, head and feet exactly where they are in the first picture. ")

WEARS = {       # what got lost on the way in the first tries
    "bathrobe": "She keeps the small pink plush bunny sitting on her shoulder, on the picture's right.",
    "workout": "She keeps the high ponytail with its pink scrunchie on top of her head.",
    "snowcoat": "She keeps the pink fluffy earmuffs with their band over her hair, the white mittens on both hands, the "
                "scarf and the fur-trimmed hood.",
}

SHOT = ("The video starts exactly on the first picture and ends exactly on the second. Single continuous shot, no cuts, locked camera, no zoom, flat plain dark slate-blue studio backdrop that never "
        "changes. 2D anime animation, clean line art, of the same young adult woman. ")
END = (" The long white lock of hair always covers the eye on the picture's left completely: only one eye is ever seen. Her arms "
       "stay whole and joined to her shoulders in every frame. Her clothes, hair colours and jewellery never change. Her feet do not move. Her hair and earring follow the motion "
       "softly. Nothing else appears. Silent, no music, no text.")
SHUT = " Her lips stay closed in every frame, never parted: she does not speak, laugh or gasp."
#        name: first, last, seconds, what happens
MOVES = {
    "listen-in": ("stand", "lean", 3, "In the first second, with a closed-lip smile, she straightens, turns her attention to the viewer and brings her hands "
                  "together in front of her, bright-eyed and eager; then she stays in that pose and breathes softly." + SHUT),
    "listen": ("lean", "lean", 4, "She listens closely to the viewer with sweet, bright attention: soft breathing, one tiny "
               "nod, one quick blink. She ends exactly as she began." + SHUT),
    "think-in": ("stand", "chin", 3, "In the first second and a half her hand rises smoothly and one fingertip comes to rest on "
                 "her chin while her other arm folds across her waist and her eyes look up; then she stays so, breathing "
                 "softly." + SHUT),
    "think": ("chin", "chin", 6, "She is thinking, adorable and thoughtful: her eyes wander slowly from one upper corner to the "
              "other, her fingertip taps her chin twice, she blinks once, soft breathing. She ends exactly as she began." + SHUT),
    "think-long": ("chin", "chin", 6, "She concentrates, in a cute way: she closes her eyes and puffs one cheek with her lips "
                   "pressed together, holds it for two seconds, lets the cheek go, then opens her eye and looks up to the "
                   "side again, still thinking. Calm; no smile, no laugh, no surprise; her lips never part. Her head stays at "
                   "the same angle and her fingertip stays on her chin. She ends exactly as she began." + SHUT),
    "talk": ("stand", "stand", 6, "Her body while she tells the viewer something friendly: small lively gestures with one hand "
             "at waist height, then the other, a slight sway of her shoulders, a blink. Her head stays almost still and "
             "facing the viewer the whole time, hands well below her face. She ends exactly as she began. Her lips stay "
             "closed in a small smile the whole time; her mouth does not move."),
    "talk-more": ("stand", "stand", 6, "Her body while she explains something to the viewer with delight: she opens one hand palm up at waist height, "
                  "brings both hands together for a moment in front of her waist, then lets them sink, with a small sway of her hips and a blink. Her head stays almost still and "
                  "facing the viewer the whole time, hands well below her face. She ends exactly as she began. Her lips stay "
                  "closed in a small smile the whole time; her mouth does not move."),
    "idle": ("stand", "stand", 6, "She just stands there, happy and at ease, alive: soft breathing, a tiny playful sway from one hip to the other, her eye "
             "wanders aside curiously and comes back to the viewer, a quick blink. Her arms hang relaxed and barely move. She ends exactly as she began." + SHUT),
    "happy": ("stand", "stand", 3, "A quick burst of joy: her shoulders go up and she clasps both hands under her chin, "
              "eyes squeezed shut in a beaming closed-lip smile, then she settles back. She ends exactly as she began." + SHUT),
    "oops": ("stand", "stand", 3, "A cute little 'oops': her shoulders go up a little and she tilts her head with an embarrassed "
             "closed-lip smile, a light blush, looks aside and back at the viewer, then settles. Both arms stay as they are in "
             "the first picture the whole time; only her shoulders, head and face move. She ends exactly as she began." + SHUT),
}
ONLY = {"talk-more": ["body"]}              # moves that not every outfit has
PUT = {     # what she does with what the scene has in her hands, on the way to the viewer
    "coffee": "She lowers the mug out of the frame's centre, and it is gone from her hands by the end.",
    "sleep": "She was asleep: she opens her eyes, lifts her head and stands up straight, a little sleepy and sweet.",
    "dozing": "She was dozing: she wakes with a soft start, blinks and straightens up.",
    "headphones": "With one hand she quickly pulls the headphones off her head and puts them away behind her back; by the end her head is bare, no "
             "headphones, exactly like the second picture.",
    "music": "With one hand she quickly pulls the headphones off her head and puts them away behind her back; by the end her head is bare, no "
             "headphones, exactly like the second picture.",
    "gum": "She tucks the gum away in her cheek; no bubble.",
}


# Google's filter refused these, in plainer words too: not asked for again. Instead of them: nightgown-think-long for
# thinking, and a dissolve into it and out of her sleep.
REFUSED = {"nightgown-think-in", "nightgown-think", "turn-sleep"}


# ------------------------------------------------------------------ her gothic look
# A set of its own (goth), on flat green, for her clothes are darker than the usual backdrop. From the user's style sheet, number 04, as the
# small gothic Nyx of the personal app; mature and sultry where the colorful one is cute.
FACES = os.path.expanduser("~/Desktop/Avatar-images/nyx-phone-faces")
GREEN = "The background is one flat pure green (#00FF00) everywhere, with nothing in it: no floor, no shadow, no text."
GOTH_WEARS = ("She is a poised, confident grown woman in her late twenties: straight black shoulder-length hair parted at the side and tucked behind one ear, blue eyes, dark red lipstick, a black "
              "lace high collar with an oval garnet brooch, a silver ear cuff joined by thin chains to a black stud, an elegant black velvet corset dress with off-shoulder lace sleeves and a closed "
              "knee-length pencil skirt with a lace hem, black lace wrist cuffs, black opaque tights and dark red high-heeled shoes.")
GOTH_STILLS = {
    "stand": ("Draw a full-length picture of the woman of the first two pictures: the first shows her face, hair, brooch and jewelry (take them exactly), the second her clothes and figure. " + GOTH_WEARS
              + " She stands facing the viewer, relaxed and elegant, weight on one leg, both arms hanging loosely at her sides with her hands empty and free of her body, a calm knowing closed-lip smile. "
              "Take ONLY the framing, the size and place of the figure in the picture, the stance of the feet and the drawing style (crisp dark outlines, soft cel shading) from the third picture, which is "
              "another character: her head exactly as high up and as large, her shoes exactly as far down. Tasteful evening wear, the skirt is closed. " + GREEN),
    "lean": ("Edit the picture. Change only her arms, head and expression: she listens closely to the viewer, her head tilted slightly to one side, one hand resting lightly on her hip and the other hanging "
             "relaxed, eyelids a little lowered, a warm steady gaze straight at the viewer, one eyebrow slightly raised, closed lips in a faint smile. "),
    "chin": ("Edit the picture. Change only her arms, head and expression: she is thinking, elegant and self-assured, one arm folded across her waist, the other elbow resting on it, the back of her loosely "
             "curled fingers lightly under her chin, eyelids lowered halfway, a cool sidelong glance to one side, lips closed in the faintest knowing smile. No blush. "),
}
GOTH_KEEP = ("Everything else stays exactly as it is: her face, hair, clothes and jewelry, the drawing style, her size and place in the picture, her legs and shoes. Exactly five fingers on each hand. " + GREEN)
GOTH_SHOT = ("The video starts exactly on the first picture and ends exactly on the second. Single continuous shot, no cuts, locked camera, no zoom, flat plain pure green (#00FF00) backdrop that never "
             "changes, with nothing in it. 2D anime animation, clean line art. " + GOTH_WEARS + " ")
GOTH_END = (" She moves with unhurried grace. Her lips stay closed in every frame, never parted: she does not speak. Her arms stay whole and joined to her shoulders in every frame; five fingers on each hand. Her face "
            "shape, clothes, hair and jewelry never change. Her feet do not move. Her hair and ear chains follow the motion softly. No effects, no text. Silent.")
SAME = " She ends exactly as she began."
GOTH_MOVES = {
    "listen-in": ("stand", "lean", 3, "In the first second the hand on the right side of the picture glides up along her side by the shortest way and comes to rest on her hip, staying close to her body, while her head tilts. The arm on the left side of the picture hangs still at her side the whole time. No arm swings outward. Then she stays in that pose and breathes softly."),
    "listen": ("lean", "lean", 4, "She listens closely, her steady warm gaze on the viewer: soft breathing, one slow blink, one small slow nod." + SAME),
    "think-in": ("stand", "chin", 3, "In the first second and a half one arm folds across her waist and her other hand rises to rest under her chin, while her eyelids lower and her gaze glides aside; then she stays so."),
    "think": ("chin", "chin", 6, "She is thinking, cool and composed: her sidelong gaze travels slowly to the other side and back from under lowered lashes, one finger strokes slowly along her jaw, one slow blink." + SAME),
    "think-long": ("chin", "chin", 6, "She considers it at leisure: she closes her eyes slowly and keeps them closed for a moment, then opens them halfway with one eyebrow raised. Her lips are sealed together in every single frame, no breath through the mouth, no teeth, no gap between the lips." + SAME),
    "talk": ("stand", "stand", 6, "Her body while she tells the viewer something in an unhurried manner: one hand turns gracefully palm up at waist height and sinks again, a slight turn of one shoulder, a slow blink. "
             "Her head stays almost still and facing the viewer, hands well below her face. Her mouth does not move." + SAME),
    "talk-more": ("stand", "stand", 6, "Her body while she explains something, calm and sure of it: she rests one hand on her hip, makes one small elegant gesture with the other at waist height, then lets both sink, a slow "
                  "blink. Her head stays almost still and facing the viewer, hands well below her face. Her mouth does not move." + SAME),
    "idle": ("stand", "stand", 6, "She stands at ease, quietly confident: slow breathing, her weight shifts softly from one hip to the other, her gaze wanders aside for a moment and returns to the viewer as one corner of "
             "her closed mouth curls a little, one slow blink." + SAME),
    "happy": ("stand", "stand", 3, "She is pleased: a low, quiet chuckle with closed lips, eyes half closed, her fingertips touch her collarbone for a moment, then she gives the viewer a slow wink and settles." + SAME),
    "oops": ("stand", "stand", 3, "Something went wrong and she takes it with grace: a small wry closed-lip smile, one eyebrow up, a slight shrug of one shoulder, she glances aside and back." + SAME),
}


def ungreen(a):
    """a (h x w x 3, float) on flat green, as RGBA: her alone. Nothing she wears is green, so it goes wherever it shows."""
    import numpy as np
    d = a[..., 1] - np.maximum(a[..., 0], a[..., 2])
    k = 1 - np.clip((d - 22) / 170, 0, 1)
    k[k < .08] = 0
    c = np.where(k[..., None] > .08, (a - (1 - k[..., None]) * np.array([0, 255, 0], np.float32)) / np.maximum(k[..., None], .08), 0)
    c[..., 1] = np.minimum(c[..., 1], np.maximum(c[..., 0], c[..., 2]) + 4)
    return np.dstack([np.clip(c, 0, 255), k * 255]).round().astype(np.uint8)


def goth_still(pose):
    return os.path.join(STILLS, f"goth-{pose}.jpg")


# Her scenes in this look (scenes.py's GOTH): what she has and does in the key picture, over and over (the loop, from the picture
# back to it), now and then (the action, likewise), and what becomes of it when she turns to the viewer.
GOTH_SCENES = {
    "coffee": ("she holds a small black porcelain espresso cup by its handle at the height of her chest in one hand and its saucer in the other, looking down at the cup with lowered eyelids, content.",
               "She savors the moment before she drinks: slow breathing, her eyes open halfway, rest on the cup and close again. The cup stays at her chest the whole time and never comes near her face. No steam, no smoke.",
               "She raises the cup to her lips, takes one small elegant sip with closed eyes, and lowers it again to where it was, lips closed as soon as the cup leaves them. No steam, no smoke.",
               "She puts the cup on its saucer, takes both in one hand and carries them behind her back, where they disappear; they never leave her hand and never fly,"),
    "reading": ("she reads an old book bound in dark red leather with silver corners, held open in both hands in front of her at the height of her waist, her eyes lowered to its pages.",
                "She reads: her eyes travel slowly along the lines, slow breathing, one slow blink, one corner of her closed mouth curls for a moment.",
                "She turns one page with two fingers, unhurried, and reads on.",
                "She closes the book and puts it away behind her back"),
    "wine": ("she holds a stemmed wine glass by its stem at the height of her chest, filled well with opaque dark red wine, her other arm folded across her waist, a relaxed half-lidded gaze at the glass.",
             "She turns the glass gently so that the wine swirls slowly, watching it, slow breathing, one slow blink.",
             "She raises the glass to her lips, takes one small sip with closed eyes, and lowers it again to where it was with a faint smile.",
             "She lowers the glass close along her side and carries it behind her back, where it disappears behind her body; it never leaves her hand,"),
    "tarot": ("she holds a small fan of five black tarot cards with silver ornaments, their backs to the viewer, in one hand at the height of her chest, and the fingertips of her other hand rest on one card; "
              "she looks at the cards with a mysterious smile.",
              "She studies her cards: her fingertips glide slowly along their edges and back, her eyes follow, slow breathing, one slow blink.",
              "She draws one card out of the fan, looks at its face with one eyebrow raised and a knowing smile, and slides it back into its place.",
              "She folds the cards together and puts them away behind her back"),
    "journal": ("she writes with a black feather quill in a slim black notebook that lies open on her forearm at the height of her waist, her eyes lowered to the page.",
                "She writes unhurried: the quill moves in small strokes, her eyes follow it, slow breathing, one slow blink.",
                "She stops, touches her chin with the soft tip of the feather and glances aside, considering, then goes back to writing.",
                "She closes the notebook and puts it and the quill away behind her back"),
    "cat": ("she holds a calm sleek black cat with amber eyes and a thin silver collar in her arms at the height of her waist, one hand on its back, looking down at it warmly with lowered eyelids.",
            "She strokes the cat slowly along its back, the cat blinks and its tail tip sways, slow breathing.",
            "She scratches the cat gently behind one ear; it closes its eyes and leans its head into her hand; she smiles with closed lips and goes back to holding it.",
            "She lets the cat glide down out of the picture"),
    "music": ("she wears large matte black over-ear headphones with a silver rim on her hair, eyes closed, head tilted a little, one hand lightly on one ear cup and the other arm relaxed at her side.",
              "She is lost in slow music: she sways gently from one hip to the other and back in an even rhythm, eyes closed, her head following.",
              "She opens her eyes halfway, gives a slow small smile with closed lips, and closes them again, swaying on.",
              "She takes the headphones off and puts them away behind her back"),
    "rain": ("she stands under a black lace-trimmed umbrella that is opaque black fabric, its shaft resting on her shoulder, held in one hand; the whole umbrella is inside the picture close above her head; her other hand "
             "hangs relaxed; she looks aside dreamily.",
             "She listens to the rain: she turns the umbrella slowly a little to one side and back on her shoulder, slow breathing, one slow blink.",
             "She holds her free hand out flat past the edge of the umbrella as if to feel the rain, looks at her palm with a faint smile, and lets it sink again.",
             "The umbrella does not move, tilt or fold: exactly where it is above her, the whole umbrella with its shaft and handle dissolves evenly into thin black smoke that is gone in half a second; only then her empty hand opens and sinks to her side, all this"),
    "snow": ("she wears over her dress a long elegant black wool coat with a wide black fur collar, buttoned, reaching to her calves, and black leather gloves; both hands hold the collar together at her neck; she looks up "
             "at the sky calmly.",
             "She looks at the winter sky: her eyes wander slowly up and across it, slow breathing, one slow blink; the fur moves softly. The air is empty: no snow, no flakes, no particles, only the plain green backdrop.",
             "She holds out one gloved palm, looks at it with a faint smile, and takes hold of her collar again. The air is empty: no snow, no flakes, no particles, only the plain green backdrop.",
             "She lets go of the collar and a narrow veil of black silk sweeps once around her from her shoulders to her feet and is gone, and with it the coat and the gloves: she is in her dress; all this"),
    "fan": ("she holds an open black lace folding fan with black opaque leaves in one hand in front of her collar, her other hand on her hip, half-lidded eyes looking at the viewer over the fan; her whole face is visible.",
            "It is hot: she fans herself slowly and evenly, a strand of her hair moves softly, slow breathing, one slow blink.",
            "She tips her head back a little with closed eyes and lets the fan cool her neck, then lowers her head and fans on as before.",
            "She snaps the fan shut and puts it away behind her back"),
    "sleep": ("she wears instead of her dress a modest floor-length black satin dressing gown with long wide sleeves, closed up to her neck and tied with a dark red sash, and black slippers, no jewelry; she is asleep on her "
              "feet as in a cartoon, eyes closed, her head resting on a large black velvet pillow that she hugs with both arms against one shoulder.",
              "She is fast asleep: deep slow breathing, her shoulders and the pillow rise and sink a little twice, her head nestles into the pillow once. Her eyes stay closed in every frame. Her ears are bare: no earrings, no chains, no jewelry appears.",
              None, "She opens her eyes, lifts her head, and a narrow veil of black silk sweeps once around her from her shoulders to her feet and is gone, and with it the pillow, the gown and the slippers: she is in the dress, "
                    "stockings and red heels of the second picture; all this"),
}
GOTH_SCENE = ("Edit the picture. It is the same woman in the same place, in another moment: ")


def goth_scene_jobs():
    out = {}
    for n, (what, loop, action, away) in GOTH_SCENES.items():
        pic, start = goth_still(n), GOTH_SHOT.replace(GOTH_WEARS + " ", "")
        first = start + ("" if n in ("sleep", "snow") else GOTH_WEARS + " ") + "In the picture " + what + " "
        out[f"goth-{n}"] = ("still", [goth_still("stand")], GOTH_SCENE + what + " Only what this needs is different: her arms, hands, head and expression, and what is named here. Her lips are closed. " + GOTH_KEEP, None, pic)
        out[f"goth-{n}-loop"] = ("video", [pic, pic], first + loop + SAME + GOTH_END, 8, os.path.join(VIDEO, f"goth-{n}-loop.mp4"))
        if action:
            sip = "takes one small" in action
            out[f"goth-{n}-action"] = ("video", [pic, pic], first + action + SAME + (GOTH_END.replace("Her lips stay closed in every frame, never parted: she does not speak. ", "She does not speak. ") if sip else GOTH_END),
                                       5, os.path.join(VIDEO, f"goth-{n}-action.mp4"))
        if away:
            out[f"goth-{n}-turn"] = ("video", [pic, goth_still("stand")], first + "" + ("She wakes and turns to the viewer" if n == "sleep" else "She stops what she is doing and turns to the viewer") + ": in the first second she looks up at the viewer with a knowing little smile. " + away
                                     + " with one smooth natural motion, and stands exactly as in the second picture, arms and all; then she stays so." + GOTH_END, 3, os.path.join(VIDEO, f"goth-{n}-turn.mp4"))
    return out


def goth_jobs():
    out = {"goth-stand": ("still", [os.path.join(STILLS, "goth-small-rest.png"), os.path.join(FACES, "refs", "goth-figure.png"), F.pick_of("stand")], GOTH_STILLS["stand"], None, goth_still("stand"))}
    for p in ("lean", "chin"):
        out[f"goth-{p}"] = ("still", [goth_still("stand")], GOTH_STILLS[p] + GOTH_KEEP, None, goth_still(p))
    for m, (a, b, secs, what) in GOTH_MOVES.items():
        out[f"goth-{m}"] = ("video", [goth_still(a), goth_still(b)], GOTH_SHOT + what + GOTH_END, secs, os.path.join(VIDEO, f"goth-{m}.mp4"))
    return out


def turn_scenes():
    return {s.name: s for s in SCENES + [SLEEP] if s.name != "bestie"}


def set_of(sc):
    return "body" if sc.outfit == "everyday" else sc.outfit


def still(setname, pose):
    if pose == "stand":
        return F.pick_of("stand" if setname == "body" else setname)
    if setname == "body":
        return os.path.join(SAMPLES, {"chin": "think-A-chin.jpg", "lean": "listen-A-lean.jpg"}[pose])
    return os.path.join(STILLS, f"{setname}-{pose}.jpg")


def jobs():
    """{name: (kind, the pictures it needs, prompt, seconds or None, the file it makes)}, in the order to make them."""
    style, _ = F.load()
    out = {}
    for s in OUTFITS:
        for p, what in POSES.items():
            out[f"{s}-{p}"] = ("still", [still(s, "stand"), still("body", p)], " ".join((STILL + WEARS.get(s, "") + " " + what + " " + style).split()),
                               None, still(s, p))
    for s in SETS:
        for m, (a, b, secs, what) in MOVES.items():
            if m in ONLY and s not in ONLY[m]:
                continue
            out[f"{s}-{m}"] = ("video", [still(s, a), still(s, b)], SHOT + what + END + " " + WEARS.get(s, ""), secs,
                               os.path.join(VIDEO, f"{s}-{m}.mp4"))
    for n, sc in turn_scenes().items():
        what = (f"She stops what she is doing and turns to the viewer: in the first second she looks up at the viewer with a "
                f"happy, surprised little look, puts away whatever is in her hands with one quick natural motion, and stands "
                f"exactly as in the second picture, arms and all, smiling with closed lips; then she stays so. {PUT.get(n, '')}")
        out[f"turn-{n}"] = ("video", [F.pick_of(sc.loop[0][0]), still(set_of(sc), "stand")], SHOT + what + SHUT + END, 3,
                            os.path.join(VIDEO, f"turn-{n}.mp4"))
    return {n: j for n, j in (out | goth_jobs() | goth_scene_jobs()).items() if n not in REFUSED}


def spent():
    if not os.path.exists(COSTS):
        return 0.0
    with open(COSTS) as f:
        return sum(json.loads(x)["usd"] for x in f)


def charge(name, usd):
    with _lock, open(COSTS, "a") as f:
        f.write(json.dumps({"at": int(time.time()), "name": name, "usd": round(usd, 4)}) + "\n")


def jpeg(path):
    im = Image.open(path).convert("RGB")
    im.thumbnail((1080, 1935) if im.height >= im.width else (1920, 1080), Image.LANCZOS)
    b = io.BytesIO()
    im.save(b, "JPEG", quality=95)
    return base64.b64encode(b.getvalue()).decode()


def find_video(x):
    if isinstance(x, dict):
        if str(x.get("mime_type", "")).startswith("video") and x.get("data"):
            return x["data"]
        x = list(x.values())
    if isinstance(x, list):
        for v in x:
            got = find_video(v)
            if got:
                return got
    return None


def movie(key, pics, prompt, secs, aspect="9:16"):
    parts = [{"type": "image", "data": jpeg(p), "mime_type": "image/jpeg"} for p in pics]
    body = {"model": MOVIE, "input": parts + [{"type": "text", "text": prompt}],
            "response_format": {"type": "video", "aspect_ratio": aspect, "resolution": "720p", "duration": f"{secs}s"}}
    rq = urllib.request.Request("https://generativelanguage.googleapis.com/v1beta/interactions", data=json.dumps(body).encode(),
                                headers={"x-goog-api-key": key, "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(rq, timeout=150) as r:         # (30 to 60 s when it works; some never answer)
            d = json.load(r)
    except urllib.error.HTTPError as e:
        raise RuntimeError(f"HTTP {e.code}: {e.read().decode(errors='replace')[:300]}".replace(key, "<key>"))
    v = find_video(d)
    if not v:
        raise RuntimeError("no video in the answer: " + re.sub(r"[A-Za-z0-9+/=]{200,}", "...", json.dumps(d))[:300])
    return base64.b64decode(v)


def make(key, name, job):
    kind, pics, prompt, secs, out, *shape = job          # (shape: the aspect ratio, if not the tall screen's)
    aspect = shape[0] if shape else "9:16"
    cost = PER_IMAGE if kind == "still" else PER_SECOND * secs
    for attempt in range(4):
        if spent() + cost > LIMIT:
            return f"{name}: not made, it would pass the limit of ${LIMIT:.0f}"
        try:
            data = G.generate(key, IMAGE, pics, prompt, "2K", aspect)[0] if kind == "still" else movie(key, pics, prompt, secs, aspect)
            charge(name, cost)
            break
        except Exception as e:
            err = str(e).replace(key, "<key>")[:300]
            if attempt == 3 or "HTTP 4" in err and "429" not in err:
                return f"{name}: FAILED {err}"
            time.sleep(15)
    if os.path.exists(out):
        root, ext = os.path.splitext(out)
        k = 1
        while os.path.exists(f"{root}~{k}{ext}"):
            k += 1
        os.replace(out, f"{root}~{k}{ext}")
    if kind == "still":
        Image.open(io.BytesIO(data)).convert("RGB").save(out, quality=95)
    else:
        with open(out, "wb") as f:
            f.write(data)
    return f"{name}: ok"


def main():
    a = sys.argv[1:]
    if "--spent" in a:
        return print(f"${spent():.2f} of at most ${LIMIT:.0f}")
    names, all_ = [x for x in a if not x.startswith("--")], jobs()
    pick = [n for n in all_ if not names or n in names or any(x.endswith("-") and n.startswith(x) for x in names)]
    if "--list" in a or not names:
        for n in pick:
            kind, pics, prompt, secs, out = all_[n]
            print(f"{n}: {kind} {secs or ''} {'made' if os.path.exists(out) else 'to make'}  from "
                  + ", ".join(os.path.basename(str(p)) for p in pics) + (f"\n    {prompt}" if names else ""))
        return
    os.makedirs(STILLS, exist_ok=True)
    os.makedirs(VIDEO, exist_ok=True)
    todo = [n for n in pick if "--again" in a or not os.path.exists(all_[n][4])]
    waits = [n for n in todo if any(not p or not os.path.exists(p) for p in all_[n][1])]
    for n in waits:
        print(f"{n}: waits for a picture not made yet")
    key = G.api_key()
    with concurrent.futures.ThreadPoolExecutor(5) as ex:
        for r in ex.map(lambda n: make(key, n, all_[n]), [n for n in todo if n not in waits]):
            print(r, flush=True)
    print(f"spent so far: ${spent():.2f}")


if __name__ == "__main__":
    main()
