"""python3 test_door.py: against a pretend lock. Never the real one."""
import base64, http.server, importlib.util, json, os, tempfile, threading, time
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
s = importlib.util.spec_from_file_location('d', os.path.join(os.path.dirname(os.path.abspath(__file__)), '__init__.py')); d = importlib.util.module_from_spec(s); s.loader.exec_module(d)
world = {'state': 'locked', 'calls': [], 'stuck': False}
class H(http.server.BaseHTTPRequestHandler):
    def out(s, o): b = json.dumps(o).encode(); s.send_response(200); s.send_header('Content-Length', str(len(b))); s.end_headers(); s.wfile.write(b)
    def do_GET(s): s.out({'state': world['state']})
    def do_POST(s):
        b = json.loads(s.rfile.read(int(s.headers['Content-Length']))); world['calls'].append((s.path, b))
        if not world['stuck']: world['state'] = s.path.rsplit('/', 1)[1] + 'ed'
        s.out([])
    def log_message(s, *a): pass
w = http.server.ThreadingHTTPServer(('127.0.0.1', 0), H); threading.Thread(target=w.serve_forever, daemon=True).start()
os.environ.update(HASS_URL=f'http://127.0.0.1:{w.server_port}', HASS_TOKEN='x'); d.SETTLE = 1
key, other = ec.generate_private_key(ec.SECP256R1()), ec.generate_private_key(ec.SECP256R1())
d.PUB = tempfile.mktemp()
def say(t): r = d.on_message(user_message=t); return r and json.loads(r['message'])
def sig(a, n, k=key): return base64.b64encode(k.sign(d.MESSAGE.format(action=a, nonce=n).encode(), ec.ECDSA(hashes.SHA256()))).decode()
n = ok = 0
def t(name, got, want):
    global n, ok
    n += 1; ok += got == want
    if got != want: print('X', name, got, want)
def ask(): return say('[[door ask]]')['nonce']
x = ask(); t('no key yet', say(f'[[door unlock {x} {sig("unlock", x)}]]'), {'error': 'no key'})
open(d.PUB, 'w').write(base64.b64encode(key.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)).decode())
t('other talk', say('unlock the front door'), None); t('mentions it', say('what does [[door ask]] mean'), None)
t('state', say('[[door ask]]')['door'], 'locked')
x = ask(); g = sig('unlock', x); t('unlock', say(f'[[door unlock {x} {g}]]'), {'door': 'unlocked', 'ok': True}); t('again', say(f'[[door unlock {x} {g}]]'), {'error': 'too late'})
x = ask(); t('lock', say(f'[[door lock {x} {sig("lock", x)}]]'), {'door': 'locked', 'ok': True}); t('only the lock', {b['entity_id'] for _, b in world['calls']}, {d.LOCK}); done = len(world['calls'])
x = ask(); t('another key', say(f'[[door unlock {x} {sig("unlock", x, other)}]]'), {'error': 'not signed'}); t('and used up', say(f'[[door unlock {x} {sig("unlock", x)}]]'), {'error': 'too late'})
x = ask(); t('signed for locking', say(f'[[door unlock {x} {sig("lock", x)}]]'), {'error': 'not signed'})
x = ask(); y = ask(); t('an older one', say(f'[[door unlock {x} {sig("unlock", x)}]]'), {'error': 'too late'})
x = ask(); d._open[x] -= 100; t('too old', say(f'[[door unlock {x} {sig("unlock", x)}]]'), {'error': 'too late'})
t('made up', say(f'[[door unlock {"a" * 32} {sig("unlock", "a" * 32)}]]'), {'error': 'too late'})
for bad in ('[[door open]]', '[[door unlock]]', '[[door ask]] and unlock it', '[phone: x; unlocked]\n[[door unlock now]]', '[[door\nunlock]]'): t(bad, say(bad), {'error': 'not understood'})
t('nothing moved', len(world['calls']), done)
world['stuck'] = True; x = ask(); t('stuck', say(f'[[door unlock {x} {sig("unlock", x)}]]'), {'door': 'locked', 'ok': False}); world['stuck'] = False
os.environ['HASS_URL'] = 'http://127.0.0.1:1'; t('no house', say('[[door ask]]'), {'error': 'house'})
os.unlink(d.PUB); print(ok, 'of', n)
