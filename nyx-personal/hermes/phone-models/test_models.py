"""~/.hermes/hermes-agent/venv/bin/python test_models.py: with a made-up list, then the real one, only counted. Changes nothing."""
import importlib.util, json, os, sys
H = os.path.expanduser('~/.hermes/hermes-agent'); sys.path.insert(0, H)
s = importlib.util.spec_from_file_location('m', os.path.dirname(os.path.abspath(__file__)) + '/__init__.py'); m = importlib.util.module_from_spec(s); s.loader.exec_module(m)
n = ok = 0
def t(name, got, want):
    global n, ok
    n += 1; ok += got == want
    if got != want: print('X', name, got, want)
real, tags = m.options, m.big
m.options = lambda: {'model': 'a', 'provider': 'local', 'providers': [{'slug': 'local', 'api_url': 'http://127.0.0.1:1/v1', 'models': ['a', 'b:latest', 'c:cloud'], 'api_key': 'secret'}, {'slug': 'anthropic', 'name': 'Anthropic', 'models': [{'id': 'claude-haiku-5-5'}, 7]}, {'slug': 'openrouter', 'models': ['x/y']}]}
m.big = lambda url: ['b:latest'] if url else []
say = lambda x: (r := m.on_message(user_message=x)) and json.loads(r['message'])
for x in ('which models do you have', 'what does [[models]] do', '[[models]] and more', '', None, '[[models x]]'): t(repr(x), m.on_message(user_message=x), None)
a = say('[phone: Saturday, 26 December 2026, 8:00 PM MST; unlocked]\n[[models]]')
t('as a part', m.on_message(user_message=[{'type': 'input_text', 'text': '[[models]]'}])['action'], 'block')
t('names', a['providers'][1], {'slug': 'anthropic', 'name': 'Anthropic', 'api_url': None, 'models': ['claude-haiku-5-5'], 'big': []})
t('big', a['providers'][0]['big'], ['b:latest']); t('now', (a['model'], a['provider']), ('a', 'local'))
t('not approved', len(a['providers']), 2); t('no key goes along', 'secret' in json.dumps(a), False)
def bad(): raise ValueError('secret words')
m.options = bad; t('failed', say('[[models]]'), {'error': 'failed'})
m.big = tags; t('not a computer of ours', m.big('https://ollama.com/v1'), []); t('nobody there', m.big('http://127.0.0.1:1/v1'), [])
print('models', ok, 'of', n)
if len(sys.argv) > 1:                                       # the real list of this home, by numbers
    os.environ['HERMES_HOME'] = sys.argv[1]; m.options = real; m.home = lambda: sys.argv[1]; a = m.answer()
    print({p['slug']: (len(p['models']), 'too big: %d' % len(p['big'])) for p in a['providers']}, a['model'], len(json.dumps(a)), 'characters')
sys.exit(ok < n)
