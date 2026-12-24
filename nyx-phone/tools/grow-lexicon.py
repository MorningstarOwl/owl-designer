#!/usr/bin/env python3
"""Grow Kokoro's US English dictionary for the phone: write lexicon-nyx.txt with the words the stock
lexicon-us-en.txt lacks.

sherpa-onnx 2.x has no espeak, so Kokoro silently skips any word that isn't in its dictionary (178,401 words, but
no "minutes", "degrees" or "what's"). This makes the missing ones, the way misaki (Kokoro's own phonemizer) would:

1. Inflections of known words with misaki's suffix rules on Kokoro's own stem pronunciation: -s/-es/-ies and 's
   (s / z / ᵻz after the stem's last sound), -ed (t / d / ᵻd, ɾᵻd after a vowel + t), -ing (ɪŋ, ɾɪŋ).
2. Anything else, through espeak-ng (libespeak-ng.so.1 over ctypes, US English, IPA with ^ ties), mapped into
   Kokoro's phoneme set with misaki's EspeakFallback table (misaki 0.9.4, espeak.py; the flap stays ɾ like the
   stock dictionary).

The words: /usr/share/dict/words (inflections and possessives included), English contractions, and the extra
words below. Every entry uses only symbols in Kokoro's tokens.txt.

    tools/grow-lexicon.py [KOKORO_DIR] [OUT]
      KOKORO_DIR  default ~/models/nyx-phone/x-tts/kokoro-int8-multi-lang-v1_0
      OUT         default ~/models/nyx-phone/kokoro-lab/lexicon-nyx.txt
"""
import ctypes
import re
import sys
from pathlib import Path

KOKORO = Path(sys.argv[1] if len(sys.argv) > 1 else Path.home() / "models/nyx-phone/x-tts/kokoro-int8-multi-lang-v1_0")
OUT = Path(sys.argv[2] if len(sys.argv) > 2 else Path.home() / "models/nyx-phone/kokoro-lab/lexicon-nyx.txt")
WORDS = Path("/usr/share/dict/words")

CONTRACTIONS = """
what's that's there's here's who's where's how's when's why's it's he's she's let's nyx's everyone's everything's
somebody's someone's something's nothing's
i've you've we've they've could've would've should've might've must've who've
isn't aren't wasn't weren't hasn't haven't hadn't won't wouldn't couldn't shouldn't mustn't needn't doesn't didn't
can't ain't don't shan't
i'd you'd he'd she'd we'd they'd it'd that'd who'd there'd
i'll you'll he'll she'll we'll they'll it'll that'll there'll who'll
i'm you're we're they're who're what're
y'all gonna wanna gotta kinda sorta dunno lemme gimme
""".split()
# words she's likely to say that the word list lacks
EXTRA = """
tv tvs wifi app apps emoji emojis selfie selfies podcast podcasts livestream online offline smartphone smartphones
playlist playlists chatbot chatbots wiseowl nyx hermes thermostat thermostats vibe vibes cozy comfy snuggly
wakey sleepyhead sleepyheads snoozy yay yippee oopsie whoopsie
""".split()

# misaki 0.9.4 espeak.py, EspeakFallback.E2M (longest first)
E2M = sorted({
    'ʔˌn̩': 'ʔn', 'ʔn̩': 'ʔn',
    'a^ɪ': 'I', 'a^ʊ': 'W',
    'd^ʒ': 'ʤ',
    'e^ɪ': 'A', 'e': 'A',
    't^ʃ': 'ʧ',
    'ɔ^ɪ': 'Y',
    'ə^l': 'ᵊl',
    'ʲo': 'jo', 'ʲə': 'jə', 'ʲ': '',
    'ɚ': 'əɹ',
    'r': 'ɹ',
    'x': 'k', 'ç': 'k',
    'ɐ': 'ə',
    'ɬ': 'l',
    '̃': '',
}.items(), key=lambda kv: -len(kv[0]))
US_TAUS = frozenset('AIOWYiuæɑəɛɪɹʊʌ')


def load_lexicon(p):
    lex = {}
    for line in p.open(encoding="utf-8"):
        w, *ps = line.rstrip("\n").split(" ")
        if w and ps and w not in lex:
            lex[w] = "".join(ps)
    return lex


# ---------------------------------------------------------------- misaki's suffix rules (en.py, US)
def _s(stem):
    if stem[-1] in 'ptkfθ':
        return stem + 's'
    if stem[-1] in 'szʃʒʧʤ':
        return stem + 'ᵻz'
    return stem + 'z'


def _ed(stem):
    if stem[-1] in 'pkfθʃsʧ':
        return stem + 't'
    if stem[-1] == 'd':
        return stem + 'ᵻd'
    if stem[-1] != 't':
        return stem + 'd'
    if len(stem) < 2:
        return stem + 'ɪd'
    if stem[-2] in US_TAUS:
        return stem[:-1] + 'ɾᵻd'
    return stem + 'ᵻd'


def _ing(stem):
    if len(stem) > 1 and stem[-1] == 't' and stem[-2] in US_TAUS:
        return stem[:-1] + 'ɾɪŋ'
    return stem + 'ɪŋ'


def by_rule(w, lex):
    if len(w) >= 3 and w.endswith('s'):
        if not w.endswith('ss') and w[:-1] in lex:
            return _s(lex[w[:-1]])
        if (w.endswith("'s") or (len(w) > 4 and w.endswith('es') and not w.endswith('ies'))) and w[:-2] in lex:
            return _s(lex[w[:-2]])
        if len(w) > 4 and w.endswith('ies') and w[:-3] + 'y' in lex:
            return _s(lex[w[:-3] + 'y'])
    if len(w) >= 4 and w.endswith('d'):
        if not w.endswith('dd') and w[:-1] in lex:
            return _ed(lex[w[:-1]])
        if len(w) > 4 and w.endswith('ed') and not w.endswith('eed') and w[:-2] in lex:
            return _ed(lex[w[:-2]])
    if len(w) >= 5 and w.endswith('ing'):
        if len(w) > 5 and w[:-3] in lex:
            return _ing(lex[w[:-3]])
        if w[:-3] + 'e' in lex:
            return _ing(lex[w[:-3] + 'e'])
        if len(w) > 5 and re.search(r'([bcdgklmnprstvxz])\1ing$|cking$', w) and w[:-4] in lex:
            return _ing(lex[w[:-4]])
    return None


# ---------------------------------------------------------------- espeak-ng
class Espeak:
    def __init__(self):
        self.lib = ctypes.cdll.LoadLibrary("libespeak-ng.so.1")
        if self.lib.espeak_Initialize(1, 0, None, 0) <= 0:          # AUDIO_OUTPUT_RETRIEVAL
            raise SystemExit("espeak-ng didn't initialize")
        if self.lib.espeak_SetVoiceByName(b"en-us") != 0:
            raise SystemExit("no en-us voice in espeak-ng")
        self.lib.espeak_TextToPhonemes.restype = ctypes.c_char_p
        self.lib.espeak_TextToPhonemes.argtypes = [ctypes.POINTER(ctypes.c_char_p), ctypes.c_int, ctypes.c_int]
        self.mode = 0x02 | 0x80 | (ord('^') << 8)                  # IPA, with ^ tying multi-letter phonemes

    def __call__(self, text):
        p = ctypes.c_char_p(text.encode())
        out = []
        while p.value:
            r = self.lib.espeak_TextToPhonemes(ctypes.byref(p), 1, self.mode)    # espeakCHARS_UTF8
            if r:
                out.append(r.decode())
        return " ".join(out).strip()


def to_kokoro(ps):
    """misaki's EspeakFallback.__call__ for US English, keeping the flap (the stock lexicon writes ɾ)."""
    for old, new in E2M:
        ps = ps.replace(old, new)
    ps = re.sub(r'(\S)̩', r'ᵊ\1', ps).replace(chr(809), '')
    ps = ps.replace('o^ʊ', 'O').replace('ɜːɹ', 'ɜɹ').replace('ɜː', 'ɜɹ').replace('ɪə', 'iə').replace('ː', '')
    ps = ps.replace('o', 'ɔ')
    return ps.replace('^', '').replace(' ', '')


def main():
    lex = load_lexicon(KOKORO / "lexicon-us-en.txt")
    tokens = {line.rstrip("\n").rsplit(" ", 1)[0] for line in (KOKORO / "tokens.txt").open(encoding="utf-8")}
    words = set()
    for line in WORDS.open(encoding="utf-8", errors="ignore"):
        w = line.strip().lower()
        if re.fullmatch(r"[a-z]+(?:'[a-z]+)?", w):
            words.add(w)
    words.update(CONTRACTIONS)
    words.update(EXTRA)
    todo = sorted(w for w in words if w not in lex)
    es = Espeak()
    new, rule_n, espeak_n, bad = {}, 0, 0, []
    for w in todo:
        ps = by_rule(w, lex)
        if ps:
            rule_n += 1
        else:
            ps = to_kokoro(es(w))
            espeak_n += 1
        if not ps or any(c not in tokens for c in ps):
            bad.append((w, ps))
            continue
        new[w] = ps
    OUT.parent.mkdir(parents=True, exist_ok=True)
    with OUT.open("w", encoding="utf-8") as f:
        for w in sorted(new):
            f.write(w + " " + " ".join(new[w]) + "\n")
    print(f"stock {len(lex)} words; word list {len(words)}; missing {len(todo)}: {rule_n} by suffix rules, "
          f"{espeak_n} through espeak; {len(bad)} dropped (symbols Kokoro lacks); wrote {len(new)} to {OUT}")
    for w, ps in bad[:10]:
        print("  dropped", w, ps, sorted({c for c in (ps or '') if c not in tokens}))


if __name__ == "__main__":
    main()
