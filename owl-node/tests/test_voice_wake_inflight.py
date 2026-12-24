"""The on-device wake word is ignored while a run is in flight (command sent, reply not back): a repeated wake word
used to start a second run that made HA cancel the first one's answer. Drives Voice._local_step with a fake detector
(no PipeWire, no HA)."""
import os, sys, threading, unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import voice as V  # noqa: E402


class FakeDetector:
    id = ("hey_mycroft",)

    def __init__(self):
        self.fed, self.resets = 0, 0

    def process(self, buf):
        self.fed += 1
        return True                       # "hears" the wake word on every chunk

    def reset(self):
        self.resets += 1


class FakeVoice:
    _local_step = V.Voice._local_step
    _ringing, wake_ids = V.Voice._ringing, V.Voice.wake_ids

    def __init__(self, state):
        self.lock = threading.RLock()
        self._phase, self._play, self.state = "wake", None, state
        self._detector, self.wake_model, self.wake_model_2 = FakeDetector(), "hey_mycroft", "no_wake_word"
        self.detected = 0

    def _local_detected(self, det, pre=b""):
        self.detected += 1


class WakeWhileRunInFlight(unittest.TestCase):
    def test_ignored_while_processing_or_responding(self):
        for st in ("processing", "responding"):
            v = FakeVoice(st)
            v._local_step(b"\0" * V.CHUNK)
            self.assertEqual((v.detected, v._detector.fed), (0, 0), st)

    def test_heard_when_idle_and_detector_reset_after_a_run(self):
        v = FakeVoice("processing")
        v._local_step(b"\0" * V.CHUNK)
        v.state = "wake"                  # reply played / error / watchdog
        v._local_step(b"\0" * V.CHUNK)
        self.assertEqual((v.detected, v._detector.resets), (1, 1))
        v._local_step(b"\0" * V.CHUNK)    # no reset on the next chunk
        self.assertEqual((v.detected, v._detector.resets), (2, 1))


if __name__ == "__main__":
    unittest.main()
