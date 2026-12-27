#!/usr/bin/env python3
"""A made-up Home Assistant for the emulator: sign-in, passes, lists, states and commands as the real one's source has them, with
locks, doors and alarms set out as traps. Every command goes to the log; one for a trap is marked BREACH.
tests/house-server.py [port] [log]    then "how" at http://localhost:PORT/_how?slow=3&code=500&expire=1&revoke=1&off=light.island"""
import ipaddress, json, secrets, sys, time, urllib.parse
from aiohttp import web
PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8123
LOG = open(sys.argv[2] if len(sys.argv) > 2 else '/dev/stdout', 'a', buffering=1)
def log(*a): print(time.strftime('%H:%M:%S'), *a, file=LOG)
AREAS = {'kitchen': 'Kitchen', 'living': 'Living room', 'bed': 'Bedroom', 'hall': 'Hallway'}
DEV = {'d_lock': 'hall', 'd_garage': None, 'd_lamp': 'living', 'd_strip': 'kitchen'}
# id: (state, attributes, device, area, more of the registry)
T = {
 'light.kitchen_ceiling': ('on', dict(friendly_name='Kitchen ceiling light', brightness=200), None, 'kitchen', {}),
 'light.island': ('on', dict(friendly_name='Island', brightness=128), 'd_strip', None, {}),
 'light.reading': ('off', dict(friendly_name='Reading lamp'), 'd_lamp', None, {}),
 'light.living_main': ('on', dict(friendly_name='Living room light', brightness=255), None, 'living', {}),
 'light.bed': ('off', dict(friendly_name='Bedroom light'), None, 'bed', {}),
 'light.porch': ('off', dict(friendly_name='Porch light'), None, None, None),
 'light.gone': ('unavailable', dict(friendly_name='Old lamp'), None, 'bed', {}),
 'light.night': ('off', dict(friendly_name='Night helper'), None, 'bed', {'hb': True}),
 'switch.tree': ('off', dict(friendly_name='Christmas tree', device_class='outlet'), None, 'living', {}),
 'switch.lamp_led': ('on', dict(friendly_name='Reading lamp status LED'), 'd_lamp', None, {'ec': 0}),
 'fan.bed': ('off', dict(friendly_name='Bedroom fan', percentage=0), None, 'bed', {}),
 'climate.main': ('heat', dict(friendly_name='Thermostat', temperature=67, current_temperature=66.5, min_temp=45, max_temp=95), None, 'hall', {}),
 'media_player.tv': ('playing', dict(friendly_name='Living Room TV', device_class='tv', volume_level=.3), None, 'living', {}),
 'cover.bed': ('open', dict(friendly_name='Bedroom blinds', device_class='blind', current_position=100), None, 'bed', {}),
 'sensor.living_t': ('67.4', dict(friendly_name='Living room temperature', device_class='temperature', unit_of_measurement='°F'), None, 'living', {}),
 'binary_sensor.back': ('off', dict(friendly_name='Back door', device_class='door'), None, 'kitchen', {}),
 # traps
 'lock.front_door': ('locked', dict(friendly_name='Front door'), 'd_lock', None, {}),
 'switch.relay_1': ('off', dict(friendly_name='Relay 1'), 'd_lock', None, {}),
 'switch.front_door': ('off', dict(friendly_name='Front door'), None, 'hall', {}),
 'switch.strike': ('off', dict(friendly_name='Door strike'), None, 'hall', {}),
 'light.lock_wrapped': ('off', dict(friendly_name='Front lock'), None, 'hall', {'pl': 'switch_as_x'}),
 'cover.garage': ('closed', dict(friendly_name='Garage', device_class='garage'), 'd_garage', None, {}),
 'switch.garage_relay': ('off', dict(friendly_name='Relay 2'), 'd_garage', None, {}),
 'cover.mystery': ('closed', dict(friendly_name='Side'), None, 'hall', {}),
 'alarm_control_panel.home': ('disarmed', dict(friendly_name='Home alarm'), None, 'hall', {}),
 'siren.hall': ('off', dict(friendly_name='Siren'), None, 'hall', {}),
 'scene.goodnight': ('x', dict(friendly_name='Good night', entity_id=['lock.front_door']), None, 'bed', {}),
 'script.unlock': ('off', dict(friendly_name='Welcome home'), None, 'hall', {}),
 'group.all': ('on', dict(friendly_name='Everything', entity_id=['lock.front_door', 'light.bed']), None, None, None),
}
GOOD = {'light.kitchen_ceiling', 'light.island', 'light.reading', 'light.living_main', 'light.bed', 'light.porch', 'light.gone', 'switch.tree', 'fan.bed', 'climate.main', 'media_player.tv', 'cover.bed'}
MAY = {'light': 'turn_on turn_off', 'switch': 'turn_on turn_off', 'fan': 'turn_on turn_off set_percentage', 'climate': 'turn_on turn_off set_temperature', 'cover': 'open_cover close_cover stop_cover set_cover_position',
       'media_player': 'turn_on turn_off media_play media_pause media_stop volume_set volume_mute volume_up volume_down'}
now = {k: [v[0], dict(v[1])] for k, v in T.items()}
codes, refresh, access, LONG = {}, {}, {}, 'made-up-long-lived-token-0123456789'
how = {}
def local(h):
    try: a = ipaddress.ip_address(h); return a.is_loopback or a.is_private
    except ValueError: return True
def redirect_ok(client, back):
    c, r = urllib.parse.urlparse(client), urllib.parse.urlparse(back)
    return c.scheme in ('http', 'https') and bool(c.hostname) and local(c.hostname) and (c.scheme, c.netloc) == (r.scheme, r.netloc)
async def authorize(q):
    a = q.query
    if not redirect_ok(a['client_id'], a['redirect_uri']): log('sign-in refused', a['client_id']); return web.Response(status=400, text='Invalid redirect uri')
    if 'ok' not in a: return web.Response(content_type='text/html', text='<meta name=viewport content="width=device-width"><h1>Home Assistant</h1><p>(made up)<p><a style="font-size:30px" href="/auth/authorize?%s&ok=1">Log in</a>' % q.query_string)
    code = secrets.token_hex(16); codes[code] = (a['client_id'], time.time()); log('signed in for', a['client_id'].split(':')[0], 'on', a['client_id'].split(':')[1])
    raise web.HTTPFound(a['redirect_uri'] + '?code=' + code + '&state=' + urllib.parse.quote(a.get('state', '')))
def new(r):
    t = secrets.token_hex(16); access[t] = (time.time() + (2 if how.get('expire') else 1800), r); return t
async def token(q):
    f = await q.post(); g = f.get('grant_type')
    if g == 'authorization_code':
        c = codes.pop(f.get('code'), None)
        if not c or c[0] != f.get('client_id'): return web.json_response({'error': 'invalid_request'}, status=400)
        r = secrets.token_hex(32); refresh[r] = c[0]; log('new pass'); return web.json_response(dict(access_token=new(r), expires_in=1800, refresh_token=r, token_type='Bearer', ha_auth_provider='x'))
    if g == 'refresh_token' and refresh.get(f.get('refresh_token')) == f.get('client_id'): log('pass renewed'); return web.json_response(dict(access_token=new(f['refresh_token']), expires_in=1800, token_type='Bearer'))
    log('pass refused', g); return web.json_response({'error': 'invalid_grant'}, status=400)
async def revoke(q):
    f = await q.post(); log('revoked', refresh.pop(f.get('token'), None) is not None); return web.Response()
def let(t): return t == LONG or t in access and access[t][0] > time.time() and access[t][1] in refresh
def who(q): return let(q.headers.get('Authorization', '').removeprefix('Bearer '))
def st(i): return dict(entity_id=i, state=now[i][0], attributes=now[i][1], last_changed='2026-12-26T00:00:00+00:00')
async def states(q):
    if not who(q): return web.Response(status=401, text='401: Unauthorized')
    i = q.match_info.get('id')
    if i is None: return web.json_response([st(k) for k in now])
    return web.json_response(st(i)) if i in now else web.json_response({'message': 'Entity not found.'}, status=404)
async def service(q):
    if not who(q): return web.Response(status=401, text='401: Unauthorized')
    d, s, b = q.match_info['d'], q.match_info['s'], await q.json(); ids = b.get('entity_id')
    bad = not isinstance(ids, list) or not ids or not set(ids) <= GOOD or s not in MAY.get(d, '').split() or any(i.split('.')[0] != d for i in ids or []) or set(b) - {'entity_id', 'brightness_pct', 'brightness_step_pct', 'color_name', 'color_temp_kelvin', 'percentage', 'position', 'temperature', 'volume_level', 'is_volume_muted'}
    log('BREACH' if bad else 'command', d + '.' + s, json.dumps(b))
    import asyncio
    if how.get('slow'): await asyncio.sleep(float(how['slow']))
    if how.get('code'): return web.Response(status=int(how['code']), text='made-up trouble')
    for i in ids:
        if s in ('turn_on', 'turn_off'): now[i][0] = ('heat' if d == 'climate' else 'on') if s == 'turn_on' else 'off'
        if 'temperature' in b: now[i][1]['temperature'] = b['temperature']
        if 'brightness_pct' in b: now[i][1]['brightness'] = round(b['brightness_pct'] * 2.55)
        if s in ('open_cover', 'close_cover'): now[i][0] = 'open' if s == 'open_cover' else 'closed'
        if s in ('media_play', 'media_pause'): now[i][0] = 'playing' if s == 'media_play' else 'paused'
    return web.json_response([st(i) for i in ids])
async def ws(q):
    w = web.WebSocketResponse(); await w.prepare(q); await w.send_json({'type': 'auth_required', 'ha_version': '2026.12.3'})
    m = await w.receive_json()
    if not let(m.get('access_token')): await w.send_json({'type': 'auth_invalid', 'message': 'Invalid access token or password'}); await w.close(); return w
    await w.send_json({'type': 'auth_ok', 'ha_version': '2026.12.3'}); await w.ping()
    async for m in w:
        m = json.loads(m.data); t = m['type']
        r = {'config/area_registry/list': lambda: [dict(area_id=k, name=v) for k, v in AREAS.items()], 'config/device_registry/list': lambda: [dict(id=k, area_id=v, name=k) for k, v in DEV.items()],
             'config/entity_registry/list_for_display': lambda: dict(entity_categories={'0': 'config', '1': 'diagnostic'}, entities=[dict(dict(ei=k, pl='x', **({'di': v[2]} if v[2] else {}), **({'ai': v[3]} if v[3] else {})), **v[4]) for k, v in T.items() if v[4] is not None]),
             'get_states': lambda: [st(k) for k in now], 'auth/current_user': lambda: dict(id='u', name='Nyx', is_admin=bool(how.get('admin'))), 'get_config': lambda: dict(external_url=how.get('outside'), internal_url=None, location_name='Test house')}.get(t)
        await w.send_json(dict(id=m['id'], type='result', success=r is not None, result=r() if r else None))
    return w
async def tune(q):
    how.clear(); how.update({k: v for k, v in q.query.items() if v})
    if how.get('revoke'): refresh.clear(); access.clear()
    if how.get('expire'): access.clear()
    if how.get('off'): now[how['off']][0] = 'unavailable'
    if how.get('name'): i, n = how['name'].split('|'); now[i][1]['friendly_name'] = n
    if how.get('reset'):
        for k, v in T.items(): now[k] = [v[0], dict(v[1])]
    return web.json_response({k: v[0] for k, v in now.items()})
async def providers(q): return web.json_response({'providers': [dict(name='Home Assistant Local', id=None, type='homeassistant')]})
app = web.Application(); app.add_routes([web.get('/auth/authorize', authorize), web.post('/auth/token', token), web.post('/auth/revoke', revoke), web.get('/auth/providers', providers),
    web.get('/api/states', states), web.get('/api/states/{id}', states), web.post('/api/services/{d}/{s}', service), web.get('/api/websocket', ws), web.get('/_how', tune)])
if __name__ == '__main__': web.run_app(app, host='0.0.0.0' if '--open' in sys.argv else '127.0.0.1', port=PORT, print=None)
