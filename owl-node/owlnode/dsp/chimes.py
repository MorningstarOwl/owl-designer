"""The timer alarm's sounds, synthesized here (no sample files, no borrowed tunes): one loopable cycle each, as raw
s16 mono PCM at RATE, peak -3 dBFS. The household picked the first four from an audition of seven (2026-12-08);
`beeps` is the plain alarm the satellite first shipped with.

    music-box-lullaby  a little music-box phrase that ends on a question (the default)
    kalimba-wake-up    a bouncy tune on a thumb piano
    starlight-bells    slow, soft falling celesta (gentle: night, the bedroom)
    sparkle-harp       a magic glissando, two high dings and a shimmer
    beeps              four plain 880 Hz beeps

pcm(name) renders a sound once (pure Python: well under a second on a Pi 5) and keeps it.
"""
import functools, math, random, struct

RATE = 48000
DEFAULT = "music-box-lullaby"


def midi(n):
    return 440.0 * 2 ** ((n - 69) / 12)


def tone(f, dur, partials, attack=0.003, release=0.02):
    """partials: [(ratio, amp, decay_s or None)], each an exponentially decaying sine."""
    n = int(dur * RATE)
    out = [0.0] * n
    for r, a, dec in partials:
        w = 2 * math.pi * f * r / RATE
        if w >= math.pi:                           # above Nyquist: leave it out
            continue
        k = math.exp(-1 / (dec * RATE)) if dec else 1.0
        g = a
        for i in range(n):
            out[i] += g * math.sin(w * (i + 1))
            g *= k
    for i in range(n):
        t = i / RATE
        out[i] *= min(1.0, t / attack, (dur - t) / release)
    return out


def music_box(f, dur=1.4):
    return tone(f, dur, [(1, 1.0, 0.9), (2, 0.35, 0.45), (4.2, 0.18, 0.12), (6.8, 0.06, 0.05)], 0.002, 0.05)


def bell(f, dur=1.6):
    return tone(f, dur, [(1, 1.0, 1.0), (2.76, 0.45, 0.4), (5.4, 0.22, 0.15), (8.93, 0.08, 0.06)], 0.002, 0.05)


def kalimba(f, dur=0.9, rnd=None):
    rnd = rnd or random.Random(1)
    t = tone(f, dur, [(1, 1.0, 0.35), (5.9, 0.25, 0.05), (2, 0.1, 0.15)], 0.001, 0.04)
    for i in range(min(400, len(t))):              # the tine's click
        t[i] += rnd.uniform(-1, 1) * math.exp(-i / 60) * 0.25
    return t


class _Mix:
    def __init__(self, secs):
        self.buf = [0.0] * int(secs * RATE)

    def add(self, t0, samples, gain=1.0):
        b, i0 = self.buf, int(t0 * RATE)
        for i, s in enumerate(samples[:max(0, len(b) - i0)]):
            b[i0 + i] += s * gain

    def pcm(self):
        peak = max(1e-9, max(abs(x) for x in self.buf))
        k = 32767 * 10 ** (-3 / 20) / peak
        return b"".join(struct.pack("<h", int(max(-32767, min(32767, x * k)))) for x in self.buf)


def _music_box_lullaby():
    m = _Mix(3.6)
    notes = [(76, 0.0), (83, 0.22), (80, 0.44), (78, 0.66), (76, 0.88), (78, 1.1), (80, 1.32), (83, 1.54),
             (85, 1.98), (83, 2.2)]
    for k, (n, t) in enumerate(notes):
        m.add(t, music_box(midi(n)), 0.8)
        if k in (0, 4, 8):
            m.add(t, music_box(midi(n - 12), 1.6), 0.35)
    return m.pcm()


def _kalimba_wake_up():
    m, rnd = _Mix(2.8), random.Random(1)
    for n, t in [(74, 0.0), (78, 0.16), (81, 0.32), (86, 0.48), (85, 0.72), (81, 0.88), (83, 1.04), (86, 1.28),
                 (90, 1.44)]:
        m.add(t, kalimba(midi(n), rnd=rnd), 0.7)
    return m.pcm()


def _starlight_bells():
    m = _Mix(4.2)
    for n, t in [(93, 0.0), (88, 0.35), (91, 0.7), (86, 1.05), (88, 1.4), (84, 1.75), (86, 2.1), (81, 2.6)]:
        m.add(t, bell(midi(n), 1.4), 0.55)
    m.add(2.6, bell(midi(69), 1.6), 0.3)
    return m.pcm()


def _sparkle_harp():
    m, rnd = _Mix(3.0), random.Random(3)
    for k, n in enumerate([72, 74, 76, 79, 81, 84, 86, 88, 91, 93, 96]):
        m.add(0.06 * k, bell(midi(n), 1.2), 0.45)
    m.add(0.95, bell(midi(96), 1.6), 0.8)
    m.add(1.25, bell(midi(100), 1.6), 0.7)
    for k in range(10):                            # the shimmer: tiny high glints
        m.add(1.3 + 0.08 * k, bell(midi(rnd.choice([103, 105, 108])), 0.3), 0.12)
    return m.pcm()


def _beeps(hz=880.0):
    """Four bright beeps, then a rest (1.5 s in all)."""
    out = bytearray()
    for _ in range(4):
        n, fade = int(RATE * 0.12), max(1, int(RATE * 0.005))
        for i in range(n):
            env = min(1.0, i / fade, (n - 1 - i) / fade)
            s = 0.7 * math.sin(2 * math.pi * hz * i / RATE) + 0.3 * math.sin(4 * math.pi * hz * i / RATE)
            out += struct.pack("<h", int(32767 * 0.7 * env * s))
        out += b"\x00\x00" * int(RATE * 0.08)
    out += b"\x00\x00" * int(RATE * 0.7)
    return bytes(out)


SOUNDS = {"music-box-lullaby": _music_box_lullaby, "kalimba-wake-up": _kalimba_wake_up,
          "starlight-bells": _starlight_bells, "sparkle-harp": _sparkle_harp, "beeps": _beeps}
NAMES = list(SOUNDS)


@functools.lru_cache(maxsize=None)
def pcm(name):
    """One cycle of the named sound (raw s16 mono at RATE). KeyError for an unknown name."""
    return SOUNDS[name]()
