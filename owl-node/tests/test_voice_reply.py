"""Reply playback never holds up the Wyoming link (2026-12-04/05, bedroom: every reply over ~8 s was cut 7-8 s in).

HA sends a reply's audio faster than it plays. The reader thread used to write it into pw-play itself, so once the pipe
was full it waited on the speaker, answered no ping, and HA dropped the link after 5 s; the reconnect killed the reply.
These tests drive Voice._handle the way HA does (audio-start, a burst of audio with pings in between, audio-stop) into
a fake player that drains its stdin in real time (no PipeWire, no HA), and check that every ping is answered at once,
that the whole reply reaches the player, that `played` follows the playout, that a reconnect lets the reply finish
while an explicit wake-off silences it, and that the run timeout leaves a reply alone while it arrives or plays."""
import os, sys, tempfile, threading, time, unittest
import subprocess

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import voice as V  # noqa: E402

PLAYER_BPS = 200_000          # the fake speaker drains this many bytes per second
# a fake pw-play: drains stdin at PLAYER_BPS; argv[1] always holds "<bytes> <started> <last> <done>" (a killed player
# leaves what it had taken)
PLAYER = r"""
import os, sys, time
rate, n, t0, out = %d, 0, time.time(), sys.argv[1]
def note(done):
    open(out + ".tmp", "w").write(f"{n} {t0} {time.time()} {int(done)}")
    os.replace(out + ".tmp", out)
note(False)
f = sys.stdin.buffer
while True:
    b = f.read1(4096)
    if not b:
        break
    n += len(b)
    ahead = n / rate - (time.time() - t0)
    if ahead > 0:
        time.sleep(ahead)
    note(False)
note(True)
""" % PLAYER_BPS

FMT = {"rate": 22050, "width": 2, "channels": 1}


class FakeLink:
    def __init__(self, peer):
        self.peer = peer


class FakeVoice:
    _handle, set_wake = V.Voice._handle, V.Voice.set_wake
    _start_play, _play_chunk, _finish_play = V.Voice._start_play, V.Voice._play_chunk, V.Voice._finish_play
    _reply_done, _abort_play, _release_play, _reply_busy = (V.Voice._reply_done, V.Voice._abort_play,
                                                            V.Voice._release_play, V.Voice._reply_busy)

    def __init__(self, outdir):
        self.lock = threading.RLock()
        self.state, self.timings, self.wake, self._phase = "processing", {"synthesize": time.time()}, True, "wake"
        self.wake_detections, self._off_reason, self._off_at = 0, None, 0.0
        self._play, self._announce = None, False
        self._link = FakeLink("ha:1")
        self.sent, self.logs, self.rearms, self.players = [], [], [], []
        self._outdir = outdir

    def _spawn(self, cmd, **kw):
        out = os.path.join(self._outdir, f"player{len(self.players)}")
        self.players.append(out)
        return subprocess.Popen([sys.executable, "-c", PLAYER, out], **kw)

    def _send(self, typ, data=None, payload=b"", link=None, droppable=False):
        self.sent.append((time.time(), typ, link or self._link))

    def _set(self, **kw):
        with self.lock:
            for k, v in kw.items():
                setattr(self, k, v)

    def _log(self, *a):
        self.logs.append(" ".join(str(x) for x in a))

    def _rearm_wake(self, why):
        self.rearms.append(why)

    def _stop_listening(self, why):
        pass

    def _remember(self, on):
        pass

    def reply_node(self):
        return "owl-test-sc"

    # ---- HA's side
    def ha_burst(self, nbytes, chunk=4096, ping_every=8, stop=True):
        """audio-start, nbytes of audio with pings in between, audio-stop, all sent at once as HA does. Returns how
        long the reader took to get through it (a ping queued behind the audio waits that long for its pong) and how
        many pings went unanswered."""
        link, t0, pings = self._link, time.time(), 0
        pongs0 = [typ for _, typ, _ in self.sent].count("pong")
        self._handle("audio-start", FMT, b"", link=link)
        for i in range(0, nbytes, chunk):
            self._handle("audio-chunk", FMT, b"\0" * min(chunk, nbytes - i), link=link)
            if (i // chunk) % ping_every == 0:
                pings += 1
                self._handle("ping", {}, b"", link=link)
        if stop:
            self._handle("audio-stop", {}, b"", link=link)
        return time.time() - t0, pings - ([typ for _, typ, _ in self.sent].count("pong") - pongs0)

    def wait_reply(self, timeout=15):
        end = time.time() + timeout
        while self._play is not None and time.time() < end:
            time.sleep(0.02)
        return self._play is None


def player_result(path, done=True, timeout=5):
    """(bytes, started, last) of a fake player; done=True waits until it reached the end of its input. done=False
    reads what a killed player took (one killed before it even started took nothing)."""
    end = time.time() + timeout
    while time.time() < end:
        if os.path.exists(path):
            with open(path) as f:
                n, t0, t1, fin = f.read().split()
            if fin == "1" or not done:
                return int(n), float(t0), float(t1)
        elif not done:
            return 0, 0.0, 0.0
        time.sleep(0.02)
    raise AssertionError(f"{path}: the player did not finish")


class ReplyNeverHoldsTheLink(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.v = FakeVoice(self.tmp.name)

    def tearDown(self):
        if self.v._play is not None:
            self.v._abort_play("test over")
        self.tmp.cleanup()

    def test_long_reply_keeps_answering_pings_and_plays_whole(self):
        nbytes = 400_000                                   # 2 s for the fake speaker; the pipe holds 64 KiB
        took, unanswered = self.v.ha_burst(nbytes)
        self.assertLess(took, 0.5, f"the reader waited on the speaker: pings behind the audio waited {took:.2f} s")
        self.assertEqual(unanswered, 0)
        self.assertNotIn("played", [typ for _, typ, _ in self.v.sent], "played before the playout")
        self.assertTrue(self.v.wait_reply(), "the reply never finished")
        n, t0, t1 = player_result(self.v.players[0])
        self.assertEqual(n, nbytes, "the player did not get the whole reply")
        played = [t for t, typ, _ in self.v.sent if typ == "played"]
        self.assertEqual(len(played), 1)
        self.assertGreaterEqual(played[0], t1 - 0.05, "played was sent before the player finished")
        self.assertEqual(self.v.state, "wake")
        self.assertTrue(any(line.startswith("reply played (") for line in self.v.logs), self.v.logs)

    def test_reconnect_mid_reply_plays_what_arrived(self):
        self.v.ha_burst(120_000, stop=False)               # HA's link goes away before audio-stop
        old = self.v._link
        self.v._link = FakeLink("ha:2")                    # HA reconnected
        self.v.set_wake(False, source="HA disconnected")   # what _take_over does when the wake mode was on
        self.assertTrue(self.v.wait_reply())
        n, _, _ = player_result(self.v.players[0])
        self.assertEqual(n, 120_000, "a reconnect cut the reply")
        self.assertFalse([1 for _, typ, link in self.v.sent if typ == "played"],
                         "played must not go to the new link (nor the dead one)")
        self.assertIs(self.v._play, None)
        self.assertTrue(any("cut off by HA" in line for line in self.v.logs), self.v.logs)
        del old

    def test_explicit_wake_off_silences_it(self):
        self.v.ha_burst(400_000)
        time.sleep(0.2)
        self.v.set_wake(False, source="api")
        self.assertIs(self.v._play, None)
        time.sleep(0.2)
        n, _, _ = player_result(self.v.players[0], done=False)
        self.assertLess(n, 400_000, "an explicit wake-off should stop the reply")
        self.assertNotIn("played", [typ for _, typ, _ in self.v.sent])
        self.assertTrue(any("reply stopped (wake word mode off: api)" in line for line in self.v.logs), self.v.logs)

    def test_next_audio_waits_for_the_reply_playing_out(self):
        self.v.ha_burst(200_000)                           # 1 s for the fake speaker
        self.v.timings.pop("synthesize")                   # audio with no synthesize before it: an announcement
        self.v.ha_burst(40_000)
        self.assertTrue(self.v.wait_reply())
        time.sleep(0.1)
        (n1, _, end1), (n2, start2, _) = player_result(self.v.players[0]), player_result(self.v.players[1])
        self.assertEqual((n1, n2), (200_000, 40_000), "the first reply was cut by the second")
        self.assertGreaterEqual(start2, end1 - 0.05, "two replies talked over each other")
        self.assertEqual([typ for _, typ, _ in self.v.sent].count("played"), 2)
        self.assertEqual(self.v.rearms, ["after playback"], "an announcement re-arms the wake stage")

    def test_new_stream_abandons_one_still_arriving(self):
        self.v.ha_burst(200_000, stop=False)
        self.v.ha_burst(40_000)
        self.assertTrue(self.v.wait_reply())
        self.assertEqual(player_result(self.v.players[-1])[0], 40_000, "the new stream plays whole")
        if len(self.v.players) == 2:                       # the abandoned one got as far as starting its player
            self.assertLess(player_result(self.v.players[0], done=False)[0], 200_000)
        self.assertTrue(any("reply stopped (a new reply started)" in line for line in self.v.logs), self.v.logs)


class StalledStream(unittest.TestCase):
    def test_gives_up_and_plays_what_it_has(self):
        saved, V.REPLY_GIVE_UP_S = V.REPLY_GIVE_UP_S, 0.3
        try:
            with tempfile.TemporaryDirectory() as d:
                v = FakeVoice(d)
                v.ha_burst(20_000, stop=False)             # HA never sends audio-stop and the link stays up
                self.assertTrue(v.wait_reply(timeout=5), "the reply thread waited forever")
                self.assertEqual(player_result(v.players[0])[0], 20_000)
                self.assertTrue(any("no audio and no audio-stop" in line for line in v.logs), v.logs)
        finally:
            V.REPLY_GIVE_UP_S = saved


class RunTimeoutLeavesReplyAlone(unittest.TestCase):
    def test_busy_while_arriving_or_playing_out(self):
        with tempfile.TemporaryDirectory() as d:
            v = FakeVoice(d)
            self.assertFalse(v._reply_busy(), "no reply")
            v.ha_burst(40_000, stop=False)
            self.assertTrue(v._reply_busy(), "audio still arriving")
            self.assertFalse(v._reply_busy(now=time.time() + V.REPLY_STALL_S + 1), "a stalled stream holds nothing off")
            v._finish_play()
            self.assertTrue(v._reply_busy(now=time.time() + 3600), "a complete reply playing out is never cut")
            self.assertTrue(v.wait_reply())
            self.assertFalse(v._reply_busy())


if __name__ == "__main__":
    unittest.main()
