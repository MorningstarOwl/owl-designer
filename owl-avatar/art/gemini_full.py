#!/usr/bin/env python3
"""Candidates for Nyx's full-body pictures (head to toe, 9:16, for the phone's tall screen), with Gemini, from the
prompts in art/full-prompts.json. Same workflow as gemini_scenes.py: Claude makes candidates and a contact sheet, the
user picks one per picture.

  python3 art/gemini_full.py --list [NAME...]          each picture's references and prompt (no API call)
  python3 art/gemini_full.py NAME... [--n 3]           generate n candidates of each (in parallel)
  python3 art/gemini_full.py --sheet NAME... [--out F] a contact sheet of their candidates
  python3 art/gemini_full.py --pick NAME K             keep candidate K (copied to picks/NAME.<ext>)
  python3 art/gemini_full.py --fix NAME K "CHANGE"     n new candidates: candidate K with only CHANGE made

Folders (~/Desktop/Avatar-images/full/): candidates/<name>/<name>-<k>.<ext>, picks/. A picture's "refs" in the prompt
file name other pictures: a pick of this set (by name), or a file under art/source/ (a path with a slash).
"""
import concurrent.futures, glob, json, os, re, shutil, sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import gemini_scenes as G  # noqa: E402

PROMPTS = os.path.join(HERE, "full-prompts.json")
HOME = os.path.expanduser("~/Desktop/Avatar-images/full")
CAND, PICKS = os.path.join(HOME, "candidates"), os.path.join(HOME, "picks")


def load():
    with open(PROMPTS) as f:
        d = json.load(f)
    return d["style"], d["pictures"]


def pick_of(name):
    got = sorted(glob.glob(os.path.join(PICKS, name + ".*")))
    return got[0] if got else None


def refs_of(name, pics):
    out = []
    for r in pics[name].get("refs", []):
        if "/" in r:
            out.append(os.path.join(HERE, "source", r))
        else:
            p = pick_of(r)
            if not p:
                raise ValueError(f"{name} needs the pick of {r} first")
            out.append(p)
    return out


def prompt_of(name, pics, style):
    return " ".join((pics[name]["prompt"] + " " + style).split())


def run(jobs, n, model, size):
    """jobs: [(name, refs, prompt)], n candidates each."""
    key = G.api_key()
    work = []
    for name, refs, prompt in jobs:
        d = os.path.join(CAND, name)
        os.makedirs(d, exist_ok=True)
        have = [int(m.group(1)) for p in os.listdir(d) if (m := re.search(r"-(\d+)\.[a-z]+$", p))]
        start = max(have, default=0) + 1
        work += [(name, start + i, refs, prompt) for i in range(n)]

    def one(job):
        name, k, refs, prompt = job
        for attempt in range(3):
            try:
                data, ext, _ = G.generate(key, model, refs, prompt, size, "9:16")
                out = os.path.join(CAND, name, f"{name}-{k}{ext}")
                with open(out, "wb") as f:
                    f.write(data)
                return f"{name}-{k}: ok"
            except Exception as e:                      # the key is scrubbed from messages by generate()
                err = str(e)
        return f"{name}-{k}: FAILED {err[:200]}"

    with concurrent.futures.ThreadPoolExecutor(8) as ex:
        for line in ex.map(one, work):
            print(line, flush=True)


def sheet(names, out=None):
    from PIL import Image, ImageDraw, ImageFont
    font = ImageFont.load_default(size=26)
    rows = []
    for name in names:
        files = sorted(glob.glob(os.path.join(CAND, name, f"{name}-*")),
                       key=lambda p: int(re.search(r"-(\d+)\.[a-z]+$", p).group(1)))
        if files:
            rows.append((name, files))
    tw, th = 270, 480
    cols = max(len(f) for _, f in rows)
    im = Image.new("RGB", (cols * tw, len(rows) * (th + 40)), "white")
    dr = ImageDraw.Draw(im)
    for r, (name, files) in enumerate(rows):
        y = r * (th + 40)
        for c, p in enumerate(files):
            k = re.search(r"-(\d+)\.[a-z]+$", p).group(1)
            pic = Image.open(p).convert("RGB")
            pic.thumbnail((tw, th))
            im.paste(pic, (c * tw + (tw - pic.width) // 2, y))
            dr.text((c * tw + 8, y + th + 6), f"{name}  {k}", fill=(0, 0, 0), font=font)
    out = out or os.path.join(CAND, "sheet.jpg")
    im.save(out, quality=90)
    print(out)


def main():
    a = sys.argv[1:]

    def opt(flag, default):
        if flag in a:
            i = a.index(flag)
            v = a[i + 1]
            del a[i:i + 2]
            return v
        return default

    model, size, n = opt("--model", "gemini-3-pro-image"), opt("--size", "2K"), int(opt("--n", "3"))
    out = opt("--out", None)
    style, pics = load()
    if a[:1] == ["--list"]:
        for name in a[1:] or pics:
            try:
                refs = refs_of(name, pics)
            except ValueError as e:
                refs = [str(e)]
            print(f"{name}\n  refs: {refs}\n  {prompt_of(name, pics, style)}\n")
    elif a[:1] == ["--sheet"]:
        sheet(a[1:], out)
    elif a[:1] == ["--pick"]:
        name, k = a[1], a[2]
        src = glob.glob(os.path.join(CAND, name, f"{name}-{k}.*"))[0]
        os.makedirs(PICKS, exist_ok=True)
        for old in glob.glob(os.path.join(PICKS, name + ".*")):
            os.remove(old)
        dst = os.path.join(PICKS, name + os.path.splitext(src)[1])
        shutil.copy(src, dst)
        print(dst)
    elif a[:1] == ["--fix"]:
        name, k, change = a[1], a[2], a[3]
        src = glob.glob(os.path.join(CAND, name, f"{name}-{k}.*"))[0]
        prompt = ("Edit the first attached picture. Change only this, keep everything else exactly the same: "
                  f"{change}. " + style)
        run([(name, [src] + refs_of(name, pics)[:1], " ".join(prompt.split()))], n, model, size)
    else:
        run([(name, refs_of(name, pics), prompt_of(name, pics, style)) for name in a], n, model, size)


if __name__ == "__main__":
    main()
