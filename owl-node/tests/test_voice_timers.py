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
    _handle = V.Voice._handle
    _timer_list, _timer_event, _ring = V.Voice._timer_list, V.Voice._timer_event, V.Voice._ring
    _silence_alarm, _alarm_done, _drop_finished = V.Voice._silence_alarm, V.Voice._alarm_done, V.Voice._drop_finished
    ptt, set_timer_sound = V.Voice.ptt, V.Voice.set_timer_sound

    def __init__(self, outdir):
        self.lock = threading.RLock()
        self.state, self.timings, self.wake, self._phase = "wake", {}, True, None
        self.wake_detections, self.run_started = 0, None
        self.timers, self._alarm, self.timer_sound, self.wake_wanted = {}, None, "beeps", True
        self.remembered, self.cues = [], []
        self.ha_connected = self.ha_enabled = True
        self.players, self.logs, self.published, self.cmds = [], [], [], []
        self._outdir = outdir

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
        self.remembered.append((on, self.timer_sound))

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
