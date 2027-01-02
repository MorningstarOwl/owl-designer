"""voice.ptt in wake-word mode (the avatar's tap to talk): with the on-device engine it starts the same command run a
detection does; it is refused while a run is in flight and with HA's own wake word stage. Drives Voice.ptt with a fake
link (no PipeWire, no HA)."""
import os, sys, threading, unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import voice as V  # noqa: E402


class FakeVoice:
    _hush_lost = V.Voice._hush_lost
    ptt = V.Voice.ptt
    _tap_ok = V.Voice._tap_ok
    _tap = V.Voice._tap
    _start_command = V.Voice._start_command
    _silence_alarm = V.Voice._silence_alarm
    _alarm = None                      # no timer ringing

    def _say_lost(self, code):
        pass

    def __init__(self, phase="wake", state="wake", connected=True):
        self.lock = threading.RLock()
        self.ha_connected, self.ha_enabled, self.port = True, True, 10700
        self.wake, self.wake_model, self.max_listen_s = True, "hey_mycroft", 10
        self._phase, self._play, self.state = phase, None, state
        self.runs, self.timings, self.run_started = 0, {"wake_on": 1.0}, 0
        self.last_text = self.last_reply = self.last_error = ""
        self.connected, self.sent, self.chimes = connected, [], 0

    def _send(self, typ, data=None, payload=b"", link=None, droppable=False):
        if not self.connected:
            raise ConnectionError("no link")
        self.sent.append((typ, data))

    def _set(self, **kw):
        for k, v in kw.items():
            setattr(self, k, v)

    def _chime(self):
        self.chimes += 1

    def _log(self, *a):
        pass


class TapInWakeMode(unittest.TestCase):
    def test_tap_starts_a_command_run(self):
        v = FakeVoice()
        r = v.ptt(source="avatar")
        self.assertTrue(r["ok"])
        self.assertEqual((v._phase, v.state, v.chimes, v.runs), ("command", "listening", 1, 1))
        self.assertEqual([t for t, _ in v.sent], ["detection", "run-pipeline", "audio-start"])
        self.assertEqual(v.sent[0][1]["name"], "hey_mycroft")
        self.assertEqual(v.sent[1][1]["start_stage"], "asr")

    def test_already_listening_is_a_no_op(self):
        v = FakeVoice(phase="command", state="listening")
        r = v.ptt()
        self.assertEqual((r["ok"], r.get("note")), (True, "already listening"))
        self.assertEqual(v.sent, [])

    def test_refused_while_a_run_is_in_flight(self):
        for st in ("processing", "responding"):
            v = FakeVoice(state=st)
            with self.assertRaises(RuntimeError):
                v.ptt()
            self.assertEqual((v.sent, v._phase), ([], "wake"), st)
        v = FakeVoice()
        v._play = object()                       # a reply or announcement is playing
        with self.assertRaises(RuntimeError):
            v.ptt()

    def test_refused_with_has_wake_word_stage(self):
        v = FakeVoice(phase=None)                # OWL_VOICE_WAKE_ENGINE=ha: the mic streams to HA's wake stage
        with self.assertRaises(RuntimeError):
            v.ptt()
        self.assertEqual(v.sent, [])

    def test_ha_gone_reports_and_stays_in_wake(self):
        v = FakeVoice(connected=False)
        with self.assertRaises(RuntimeError):
            v.ptt()
        self.assertEqual(v._phase, "wake")
        self.assertIn("not connected", v.last_error)


if __name__ == "__main__":
    unittest.main()
