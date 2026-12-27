#!/usr/bin/env python3
"""Copy Hermes's model list for the nyx-phone agent into the app (brain/models.json).

The tunnel lets the phone reach /p/nyx-phone/v1/ only, not the picker's own list, so the app carries a copy: run this on
WiseOwl when Hermes gains or loses a model, then build. Providers not named here stay out of her picker."""
import glob, json, os, urllib.request
FROM = {'ollama-launch': 'Home', 'anthropic': 'Anthropic', 'gemini': 'Google'}
FIRST = ['qwen4-128k', 'claude-haiku-5-5', 'claude-sonnet-5-5', 'gemini-3.8-flash']
# a model that doesn't fit the graphics memory with 4 GB to spare runs partly in the rest, slowly, and can crash this computer
VRAM = max(int(open(p).read()) for p in glob.glob('/sys/class/drm/card*/device/mem_info_vram_total'))
SIZE = {m['name']: m['size'] for m in json.load(urllib.request.urlopen('http://127.0.0.1:11434/api/tags', timeout=10))['models']}
def big(i): return SIZE.get(i if ':' in i else i + ':latest', 0) + 4e9 > VRAM
key = open(os.path.expanduser('~/.config/nyx-phone/nyx-phone-s25.key')).read().strip()
r = urllib.request.Request('http://127.0.0.1:8642/p/nyx-phone/api/model/options?include_unconfigured=false', headers={'Authorization': 'Bearer ' + key})
out = []
for p in json.load(urllib.request.urlopen(r, timeout=30))['providers']:
    if p['slug'] not in FROM: continue
    ids = [m if isinstance(m, str) else m['id'] for m in p['models']]
    for i in ids:
        if 'embed' in i or i.endswith(':latest') and (i[:-7] in ids or i[:-7] + '-64k:latest' in ids or i[:-7] + '-64k' in ids): continue
        if i.startswith('qwen4-64k') and 'qwen4-128k' in ids: continue              # the same model, with less room
        home = p['slug'] == 'ollama-launch' and not i.endswith(':cloud')
        note = 'Too big for your home computer\'s graphics memory: slow, and it can crash it' if home and big(i) else \
            'Through Ollama\'s cloud; not for anything personal' if i.endswith(':cloud') else None
        if 'uncensored' in i and '/' in i: continue
        out.append(dict(provider=p['slug'], id=i, where='home' if home else 'cloud', note=note, first=i in FIRST, **{'from': 'Ollama cloud' if i.endswith(':cloud') else FROM[p['slug']]}))
out.sort(key=lambda m: (FIRST.index(m['id']) if m['first'] else 9, m['where'] != 'home', m['note'] is not None))
json.dump(out, open(os.path.join(os.path.dirname(__file__), '../brain/models.json'), 'w'), indent=1)
for m in out: print(m['from'], m['id'], '*' if m['first'] else '', m['note'] or '')
