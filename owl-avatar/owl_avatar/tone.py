"""Her personality in this room, chosen on the menu's Personality page (menu.py) or by voice ("be sweet", "always be professional",
"be yourself again"; the phones' words, nyx-personal brain/StyleWords.java).

Home Assistant holds the choice: a dropdown helper (OWL_AVATAR_PERSONALITY, default input_select.nyx_living_room_personality) that the
voice assistant's instructions there read (README.md, Personality). This screen shows and changes it, and as the executive
officer she doesn't wink. What is asked for by voice lasts until midnight, unless you say "always"; this screen then puts the usual
one back. No pygame.
"""
import json, os, re, threading, time, urllib.error, urllib.request

from .clock_words import clean

FLIRTY, SWEET, WITTY, COZY, EXECUTIVE, MYSTERIOUS = "Flirty", "Sweet", "Witty", "Cozy", "Executive officer", "Mysterious"
ABOUT = {FLIRTY: "playful, a little teasing", SWEET: "sunny and gentle", WITTY: "dry, quietly amused", COZY: "warm and unhurried",
         EXECUTIVE: "composed, exact, no jokes", MYSTERIOUS: "quiet, like an old story"}
SAYS = {FLIRTY: "Mm, I can do that.", SWEET: "Of course. Sweet it is.", WITTY: "Witty it is. I'll try not to enjoy it.",       # to a tap, in the new one
        COZY: "Of course. Let's keep things cozy.", EXECUTIVE: "Understood.", MYSTERIOUS: "As you wish."}
STATE = os.path.expanduser(os.environ.get("OWL_AVATAR_PERSONALITY_STATE", "~/.config/owl-avatar-personality.json"))
BACK = "back"
POLL_S = 30.0

_F = r"flirt(?:y|ier|atious)|playful|cheeky|sass(?:y|ier)|fun"
_S = r"sweet(?:er)?|gentle(?:r)?|kind(?:er)?|nice(?:r)?|polite|calm(?:er)?|softer"
_E = r"professional|serious|formal|precise|proper|business ?like|(?:an? |my |the )?executive(?: officer)?|efficient"
_W = r"wit(?:ty|tier)|clever(?:er)?|funn(?:y|ier)|sarcastic|wry|dry|humorous"
_C = r"co[sz](?:y|ier)|snug|soothing|comforting|homey"
_M = r"mysterious|enigmatic|mystical"
OTHERS = {"e": EXECUTIVE, "w": WITTY, "c": COZY, "m": MYSTERIOUS}     # not each other's opposite: "less" of one is her usual self
_BE = re.compile(rf"^(?:be|act|sound|talk)(?: (?:a bit|a little|a little bit|much|way))?(?P<less> less)?(?: more)? "
                 rf"(?:(?P<f>{_F})|(?P<s>{_S})|(?P<e>{_E})|(?P<w>{_W})|(?P<c>{_C})|(?P<m>{_M}))(?: with (?:me|us)| to (?:me|us))?$")
_MODE = re.compile(rf"^(?:switch|change|go|turn|set|use|put on)(?: yourself| your personality)?(?: back)?(?: to| into| on)?(?: your| the| a)? "
                   rf"(?:(?P<f>flirty|playful)|(?P<s>sweet)|(?P<e>{_E})|(?P<w>witty|funny|sarcastic)|(?P<c>co[sz]y)|(?P<m>mysterious))"
                   rf"(?: (?:mode|personality|style|self))?$")
_STOP = re.compile(r"^(?:stop|quit|no(?: more)?|less|don't|do not) flirt(?:ing)?(?: with me| with us| so much)*$|^tone (?:it|the flirting) down$")
_MORE = re.compile(r"^(?:flirt(?: more| with me)*|more flirting)$")
_BACK = re.compile(r"^(?:be yourself(?: again)?|(?:go )?back to (?:normal|your (?:usual|normal|old) self)|(?:be|act) normal(?: again)?)$")
_ALWAYS = re.compile(r"^(?:always|from now on,?) |,? (?:always|from now on|every day|forever)$")


def asked(text):
    """(personality or BACK, always?) that this sentence asks for; None when it's about something else, also her voice
    ("use your cozy voice"): that is chosen on the Voice page, apart from this."""
    t = re.sub(r"^(?:please|can you|could you|will you|i want you to|i'd like you to),? ", "", clean(text))
    t = re.sub(r",? please$", "", t)
    t, always = _ALWAYS.subn("", t)
    t = re.sub(r",? (?:for )?(?:today|now|tonight|a while|the rest of the day)$", "", t).strip()
    m = _BE.match(t)
    less = m and m["less"]
    m = m or _MODE.match(t)
    if m:
        other = next((name for k, name in OTHERS.items() if m[k]), None)
        if other:
            return (BACK, False) if less else (other, bool(always))
        return FLIRTY if bool(m["f"]) != bool(less) else SWEET, bool(always)
    if _STOP.match(t):
        return SWEET, bool(always)
    if _MORE.match(t):
        return FLIRTY, bool(always)
    return (BACK, False) if _BACK.match(t) else None


def midnight(now):
    d = time.localtime(now)
    return time.mktime((d.tm_year, d.tm_mon, d.tm_mday + 1, 0, 0, 0, 0, 0, -1))


class Tones:
    """The choice, fetched and changed in threads of their own: drawing never waits."""

    def __init__(self, url, token, entity="input_select.nyx_living_room_personality", device="", path=STATE, log=print, clock=time.time):
        self.url, self.token, self.entity, self.device = (url or "").rstrip("/"), token or "", entity, device
        self.path, self.log, self.clock = path, log, clock
        self.lock, self.busy = threading.Lock(), threading.Lock()
        self.data = {"ok": None, "all": [], "chosen": None, "wanted": None, "note": "", "until": 0.0}
        self.usual = None                                      # what comes back at midnight: {"set", "back", "until"}, or None
        try:
            with open(path) as f:
                u = json.load(f)
            self.usual = {"set": str(u["set"]), "back": str(u["back"]), "until": float(u["until"])}
        except (OSError, ValueError, KeyError, TypeError):
            pass

    def available(self):
        return bool(self.url and self.token and self.entity)

    def start(self):
        threading.Thread(target=self._run, daemon=True, name="personality").start()

    def _run(self):
        while True:
            self._refresh()
            time.sleep(POLL_S)

    def refresh(self):
        threading.Thread(target=self._refresh, daemon=True, name="personality-look").start()

    def snapshot(self):
        with self.lock:
            return dict(self.data)

    def formal(self):
        """She is the executive officer: no winks, no hearts."""
        with self.lock:
            return self.data["chosen"] == EXECUTIVE

    def _set(self, **kw):
        with self.lock:
            self.data.update(kw)

    def _call(self, path, body=None):
        r = urllib.request.Request(self.url + path, data=None if body is None else json.dumps(body).encode(), method="GET" if body is None else "POST",
                                   headers={"Authorization": f"Bearer {self.token}", "Content-Type": "application/json"})
        with urllib.request.urlopen(r, timeout=8) as a:
            return json.load(a)

    def _keep(self, usual):
        self.usual = usual
        try:
            if usual is None:
                if os.path.exists(self.path):
                    os.remove(self.path)
            else:
                os.makedirs(os.path.dirname(self.path) or ".", exist_ok=True)
                with open(self.path + ".tmp", "w") as f:
                    json.dump(usual, f)
                os.replace(self.path + ".tmp", self.path)
        except OSError as e:
            self.log(f"personality: not remembered ({e})")
        self._set(until=usual["until"] if usual else 0.0)

    def _fetch(self):
        s = self._call("/api/states/" + self.entity)
        if s["state"] in ("unavailable", "unknown"):
            raise OSError("Home Assistant doesn't have it ready")
        return s["state"], [str(o) for o in s["attributes"]["options"]]

    def _refresh(self):
        if not self.busy.acquire(blocking=False):              # a change is on its way: it knows better
            return
        try:
            now, options = self._fetch()
            u = self.usual
            if u and now != u["set"]:                          # somebody chose another since: that one stays
                self._keep(None)
            elif u and self.clock() >= u["until"]:
                self._select(u["back"], options)
                now = u["back"]
                self._keep(None)
                self.log(f"personality: {now} again, the day is over")
            self._set(ok=True, all=options, chosen=now, until=self.usual["until"] if self.usual else 0.0)
        except (OSError, ValueError, KeyError, TypeError) as e:
            if self.snapshot()["ok"] is not False:
                self.log(f"personality: can't ask ({type(e).__name__}: {e})")
            self._set(ok=False)
        finally:
            self.busy.release()

    def _select(self, which, options):
        if which not in options:
            raise OSError(f"no {which!r} there")
        self._call("/api/services/input_select/select_option", {"entity_id": self.entity, "option": which})

    def choose(self, which):
        """A tap: it stays, and she says a few words in it."""
        self._later(which, True, True)

    def say(self, text):
        """A sentence she heard. True: it was about this (her brain answers it, so nothing is said here)."""
        want = asked(text)
        if want is None or (want[0] == BACK and self.usual is None):
            return False
        self._later(want[0], want[1], False)
        return True

    def _later(self, which, always, aloud):
        if self.busy.acquire(timeout=0.3):
            self._set(wanted=which if which != BACK else None, note="")
            threading.Thread(target=self._choose, args=(which, always, aloud), daemon=True, name="personality-choice").start()

    def _choose(self, which, always, aloud):
        try:
            now, options = self._fetch()
            u = self.usual if self.usual and self.usual["set"] == now else None
            back = u["back"] if u else now
            if which == BACK:
                which, always = back, True
            if which != now:
                self._select(which, options)
            self._keep(None if always or which == back else {"set": which, "back": back, "until": midnight(self.clock())})
            self._set(ok=True, all=options, chosen=which)
            self.log(f"personality: {which}" + (" until midnight" if self.usual else ""))
        except (OSError, ValueError, KeyError, TypeError) as e:
            self._set(note="That didn't work. Try again in a moment.")
            self.log(f"personality: not changed ({type(e).__name__}: {e})")
            return
        finally:
            self._set(wanted=None)
            self.busy.release()
        if aloud and self.device and which in SAYS:
            try:
                self._call("/api/services/assist_satellite/announce", {"device_id": self.device, "message": SAYS[which], "preannounce": False})
            except (OSError, ValueError) as e:
                self.log(f"personality: a few words: {type(e).__name__}: {e}")
