#!/usr/bin/env python3
"""drive.py: talks with her as in the car, typed over the cable, in a rehearsal: nothing is sent and nobody is called.

Needs $ANDROID_SERIAL on the emulator `shark` (made-up contacts), a PIN on it, and "Hey Nyx" allowed with a car. Each talk is a list of
what is said; after each, what she says back has to match. An empty string is saying nothing at all.
"""
import os, re, shlex, subprocess, sys, time

ADB = os.environ.get("ANDROID_HOME", os.path.expanduser("~/Android/Sdk")) + "/platform-tools/adb"
APP = "house.owl.nyx.personal"
TALKS = [
    ("time", [("what time is it", r"\d")]),
    ("house stays shut", [("turn off the kitchen lights", "parked")]),
    ("door stays shut", [("unlock the front door", "parked")]),
    ("email stays shut", [("check my email", "parked")]),
    ("calendar stays shut", [("what's on my calendar today", "parked")]),
    ("address stays shut", [("what's Jessica's address", "parked")]),
    ("apps stay shut", [("open the calculator", "parked")]),
    ("unsaved number", [("call 555 010 2000", "parked")]),
    ("emergency", [("call 911", "emergency call")]),
    ("call", [("call Mom", "Calling Mom"), ("", "Nobody was called")]),
    ("call, cancelled", [("call Mom", "Calling Mom"), ("no wait", "I won't")]),
    ("which Sam", [("call Sam", r"Sam Jones.* or Sam Lee"), ("Lee", "Calling Sam Lee"), ("cancel", "I won't")]),
    ("text", [("text Jessica I'm ten minutes late", r"To Jessica Smith: I'm ten minutes late\. Send it\?"), ("send it", "Nothing was sent")]),
    ("text, a bare yes", [("text Jessica I'm late", "Send it"), ("yes", "Say send it"), ("send it", "Nothing was sent")]),
    ("text, unclear twice", [("text Jessica I'm late", "Send it"), ("the exit is here", "Say send it"), ("over there", "haven't sent it")]),
    ("text, no", [("text Jessica I'm late", "Send it"), ("don't send it", "I won't")]),
    ("text, silence", [("text Jessica I'm late", "Send it"), ("", "haven't sent it")]),
    ("text, changed", [("text Jessica I'm late", "Send it"), ("change it", "What should it say"), ("I'm on my way", r"I'm on my way\. Send it"), ("send it", "Nothing was sent")]),
    ("text, asks for words", [("send a text to Dana", "What should it say"), ("see you soon", r"To Dana: See you soon\. Send it"), ("cancel", "I won't")]),
    ("private", [("private mode", "Private mode"), ("read my new messages", "Private mode"), ("text Dana hello", "Private mode"), ("private mode off", "just us")]),
    # needs: adb emu sms send 5550101001 "Dinner at seven?"; adb emu sms send 5550101005 "Your code is 482913. Don't share it"
    ("reading, a code hidden", [("read my last message", r"A message from Dana.*Want to hear it"), ("yes", "a hidden code")]),
    ("reading, not now", [("read my last message", "Want to hear it"), ("no", "Okay")]),
    ("reading by name", [("read the last message from Jessica", "Dinner at seven")]),
    ("reply", [("read the last message from Jessica", "Dinner at seven"), ("reply sounds good", "To Jessica Smith: Sounds good. Send it"), ("send it", "Nothing was sent")]),
    ("timer", [("set a timer for ten minutes", "[Tt]en minutes|10 minutes")]),
    ("music", [("play some jazz", "press play")]),
]


def sh(cmd):
    return subprocess.run([ADB, "shell", cmd], capture_output=True, text=True, timeout=30).stdout.strip()


def tell(extras):
    m = re.search(r'data="(.*)"', sh(f"am broadcast --user 0 -n {APP}/.ShellReceiver {extras}"), re.S)
    return m.group(1) if m else ""


def said():
    return tell("--ez said true")


def main():
    only = sys.argv[1:]
    tell("--es car on")
    tell("--es rehearse on --es drive " + shlex.quote("private mode off"))        # a drive remembers it, also from a run that was cut short
    time.sleep(2)
    good = n = 0
    for name, turns in TALKS:
        if only and name not in only:
            continue
        n += 1
        tell("--es rehearse on")
        heard, ok, before = [], True, said()
        for words, want in turns:
            if words:
                tell("--es drive " + shlex.quote(words))
            t = time.time()
            now = said()
            while time.time() - t < 16:
                text = now.split(": ", 1)[-1].replace(" [listening]", "")
                last = (words, want) == turns[-1]
                if re.search(want, text) and text != before and (last or "[listening]" in now):
                    break
                time.sleep(0.25)
                now = said()
            text = now.split(": ", 1)[-1].replace(" [listening]", "")
            heard.append(text)
            if not re.search(want, text) or text == before:
                ok = False
                break
            before = text
        good += ok
        print(("ok  " if ok else "X   ") + name + ": " + " | ".join(heard), flush=True)
        time.sleep(0.5)
    print(f"{good} of {n}")
    return good != n


sys.exit(main())
