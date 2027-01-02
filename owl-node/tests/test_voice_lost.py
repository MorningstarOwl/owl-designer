"""No answer came: she says so, once, and only when she was really asked something (voice.py _say_lost)."""
import os, sys, threading, time, unittest
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import voice as V  # noqa: E402

PCM = (b"\0\0" * 2205, 22050, 2, 1)


class FakeVoice:
    _handle, _say_lost, _speech, _say_pcm, _render_lines = (V.Voice._handle, V.Voice._say_lost, V.Voice._speech, V.Voice._say_pcm, V.Voice._render_lines)

    def __init__(self, ready=True, text=" turn on the tree"):
        self.lock, self._halt = threading.RLock(), threading.Event()
        self.wake, self._phase, self.cancelled, self.state = True, "wake", False, "processing"
        self.timings, self.last_text = {"detection": time.time()}, text
        self.timer_say, self.tts, self.tts_voice = "Time's up!", "192.0.2.1:10201", "f-witty"
        self._say_cache = {(t, self.tts, self.tts_voice): PCM for t in (V.LOST_SAY, V.MUTE_SAY)} if ready else {}
        self.logged = []

    def _set(self, **kw):
        self.__dict__.update(kw)

    def _log(self, m):
        self.logged.append(m)

    def _rearm_wake(self, why):
        pass

    def _end_command(self, why):
        pass

    def reply_node(self):
        return "owl-vrep-in"


class Lost(unittest.TestCase):
    def setUp(self):
        self.said = []
        p = mock.patch.object(V.subprocess, "run", lambda cmd, **k: self.said.append((cmd, k["input"])))
        p.start()
        self.addCleanup(p.stop)
        t = mock.patch.object(V, "tts", side_effect=AssertionError("the TTS must not be asked now"))
        t.start()
        self.addCleanup(t.stop)

    def error(self, v, code):
        v._handle("error", {"code": code, "text": "x"}, b"")
        for t in threading.enumerate():
            if t.name == "voice-lost-say":
                t.join(5)
        return " ".join(m for m in v.logged if "saying" in m)

    def test_her_brain_is_away(self):
        v = FakeVoice()
        self.assertIn(V.LOST_SAY, self.error(v, "intent-failed"))
        self.assertEqual(len(self.said), 1)
        self.assertIn("owl-vrep-in", self.said[0][0])
        self.assertEqual(self.said[0][1], PCM[0])

    def test_her_voice_is_away(self):
        self.assertIn(V.MUTE_SAY, self.error(FakeVoice(), "tts-failed"))

    def test_hearing_is_away(self):
        self.assertIn(V.LOST_SAY, self.error(FakeVoice(text=""), "stt-stream-failed"))

    def test_nothing_was_asked(self):
        for code in V.NOTHING_ASKED:
            self.assertEqual(self.error(FakeVoice(), code), "", code)
        self.assertEqual(self.error(FakeVoice(text=""), "intent-failed"), "")
        self.assertEqual(self.said, [])

    def test_once_per_run_and_never_over_a_reply_or_after_a_cancel(self):
        v = FakeVoice()
        self.error(v, "intent-failed")
        v._say_lost("timeout")
        self.error(v, "timeout")
        self.assertEqual(len(self.said), 1)
        v = FakeVoice()
        v.timings["reply_audio"] = time.time()
        self.error(v, "timeout")
        v = FakeVoice()
        v.cancelled, v.cancelled_at = True, time.time()
        self.error(v, "intent-failed")
        self.assertEqual(len(self.said), 1)

    def test_without_a_recording_she_stays_quiet_and_says_why_in_the_log(self):
        with mock.patch.object(V.config, "STATE_DIR", "/nonexistent"):
            v = FakeVoice(ready=False)
            self.error(v, "intent-failed")
        self.assertEqual(self.said, [])
        self.assertTrue(any("no spoken line" in m for m in v.logged))


if __name__ == "__main__":
    unittest.main()
