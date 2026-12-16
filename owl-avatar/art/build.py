#!/usr/bin/env python3
"""Builds the app's assets: owl_avatar/assets/<layer>.png (trimmed) and owl_avatar/assets/manifest.json ({layer:
[x, y]}, each PNG's offset on the 480x640 canvas). The layers and what each is for: art/LAYERS.md.

  build.py                         from art/avatar.svg (the placeholder drawing; librsvg + GdkPixbuf GObject bindings)
  build.py --from-png DIR          from DIR/<layer>.png: full-canvas images at 480x640 or any multiple of it (960x1280,
                                   1920x2560...), transparent where the layer has nothing; scaled down and trimmed here
  build.py --preview OUT.png a,b   the built assets composed, with the named variants swapped in
  build.py --sheet OUT.png         a contact sheet of the moods, from the built assets

Pillow is needed for all of it. Run it on a desktop machine, not the hub: the built PNGs are committed.
"""
import io, json, os, sys
import xml.etree.ElementTree as ET

from PIL import Image

HERE = os.path.dirname(os.path.abspath(__file__))
SVG = os.path.join(HERE, "avatar.svg")
ASSETS = os.path.join(HERE, "..", "owl_avatar", "assets")
NS = {"svg": "http://www.w3.org/2000/svg"}
W, H = 480, 640
ORDER = ["bg", "hair-back", "body", "head", "blush", "mouth", "eyes", "brows", "hair-front", "fx"]
ET.register_namespace("", NS["svg"])
ET.register_namespace("inkscape", "http://www.inkscape.org/namespaces/inkscape")


REQUIRED = ["bg", "head", "eyes-open-c", "eyes-closed", "mouth-smile", "mouth-mid"]


def layers():
    root = ET.parse(SVG).getroot()
    defs = root.find("svg:defs", NS)
    out = {}
    for g in root.findall("svg:g", NS):
        out[g.get("id")] = g
    return root, defs, out


def render(ids):
    """-> a PIL RGBA image of these layers alone, on the full canvas."""
    root, defs, groups = layers()
    doc = ET.Element(root.tag, dict(root.attrib))
    doc.append(defs)
    for i in ids:
        g = groups[i]
        g = ET.fromstring(ET.tostring(g))
        g.attrib.pop("style", None)
        doc.append(g)
    data = ET.tostring(doc)
    import gi
    gi.require_version("Rsvg", "2.0")
    gi.require_version("GdkPixbuf", "2.0")
    from gi.repository import Rsvg
    pb = Rsvg.Handle.new_from_data(data).get_pixbuf()
    ok, png = pb.save_to_bufferv("png", [], [])
    return Image.open(io.BytesIO(png)).convert("RGBA")


def family(lid):
    for f in ORDER:
        if lid == f or lid.startswith(f + "-"):
            return f
    return lid


DEFAULT = {"bg": "bg", "blush": "blush-soft", "mouth": "mouth-smile", "eyes": "eyes-open-c", "brows": "brows-neutral", "fx": None}


def save_layers(images):
    """{layer id: full-canvas RGBA image} -> trimmed PNGs + manifest (replacing what was there)."""
    os.makedirs(ASSETS, exist_ok=True)
    for f in os.listdir(ASSETS):
        if f.endswith(".png") or f == "manifest.json":
            os.remove(os.path.join(ASSETS, f))
    manifest = {}
    for lid, img in images.items():
        if lid.startswith("bg"):
            box = (0, 0, W, H)
            img = img.convert("RGB")
        else:
            box = img.getbbox() or (0, 0, 1, 1)
            box = (max(0, box[0] - 1), max(0, box[1] - 1), min(W, box[2] + 1), min(H, box[3] + 1))
        img.crop(box).save(os.path.join(ASSETS, f"{lid}.png"), optimize=True)
        manifest[lid] = [box[0], box[1]]
    with open(os.path.join(ASSETS, "manifest.json"), "w") as f:
        json.dump({"size": [W, H], "order": ORDER, "layers": manifest}, f, indent=1, sort_keys=True)
    missing = [r for r in REQUIRED if r not in manifest]
    print(f"{len(manifest)} layers -> {os.path.normpath(ASSETS)}" + (f"; MISSING required: {missing}" if missing else ""))
    return not missing


def build_all():
    _, _, groups = layers()
    return save_layers({lid: render([lid]) for lid in groups})


def from_png(src):
    images, bad = {}, []
    for f in sorted(os.listdir(src)):
        if not f.lower().endswith(".png"):
            continue
        lid = f[:-4]
        img = Image.open(os.path.join(src, f)).convert("RGBA")
        k = img.width / W
        if abs(img.height / H - k) > 1e-6 or k < 1:
            bad.append(f"{f}: {img.width}x{img.height} is not 480x640 or a larger multiple of it")
            continue
        if k != 1:
            img = img.resize((W, H), Image.LANCZOS)
        images[lid] = img
    for b in bad:
        print(b)
    return save_layers(images) and not bad


def compose(variants):
    """The built assets composed like the app does (no motion), with variants swapped in."""
    with open(os.path.join(ASSETS, "manifest.json")) as f:
        man = json.load(f)["layers"]
    pick = dict(DEFAULT)
    for v in variants:
        pick[family(v)] = v
    out = Image.new("RGBA", (W, H), (0, 0, 0, 255))
    for fam in ORDER:
        lid = pick.get(fam, fam) if fam in pick else fam
        if not lid or lid not in man:
            continue
        im = Image.open(os.path.join(ASSETS, f"{lid}.png")).convert("RGBA")
        out.alpha_composite(im, tuple(man[lid]))
    return out.convert("RGB")


SHEET = [("calm", []), ("blink", ["eyes-half"]), ("asleep", ["eyes-closed", "mouth-sleep", "brows-soft", "fx-zzz"]),
         ("listening", ["eyes-wide", "brows-up", "mouth-o", "fx-listen"]),
         ("thinking", ["eyes-open-ur", "brows-think", "mouth-cat", "fx-think-3"]),
         ("talking", ["mouth-mid", "eyes-open-c"]), ("happy", ["eyes-happy", "mouth-grin", "blush-strong", "fx-heart"]),
         ("oops", ["eyes-open-d", "brows-worried", "mouth-wavy", "fx-sweat"])]


def sheet(out):
    cols, scale = 4, 0.5
    w, h = int(W * scale), int(H * scale)
    im = Image.new("RGB", (w * cols, h * ((len(SHEET) + cols - 1) // cols)), "white")
    for i, (_, v) in enumerate(SHEET):
        im.paste(compose(v).resize((w, h), Image.LANCZOS), ((i % cols) * w, (i // cols) * h))
    im.save(out)
    print(out)


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[:1] == ["--preview"]:
        compose(a[2].split(",") if len(a) > 2 and a[2] else []).save(a[1])
        print(a[1])
    elif a[:1] == ["--sheet"]:
        sheet(a[1])
    elif a[:1] == ["--from-png"]:
        sys.exit(0 if from_png(a[1]) else 1)
    else:
        sys.exit(0 if build_all() else 1)
