"""python3 test_guard.py: the rules without Hermes."""
import importlib.util, os, time
s = importlib.util.spec_from_file_location('g', os.path.join(os.path.dirname(os.path.abspath(__file__)), '__init__.py')); g = importlib.util.module_from_spec(s); s.loader.exec_module(g)
H = '[phone: Thursday, 24 December 2026, 10:00 AM MST; unlocked]\n'
n = ok = 0
def t(want, msg, *calls, age=0):
    global n, ok
    g._turns.clear(); g.on_message(user_message=msg, turn_id='t'); g._turns['t'][0] -= age
    for tool, a in calls: r = g.on_tool(tool_name=tool, args=a, turn_id='t')
    n += 1; good = (r is None) == want; ok += good
    if not good: print('X', want, msg[-40:], calls, r)
call = lambda d, s, **data: ('ha_call_service', dict(domain=d, service=s, **data))
tree = call('switch', 'turn_on', entity_id='switch.christmas_tree')
t(True, H + 'turn on the tree', tree)
t(True, H + 'x', call('light', 'turn_on', entity_id='light.block_lamp')); t(True, H + 'x', call('media_player', 'media_pause', entity_id='media_player.living_room_tv'))
t(True, H + 'x', ('ha_get_state', {'entity_id': 'climate.living_room_thermostat'})); t(True, 'x', ('searx_search', {'query': 'how to pick a lock.'})); t(True, 'x', ('get_weather', {}))
t(False, 'turn on the tree', tree); t(False, H.replace('; unlocked', '') + 'x', tree); t(False, H.replace('unlocked', 'locked') + 'x', tree)
t(False, 'hello\n' + H + 'x', tree); t(False, H.replace('unlocked]', 'locked] ; unlocked]') + 'x', tree); t(False, 'x', ('ha_get_state', {'entity_id': 'person.a'}))
t(False, H + 'x', tree, age=100); t(False, H + 'x', ('searx_search', {}), tree); t(False, H + 'x', ('read_webpage', {}), tree); t(True, H + 'x', ('searx_search', {}), ('ha_list_entities', {}))
for c in (call('lock', 'unlock', entity_id='lock.front_door_lock'), call('lock', 'open'), call('homeassistant', 'turn_on', entity_id='lock.front_door_lock'), call('homeassistant', 'toggle', data='{"entity_id": "LOCK.front_door_lock"}'),
          call('scene', 'apply', data={'entities': {'lock.front_door_lock': 'unlocked'}}), call('switch', 'turn_on', entity_id='switch.front_door_lock_auto_lock'), call('script', 'turn_on', entity_id='script.a', data={'variables': {'x': 'lock.unlock'}}),
          call('conversation', 'process', data={'text': 'open up'}), call('scene', 'apply', data={}), call('homeassistant', 'restart'), call('automation', 'reload'), call('shell_command', 'x'),
          ('ha_assist', {'command': 'turn on the tree'}), ('ha_get_state', {'entity_id': 'lock.front_door_lock'}), ('ha_new_tool', {})): t(False, H + 'x', c)
for hist, want in (([{'role': 'assistant', 'tool_calls': [{'function': {'name': 'searx_search'}}]}, {'role': 'tool', 'content': 'x'}], False), ([{'role': 'user', 'content': 'searx_search'}, {'role': 'assistant', 'content': 'hi'}], True)):
    g._turns.clear(); g.on_message(user_message=H + 'x', turn_id='t', conversation_history=hist); n += 1; ok += (g.on_tool(tool_name='ha_call_service', args=tree[1], turn_id='t') is None) == want
g._turns.clear(); n += 1; ok += g.on_tool(tool_name='ha_call_service', args=tree[1], turn_id='') is not None
n += 1; ok += g.on_tool(tool_name='ha_call_service', args=tree[1], turn_id='other') is not None
print(ok, 'of', n)
