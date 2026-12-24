#!/usr/bin/env python3
"""The home screen widget's picture: her smile from the bedroom Nyx's set, head and shoulders, clear background."""
import json, os
from PIL import Image
here = os.path.dirname(os.path.abspath(__file__)); d = here + '/../../../nyx-phone/app/art-full/full-body/'
m = json.load(open(d + 'manifest.json')); f = m['frames']['happy-1']; p = m['patches'].get(f)
im = Image.open(d + (p['base'] if p else f)).convert('RGBA')
if p: im.alpha_composite(Image.open(d + f).convert('RGBA'), tuple(p['at']))
im.crop((270, 110, 830, 670)).save(here + '/../res/drawable-nodpi/widget_nyx.webp', quality=92, method=6)
