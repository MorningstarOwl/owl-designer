"""The thinking cue: soft pulses while a run waits for HA's reply. Drives Voice._thinker with fake run timings (no
PipeWire, no HA) and checks when the cue fires, that it repeats and caps, and that a reply, an error or a new run stops
or restarts it."""
import os, struct, sys, threading, time, unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import voice as V  # noqa: E402


class FakeVoice:
    _thinker = V.Voice._thinker

    def __init__(self):
        self.lock = threading.RLock()
        self._halt = threading.Event()
        self.state, self.timings, self.run_started = "wake", {}, 0
        self.cues = []

    def _play_cue(self, pcm, volume, what):
        self.cues.append((time.time(), volume, what))


class ThinkingCue(unittest.TestCase):
    def setUp(self):
        self.saved = V.THINK_ON, V.THINK_DELAY_S, V.THINK_REPEAT_S, V.THINK_MAX
        V.THINK_ON, V.THINK_DELAY_S, V.THINK_REPEAT_S, V.THINK_MAX = True, 0.5, 0.5, 3
        self.v = FakeVoice()
        self.t = threading.Thread(target=self.v._thinker, daemon=True)
        self.t.start()

    def tearDown(self):
        self.v._halt.set()
        self.t.join(2)
        V.THINK_ON, V.THINK_DELAY_S, V.THINK_REPEAT_S, V.THINK_MAX = self.saved

    def start_run(self, **timings):
        now = time.time()
        with self.v.lock:
            self.v.run_started = now
            self.v.timings = dict({"detection": now}, **{k: now + dt for k, dt in timings.items()})
            self.v.state = "processing"
        return now

    def test_fires_after_delay_repeats_and_caps(self):
        t0 = self.start_run(mic_closed=0.0)
        time.sleep(0.35)
        self.assertEqual(self.v.cues, [], "no cue before THINK_DELAY_S")
        time.sleep(2.4)
        self.assertEqual(len(self.v.cues), 3, "THINK_MAX cues, then silence")
        self.assertGreaterEqual(self.v.cues[0][0] - t0, 0.5)
        self.assertGreaterEqual(self.v.cues[1][0] - self.v.cues[0][0], 0.25)
        self.assertIn("thinking", self.v.timings)

    def test_reply_stops_it(self):
        self.start_run(mic_closed=0.0)
        time.sleep(0.8)
        self.assertEqual(len(self.v.cues), 1)
        with self.v.lock:
            self.v.timings["synthesize"] = time.time()
        time.sleep(1.2)
        self.assertEqual(len(self.v.cues), 1)

    def test_error_or_other_state_is_silent(self):
        self.start_run(mic_closed=0.0, error=0.1)
        time.sleep(1.0)
        self.assertEqual(self.v.cues, [])
        self.start_run(mic_closed=0.0)
        with self.v.lock:
            self.v.state = "wake"
        time.sleep(1.0)
        self.assertEqual(self.v.cues, [])

    def test_no_end_of_speech_yet_is_silent(self):
        self.start_run()
        time.sleep(1.0)
        self.assertEqual(self.v.cues, [])

    def test_new_run_restarts_the_count(self):
        self.start_run(mic_closed=0.0)
        time.sleep(2.2)
        self.assertEqual(len(self.v.cues), 3)
        self.start_run(transcript=0.0)
        time.sleep(0.8)
        self.assertEqual(len(self.v.cues), 4)

    def test_off_switch(self):
        self.v._halt.set()
        self.t.join(2)
        V.THINK_ON = False
        self.v = FakeVoice()
        self.t = threading.Thread(target=self.v._thinker, daemon=True)
        self.t.start()
        self.start_run(mic_closed=0.0)
        time.sleep(1.0)
        self.assertEqual(self.v.cues, [])


class Sound(unittest.TestCase):
    def test_pcm_is_short_and_soft(self):
        pcm = V.think_pcm()
        secs = len(pcm) / (V.CUE_RATE * 2)
        self.assertTrue(0.2 < secs < 0.5, secs)
        peak = max(abs(x) for (x,) in struct.iter_unpack("<h", pcm))
        self.assertLess(peak, 32767 * 0.7)
        self.assertEqual(struct.unpack("<h", pcm[:2])[0], 0, "fades in from silence")


if __name__ == "__main__":
    unittest.main()
