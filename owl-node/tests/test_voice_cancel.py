"""A cancelled run is not answered (2026-12-22): a tap on Nyx's screen while she listens ends the run, and what
Home Assistant still sends for it — the transcript of a half-heard sentence, the reply text, its audio, an error —
is dropped instead of being spoken. Wyoming has no abort, so this is the only place the turn can be ended.

Drives the real Voice.cancel / Voice._handle / Voice._end_command / Voice._start_command with no HA and no PipeWire.
"""
import os, sys, threading, time, unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import voice as V  # noqa: E402


class FakeVoice:
    _hush_lost = V.Voice._hush_lost
    cancel, _handle, _end_command, _start_command = (V.Voice.cancel, V.Voice._handle, V.Voice._end_command,
                                                     V.Voice._start_command)
    _tap_ok = V.Voice._tap_ok
    block_id = None
    wake_model = "hey_jarvis"
    max_listen_s = 10

    def __init__(self, state="listening", phase="command", wake=True):
        self.lock = threading.RLock()
        self.state, self._phase, self.wake = state, phase, wake
        self.run_started, self._cmd_until = time.time(), time.time() + 10
        self.timings = {"detection": time.time()}
        self.cancelled, self.cancelled_at = False, 0.0
        self._play, self._detector, self._announce = None, None, False
        self._link = object()
        self.sent, self.logs, self.stops, self.aborted = [], [], [], []

    def _send(self, typ, data=None, payload=b"", link=None, droppable=False):
        self.sent.append(typ)

    def _set(self, **kw):
        with self.lock:
            for k, v in kw.items():
                setattr(self, k, v)

    def _log(self, msg):
        self.logs.append(msg)

    def _silence_alarm(self, *a, **k):
        return False

    def _chime(self):
        pass

    def _stop_listening(self, why):
        self.stops.append(why)                      # (the real one closes a pw-record; nothing to close here)

    def _abort_play(self, why="stopped"):
        self.aborted.append(why)
        self._play = None


class CancelTest(unittest.TestCase):
    def test_a_wake_word_command_run_ends_and_its_answer_is_dropped(self):
        v = FakeVoice()
        r = v.cancel("test")
        self.assertTrue(r["cancelled"])
        self.assertEqual(v._phase, "wake")                 # back to the local detector ...
        self.assertIn("audio-stop", v.sent)                # ... with HA's command stream closed
        self.assertEqual(v.stops, [])                      # and the detector's own mic left alone
        self.assertEqual(v.state, "wake")
        self.assertTrue(v.cancelled)

        v._handle("transcript", {"text": "set the thermo"}, b"")
        v._handle("synthesize", {"text": "Sure, the thermostat is"}, b"")
        v._handle("audio-start", {"rate": 22050, "width": 2, "channels": 1}, b"")
        v._handle("error", {"code": "pipeline-aborted"}, b"")
        self.assertEqual(v.state, "wake")                  # nothing of it reached her face or the speaker
        self.assertEqual(getattr(v, "last_text", ""), "")
        self.assertEqual(getattr(v, "last_reply", ""), "")
        self.assertIsNone(v._play)                         # the reply's audio never reached a player
        self.assertTrue(any(l.startswith("dropped transcript") for l in v.logs))
        self.assertTrue(any(l.startswith("dropped synthesize") for l in v.logs))

    def test_a_new_run_is_not_dropped(self):
        v = FakeVoice()
        v.cancel("test")
        v._start_command("hey_jarvis")                     # she hears her word again
        self.assertFalse(v.cancelled)
        self.assertEqual(v.state, "listening")
        v._handle("transcript", {"text": "turn off the lamp"}, b"")
        self.assertEqual(v.state, "processing")
        self.assertEqual(v.last_text, "turn off the lamp")

    def test_a_push_to_talk_window_is_closed(self):
        v = FakeVoice(state="listening", phase=None, wake=False)
        r = v.cancel("test")
        self.assertTrue(r["cancelled"])
        self.assertEqual(v.stops, ["cancelled"])           # no wake-word detector to keep alive: the mic closes
        self.assertEqual(v.state, "idle")

    def test_nothing_to_cancel(self):
        v = FakeVoice(state="wake", phase="wake")
        r = v.cancel("test")
        self.assertFalse(r["cancelled"])
        self.assertEqual(v.stops, [])
        self.assertFalse(any(l.startswith("run cancelled") for l in v.logs))

    def test_a_new_run_waits_for_ha_to_finish_the_cancelled_one(self):
        """The 2026-12-22 wedge: a run started 3 s after a cancel left HA's satellite stuck in `listening` and every
        later run got no audio at all, until the Wyoming link was dropped. The cancelled run is still HA's run."""
        v = FakeVoice()
        v.cancel("test")
        with self.assertRaises(RuntimeError):
            v._tap_ok()                                    # a tap now would start the run that hangs HA
        v._handle("synthesize", {"text": "Sure"}, b"")
        v._handle("audio-stop", {}, b"")                   # HA's reply for the cancelled run is over
        self.assertFalse(v.cancelled)
        self.assertIs(v._tap_ok(), True)                   # now a new run is safe

    def test_the_wait_ends_on_its_own_if_ha_says_nothing(self):
        v = FakeVoice()
        v.cancel("test")
        v.cancelled_at -= V.CANCEL_SETTLE_S + 0.1          # HA never answered the cancelled run
        self.assertIs(v._tap_ok(), True)

    def test_cancel_stops_a_reply_that_is_playing(self):
        v = FakeVoice(state="responding", phase="wake")

        class Reply:
            killed = False

            def kill(self):
                self.killed = True
                return True

        v._play = Reply()
        r = v.cancel("test")
        self.assertTrue(r["cancelled"])
        self.assertTrue(v._play is None)
        self.assertEqual(v.aborted, ["cancelled"])
        self.assertEqual(v.state, "wake")


if __name__ == "__main__":
    unittest.main()
