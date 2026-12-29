"""Which of her looks she wears here, "nyx" (colorful) or "goth": kept over a restart, changed in the menu, by voice
("switch to your gothic look"; the phones' words, nyx-personal brain/Looks.java) or from the shell. No pygame."""
import os, re

from .clock_words import clean

STATE = os.path.expanduser(os.environ.get("OWL_AVATAR_LOOK_STATE", "~/.config/owl-avatar-look"))
GOTH, USUAL, OTHER = "goth", "nyx", "other"

_LOOK = r"(?:look|style|outfit|avatar|self|clothes|hair)"
_NAMED = re.compile(
    r"^(?:(?:change|switch|go|turn|get)(?: back)? (?:in)?to|go|be|become|turn|wear|put on|use|show(?: me)?|let me see) "
    r"(?:the |your |my )?(?:(?P<goth>goth(?:ic)?|black|velvet|dark)|"
    r"(?P<usual>usual|normal|regular|old|original|colou?rful|pink|everyday|first))"
    r"(?: (?:nyx|" + _LOOK + r"|(?<=goth |thic )mode))?$")
_ANOTHER = re.compile(r"^(?:change|switch) (?:your|the|her) (?:look|style|outfit|avatar|clothes)$"
                      r"|^(?:wear|put on) something (?:else|different)$|^(?:change|switch) (?:in)?to (?:your|the) other " + _LOOK + "$")
_SURE = re.compile(r"\b(?:nyx|" + _LOOK + r"|goth(?:ic)?(?: mode)?)$")     # "show me black" could be about anything


def asked(text):
    """GOTH, USUAL or OTHER (the one she doesn't wear now); None when it's about something else."""
    t = re.sub(r"^(?:please|can you|could you|will you),? ", "", clean(text))
    t = re.sub(r",? (?:please|now|again|for me)$", "", t)
    if _ANOTHER.match(t):
        return OTHER
    m = _NAMED.match(t)
    return None if not m or not _SURE.search(t) else GOTH if m.group("goth") else USUAL


def load(path=STATE):
    try:
        with open(path) as f:
            return GOTH if f.read().strip() == GOTH else USUAL
    except OSError:
        return USUAL


def save(which, path=STATE):
    os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
    with open(path + ".tmp", "w") as f:
        f.write(which + "\n")
    os.replace(path + ".tmp", path)
