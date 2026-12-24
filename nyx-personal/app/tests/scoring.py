"""How the on-phone exams write down what she would do, and when that counts as right."""
import re

def shown(m):
    t, a = m['tool'], m['args']
    g = lambda k: str(a[k]) if k in a else None
    if t == 'timer': return 'timer ' + ('set ' + g('seconds') if a['action'] == 'set' else a['action'])
    if t == 'alarm':
        return 'alarm ' + a['action'] + (' ' + g('time') if g('time') else ' +' + g('seconds') if g('seconds') else '') + (' days=' + g('days') if g('days') else '')
    if t == 'volume': return 'volume ' + (g('level') or ('down' if a['by'] < 0 else 'up'))
    if t == 'flashlight': return 'flashlight ' + ('on' if a['on'] else 'off')
    if t == 'media': return 'media ' + a['action']
    if t == 'play': return 'play ' + a['what'] + (' @' + a['app'] if 'app' in a else '')
    if t == 'open': return 'open ' + a['app']
    if t == 'call': return 'call ' + (g('number') or a['who']) + (' ' + a['type'] if 'type' in a else '') + (' speaker' if 'speaker' in a else '')
    if t == 'find': return ('hours ' if 'hours' in a else 'find ') + a['what'] + (' ' + a['day'] if 'day' in a else '')
    if t == 'navigate': return 'navigate ' + a['where'] + (' ' + a['mode'] if 'mode' in a else '')
    on = lambda k, before=' ': before + g(k) if g(k) else ''
    if t == 'text': return 'text ' + a['who'] + ': ' + str(g('body')).replace('None', 'null')
    if t == 'reply': return 'reply' + on('who') + ': ' + (g('body') or 'null')
    if t == 'read_messages': return 'messages' + (' to' if g('sent') else '') + (on('who') or (' unread' if g('unread') else '')) + on('count', ' x')
    if t == 'contact': return 'contact ' + a['who'] + ' ' + a['what']
    if t == 'learn': return 'learn ' + a['relation'] + ' = ' + a['who']
    if t == 'calendar':
        days = on('from') + ('..' + a['to'] if g('to') and g('to') != g('from') else '') + on('part')
        x = a['action']
        if x == 'add': days = f" {g('title') or 'null'} |" + on('from') + on('time') + on('minutes', ' +') + (' all day' if g('all_day') else '')
        elif x == 'when': days = ' ' + a['what'] + ' |' + days
        elif x in ('move', 'remove'): days = f" {g('what') or 'null'} |" + on('on') + on('at') + (' >' + on('to_day') + on('to_time') + on('by') if x == 'move' else '')
        else: days += on('time')
        return 'cal ' + x + days
    return t

def bare(s):
    s = re.sub(r"['’]", "'", s.lower())
    return re.sub(r'\b(the|a|an|some|my) ', '', s).strip()

def choices(want):
    """a|b|c; but in "cal add Lunch | 2026-12-25" the bar belongs to the answer."""
    for part in re.split(r'(?<! )\|', want):
        yield from [part] if part.startswith('cal ') else part.split('|')

def right(got, want):
    # "cal read*": the rest depends on the day
    return any(w.strip().endswith('*') and bare(got).startswith(bare(w.strip()[:-1])) or bare(got) == bare(w) or w.strip() == 'chat' and got.startswith('chat') for w in choices(want))
