"""No answer came: she says so, once, and only when she was really asked something (voice.py _say_lost). The error codes are the ones
Home Assistant's assist_pipeline sends."""
import os, socket, sys, threading, time, unittest
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import voice as V  # noqa: E402

PCM = (b"\0\0" * 2205, 22050, 2, 1)
LINES = (V.LOST_SAY, V.LATE_SAY, V.MUTE_SAY)


class Player:
    """pw-play that plays until it is let go (or killed)."""
    made = []

    def __init__(self, cmd, **kw):
        self.cmd, self.data, self.gone = cmd, b"", threading.Event()
        self.stdin = self
        Player.made.append(self)

    def write(self, b):
        self.data += b

    def flush(self):
        pass

    def close(self):
        pass

    def wait(self, timeout=None):
        if not self.gone.wait(timeout):
            raise V.subprocess.TimeoutExpired("pw-play", timeout)

    def kill(self):
        self.gone.set()


class FakeVoice:
    for _n in ("_handle", "_say_lost", "_speak_lost", "_lost_done", "_hush_lost", "_in_flight", "_speech", "_say_pcm", "_render_lines", "_start_play",
               "_abort_play", "_reply_done", "_reply_busy", "_finish_play", "_play_chunk", "cancel", "ptt", "_serve", "_take_over", "_link_dead",
               "_release_play", "_away_listen", "_away_guard", "_ringing", "_tap_ok", "_lost_after_pause"):
        locals()[_n] = getattr(V.Voice, _n)
    _spawn = Player

    def __init__(self, ready=True, text=" turn on the tree", state="processing", **timings):
        self.lock, self._halt = threading.RLock(), threading.Event()
        self.wake, self._phase, self.cancelled, self.state = True, "wake", False, state
        self.timings, self.last_text, self.last_reply = dict({"detection": time.time()}, **timings), text, ""
        self.timer_say, self.tts, self.tts_voice = "Time's up!", "192.0.2.1:10201", "f-witty"
        self._say_cache = {(t, self.tts, self.tts_voice): PCM for t in LINES} if ready else {}
        self._play = self._link = self._rec = None
        self.ha_connected = self.ha_enabled = self.wake_wanted = True
        self.wake_engine, self.ha_ip, self.port, self.last_error = "local", None, 10700, ""
        self._links, self.logged, self.alarm_stops = set(), [], 0

    def _set(self, **kw):
        self.__dict__.update(kw)

    def _log(self, m):
        self.logged.append(m)

    def _send(self, *a, **k):
        pass

    def _rearm_wake(self, why):
        pass

    def _end_command(self, why):
        pass

    def _stop_listening(self, why):
        pass

    def _silence_alarm(self, why):
        return False

    def set_wake(self, on, source=""):
        self.wake = bool(on)
        if not on and source != "HA disconnected":
            self._abort_play(source)
        self.state = "idle"

    def ha_may_run(self, ip):
        return True

    def reply_node(self):
        return "owl-vrep-in"

    def mic_node(self):
        return "owl-aec"

    def wake_ids(self):
        return ("hey_nyx",)

    def said(self):
        return [line for m in self.logged for line in LINES if "saying " + repr(line) in m]


class Lost(unittest.TestCase):
    def setUp(self):
        Player.made = []
        t = mock.patch.object(V, "tts", side_effect=AssertionError("the TTS must not be asked now"))
        t.start()
        self.addCleanup(t.stop)
        self.addCleanup(lambda: [p.kill() for p in Player.made])

    def until(self, cond, what, timeout=5):
        end = time.time() + timeout
        while not cond():
            self.assertLess(time.time(), end, what)
            time.sleep(0.01)

    def after(self, v, code):
        v._handle("error", {"code": code, "text": "x"}, b"")
        return v.said()

    def test_her_brain_is_away(self):
        v = FakeVoice()
        self.assertEqual(self.after(v, "intent-failed"), [V.LOST_SAY])
        self.until(lambda: Player.made and Player.made[0].data == PCM[0], "the line was played")
        self.assertIn("owl-vrep-in", Player.made[0].cmd)
        Player.made[0].kill()
        self.until(lambda: v._play is None, "she listens for her word again afterwards")

    def test_home_assistant_finds_it_missing_before_it_listens(self):
        for code in ("intent-not-supported", "intent-agent-not-found", "tts-not-supported", "validation-error", "stt-provider-missing", "stt-stream-failed"):
            self.assertEqual(self.after(FakeVoice(text="", state="listening"), code), [V.LOST_SAY], code)

    def test_nothing_was_asked(self):
        for code in V.NOTHING_ASKED:
            self.assertEqual(self.after(FakeVoice(), code), [], code)
        v = FakeVoice()
        v.timings = {"wake_on": 1.0}                                        # nobody called her
        self.assertEqual(self.after(v, "wake-stream-failed"), [])
        v = FakeVoice(text="")
        v._say_lost("timeout")                                              # a false wake: no words, no speech
        self.assertEqual(v.said(), [])

    def test_too_late(self):
        v = FakeVoice()
        v._say_lost("timeout")
        self.assertEqual(v.said(), [V.LATE_SAY])
        v = FakeVoice(text="", voice_started=time.time())                   # speech to text hangs
        v._say_lost("timeout")
        self.assertEqual(v.said(), [V.LATE_SAY])

    def test_her_voice_is_away(self):
        v = FakeVoice()
        v._handle("synthesize", {"text": "It is on."}, b"")                 # the answer came, its audio never does
        v._say_lost("timeout")
        self.assertEqual(v.said(), [V.MUTE_SAY])

    def test_once_per_run_and_never_over_a_reply_or_after_a_cancel(self):
        v = FakeVoice()
        self.after(v, "intent-failed")
        v._say_lost("timeout")
        self.assertEqual(self.after(v, "timeout"), [V.LOST_SAY])
        v = FakeVoice()
        v._handle("audio-start", {}, b"")
        self.assertEqual(self.after(v, "timeout"), [])
        v = FakeVoice()
        v.cancelled, v.cancelled_at = True, time.time()
        self.assertEqual(self.after(v, "intent-failed"), [])
        v = FakeVoice()
        v.alarm_ringing = lambda: True
        self.assertEqual(self.after(v, "intent-failed"), [])

    def test_a_late_answer_waits_for_the_line(self):
        v = FakeVoice()
        v._say_lost("timeout")
        self.until(lambda: Player.made, "the line plays")
        v._handle("audio-start", {}, b"")
        v._handle("audio-chunk", {}, b"\1\1" * 100)
        v._handle("audio-stop", {}, b"")
        time.sleep(0.1)
        self.assertEqual((len(Player.made), Player.made[0].gone.is_set()), (1, False))
        Player.made[0].kill()
        self.until(lambda: len(Player.made) == 2 and Player.made[1].data, "then the answer")

    def test_a_tap_or_a_cancel_stops_the_line(self):
        for stop in (lambda v: v.cancel("tap"), lambda v: v.ptt("tap")):
            v = FakeVoice()
            v._tap = lambda source: {"ok": True}
            self.after(v, "intent-failed")
            v.state = "wake"
            self.assertTrue(stop(v)["ok"])
            self.assertIsNone(v._play)
            self.assertFalse(v.cancelled, "there was no run to drop")

    def test_a_cancel_stops_the_line_and_the_answer_behind_it(self):
        v = FakeVoice()
        v._say_lost("timeout")
        self.until(lambda: Player.made, "the line plays")
        v._handle("audio-start", {}, b"")
        v._handle("audio-chunk", {}, b"\1\1" * 100)
        self.assertTrue(v.cancel("tap")["cancelled"])
        self.assertTrue(Player.made[0].gone.is_set())
        self.assertIsNone(v._play)
        self.assertTrue(v.cancelled, "the rest of the answer is dropped")

    def test_a_mute_says_nothing(self):
        v = FakeVoice()
        v._handle("pause-satellite", {}, b"")
        self.assertEqual(v.said(), [])
        v.ha_connected = True                                                # unmuted: a new link within seconds
        with mock.patch.object(V, "PAUSED_BACK_S", 0.0):
            v._lost_after_pause(v.timings)
        self.assertEqual(v.said(), [])

    def test_a_cancel_before_the_late_answer_sounds(self):
        v = FakeVoice()
        v._say_lost("timeout")
        v._handle("synthesize", {"text": "It is on."}, b"")
        self.assertTrue(v.cancel("api")["cancelled"])
        v._handle("audio-start", {}, b"")
        self.assertIsNone(v._play, "the cancelled answer stays unspoken")

    def test_off_and_on_again(self):
        for connected in (True, False):                                     # muted in Home Assistant, and Home Assistant away
            v = FakeVoice(state="idle")
            v.ha_connected, v.ha_enabled, v.wake, v._was_linked, v.wake_model = connected, False, False, True, "hey_nyx"
            v._remember = lambda on: setattr(v, "wake_wanted", on)
            heard = threading.Event()
            v._away_listen = heard.set
            V.Voice.set_wake(v, False)
            self.assertFalse(v.wake_wanted)
            if connected:
                with self.assertRaises(RuntimeError):
                    V.Voice.set_wake(v, True)
            else:
                V.Voice.set_wake(v, True)
                self.assertTrue(heard.wait(2), "she listens for her word again")
            self.assertTrue(v.wake_wanted)

    def test_without_a_recording_she_stays_quiet_and_says_why_in_the_log(self):
        with mock.patch.object(V.config, "STATE_DIR", "/nonexistent"):
            v = FakeVoice(ready=False)
            self.assertEqual(self.after(v, "intent-failed"), [])
        self.assertEqual(Player.made, [])
        self.assertTrue(any("no spoken line" in m for m in v.logged))

    # -------------------------------------------------- Home Assistant goes away
    def serve(self, v, events=()):
        """A real link; the other end sends `events` and hangs up."""
        a, b = socket.socketpair()
        with mock.patch.object(V.Voice, "_away_listen"), mock.patch.object(FakeVoice, "_away_listen", lambda s: s.__dict__.update(away=True)):
            t = threading.Thread(target=v._serve, args=(a, ("192.168.1.172", 1)), daemon=True)
            t.start()
            b.sendall(V.encode_event("run-satellite", {}))
            self.until(lambda: v._link is not None, "connected")
            for typ, data in events:
                b.sendall(V.encode_event(typ, data))
            self.until(lambda: not events or any(f"ha -> {events[-1][0]}" in m for m in v.logged), "events arrived")
            b.close()
            t.join(5)
            time.sleep(0.05)
        self.assertFalse(t.is_alive())

    def test_it_breaks_off_in_the_middle_of_a_question(self):
        for events in ([("transcript", {"text": "what time is it"})], [("transcript", {"text": "what time is it"}), ("pause-satellite", {})]):
            v = FakeVoice(text="", state="listening")
            v._resume_if_wanted = lambda why: None
            with mock.patch.object(V, "PAUSED_BACK_S", 0.05):
                self.serve(v, events)
                self.until(v.said, "she says so")
            self.assertEqual(v.said(), [V.LOST_SAY], events)
            self.assertTrue(getattr(v, "away", False), "she listens for her word, to say so")

    def test_it_goes_away_while_nothing_is_asked(self):
        v = FakeVoice(text="", state="wake")
        v._resume_if_wanted = lambda why: None
        v.timings = {"wake_on": 1.0}
        self.serve(v)
        self.assertEqual(v.said(), [])
        self.assertTrue(v.away)

    def test_muted_stays_muted(self):
        v = FakeVoice(text="", state="idle")
        v._resume_if_wanted = lambda why: None
        v.wake, v.timings = False, {}
        self.serve(v, [("pause-satellite", {})])
        self.assertFalse(getattr(v, "away", False))

    def test_a_tap_while_it_is_away(self):
        v = FakeVoice(state="idle")
        v.ha_connected, v.wake = False, False
        v.cancelled = True                                                   # left over from an earlier run
        with self.assertRaises(RuntimeError):
            v.ptt("tap")
        self.assertEqual(v.said(), [V.LOST_SAY])
        self.assertTrue(v.ptt("tap")["ok"], "a second tap stops it")
        self.assertIsNone(v._play)

    def test_her_word_while_it_is_away(self):
        for off in (False, True):
            with self.subTest(switched_off=off):
                self.away(off)

    def away(self, off):
        r, w = os.pipe()

        class Rec:
            stdout, killed = os.fdopen(r, "rb"), False

            def poll(self):
                return 0 if self.killed else None

            def kill(self):
                if not self.killed:
                    self.killed = True
                    os.close(w)

            def wait(self, *a):
                pass

        class Hears:
            def __init__(self, ids):
                pass

            def process(self, buf, cutoff=None):
                return buf[:1] == b"N"

            def reset(self):
                pass

            close = reset

        v, rec = FakeVoice(state="idle"), Rec()
        v.ha_connected = v.wake = False
        with mock.patch.multiple(V, AWAY_AFTER_S=0.0, WakeSet=Hears, open_recorder=lambda *a: rec):
            t = threading.Thread(target=v._away_listen, daemon=True)
            t.start()
            os.write(w, b"x" * V.CHUNK)
            os.write(w, b"N" * V.CHUNK)
            self.until(lambda: v.said(), "she says so")
            self.assertEqual(v.said(), [V.LOST_SAY])
            self.assertTrue(v.mic_live, "the status shows the open microphone")
            if off:
                v._remember = lambda on: setattr(v, "wake_wanted", on)
                V.Voice.set_wake(v, False, source="api")                     # switched off meanwhile: the microphone closes
                self.assertFalse(v.wake_wanted)
            else:
                v.ha_connected = True                                        # back: the recorder is let go at once
            t.join(5)
        self.assertFalse(v.mic_live)
        self.assertFalse(t.is_alive())
        self.assertTrue(rec.killed)


if __name__ == "__main__":
    unittest.main()
