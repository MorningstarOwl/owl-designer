"""Timers: HA's timer-started / -updated / -cancelled / -finished events (a timer once ran out in silence, living room
2026-12-08, because the satellite ignored them). Drives Voice._handle the way HA does into a fake pw-play (no
PipeWire, no HA) and checks the list the status carries (the avatar's countdown), that a finished timer rings, and
that the wake word, a tap / PTT, a cancel or the time limit silences it."""
import os, subprocess, sys, tempfile, threading, time, unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import chimes, voice as V  # noqa: E402

# a fake pw-play: reads stdin as fast as it comes; argv[1] gets the byte count, argv[1].head the first 64 KiB
PLAYER = r"""
import os, sys
n, out, head = 0, sys.argv[1], b""
f = sys.stdin.buffer
while True:
    b = f.read1(65536)
    if not b:
        break
    if len(head) < 65536:
        head += b[:65536 - len(head)]
        open(out + ".head", "wb").write(head)
    n += len(b)
    open(out + ".tmp", "w").write(str(n))
    os.replace(out + ".tmp", out)
"""


class FakeVoice:
    _hush_lost = V.Voice._hush_lost
    _handle = V.Voice._handle
    _timer_list, _timer_event, _ring = V.Voice._timer_list, V.Voice._timer_event, V.Voice._ring
    _silence_alarm, _alarm_done, _drop_finished = V.Voice._silence_alarm, V.Voice._alarm_done, V.Voice._drop_finished
    ptt, set_timer_sound = V.Voice.ptt, V.Voice.set_timer_sound
    _render_lines = V.Voice._render_lines
    _say_pcm, _speech, _timer_alarm_status, set_timer_alarm = (V.Voice._say_pcm, V.Voice._speech,
                                                               V.Voice._timer_alarm_status, V.Voice.set_timer_alarm)

    def __init__(self, outdir):
        self._halt = threading.Event()
        self.lock = threading.RLock()
        self.state, self.timings, self.wake, self._phase = "wake", {}, True, None
        self.wake_detections, self.run_started = 0, None
        self.timers, self._alarm, self.timer_sound, self.wake_wanted = {}, None, "beeps", True
        self.remembered, self.cues = [], []
        self.ha_connected = self.ha_enabled = True
        self.players, self.logs, self.published, self.cmds = [], [], [], []
        self._outdir = outdir
        self.timer_alarm, self.timer_alarm_sound, self.timer_say, self.tts, self.tts_voice = "", "", "Time's up!", "", ""
        self._say_cache = {}

    def _spawn(self, cmd, **kw):
        self.cmds.append(cmd)
        out = os.path.join(self._outdir, f"player{len(self.players)}")
        self.players.append(out)
        return subprocess.Popen([sys.executable, "-c", PLAYER, out], **kw)

    def _set(self, **kw):
        with self.lock:
            for k, v in kw.items():
                setattr(self, k, v)
        self.published.append(self._timer_list())

    def _log(self, *a):
        self.logs.append(" ".join(str(x) for x in a))

    def _chime(self):
        pass

    def _tap_ok(self):
        return True

    def _tap(self, source):
        return {"ok": True, "state": "listening", "via": "wake"}

    def _remember(self, on):
        self.remembered.append((on, self.timer_sound) if not self.timer_alarm else (on, self.timer_alarm))

    def _play_cue(self, pcm, volume, what):
        self.cues.append((len(pcm), what))

    def reply_node(self):
        return "owl-test-sc"

    def wait_silent(self, timeout=5):
        end = time.time() + timeout
        while self._alarm is not None and time.time() < end:
            time.sleep(0.02)
        return self._alarm is None


class Timers(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.v = FakeVoice(self.tmp.name)
        self.saved = V.TIMER_RING_S

    def tearDown(self):
        self.v._silence_alarm("test over")
        self.v.wait_silent()
        V.TIMER_RING_S = self.saved
        self.tmp.cleanup()

    def start(self, tid="t1", secs=300, name=""):
        self.v._handle("timer-started", {"id": tid, "total_seconds": secs, "name": name, "start_minutes": secs // 60}, b"")

    def test_started_is_listed_with_its_countdown(self):
        t0 = time.time()
        self.start("a", 300, "pasta")
        self.start("b", 60)
        ts = self.v._timer_list()
        self.assertEqual([t["id"] for t in ts], ["b", "a"], "soonest first")
        a = ts[1]
        self.assertEqual((a["name"], a["total_s"], a["active"], a["ringing"]), ("pasta", 300, True, False))
        self.assertAlmostEqual(a["ends_at"], t0 + 300, delta=1)
        self.assertEqual(self.v._timer_list(now=t0 + 100)[1]["remaining_s"], 200)
        self.assertEqual(self.v._timer_list(now=t0 + 1000)[1]["remaining_s"], 0, "never negative")
        self.assertTrue(self.v.published, "the status is published (the avatar hears of it)")
        self.assertIsNone(self.v._alarm, "nothing rings yet")

    def test_updated_pause_resume_and_added_time(self):
        self.start("a", 300)
        self.v._handle("timer-updated", {"id": "a", "is_active": False, "total_seconds": 250}, b"")
        a = self.v._timer_list(now=time.time() + 100)[0]
        self.assertEqual((a["active"], a["remaining_s"], a["ends_at"]), (False, 250, None), "a paused timer stands still")
        self.v._handle("timer-updated", {"id": "a", "is_active": True, "total_seconds": 550}, b"")
        a = self.v._timer_list()[0]
        self.assertEqual((a["active"], a["remaining_s"], a["total_s"]), (True, 550, 550), "added time grows the total")

    def test_cancelled_leaves_the_list(self):
        self.start("a")
        self.start("b")
        self.v._handle("timer-cancelled", {"id": "a"}, b"")
        self.assertEqual([t["id"] for t in self.v._timer_list()], ["b"])
        self.assertIsNone(self.v._alarm)

    def test_finished_rings_into_the_reply_sink(self):
        self.start("a", 2)
        self.v._handle("timer-finished", {"id": "a"}, b"")
        a = self.v._timer_list()[0]
        self.assertEqual((a["ringing"], a["remaining_s"], a["active"]), (True, 0, False))
        self.assertIsNotNone(self.v._alarm)
        time.sleep(0.5)
        self.assertTrue(self.v._alarm.ringing())
        cmd = self.v.cmds[0]
        self.assertEqual(cmd[0], "pw-play")
        self.assertEqual(cmd[cmd.index("--target") + 1], "owl-test-sc")
        with open(self.v.players[0]) as f:
            self.assertGreater(int(f.read()), len(chimes.pcm("beeps")), "it loops")
        # a second finish while ringing does not start a second player
        self.start("b", 1)
        self.v._handle("timer-finished", {"id": "b"}, b"")
        self.assertEqual(len(self.v.players), 1)
        self.assertEqual(sum(t["ringing"] for t in self.v._timer_list()), 2)

    def test_finished_unknown_timer_still_rings(self):
        self.v._handle("timer-finished", {"id": "from-before-a-restart"}, b"")
        self.assertIsNotNone(self.v._alarm)
        self.assertEqual(self.v._timer_list()[0]["ringing"], True)

    def test_wake_word_silences_and_clears_finished(self):
        self.start("a", 2)
        self.start("b", 600)
        self.v._handle("timer-finished", {"id": "a"}, b"")
        self.v._handle("detection", {"name": "hey_mycroft"}, b"")     # HA's wake stage heard it
        self.assertTrue(self.v.wait_silent())
        self.assertEqual([t["id"] for t in self.v._timer_list()], ["b"], "the running one stays")
        self.assertTrue(any("wake word" in m for m in self.v.logs))

    def test_tap_silences_without_starting_a_run(self):
        self.start("a", 2)
        self.v._handle("timer-finished", {"id": "a"}, b"")
        r = self.v.ptt(source="avatar")
        self.assertIn("silenced", r.get("note", ""))
        self.assertTrue(self.v.wait_silent())
        self.assertEqual(self.v._timer_list(), [])
        self.assertEqual(self.v.ptt(source="avatar").get("via"), "wake", "the next tap talks again")

    def test_rings_at_most_the_limit(self):
        V.TIMER_RING_S = 0.5
        self.v._handle("timer-finished", {"id": "a"}, b"")
        self.assertTrue(self.v.wait_silent(5))
        self.assertEqual(self.v._timer_list(), [], "a finished timer leaves once the alarm stops")
        self.assertTrue(any("rang for" in m for m in self.v.logs), self.v.logs)

    def test_rings_with_the_chosen_sound(self):
        self.v.timer_sound = "kalimba-wake-up"
        self.v._handle("timer-finished", {"id": "a"}, b"")
        time.sleep(0.5)
        with open(self.v.players[0] + ".head", "rb") as f:
            head = f.read()
        self.assertEqual(len(head), 65536)
        self.assertEqual(head, chimes.pcm("kalimba-wake-up")[:65536], "the kalimba, not the beeps")
        self.assertTrue(any("kalimba-wake-up" in m for m in self.v.logs))

    def test_set_timer_sound_persists_and_previews(self):
        r = self.v.set_timer_sound("starlight-bells", source="test")
        self.assertEqual(r["timer_sound"], "starlight-bells")
        self.assertEqual(self.v.remembered, [(True, "starlight-bells")], "persisted with the wake switch")
        end = time.time() + 5
        while not self.v.cues and time.time() < end:
            time.sleep(0.02)
        self.assertEqual(self.v.cues[0][0], len(chimes.pcm("starlight-bells")), "one cycle as a preview")
        with self.assertRaises(RuntimeError):
            self.v.set_timer_sound("air-horn")
        self.assertEqual(self.v.timer_sound, "starlight-bells")

    def test_no_preview_during_a_run_or_a_ringing_alarm(self):
        self.v.state = "responding"
        self.v.set_timer_sound("sparkle-harp")
        time.sleep(0.3)
        self.assertEqual(self.v.cues, [])


class FakeEngine:
    """The engine's controls and sound status, as _MusicAlarm calls them: a Sound player block that plays once told to."""

    def __init__(self, blocks=("alarm1",), refuse=False, never_plays=False):
        self.blocks, self.refuse, self.never_plays = set(blocks), refuse, never_plays
        self.calls, self.playing = [], set()
        self.lock = threading.Lock()

    def __call__(self, path, body=None, timeout=5.0):
        with self.lock:
            self.calls.append((path, body))
            if path == "/api/dsp/sounds":
                return {"playing": {b: {"sound": "x"} for b in self.playing}}
            blk, _, action = body["key"].partition(".")
            if self.refuse or blk not in self.blocks:
                raise OSError(f"HTTP 409: no block {blk}")
            if action == "play" and not self.never_plays:
                self.playing.add(blk)
            elif action == "stop":
                self.playing.discard(blk)
            return {"ok": True}

    def actions(self):
        with self.lock:
            return [(b["key"], b.get("value")) for p, b in self.calls if b]

    def press_stop(self, blk="alarm1"):
        """Something else stopped the block (the Voice PE button, the screen, Panels)."""
        with self.lock:
            self.playing.discard(blk)


class MusicAlarm(unittest.TestCase):
    """The alarm-clock way: say "Time's up!", then the hub's alarm block (2026-12-14)."""

    SPEECH = (b"\x01\x02" * 22050, 22050, 2, 1)       # one second of "speech"

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.v = FakeVoice(self.tmp.name)
        self.v.timer_alarm, self.v.timer_alarm_sound = "alarm1", "alarm-africa.mp3"
        self.v.tts = "tts.test:10200"
        self.v._say_cache[(self.v.timer_say, self.v.tts, "")] = self.SPEECH
        self.eng = FakeEngine()
        self.v._engine_call = self.eng
        self.saved = (V.TIMER_RING_S, V._MusicAlarm.POLL_S, V.config.STATE_DIR)
        V._MusicAlarm.POLL_S = 0.05
        V.config.STATE_DIR = self.tmp.name

    def tearDown(self):
        self.v._silence_alarm("test over")
        self.v.wait_silent()
        V.TIMER_RING_S, V._MusicAlarm.POLL_S, V.config.STATE_DIR = self.saved
        self.tmp.cleanup()

    def finish(self, tid="a"):
        self.v._handle("timer-started", {"id": tid, "total_seconds": 2, "name": ""}, b"")
        self.v._handle("timer-finished", {"id": tid}, b"")

    def until(self, cond, timeout=5):
        end = time.time() + timeout
        while not cond() and time.time() < end:
            time.sleep(0.02)
        return cond()

    def test_says_the_line_then_plays_the_alarm_block(self):
        self.finish()
        self.assertTrue(self.until(lambda: "alarm1" in self.eng.playing), self.v.logs)
        cmd = self.v.cmds[0]
        self.assertEqual((cmd[0], cmd[cmd.index("--rate") + 1], cmd[cmd.index("--target") + 1]),
                         ("pw-play", "22050", "owl-test-sc"), "the line goes into the reply sink")
        with open(self.v.players[0]) as f:
            self.assertEqual(int(f.read()), len(self.SPEECH[0]), "all of the line, once, before the music")
        self.assertEqual(self.eng.actions(), [("alarm1.sound", "alarm-africa.mp3"), ("alarm1.play", None)])
        self.assertTrue(self.v._timer_list()[0]["ringing"], "the card says Time's up while the music plays")
        self.assertTrue(any("then playing alarm1" in m for m in self.v.logs))

    def test_stopping_the_block_elsewhere_ends_it(self):
        self.finish()
        self.assertTrue(self.until(lambda: "alarm1" in self.eng.playing))
        self.eng.press_stop()
        self.assertTrue(self.v.wait_silent())
        self.assertEqual(self.v._timer_list(), [], "the finished timer leaves")
        self.assertTrue(any("alarm1 stopped" in m for m in self.v.logs), self.v.logs)

    def test_wake_word_stops_the_block(self):
        self.finish()
        self.assertTrue(self.until(lambda: "alarm1" in self.eng.playing))
        self.v._handle("detection", {"name": "hey_nyx"}, b"")
        self.assertTrue(self.v.wait_silent())
        self.assertEqual(self.eng.actions()[-1], ("alarm1.stop", None))
        self.assertEqual(self.eng.playing, set())
        self.assertEqual(self.v._timer_list(), [])

    def test_a_tap_during_the_line_never_starts_the_music(self):
        self.v._say_cache[(self.v.timer_say, self.v.tts, "")] = (b"\x00\x00" * 22050 * 30, 22050, 2, 1)
        self.finish()
        self.assertTrue(self.until(lambda: self.v.players))
        self.v.ptt(source="avatar")
        self.assertTrue(self.v.wait_silent())
        time.sleep(0.2)
        self.assertEqual(self.eng.actions(), [], "no play, no stop")

    def test_no_tts_plays_the_music_straight_away(self):
        self.v.tts = ""
        self.finish()
        self.assertTrue(self.until(lambda: "alarm1" in self.eng.playing))
        self.assertEqual(self.v.players, [], "nothing said")

    def test_a_block_that_will_not_play_rings_the_chime(self):
        self.eng.refuse = True
        self.finish()
        self.assertTrue(self.until(lambda: len(self.v.players) == 2), self.v.logs)
        self.assertEqual(self.v.cmds[1][self.v.cmds[1].index("--rate") + 1], str(V.CUE_RATE), "the chime")
        self.assertTrue(self.v._alarm.ringing())
        self.v._silence_alarm("test")
        self.assertTrue(self.v.wait_silent())
        self.assertEqual(self.v._timer_list(), [])

    def test_a_block_stopped_before_it_was_seen_playing_ends_it(self):
        self.eng.never_plays = True                       # (or stopped on the button within the first poll)
        self.finish()
        self.assertTrue(self.v.wait_silent())
        self.assertEqual(len(self.v.players), 1, "only the line: no chime after someone stopped it")

    def test_the_limit_stops_the_block(self):
        V.TIMER_RING_S = 1.5
        self.finish()
        self.assertTrue(self.v.wait_silent(6))
        self.assertEqual(self.eng.actions()[-1], ("alarm1.stop", None))
        self.assertTrue(any("rang for" in m for m in self.v.logs), self.v.logs)

    def test_the_line_comes_from_the_tts_then_from_disk(self):
        self.v._say_cache.clear()
        calls = []

        def fake_tts(addr, text, voice="", timeout=30.0):
            calls.append((addr, text, voice))
            if len(calls) > 1:
                raise OSError("connection refused")
            return self.SPEECH

        saved, V.tts = V.tts, fake_tts
        try:
            self.assertEqual(self.v._say_pcm(), self.SPEECH)
            self.assertEqual(calls, [("tts.test:10200", "Time's up!", "")])
            self.v._say_cache.clear()                      # a restart, and the TTS is down now
            self.assertEqual(self.v._say_pcm(), self.SPEECH, "the copy on disk")
            self.v.tts = ""
            self.assertIsNone(self.v._say_pcm(), "no TTS, no line")
        finally:
            V.tts = saved

    def test_set_timer_alarm(self):
        r = self.v.set_timer_alarm(source="test", alarm="alarm2", say="Ding!", tts="192.168.1.240:10200",
                                   tts_voice="house")
        self.assertEqual((r["alarm"], r["say"], r["tts"], r["tts_voice"], r["sound"]),
                         ("alarm2", "Ding!", "192.168.1.240:10200", "house", "alarm-africa.mp3"))
        self.assertEqual(self.v.remembered[-1], (True, "alarm2"), "persisted with the wake switch")
        with self.assertRaises(ValueError):
            self.v.set_timer_alarm(tts="not an address")
        with self.assertRaises(ValueError):
            self.v.set_timer_alarm(volume=3)
        self.v.set_timer_alarm(alarm="")
        self.assertEqual(self.v.timer_alarm, "", "back to the chime")


class WyomingTTS(unittest.TestCase):
    def test_tts_reads_the_audio_events(self):
        import socket
        srv = socket.socket()
        srv.bind(("127.0.0.1", 0))
        srv.listen(1)
        got = {}

        def serve():
            c, _ = srv.accept()
            f = c.makefile("rwb")
            got["ev"] = V.read_event(f)
            fmt = {"rate": 24000, "width": 2, "channels": 1}
            V.write_event(f, "audio-start", fmt)
            V.write_event(f, "audio-chunk", fmt, b"\x01\x00" * 100)
            V.write_event(f, "audio-chunk", fmt, b"\x02\x00" * 50)
            V.write_event(f, "audio-stop", {})
            c.close()

        threading.Thread(target=serve, daemon=True).start()
        pcm, rate, width, ch = V.tts(f"127.0.0.1:{srv.getsockname()[1]}", "Time's up!", "house")
        srv.close()
        self.assertEqual(got["ev"][:2], ("synthesize", {"text": "Time's up!", "voice": {"name": "house"}}))
        self.assertEqual((len(pcm), rate, width, ch), (300, 24000, 2, 1))


class Chimes(unittest.TestCase):
    def test_every_sound_is_a_loopable_cycle(self):
        self.assertEqual(chimes.DEFAULT, "music-box-lullaby")
        self.assertEqual(V.TIMER_SOUND, os.environ.get("OWL_VOICE_TIMER_SOUND") or chimes.DEFAULT)
        for name in chimes.NAMES:
            pcm = chimes.pcm(name)
            self.assertEqual(len(pcm) % 2, 0, name)
            secs = len(pcm) / 2 / chimes.RATE
            self.assertTrue(1.0 <= secs <= 5.0, (name, secs))
            peak = max(abs(x) for x in __import__("struct").unpack(f"<{len(pcm) // 2}h", pcm))
            self.assertTrue(16000 < peak <= 32767, (name, peak))
            self.assertIs(chimes.pcm(name), pcm, "rendered once")


if __name__ == "__main__":
    unittest.main()
