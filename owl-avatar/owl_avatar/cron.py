"""An alarm's days: as bits (Monday 1, Tuesday 2 ... Sunday 64; 0 rings once, as on the phone) and as the cron schedule
hermes-timers keeps ("30 6 * * 1-5"). Pure functions, no pygame."""
import datetime

ONCE, WEEKDAYS, WEEKENDS, EVERY_DAY = 0, 31, 96, 127
NAMES = ("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
_CRON = {n: i for i, n in enumerate(("sun", "mon", "tue", "wed", "thu", "fri", "sat"))}


def _dow(field):
    """A cron day-of-week field as bits, or None when it's more than that."""
    if field in ("*", "?"):
        return EVERY_DAY
    bits = 0
    for part in field.lower().split(","):
        a, _, b = part.partition("-")
        try:
            a = _CRON.get(a, a)
            b = _CRON.get(b, b) if b else a
            a, b = int(a), int(b)
        except ValueError:
            return None
        if not (0 <= a <= 7 and 0 <= b <= 7):
            return None
        if b < a:
            b += 7
        for d in range(a, b + 1):
            bits |= 1 << ((d - 1) % 7)
    return bits


def parse(schedule):
    """(hour, minute, days) of a cron schedule that is a time on certain days, else None."""
    f = (schedule or "").split()
    if len(f) != 5 or f[2] != "*" or f[3] != "*" or not (f[0].isdigit() and f[1].isdigit()):
        return None
    days = _dow(f[4])
    if not days or int(f[1]) > 23 or int(f[0]) > 59:
        return None
    return int(f[1]), int(f[0]), days


def schedule(hour, minute, days):
    """What hermes-timers takes: "6:30am" for once, else a cron line."""
    if not days:
        return f"{hour % 12 or 12}:{minute:02d}{'am' if hour < 12 else 'pm'}"
    if days == EVERY_DAY:
        dow = "*"
    elif days == WEEKDAYS:
        dow = "1-5"
    else:
        dow = ",".join(str(d) for d in sorted((i + 1) % 7 for i in range(7) if days >> i & 1))
    return f"{minute} {hour} * * {dow}"


def say(days):
    if days == ONCE:
        return "Once"
    if days == EVERY_DAY:
        return "Every day"
    if days == WEEKDAYS:
        return "Weekdays"
    if days == WEEKENDS:
        return "Weekends"
    return ", ".join(n for i, n in enumerate(NAMES) if days >> i & 1)


def day_name(at, now):
    """Today, Tomorrow, else "Mon Dec 28"."""
    d, today = datetime.date.fromtimestamp(at), datetime.date.fromtimestamp(now)
    if d == today:
        return "Today"
    if d == today + datetime.timedelta(days=1):
        return "Tomorrow"
    return d.strftime("%a %b %-d")


def say_minute(minute, clock24=False):
    h, m = divmod(minute, 60)
    return f"{h:02d}:{m:02d}" if clock24 else f"{h % 12 or 12}:{m:02d} {'AM' if h < 12 else 'PM'}"
