#!/usr/bin/env python3
"""Generate candidates for Nyx's scene and outfit pictures with Gemini's image models, from the prompts in
art/scene-prompts.md. The user picks one candidate per picture; art/build_scenes.py builds the picks into frames.

  python3 art/gemini_scenes.py --list [NAME...]          the plan: each picture's reference and prompt (no API call)
  python3 art/gemini_scenes.py NAME... [--n 3]           generate n candidates of each (in parallel)
          [--model gemini-3-pro-image] [--size 2K]
  python3 art/gemini_scenes.py --sheet NAME...           a contact sheet of their candidates (candidates/sheet.jpg)
  python3 art/gemini_scenes.py --pick NAME K             keep candidate K: copied to scenes/ (or outfits/) as NAME
  python3 art/gemini_scenes.py --fix NAME K "CHANGE"     n new candidates: candidate K with only CHANGE made (the
                                                         picture's usual reference sent along for her look)

Folders (~/Desktop/Avatar-images/): candidates/<name>/<name>-<k>.<ext> (what Gemini made), scenes/ and outfits/ (the
picks). The reference for a picture: for an outfit, her standing picture (art/source/body/down-worried.jpg); for a
scene's first picture, the reference its section names (an outfit's pick, else down-worried.jpg); for the others, the
pick of the scene's first picture too, so the props stay the same.

The API key: GEMINI_API_KEY, or ~/.config/owlhouse/gemini.env (the bare key, or GEMINI_API_KEY=...). It's sent in a
header, never printed or logged.
"""
import base64, concurrent.futures, glob, json, os, re, shutil, sys, time, urllib.error, urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
PROMPTS = os.path.join(HERE, "scene-prompts.md")
BODY = os.path.join(HERE, "source", "body")
HOME = os.path.expanduser("~/Desktop/Avatar-images")
CAND, PICKS, OUTFITS = (os.path.join(HOME, d) for d in ("candidates", "scenes", "outfits"))
KEYFILE = os.path.expanduser("~/.config/owlhouse/gemini.env")
API = "https://generativelanguage.googleapis.com/v1beta/models/{}:generateContent"
EXTS = (".jpg", ".jpeg", ".png", ".webp")
MIME = {".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".png": "image/png", ".webp": "image/webp"}


def api_key():
    k = os.environ.get("GEMINI_API_KEY", "")
    if not k and os.path.exists(KEYFILE):
        for line in open(KEYFILE):
            line = line.strip()
            if line and not line.startswith("#"):
                k = line.split("=", 1)[1] if line.startswith(("GEMINI_API_KEY=", "export GEMINI_API_KEY=")) else line
                k = k.strip().strip("\"'")
                break
    if not k:
        sys.exit(f"no API key: set GEMINI_API_KEY or put it in {KEYFILE}")
    return k


# ------------------------------------------------------------------ the prompts
def parse():
    """{name: {"text", "section", "first", "ref", "fallback"}}, the style lock, the outfit prefix."""
    md = open(PROMPTS).read()
    style = " ".join(l[2:].strip() for l in md.splitlines() if l.startswith("> "))
    prefix = re.search(r'\*"(Edit the attached picture:.*?)"\*', md, re.S).group(1)
    prefix = " ".join(prefix.split())
    pics, section, ref, fallback, first, every = {}, None, None, None, None, False
    cur = None
    for line in md.splitlines():
        if line.startswith("## ") or line.startswith("### "):
            section, ref, fallback, first, cur = line.lstrip("# ").strip(), None, None, None, None
            continue
        if line.startswith("Reference:"):
            every = "for every picture" in line                  # no chaining to the section's first pick
            bold = re.search(r"\*\*([a-z0-9-]+)\*\*", line)
            tick = re.search(r"`([a-z0-9-]+)\.jpg`", line)
            ref = bold.group(1) if bold else (tick.group(1) + ".jpg" if tick else None)
            q = re.search(r'with "([^"]+)" added', line)
            fallback = q.group(1) if q else None
            if bold and tick and q is None:
                fallback = ""
            continue
        m = re.match(r"- \*\*([a-z0-9-]+)\*\*: (.*)", line)
        if m and section and not section.startswith("How"):
            name = m.group(1)
            outfit = name.endswith("-stand")
            pics[name] = cur = {"text": m.group(2), "section": section, "first": None if outfit else first,
                                "ref": "down-worried.jpg" if outfit else ref, "fallback": fallback, "outfit": outfit}
            if not outfit and first is None and not every:
                first = name
            continue
        if cur and line.startswith("  ") and line.strip():
            cur["text"] += " " + line.strip()
        elif not line.strip():
            cur = None
    return pics, style, prefix


def pick_of(name):
    for d in (PICKS, OUTFITS):
        for ext in EXTS:
            p = os.path.join(d, name + ext)
            if os.path.exists(p):
                return p
    return None


def plan(name, pics, style, prefix):
    """(reference picture paths, prompt) for name, or raise ValueError saying what's missing."""
    p = pics[name]
    if p["outfit"]:
        text = prefix + " Her new clothes: " + p["text"].lstrip("…").strip()
        return [os.path.join(BODY, "down-worried.jpg")], text + "\n\n" + style
    refs, extra = [], ""
    ref = p["ref"]
    if ref and ref.endswith(".jpg"):
        refs.append(os.path.join(BODY, ref))
    elif ref:
        got = pick_of(ref)
        if got:
            refs.append(got)
        elif p["fallback"]:
            refs.append(os.path.join(BODY, "down-worried.jpg"))
            extra = f" She is {p['fallback']}."
        else:
            raise ValueError(f"{name} needs the pick of {ref} first")
    if p["first"]:
        got = pick_of(p["first"])
        if not got:
            raise ValueError(f"{name} needs the pick of {p['first']} first (the scene's first picture)")
        # the scene's first pick, plus an outfit's picture (never the plain body picture: Gemini copies it)
        refs = [got] + [r for r in refs if r != got and os.path.dirname(r) != BODY]
        lead = ("Edit the first attached picture (the second shows the same character for reference)."
                if len(refs) > 1 else "Edit the attached picture.")
    else:
        lead = "Edit the attached picture of this character."
    if any(os.path.basename(r) == "down-worried.jpg" for r in refs):
        extra += " Leave out the sweat drops beside her head; her expression is the one described here."
    return refs, f"{lead}{extra} {p['text']}\n\n{style}"


# ------------------------------------------------------------------ the API
def generate(key, model, refs, prompt, size, aspect="3:4"):
    parts = []
    for r in refs:
        with open(r, "rb") as f:
            parts.append({"inline_data": {"mime_type": MIME[os.path.splitext(r)[1].lower()],
                                          "data": base64.b64encode(f.read()).decode()}})
    parts.append({"text": prompt})
    cfg = {"responseModalities": ["IMAGE"], "imageConfig": {"aspectRatio": aspect}}
    if size and "pro" in model:
        cfg["imageConfig"]["imageSize"] = size
    body = json.dumps({"contents": [{"role": "user", "parts": parts}], "generationConfig": cfg}).encode()
    req = urllib.request.Request(API.format(model), data=body, method="POST",
                                 headers={"x-goog-api-key": key, "Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=300) as r:
            d = json.load(r)
    except urllib.error.HTTPError as e:
        msg = e.read().decode(errors="replace")
        try:
            msg = json.loads(msg)["error"]["message"]
        except Exception:
            pass
        raise RuntimeError(f"HTTP {e.code}: {msg[:300]}".replace(key, "<key>"))
    fb = d.get("promptFeedback", {}).get("blockReason")
    if fb:
        raise RuntimeError(f"blocked: {fb}")
    cands = d.get("candidates") or []
    if not cands:
        raise RuntimeError("no candidates in the answer")
    img = None
    for part in cands[0].get("content", {}).get("parts", []):
        data = part.get("inlineData") or part.get("inline_data")
        if data and not part.get("thought"):
            img = data
    if not img:
        texts = " ".join(p.get("text", "") for p in cands[0].get("content", {}).get("parts", []))[:200]
        raise RuntimeError(f"no picture ({cands[0].get('finishReason')}) {texts}")
    ext = {"image/png": ".png", "image/jpeg": ".jpg", "image/webp": ".webp"}.get(img.get("mimeType"), ".png")
    return base64.b64decode(img["data"]), ext, d.get("usageMetadata", {})


def fix_plan(name, k, change):
    """Candidate k of name, with only change made: (refs, prompt)."""
    pics, style, prefix = parse()
    got = glob.glob(os.path.join(CAND, name, f"{name}-{k}.*"))
    if not got:
        raise ValueError(f"no candidate {name}-{k}")
    refs, _ = plan(name, pics, style, prefix)
    prompt = (f"Edit the first attached picture. Change only this: {change} Keep everything else exactly as it is: "
              "her pose, face, expression, hair, clothes, what she holds and the background. The second attached "
              f"picture shows the same character for reference.\n\n{style}")
    return [got[0]] + refs[:1], prompt


def run(names, n, model, size, fixes=None):
    pics, style, prefix = parse()
    key = api_key()
    jobs = []
    for name in names:
        if name not in pics:
            print(f"{name}: no such picture in {os.path.basename(PROMPTS)}")
            continue
        try:
            refs, prompt = fixes[name] if fixes else plan(name, pics, style, prefix)
        except ValueError as e:
            print(f"{name}: {e}")
            continue
        d = os.path.join(CAND, name)
        os.makedirs(d, exist_ok=True)
        have = [int(m.group(1)) for f in os.listdir(d) if (m := re.match(rf"{re.escape(name)}-(\d+)\.", f))]
        start = max(have, default=0) + 1
        for k in range(start, start + n):
            jobs.append((name, k, refs, prompt, d))

    def one(job):
        name, k, refs, prompt, d = job
        t0 = time.time()
        try:
            data, ext, usage = generate(key, model, refs, prompt, size)
        except Exception as e:
            return f"{name}-{k}: failed: {e}"
        path = os.path.join(d, f"{name}-{k}{ext}")
        with open(path, "wb") as f:
            f.write(data)
        with open(os.path.join(CAND, "log.jsonl"), "a") as f:
            f.write(json.dumps({"time": time.strftime("%Y-%m-%d %H:%M:%S"), "name": name, "k": k, "model": model,
                                "size": size, "secs": round(time.time() - t0, 1), "usage": usage}) + "\n")
        return f"{name}-{k}: {path} ({time.time() - t0:.0f} s)"

    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as ex:
        for line in ex.map(one, jobs):
            print(line, flush=True)


# ------------------------------------------------------------------ choosing
def sheet(names):
    from PIL import Image, ImageDraw, ImageFont
    try:
        font = ImageFont.load_default(size=26)
    except TypeError:
        font = ImageFont.load_default()
    pics, style, prefix = parse()
    rows = []
    for name in names:
        files = sorted(glob.glob(os.path.join(CAND, name, f"{name}-*")),
                       key=lambda p: int(re.search(r"-(\d+)\.[a-z]+$", p).group(1)))
        if files:
            rows.append((name, files))
    if not rows:
        return print("no candidates")
    tw, th = 300, 400
    cols = max(len(f) for _, f in rows) + 1
    im = Image.new("RGB", (cols * tw, len(rows) * (th + 40)), "white")
    dr = ImageDraw.Draw(im)
    for r, (name, files) in enumerate(rows):
        y = r * (th + 40)
        try:
            refimg = plan(name, pics, style, prefix)[0][0]
        except (ValueError, KeyError):
            refimg = os.path.join(BODY, "down-worried.jpg")
        im.paste(Image.open(refimg).convert("RGB").resize((tw, th)), (0, y))
        dr.text((8, y + th + 6), "reference", fill=(120, 120, 120), font=font)
        for c, p in enumerate(files, 1):
            k = re.search(r"-(\d+)\.[a-z]+$", p).group(1)
            im.paste(Image.open(p).convert("RGB").resize((tw, th)), (c * tw, y))
            dr.text((c * tw + 8, y + th + 6), f"{name}  {k}", fill=(0, 0, 0), font=font)
    out = os.path.join(CAND, "sheet.jpg")
    im.save(out, quality=88)
    print(out)


def pick(name, k):
    files = glob.glob(os.path.join(CAND, name, f"{name}-{k}.*"))
    if not files:
        sys.exit(f"no candidate {name}-{k}")
    d = OUTFITS if name.endswith("-stand") else PICKS
    os.makedirs(d, exist_ok=True)
    for old in glob.glob(os.path.join(d, name + ".*")):
        os.remove(old)
    ext = os.path.splitext(files[0])[1]
    shutil.copy2(files[0], os.path.join(d, name + ext))
    print(f"{name}: candidate {k} -> {os.path.join(d, name + ext)}")


def main():
    a = sys.argv[1:]
    opt = lambda f, dv: a[a.index(f) + 1] if f in a else dv          # noqa: E731
    model, size, n = opt("--model", "gemini-3-pro-image"), opt("--size", "2K"), int(opt("--n", "3"))
    names = [x for i, x in enumerate(a) if not x.startswith("--") and (i == 0 or a[i - 1] not in
                                                                         ("--model", "--size", "--n"))]
    if "--fix" in a:
        i = a.index("--fix")
        name, k, change = a[i + 1], a[i + 2], a[i + 3]
        try:
            fx = fix_plan(name, k, change)
        except ValueError as e:
            sys.exit(f"{name}: {e}")
        print(f"{name}  <- {', '.join(os.path.basename(r) for r in fx[0])}")
        return run([name], int(opt("--n", "2")), model, size, {name: fx})
    if "--pick" in a:
        return pick(a[a.index("--pick") + 1], a[a.index("--pick") + 2])
    if "--sheet" in a:
        return sheet(names)
    if "--list" in a:
        pics, style, prefix = parse()
        for name in names or list(pics):
            try:
                refs, prompt = plan(name, pics, style, prefix)
                print(f"{name}  <- {', '.join(os.path.basename(r) for r in refs)}\n  {prompt.split(chr(10))[0]}")
            except ValueError as e:
                print(f"{name}  (not yet: {e})")
        return
    if not names:
        sys.exit(__doc__)
    run(names, n, model, size)


if __name__ == "__main__":
    main()
