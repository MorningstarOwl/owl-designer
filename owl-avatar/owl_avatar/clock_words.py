"""What the screen itself does when it's said: the clock and herself back, good night, and the words that answer an
alarm. The phone's wording (nyx-phone brain/Rules.java, AlarmTimes.java), read from the engine's transcript; her brain
hears the same sentence and only answers it (its SOUL says so). Pure functions, no pygame (tests/test_clock.py)."""
import re

_ASK = (r"^(?:(?:please|can you|could you|would you|will you|go ahead and|let's|okay|ok|hey|now|just|"
        r"i want(?: you)? to|i'd like(?: you)? to)[, ]+)*")
_HER = r"(?:nyx|nix|nicks|nick|knicks)"
_DONE = r"(?:[, ]+(?:please|now|thanks|thank you|nyx|nix|for me|again|instead))*$"
_FACE = r" (?:mode|face|screen|view|display)"
_CLOCK_ON = re.compile(
    _ASK + r"(?:(?:(?:go|switch|change|turn|get|go back|switch back)(?: over| back)? (?:in)?to|show|open|start|enter|use|"
    r"activate|enable|turn on|switch on|put on|bring up|bring back|be|become|do|display)(?: me)? )?"
    r"(?:the |your |my |an? )?(?:alarm |bedside |night )?clock(?:" + _FACE + r")?(?: on| up)?" + _DONE
    + "|" + _ASK + r"(?:turn|switch|put) (?:the |your )?(?:alarm )?clock(?:" + _FACE + r")? (?:back )?on" + _DONE)
# "turn off the alarm clock" means the alarm; "turn off alarm clock mode" and "turn off the clock" mean the screen
_CLOCK_OFF = re.compile(
    _ASK + r"(?:turn off|switch off|exit|leave|close|stop|end|quit|hide|get rid of|get out of|no more|disable) "
    r"(?:the |your )?(?:(?:alarm |bedside |night )?clock" + _FACE + "|clock)" + _DONE
    + "|" + _ASK + r"(?:turn|switch) (?:the |your )?(?:(?:alarm )?clock" + _FACE + "|clock) off" + _DONE
    + "|" + _ASK + r"(?:show|bring back|bring up|(?:switch |go |change |turn )?(?:back )?to|return to|get)(?: me)? "
    + _HER + r"(?: back)?(?: mode)?" + _DONE
    + "|" + _ASK + "bring " + _HER + " back" + _DONE
    + "|" + _ASK + r"(?:show|let) (?:me )?(?:see )?(?:yourself|you|your face)" + _DONE
    + r"|^i want to see (?:you|your face)" + _DONE
    + "|" + _ASK + r"(?:(?:go |switch )?(?:back )?to )?(?:" + _HER + "|avatar|normal) mode" + _DONE
    + "|" + _ASK + r"(?:come back|be yourself)" + _DONE)
# what the recognizer makes of two short words: "Pluck mode", "Fluke mode", "Chonix"
_HEARD_CLOCK = re.compile(r"\b[cpfbg]l[oua]c?ke? (?:mode|mood|mowed|moad|mold|mod|mote)\b")
_HEARD_SHOW = re.compile(r"^(?:(?:ch|sh)o ?n[iey]x|show ?n[aeiy]\w{0,2}(?:x|xt|ks|kes|ck|cks|cs|ck's|k's))(?= |$)")
_GOOD_NIGHT = re.compile(
    r"^(?:(?:okay|ok|alright|all right|well|and|so|oh|thanks|thank you|that's all|i'm going to bed|time for bed|bed time|"
    r"bedtime)[,. ]+)*(?:good ?night|night[, ]+night|nighty[- ]night)\b(?!'s| (?:moon|sleep|routine|scene|story|gesture))"
    r"|[,.] (?:good ?night|night night)(?:[, ]+" + _HER + r")?$")

_LEAD = (r"^(?:(?:oh|okay|ok|um|uh|yes|yeah|no|alright|all right|please|hey|good morning|can you|let me|let's)[, ]+)*")
_TAIL = r"(?:[, ]+(?:please|thanks|thank you|nyx|nix|now|already))*$"
_UP = re.compile(_LEAD + r"(?:i'?m|i am) (?:up|awake)" + _TAIL)
_SNOOZE = re.compile(
    _LEAD + r"(?:snooze(?: it| the alarm| that| my alarm)?(?: for)?(?: another)?"
    r"(?: (?:[\w-]+|an|half an|[\w-]+ [\w-]+) (?:more )?(?:minutes?|hours?))?"
    r"|(?:(?:just|give me|a few|five|ten|nine|\d+|some)[ ]*)+more (?:minutes|time)|let me sleep(?: in)?|not yet"
    r"|(?:it's |s )?(?:news|snews|snoozed|snows|sneeze) for (?:another )?[\w-]+ (?:more )?minutes)" + _TAIL)
_STOP = re.compile(
    _LEAD + r"(?:(?:stop|cancel|dismiss|end|kill|silence|turn off|shut off)"
    r"(?: (?:it|that|the alarm|my alarm|this alarm|alarm))?|turn (?:it|that|the alarm|my alarm) off|shut up|quiet|"
    r"be quiet|hush|enough|that's enough|alarm off|off"
    r"|top|(?:it's |its )(?:up|stop|top))" + _TAIL)           # "Stop." as it's sometimes heard over the music

_ONES = {w: i for i, w in enumerate(
    "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen "
    "eighteen nineteen".split())}
_TENS = {"twenty": 20, "thirty": 30, "forty": 40, "fifty": 50, "sixty": 60}


def clean(text):
    """Lower case, straight quotes, no full stop at the end, and no name called first ("Hey Nyx, ...")."""
    t = (text or "").lower().replace("’", "'").strip().strip(".!?… ")
    t = re.sub(r"\s+", " ", t)
    t = re.sub(r"^(?:hey |hi |ok |okay )?" + _HER + r"[,.!]+ ", "", t)
    return re.sub(r"[.!?]+(?= )", ",", t)


def clock_mode(text):
    """True: the clock, please. False: herself. None: about something else."""
    t = _HEARD_SHOW.sub("show nyx", _HEARD_CLOCK.sub("clock mode", clean(text)))
    if _CLOCK_OFF.search(t):
        return False
    return True if _CLOCK_ON.search(t) else None


def good_night(text):
    return bool(_GOOD_NIGHT.search(clean(text)))


def alarm_word(text):
    """"up", "snooze" or "stop", said to an alarm that rings or just rang; None when it's about something else."""
    t = clean(text)
    for word, pattern in (("up", _UP), ("snooze", _SNOOZE), ("stop", _STOP)):
        if pattern.search(t):
            return word
    return None


def minutes(text):
    """How long a snooze was asked to be, in minutes (1 to 180), or None when it doesn't say."""
    t = clean(text).replace("-", " ").replace(" more ", " ")
    if "half an hour" in t:
        return 30
    m = re.search(r"(\w+) (minute|hour)s?\b", t)
    if not m:
        return None
    w = m.group(1)
    n = int(w) if w.isdigit() else _TENS.get(w, _ONES.get(w, 1 if w in ("a", "an", "another") else 0))
    ten = re.search(r"(\w+) " + w + " ", t)
    if 0 < n < 10 and ten:
        n += _TENS.get(ten.group(1), 0)                    # "twenty five minutes"
    n *= 60 if m.group(2) == "hour" else 1
    return n if 1 <= n <= 180 else None
