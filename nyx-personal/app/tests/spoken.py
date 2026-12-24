#!/usr/bin/env python3
"""The spoken exam: plays recordings (spoken-make.py) into the phone's own speech recognition, then asks what she would
do with what it heard. Nothing is done.
  ANDROID_SERIAL=... tests/spoken.py RECORDINGS OUT.jsonl [NUMBERS]     play them, in airplane mode, and keep the answers
  tests/spoken.py score OUT.jsonl                              mark them"""
import datetime, json, os, re, subprocess, sys, time
from scoring import bare, shown

ADB = os.path.expanduser('~/Android/Sdk/platform-tools/adb')
HERE = os.path.dirname(os.path.abspath(__file__))
P = 'house.owl.nyx.personal'
DIR = f'/sdcard/Android/data/{P}/files/hear'

def sh(cmd):
    return subprocess.run([ADB, 'shell', cmd], capture_output=True, text=True).stdout

def exam():
    return [l.rstrip('\n').split('\t') for l in open(os.path.join(HERE, 'phase1-spoken.tsv')) if l.strip() and l[0] != '#']

NUM = {'six': '6', 'ten': '10', 'eight': '8', 'five': '5'}

def said(m):
    """Like shown(), with a text's words, since those are what matters there."""
    if m['tool'] == 'alarm' and 'days' in m['args'] and not m['args'].get('repeat'):
        # one-time, and tomorrow is when it would ring anyway: the day adds nothing (any other day, she says she can't)
        tomorrow = 1 << (datetime.date.today() + datetime.timedelta(1)).weekday()
        if m['args']['days'] == tomorrow: m = {**m, 'args': {k: v for k, v in m['args'].items() if k != 'days'}}
    if m['tool'] != 'text': return shown(m)
    return 'text ' + m['args']['who'] + (': ' + m['args']['body'] if m['args'].get('body') else '')

def plain(s):
    s = bare(s).replace("o'clock", '').replace("'", '')
    s = re.sub(r"[^\w\s:'@+=*-]", '', s)
    return ' '.join(NUM.get(w, w) for w in s.split())

def right(got, want):
    for w in want.split('|'):
        if w == 'chat' and got.startswith('chat'): return True
        if '*' in w:
            head, tail = w.split('*')
            if plain(got).startswith(plain(head)) and tail in plain(got): return True
        elif plain(got) == plain(w): return True
    return False

def play(recordings, out):
    if not os.environ.get('ANDROID_SERIAL'): sys.exit('set ANDROID_SERIAL')
    which = [int(a) for a in sys.argv[3:]] or range(1, len(exam()) + 1)
    subprocess.run([ADB, 'push', '--sync'] + [os.path.join(recordings, f'{i:03}.pcm') for i in which] + [DIR + '/'],
                   check=True, capture_output=True)
    before = sh('settings get global airplane_mode_on').strip()
    wifi = 'enabled' in sh('cmd wifi status').split('\n')[0]
    try:
        sh('cmd connectivity airplane-mode enable'); time.sleep(2)
        with open(out, 'w') as o:
            for i in which:
                t = time.time()
                r = sh(f'am broadcast --user 0 -n {P}/.ShellReceiver --es hear {i:03}.pcm')
                m = re.search(r'data="(.*)"\s*$', r.strip(), re.S)
                o.write(json.dumps({'n': i, 'ms': round((time.time() - t) * 1000), 'airplane': sh('settings get global airplane_mode_on').strip(),
                                    'answer': m.group(1) if m else r.strip()[-200:]}) + '\n'); o.flush()
    finally:
        if before != '1':
            sh('cmd connectivity airplane-mode disable')
            if wifi: sh('cmd wifi set-wifi-enabled enabled')          # it doesn't come back by itself
        sh(f'rm -f {DIR}/*.pcm')

def score(out):
    ok = rules = 0; bad = []
    lines, e = [json.loads(l) for l in open(out)], exam()
    for r in lines:
        text, want = e[r['n'] - 1]
        m = re.match(r'heard \{(.*?)\} (\w+) (.*)$', r['answer'], re.S)
        heard, by, what = m.groups() if m else ('', 'none', r['answer'])
        got = said(json.loads(what)) if what.startswith('{') else what
        good = right(got, want); ok += good; rules += good and by == 'rule'
        if not good or '-v' in sys.argv: print(f"{'  ' if good else 'X '}{r['n']:3} {text}\n        heard: {heard}\n        {by}: {got[:110]}" + ('' if good else f'   (wanted {want})'))
    print(f'{ok} of {len(lines)} right ({rules} by rule)')

if sys.argv[1] == 'score': score(sys.argv[2])
else: play(sys.argv[1], sys.argv[2])
