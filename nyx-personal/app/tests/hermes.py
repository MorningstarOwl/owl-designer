#!/usr/bin/env python3
"""Does she keep phone things on the phone and send the rest to Hermes? Asks the phone what it would do; nothing is done or sent.
ANDROID_SERIAL=... tests/hermes.py [hermes-second.tsv]"""
import json, os, re, subprocess, sys
ADB = os.path.expanduser('~/Android/Sdk/platform-tools/adb')
if not os.environ.get('ANDROID_SERIAL'): sys.exit('set ANDROID_SERIAL')
rows = [l.rstrip('\n').split('\t') for l in open(os.path.join(os.path.dirname(__file__), sys.argv[1] if len(sys.argv) > 1 else 'hermes.tsv')) if not l.startswith('#')]
ok = 0
for said, want in rows:
    out = subprocess.run([ADB, 'shell', "am broadcast --user 0 -n house.owl.nyx.personal/.ShellReceiver --es route 1 --es judge '%s'" % said.replace("'", "'\\''")], capture_output=True, text=True).stdout
    m = re.search(r'data="(\w+) (.*)"\s*$', out.strip(), re.S)
    by, what = (m.group(1), m.group(2)) if m else ('?', out.strip()[-100:])
    if what.startswith('{'):
        j = json.loads(what); got = j['tool']
        if got == 'chat' or got == 'not_yet' and j['args'].get('what') in ('web', 'weather'): got = 'hermes'
        if got == 'place': got = 'find'
    else: got = 'hermes' if what.startswith('chat') else what
    ok += got == want
    if got != want: print(f'X {said}: {by} {got}, wanted {want}')
print(f'{ok} of {len(rows)}')
