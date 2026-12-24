#!/usr/bin/env python3
"""Scores the rules and the on-phone model together, on the phone, without doing anything:
ANDROID_SERIAL=... tests/on-phone.py [tests/phase1-third.tsv]"""
import json, os, re, subprocess, sys, time
from scoring import right, shown

ADB = os.path.expanduser('~/Android/Sdk/platform-tools/adb')
if not os.environ.get('ANDROID_SERIAL'):
    sys.exit('set ANDROID_SERIAL')

# Phase 2's exams are written for one day
now = ' --es now 2026-12-24T09:30' if 'phase2' in ' '.join(sys.argv) else ''
ok = rules = n = 0
slow = []
for line in open(sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), 'phase1-third.tsv')):
    if not line.strip() or line.startswith('#'): continue
    said, want = line.rstrip('\n').split('\t')
    t0 = time.time()
    out = subprocess.run([ADB, 'shell', "am broadcast --user 0 -n house.owl.nyx.personal/.ShellReceiver --es judge '%s'%s"
                          % (said.replace("'", "'\\''"), now)], capture_output=True, text=True).stdout
    ms = (time.time() - t0) * 1000
    m = re.search(r'data="(\w+) (.*)"\s*$', out.strip(), re.S)
    by, what = (m.group(1), m.group(2)) if m else ('?', out.strip()[-120:])
    got = shown(json.loads(what)) if what.startswith('{') else what
    good = right(got, want)
    n += 1; ok += good
    if by == 'rule': rules += good
    else: slow.append(ms)
    if not good or '-v' in sys.argv: print(('  ' if good else 'X ') + f'{said}\n      {by}: {got}' + ('' if good else f'   (wanted {want})'))
print(f'{ok} of {n} ({rules} by rule)' + (f'; model {sorted(slow)[len(slow)//2]:.0f} ms typical, {max(slow):.0f} ms slowest' if slow else ''))
