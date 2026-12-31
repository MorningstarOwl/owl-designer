#!/usr/bin/env python3
"""Her ready lines in the kiosk (nyx-phone/app/brain/lines.json): each style's fit the usual ones. On the computer."""
import json, pathlib, re, sys

j = json.loads((pathlib.Path(__file__).resolve().parents[3] / "nyx-phone/app/brain/lines.json").read_text())
STYLES = ("sweet", "witty", "cozy", "executive", "mysterious")
holes, bad, n = lambda s: set(re.findall(r"\{\w+\}", s)), [], 0
for name, lines in j.items():
    if "." not in name:
        continue
    pool, style = name.split(".")
    if pool.startswith("safety"):
        bad.append(f"{name}: what she says in danger never has a style")
    if style not in STYLES or pool not in j:
        bad.append(f"{name}: nothing asks for it")
        continue
    usual = [holes(s) for s in j[pool]]
    for s in lines:
        n += 1
        if not holes(s) <= set.union(*usual) or not holes(s) >= set.intersection(*usual):
            bad.append(f"{name}: {s!r} has other blanks than {pool}")
        if re.search(r"(?i)\b(sweetie|sweetheart|hon|honey|darling|gorgeous|handsome|babe|cutie|trouble|dear|sunshine)\b|miss me", s):
            bad.append(f"{name}: {s!r} calls you something")
        if style in ("executive", "mysterious", "cozy") and "!" in s:
            bad.append(f"{name}: {s!r} is too loud")
# what everybody hears every day has a line of its own in each of them
for style in ("witty", "cozy", "executive", "mysterious"):
    for pool in "time timer_set timer_done timer_cancel alarm_set alarm_ring alarm_up alarm_snooze house_on house_off chat_hold big_thinking".split():
        if f"{pool}.{style}" not in j and not (pool, style) == ("timer_done", "witty"):
            bad.append(f"{pool} has none for {style}")
print("\n".join("X " + b for b in bad) or f"lines: {n} in {len(STYLES)} styles, all good")
sys.exit(bool(bad))
