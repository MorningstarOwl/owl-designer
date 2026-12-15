"""The voice satellite answers only Home Assistant (0.14): the first run-satellite pins HA's address; another address
cannot take the control link (OWL_VOICE_ALLOW adds addresses; Forget, only while HA is offline, unpins); a connection
that is not the control link may describe and ping, nothing else (it used to be able to play audio through the house).
Drives the real Voice._serve over a socket pair, without PipeWire or HA."""
import json, os, socket, sys, tempfile, threading, unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import voice as V  # noqa: E402


class FakeVoice:
    _serve = V.Voice._serve
    ha_may_run = V.Voice.ha_may_run
    forget_ha = V.Voice.forget_ha
    _persist = V.Voice._persist
    _log = V.Voice._log
    block_id = None                    # the hub's original satellite (0.14: rooms tag their log lines)
    timer_sound = "music-box-lullaby"
    timer_alarm = timer_alarm_sound = timer_say = tts = tts_voice = ""

    def __init__(self, state_file, ha_ip=None, allow=()):
        self.lock, self._halt = threading.RLock(), threading.Event()
        self._links, self._link, self._link_lost_at, self._last_probe_at = set(), None, 0, 0
        self.state_file, self.wake_wanted, self.wake_model, self.wake = state_file, False, "hey_jarvis", False
        self.wake_model_2 = "no_wake_word"
        self.ha_ip, self.ha_allow = ha_ip, set(allow)
        self.ha_connected, self.ha_peer = False, None
        self.bus = type("Bus", (), {"publish": lambda self, e: None})()
        self.handled, self.taken = [], []

    def status(self):
        return {}

    def _handle(self, typ, data, payload, link=None):
        self.handled.append(typ)

    def _take_over(self, link):
        self.taken.append(link.peer)
        with self.lock:
            self._link = link

    def _link_dead(self, link, why):
        pass

    def _stop_listening(self, why):
        pass

    def _abort_play(self):
        pass

    def set_wake(self, on, source=""):
        pass

    def _set(self, **kw):
        pass


def saved(path):
    with open(path) as f:
        return json.load(f)


class Lock(unittest.TestCase):
    def setUp(self):
        self.state = os.path.join(tempfile.mkdtemp(prefix="owl-voice-"), "dsp-voice.json")

    def connect(self, v, ip, events):
        """One connection from `ip` carrying `events`; -> whether the satellite ended it before we did (a refused
        connection's _serve returns at once; a live one keeps reading until we hang up)."""
        ours, theirs = socket.socketpair()
        t = threading.Thread(target=v._serve, args=(theirs, (ip, 40000)), daemon=True)
        t.start()
        for typ in events:
            try:
                ours.sendall(V.encode_event(typ, {}))
            except (BrokenPipeError, ConnectionResetError):
                break                                   # a refused connection may hang up before we are done
        t.join(1.0)
        ended = not t.is_alive()
        ours.close()
        t.join(3)
        return ended

    def test_other_connections_only_describe_and_ping(self):
        v = FakeVoice(self.state)
        self.connect(v, "192.0.2.50", ["describe", "audio-start", "audio-chunk", "audio-stop", "synthesize", "detection", "ping"])
        self.assertEqual(v.handled, ["describe", "ping"])
        self.assertEqual(v.taken, [])

    def test_first_home_assistant_is_pinned(self):
        v = FakeVoice(self.state)
        self.connect(v, "192.0.2.10", ["run-satellite", "audio-start"])
        self.assertEqual(v.taken, ["192.0.2.10:40000"])
        self.assertEqual(v.handled, ["run-satellite", "audio-start"])
        self.assertEqual(v.ha_ip, "192.0.2.10")
        self.assertEqual(saved(self.state)["ha_ip"], "192.0.2.10")

    def test_another_address_cannot_take_the_link(self):
        v = FakeVoice(self.state, ha_ip="192.0.2.10")
        self.assertTrue(self.connect(v, "192.0.2.66", ["run-satellite", "audio-start"]))
        self.assertEqual((v.taken, v.handled), ([], []))
        self.assertEqual(v.ha_ip, "192.0.2.10")

    def test_allowed_addresses(self):
        v = FakeVoice(self.state, ha_ip="192.0.2.10", allow=["192.0.2.11"])
        self.connect(v, "192.0.2.11", ["run-satellite"])
        self.assertEqual(v.taken, ["192.0.2.11:40000"])

    def test_forget_only_while_home_assistant_is_offline(self):
        v = FakeVoice(self.state, ha_ip="192.0.2.10")
        v.ha_connected, v.ha_peer = True, "192.0.2.10:40000"
        with self.assertRaises(ValueError):
            v.forget_ha()
        self.assertEqual(v.ha_ip, "192.0.2.10")
        v.ha_connected = False
        self.assertEqual(v.forget_ha()["forgot"], "192.0.2.10")
        self.assertIsNone(saved(self.state)["ha_ip"])
        self.connect(v, "192.0.2.20", ["run-satellite"])                     # Home Assistant at its new address
        self.assertEqual(v.ha_ip, "192.0.2.20")


if __name__ == "__main__":
    unittest.main()
