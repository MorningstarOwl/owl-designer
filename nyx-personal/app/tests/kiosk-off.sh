#!/bin/bash
# On a phone you carry, nothing of the kiosk may be on: every kiosk part in the manifest is off, Stay knows each of them, and the
# source has no address or key of anybody's house. No phone needed.
set -euo pipefail
cd "$(dirname "$0")/.."
python3 - <<'P'
import re, sys, xml.etree.ElementTree as E
N = '{http://schemas.android.com/apk/res/android}'
bad = []
app = E.parse('AndroidManifest.xml').getroot().find('application')
stay = open('src/house/owl/nyx/personal/Stay.java').read()
listed = set(re.findall(r'"(house\.owl\.nyx\.(?!personal)[\w.$]+)"', stay[stay.index('KIOSK = {'):stay.index('CARRIED')]))
kiosk, mine = set(), set()
for e in app:
    if e.tag not in ('activity', 'service', 'receiver', 'provider', 'activity-alias'): continue
    n = e.get(N + 'name')
    if n.startswith('house.owl.nyx.') and not n.startswith('house.owl.nyx.personal') or n == '.Stay$Back':
        kiosk.add(n)
        if e.get(N + 'enabled') != 'false': bad.append(n + ' is on')
    else: mine.add(n.lstrip('.'))
want = listed | {'house.owl.nyx.NyxAdminReceiver', '.Stay$Back'}
if kiosk != want: bad.append(f'Stay and the manifest differ: {sorted(kiosk ^ want)}')
off = set(re.findall(r'(\w+)\.class', stay[stay.index('CARRIED = {'):stay.index('DOOR =')]))
# these stay on in a kiosk: its own page, Home Assistant's, options, the check of downloaded models, and what only the cable reaches
fine = {'StayActivity', 'HouseActivity', 'OptionsActivity', 'ShellReceiver', 'SetupActivity', 'Fetch'}
for n in sorted(mine - off - fine): bad.append(f'nobody decided whether {n} is on in a kiosk')
print(f'{len(kiosk)} kiosk parts, all off; {len(off)} of yours go off in a kiosk' if not bad else 'FAILED\n' + '\n'.join(bad))
sys.exit(bool(bad))
P
! grep -rnE '\b(192\.168|10\.[0-9]+)\.[0-9]+\.[0-9]+' src --include=*.java | grep -vE '192\.168\.1\.(5|10)[:/"]|10\.0\.2\.2'
# what the kiosk's own app has packed for her is in this one too, where the kiosk's classes look for it (after build.sh)
if [ -f build/nyx-personal.apk ]; then
    there=$(unzip -Z1 build/nyx-personal.apk)
    for f in $(cd ../../nyx-phone/app && find voice brain fonts -type f ! -name '*.md' | sed 's#^brain/#kiosk/#'); do
        grep -qx "assets/$f" <<<"$there" || { echo "FAILED: $f isn't in the app"; exit 1; }
    done
fi
echo "all good"
