"""What reaches Home Assistant when the wake word fires: the last moment of the mic first ("Hey Nyx, stop" said in one
breath lost its "st"), then the command. And while an alarm rings the wake word needs a lower score. Drives
Voice._local_step with a fake detector and link (no PipeWire, no HA)."""
import os, sys, threading, time, unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import sounds as S, voice as V  # noqa: E402


class Detector:
    id = ("hey_nyx",)

    def __init__(self, score, at):
        self.scores, self.n, self.threshold, self.score = score, 0, 0.95, score
        self.at = at

    def process(self, buf, cutoff=None):
        self.n += 1
        return self.n == self.at and self.scores > (self.threshold if cutoff is None else min(self.threshold, cutoff))

    def reset(self):
        pass


class FakeVoice:
    for _n in ("_local_step", "_ringing", "_local_detected", "_start_command", "wake_ids"):
        locals()[_n] = getattr(V.Voice, _n)

    def __init__(self, score=0.99, at=30, ringing=False):
        self.lock, self._phase, self._play, self.state = threading.RLock(), "wake", None, "wake"
        self.wake_model, self.wake_model_2, self._detector = "hey_nyx", "no_wake_word", Detector(score, at)
        self.wake_detections, self.timings, self.max_listen_s, self.sent = 0, {}, 12, []
        self.alarm_ringing = lambda: ringing
        self.cancelled = False

    def _send(self, typ, data=None, payload=b"", link=None, droppable=False):
        self.sent.append((typ, payload, droppable))

    def _set(self, **kw):
        self.__dict__.update(kw)

    def _log(self, *a):
        pass

    def _chime(self):
        pass

    def _silence_alarm(self, why):
        pass


def chunk(i):
    return bytes([i]) * V.CHUNK


class Preroll(unittest.TestCase):
    def test_the_moment_before_the_detection_goes_first_and_is_never_dropped(self):
        v = FakeVoice(at=30)
        for i in range(1, 33):
            v._local_step(chunk(i))
        types = [t for t, _, _ in v.sent]
        first = types.index("audio-chunk")
        self.assertEqual(types[:first], ["detection", "run-pipeline", "audio-start"])
        audio = b"".join(p for t, p, _ in v.sent if t == "audio-chunk")
        said = b"".join(chunk(i) for i in range(1, 33))
        self.assertEqual(audio, said[-(V.PREROLL_BYTES + 2 * V.CHUNK):])       # up to the detection, then the command
        self.assertEqual([d for t, _, d in v.sent if t == "audio-chunk"][-3:], [False, True, True])

    def test_nothing_from_before_her_own_reply(self):
        v = FakeVoice(at=3)
        v._local_step(chunk(1))
        v._local_step(chunk(2))
        v._play = object()
        v._local_step(chunk(9))                                                # her voice is playing
        v._play = None
        v._local_step(chunk(3))
        self.assertEqual(b"".join(p for t, p, _ in v.sent if t == "audio-chunk"), chunk(3))

    def test_a_tap_has_no_preroll(self):
        v = FakeVoice()
        v._local_step(chunk(1))
        v._start_command("hey_nyx")
        self.assertNotIn("audio-chunk", [t for t, _, _ in v.sent])


class Ringing(unittest.TestCase):
    def heard(self, score, ringing):
        v = FakeVoice(score=score, at=1, ringing=ringing)
        v._local_step(chunk(1))
        return v.wake_detections == 1

    def test_a_fainter_wake_word_counts_only_while_an_alarm_rings(self):
        self.assertFalse(self.heard(0.8, False))
        self.assertTrue(self.heard(0.8, True))
        self.assertFalse(self.heard(0.5, True))
        self.assertTrue(self.heard(0.96, False))

    def test_a_broken_answer_is_not_ringing(self):
        v = FakeVoice()
        v.alarm_ringing = lambda: 1 / 0
        self.assertFalse(v._ringing())


class QuietSince(unittest.TestCase):
    def test_when_a_block_went_quiet(self):
        p = S.Player(None, None, log=lambda *a: None)
        self.assertEqual(p.quiet_since(), {})
        p.playing["alarm1"] = {"stop": threading.Event(), "p": None}
        self.assertEqual(p.quiet_since(), {})
        p.stop("alarm1")
        self.assertAlmostEqual(p.quiet_since()["alarm1"], time.time(), delta=2)
        p.playing["alarm1"] = {"stop": threading.Event(), "p": None}
        self.assertEqual(p.quiet_since(), {})                                  # it rings again


if __name__ == "__main__":
    unittest.main()
