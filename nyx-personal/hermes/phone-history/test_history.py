"""~/.hermes/hermes-agent/venv/bin/python test_history.py: on a made-up home with the real one's empty tables. Never the real one."""
import importlib.util, json, os, shutil, sqlite3, sys, tempfile, time
H = os.path.expanduser('~/.hermes/hermes-agent'); sys.path.insert(0, H)
real = os.path.expanduser('~/.hermes/profiles/nyx-phone/')
root = tempfile.mkdtemp(); P = root + '/profiles/nyx-phone/'; os.makedirs(P + 'plugins/phone-history'); os.makedirs(P + 'sessions')
os.environ['HERMES_HOME'] = P
here = os.path.dirname(os.path.abspath(__file__)); shutil.copy(here + '/__init__.py', P + 'plugins/phone-history/')
for f in ('state.db', 'response_store.db'):                    # the tables only, not a word of what is in them
    a, b = sqlite3.connect(f'file:{real}{f}?mode=ro', uri=True), sqlite3.connect(P + f)
    rows = [r for r in a.execute("SELECT type,name,sql FROM sqlite_master WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%'")]
    virtual = [n for t, n, s in rows if s.upper().startswith('CREATE VIRTUAL')]
    for t, n, s in sorted(rows, key=lambda r: ('table', 'index', 'view', 'trigger').index(r[0])):
        if t == 'table' and n not in virtual and any(n.startswith(v + '_') for v in virtual): continue
        b.execute(s)
    b.execute('PRAGMA user_version=%d' % a.execute('PRAGMA user_version').fetchone()[0])
    for t in ('schema_version',):
        if f == 'state.db' and any(n == t for _, n, _ in rows):
            for r in a.execute(f'SELECT * FROM {t}'): b.execute(f"INSERT INTO {t} VALUES ({','.join('?' * len(r))})", r)
    b.commit(); b.close()
s = importlib.util.spec_from_file_location('h', P + 'plugins/phone-history/__init__.py'); h = importlib.util.module_from_spec(s); s.loader.exec_module(h)
assert os.path.realpath(h.home()) == os.path.realpath(P.rstrip('/')), 'not the made-up home'
now = time.time(); DAY = 86400
def put(i, days, source='api_server', words='quokka'):
    at = now - days * DAY
    d = sqlite3.connect(P + 'state.db')
    d.execute('INSERT INTO sessions (id,source,started_at,last_activity_at) VALUES (?,?,?,?)', (i, source, at, at))
    for r, w in (('user', words + ' asks'), ('assistant', words + ' says')): d.execute('INSERT INTO messages (session_id,role,content,timestamp) VALUES (?,?,?,?)', (i, r, w, at))
    d.commit(); d.close()
    d = sqlite3.connect(P + 'response_store.db')
    for k in range(2): d.execute('INSERT INTO responses (response_id,data,accessed_at) VALUES (?,?,?)', (f'resp_{i}_{k}', json.dumps({'session_id': i, 'conversation_history': [{'content': words}]}), at))
    d.commit(); d.close()
def left():
    d, r = sqlite3.connect(P + 'state.db'), sqlite3.connect(P + 'response_store.db')
    return sorted(x for x, in d.execute('SELECT id FROM sessions')), sorted({x for x, in d.execute('SELECT session_id FROM messages')}), sorted({json.loads(x)['session_id'] for x, in r.execute('SELECT data FROM responses')})
def say(t): r = h.on_message(user_message=t); return r and json.loads(r['message'])
n = ok = 0
def t(name, got, want):
    global n, ok
    n += 1; ok += got == want
    if got != want: print('X', name, got, want)
for i, d in (('new-one', 0), ('week-old', 7), ('old-29', 29), ('old-31', 31), ('old-99', 99)): put(i, d)
put('desktop-old', 99, source='gui'); put('secret-chat', 0, words='wombat')
everything = ['desktop-old', 'new-one', 'old-29', 'old-31', 'old-99', 'secret-chat', 'week-old']
for f in ('request_dump_a.json', 'request_dump_b.json', 'other.json'): open(P + 'sessions/' + f, 'w').write('x')
for f in ('request_dump_a.json', 'other.json'): os.utime(P + 'sessions/' + f, (now - 40 * DAY,) * 2)
t('other talk', say('what is my history'), None); t('mentions it', say('what does [[history 30 ]] do'), None)
t('nothing before it was told', (h.sweep(), left()[0]), (0, everything))
for bad in ('[[history]]', '[[history 30]]', '[[history 30 x]]', "[[history 30 a' OR 1=1 --]]", '[[history -7 ]]', '[[history 30 secret-chat]] and more'): t(bad, say(bad), {'error': 'not understood'})
t('still there', left()[0], everything)
t('delete one', say('[[history 30 secret-chat]]'), {'ok': True, 'busy': []})
everything.remove('secret-chat'); t('gone everywhere', left(), (everything,) * 3)
def found(w):                                                    # by table, by search, and in the file of recent changes
    c = 0
    for f in ('state.db', 'response_store.db'):
        d = sqlite3.connect(P + f)
        for x, sql in d.execute("SELECT name, sql FROM sqlite_master WHERE type='table'").fetchall():
            if 'fts5' in (sql or ''): c += d.execute(f'SELECT count(*) FROM {x} WHERE {x} MATCH ?', (w,)).fetchone()[0]; continue
            for k in d.execute(f'PRAGMA table_info({x})').fetchall(): c += d.execute(f'SELECT count(*) FROM {x} WHERE instr(CAST("{k[1]}" AS BLOB), ?)', (w.encode(),)).fetchone()[0]
        d.close(); c += open(P + f + '-wal', 'rb').read().count(w.encode()) if os.path.exists(P + f + '-wal') else 0
    return c
t('found nowhere', found('wombat'), 0); t('the others are', found('quokka') > 0, True)
t('one that is gone', say('[[history 30 secret-chat,never-was]]'), {'ok': True, 'busy': []})
t('not the phone\'s', (say('[[history 30 desktop-old]]')['ok'], left()[0]), (True, everything))
t('told', h.settings()['keep'], 30); t('what would go', h.old(30), ['old-99', 'old-31'])
t('sweep', h.sweep(), 2); t('after it', left()[0], ['desktop-old', 'new-one', 'old-29', 'week-old']); t('files', sorted(os.listdir(P + 'sessions')), ['other.json', 'request_dump_b.json'])
say('[[history -1 ]]'); t('for good', h.sweep(), 0)
say('[[history 7 ]]'); t('a week', (h.sweep(now + 60), left()[0]), (2, ['desktop-old', 'new-one']))
say('[[history 0 ]]'); t('off: a day', (h.sweep(now + 60), h.sweep(now + 2 * DAY), left()[0]), (0, 1, ['desktop-old']))
print(ok, 'of', n, 'right'); shutil.rmtree(root)
sys.exit(ok < n)
