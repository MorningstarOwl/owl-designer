"""DLNA player: found by a search, driven over SOAP, tells its subscribers; what must be kept out is. The last class plays real files
over HTTP through GStreamer into a file descriptor (skipped without GStreamer)."""
import array, http.client, http.server, io, json, math, os, re, select, socket, sys, threading, time, unittest, wave
import xml.etree.ElementTree as ET
from types import SimpleNamespace
from unittest import mock
from xml.sax.saxutils import escape

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from owlnode.dsp import blocks as B, dlna as D, dlna_audio as A, satellite as S  # noqa: E402
from owlnode.dsp.compiler import CompileError, compile_design  # noqa: E402
from test_compiler_senders import FakeInv  # noqa: E402

TYPES = B.load([os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "dsp", "blocks")])
META = ('<DIDL-Lite xmlns="urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/"><item id="1"><title>Moss &amp; Fern</title>'
        '<res duration="0:03:05.500" protocolInfo="http-get:*:audio/flac:*">http://192.0.2.7/a.flac</res></item></DIDL-Lite>')
SONG = "http://192.0.2.7/a.flac?key=1&x=2"

try:
    import gi
    gi.require_version("Gst", "1.0")
    from gi.repository import Gst
    Gst.init(None)
    HAVE_GST = all(Gst.ElementFactory.find(e) for e in ("playbin3", "souphttpsrc", "wavparse", "audiobuffersplit", "appsink"))
except (ImportError, ValueError):
    HAVE_GST = False


class FakePlayer:
    def __init__(self):
        self.item = self.next = None
        self.state, self.status, self.volume, self.mute, self.did = "NO_MEDIA_PRESENT", "OK", 100, False, []

    def set_item(self, u, m):
        self.item, self.state = A.Item(u, m) if u else None, "STOPPED"

    def set_next(self, u, m):
        self.next = A.Item(u, m) if u else None

    def play(self):
        if not self.item:
            raise D.Fault(701, "Transition not available")
        self.state = "PLAYING"

    def seek(self, s):
        self.did.append(s)

    def set_volume(self, v):
        self.volume = v

    def set_mute(self, m):
        self.mute = m

    def position(self):
        return 61.7

    def duration(self):
        return self.item.duration if self.item else 0


def compile_(blocks):
    return compile_design({"name": "t", "blocks": blocks, "wires": []}, FakeInv(), TYPES, hub="hub")


class Compile(unittest.TestCase):
    def test_a_node_and_the_hub_agree(self):
        sh = compile_([{"id": "dlna1", "type": "dlna", "host": "kitchen", "params": {"room": "Kitchen"}}]).shares["kitchen"]
        argv = json.loads(sh["procs"]["dlna1"][len(B.CMD_PREFIX):])
        self.assertEqual(argv[3:], ["owlnode.dsp.dlna_audio", "--node", "owl-dlna1-out", "--desc=DLNA player: out", "--block", "dlna1",
                                    "--room=Kitchen", "--port", "10730"])
        node = object.__new__(S.ShareDeployer)
        node.types, node.cfg = TYPES, SimpleNamespace(name="kitchen")
        self.assertEqual(node.checked(sh)["digest"], S.share_digest(sh))

    def test_a_port_is_taken_once(self):
        two = [{"id": "a", "type": "cast", "host": "kitchen"}, {"id": "b", "type": "dlna", "host": "kitchen", "params": {"port": 10720}}]
        with self.assertRaises(CompileError) as e:
            compile_(two)
        self.assertIn("already the port of Phone cast a", str(e.exception))
        two[1]["params"] = {}
        compile_(two)


class Network(unittest.TestCase):
    def setUp(self):
        self.p = FakePlayer()
        self.r = D.Renderer(self.p, "Den & bar", "127.0.0.1", 0, "test/dlna1")
        self.web = D.HTTP(self.r)
        threading.Thread(target=self.web.serve_forever, daemon=True).start()
        self.addCleanup(self.web.server_close)
        self.addCleanup(self.web.shutdown)
        real = D.playable                               # the example addresses are nobody's: don't look them up
        self.enterContext(mock.patch.object(D, "playable", lambda u, own: u if "192.0.2." in u else real(u, own)))

    def ask(self, method, path, body=None, **headers):
        c = http.client.HTTPConnection("127.0.0.1", self.r.port, timeout=5)
        self.addCleanup(c.close)
        c.request(method, path, body, {k.replace("_", "-"): v for k, v in headers.items()})
        r = c.getresponse()
        return r.status, r.read().decode(), r.headers

    def soap(self, service, action, **args):
        body = D.ENVELOPE % (f'<u:{action} xmlns:u="{D.kind(service)}">' + "".join(f"<{k}>{escape(str(v))}</{k}>" for k, v in args.items())
                             + f"</u:{action}>")
        code, text, _ = self.ask("POST", f"/{service}/control", body.encode(), SOAPACTION=f'"{D.kind(service)}#{action}"')
        out = {e.tag.rsplit("}", 1)[-1]: e.text or "" for e in ET.fromstring(text).iter()}
        return out if code == 200 else int(out["errorCode"])

    def test_descriptions(self):
        root = ET.fromstring(self.ask("GET", "/device.xml")[1])
        self.assertEqual(next(e.text for e in root.iter() if e.tag.endswith("friendlyName")), "Den & bar")
        for s, (actions, variables) in D.SERVICES.items():
            self.assertIn(f"/{s}.xml", [e.text for e in root.iter() if e.tag.endswith("SCPDURL")])
            d = ET.fromstring(self.ask("GET", f"/{s}.xml")[1])
            used = {e.text for e in d.iter() if e.tag.endswith("relatedStateVariable")}
            self.assertEqual(used - set(variables), set(), s)
            self.assertEqual({v for v in variables if v not in used | D.EVENTED}, set(), s)
        self.assertEqual(self.ask("GET", "/etc/passwd")[0], 404)

    def test_every_action_answers_what_it_describes(self):
        self.soap("AVTransport", "SetAVTransportURI", InstanceID=0, CurrentURI=SONG, CurrentURIMetaData=META)
        for s, (actions, _) in D.SERVICES.items():
            for a, (wanted, out) in actions.items():
                if out:
                    got = self.soap(s, a, **{n: "Master" if n == "Channel" else 0 for n, _ in wanted})
                    self.assertIsInstance(got, dict, a)
                    self.assertEqual({n for n, _ in out} - set(got), set(), a)

    def test_playing(self):
        t = lambda a, **k: self.soap("AVTransport", a, InstanceID=0, **k)  # noqa: E731
        self.assertEqual(t("Play", Speed=1), 701)                               # nothing to play yet
        t("SetAVTransportURI", CurrentURI=SONG, CurrentURIMetaData=META)
        t("Play", Speed=1)
        self.assertEqual(t("GetTransportInfo")["CurrentTransportState"], "PLAYING")
        at = t("GetPositionInfo")
        self.assertEqual((at["TrackURI"], at["TrackMetaData"], at["TrackDuration"], at["RelTime"]), (SONG, META, "0:03:05", "0:01:01"))
        t("Seek", Unit="REL_TIME", Target="0:01:02.500")
        self.assertEqual(self.p.did, [62.5])
        self.assertEqual(t("Seek", Unit="REL_TIME", Target="soon"), 711)
        self.assertEqual(t("Seek", Unit="X_TAPE", Target="1"), 710)
        t("SetNextAVTransportURI", NextURI="http://192.0.2.7/b.flac", NextURIMetaData="")
        self.assertEqual(t("GetMediaInfo")["NextURI"], "http://192.0.2.7/b.flac")
        self.soap("RenderingControl", "SetVolume", InstanceID=0, Channel="Master", DesiredVolume=35)
        self.assertEqual(self.soap("RenderingControl", "GetVolume", InstanceID=0, Channel="Master")["CurrentVolume"], "35")
        self.assertEqual(self.soap("RenderingControl", "SetVolume", InstanceID=0, Channel="Master", DesiredVolume=101), 601)
        self.assertEqual(t("Explode"), 401)

    def test_only_music_from_other_machines(self):
        for bad in ("file:///etc/passwd", "http://127.0.0.1:8362/api/dsp/status", "http://localhost/x", "http://169.254.1.1/x", "http://10.9.8.7/x",
                    "gopher://192.168.1.2/", "http://", "http://0.0.0.0/x"):
            with self.assertRaises(D.Fault, msg=bad):
                D.playable(bad, "10.9.8.7")
        self.assertEqual(self.soap("AVTransport", "SetAVTransportURI", InstanceID=0, CurrentURI="file:///etc/passwd", CurrentURIMetaData=""), 716)
        self.assertIsNone(self.p.item)

    def test_not_from_a_web_page(self):
        body = D.ENVELOPE % f'<u:Play xmlns:u="{D.kind("AVTransport")}"><InstanceID>0</InstanceID></u:Play>'
        self.assertEqual(self.ask("POST", "/AVTransport/control", body.encode())[0], 500)                       # no SOAPACTION
        self.assertEqual(self.ask("GET", "/device.xml", Host="evil.example")[0], 400)
        bomb = '<!DOCTYPE x [<!ENTITY a "b">]>' + body
        self.assertEqual(self.ask("POST", "/AVTransport/control", bomb.encode(), SOAPACTION=f'"{D.kind("AVTransport")}#Play"')[0], 500)
        self.assertEqual(self.ask("POST", "/AVTransport/control", b"", Content_Length=str(D.MAX_BODY + 1))[0], 413)

    def test_events(self):
        got = []

        class Ear(http.server.BaseHTTPRequestHandler):
            def do_NOTIFY(self):
                got.append((self.headers["SEQ"], self.headers["SID"], self.rfile.read(int(self.headers["Content-Length"])).decode()))
                self.send_response(200)
                self.end_headers()

            def log_message(self, *a):
                pass

        ear = http.server.HTTPServer(("127.0.0.1", 0), Ear)
        threading.Thread(target=ear.serve_forever, daemon=True).start()
        self.addCleanup(ear.server_close)
        self.addCleanup(ear.shutdown)
        sub = lambda url: self.ask("SUBSCRIBE", "/AVTransport/event", CALLBACK=f"<{url}>", NT="upnp:event", TIMEOUT="Second-300")  # noqa: E731
        self.assertEqual(sub("http://192.0.2.9:80/x")[0], 412)                  # somebody else's address
        code, _, h = sub(f"http://127.0.0.1:{ear.server_port}/cb")
        self.assertEqual((code, h["TIMEOUT"]), (200, "Second-300"))
        self.wait(lambda: len(got) == 1)
        self.p.set_item(SONG, META)
        self.r.changed()
        self.r.changed()                                                        # nothing new: no second event
        self.wait(lambda: len(got) == 2)
        time.sleep(0.4)
        self.assertEqual([g[0] for g in got], ["0", "1"])
        self.assertEqual(got[1][1], h["SID"])
        change = ET.fromstring(next(e.text for e in ET.fromstring(got[1][2]).iter() if e.tag == "LastChange"))
        vals = {e.tag.rsplit("}", 1)[-1]: e.get("val") for e in change.iter()}
        self.assertEqual((vals["TransportState"], vals["AVTransportURI"], vals["CurrentTrackMetaData"]), ("STOPPED", SONG, META))
        self.assertEqual(self.ask("SUBSCRIBE", "/AVTransport/event", SID=h["SID"])[0], 200)                     # goes on
        self.assertEqual(self.ask("UNSUBSCRIBE", "/AVTransport/event", SID=h["SID"])[0], 200)
        self.assertEqual(self.ask("UNSUBSCRIBE", "/AVTransport/event", SID=h["SID"])[0], 412)

    def wait(self, ok):
        end = time.monotonic() + 5
        while not ok():
            self.assertLess(time.monotonic(), end)
            time.sleep(0.02)

    def test_found_by_a_search(self):
        group, port = "239.255.77.77", 19000 + os.getpid() % 1000
        try:
            ssdp = D.SSDP(self.r, group, port)
        except OSError as e:
            self.skipTest(f"no multicast here: {e}")
        ssdp.start()
        me = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.addCleanup(me.close)
        me.setsockopt(socket.IPPROTO_IP, socket.IP_MULTICAST_IF, socket.inet_aton("127.0.0.1"))
        me.bind(("127.0.0.1", 0))

        def search(st):
            me.sendto(f'M-SEARCH * HTTP/1.1\r\nHOST: x\r\nMAN: "ssdp:discover"\r\nMX: 1\r\nST: {st}\r\n\r\n'.encode(), (group, port))
            out = []
            while select.select([me], [], [], 1.2)[0]:
                out.append(me.recv(4096).decode())
            return out

        one = search(D.DEVICE)
        self.assertEqual(len(one), 1)
        self.assertIn(f"LOCATION: http://127.0.0.1:{self.r.port}/device.xml\r\n", one[0])
        self.assertEqual(len(search("ssdp:all")), 6)
        self.assertEqual(search("urn:schemas-upnp-org:device:Printer:1"), [])
        ssdp.close()


class Pace(unittest.TestCase):
    def test_a_song_starts_without_a_jump(self):
        r, w = os.pipe()
        self.addCleanup(os.close, r)
        self.addCleanup(os.close, w)
        os.set_blocking(w, False)
        now = [100.0]
        with mock.patch.object(A.time, "monotonic", lambda: now[0]):
            f, heard, lead = A.Fifo(w), b"", []
            song = array.array("h", [v for i in range(1, 9601) for v in (i, -i)]).tobytes()                    # 200 ms, no zero in it
            for tick in range(100):                                             # 10 ms each; pieces of 20 ms from the 31st on
                now[0] = 100 + tick / 100 + 0.0001
                if 30 <= tick < 50 and tick % 2 == 0:
                    f.write(song[(tick - 30) * 1920:(tick - 28) * 1920])
                f.feed()
                lead.append(f.sent - (now[0] - 100) * 48000)
                heard += os.read(r, 65536) if select.select([r], [], [], 0)[0] else b""
        self.assertLess(max(lead) - min(lead), 2)                               # the tunnel never sees a step
        self.assertEqual(heard.strip(b"\0"), song.strip(b"\0"))                 # all of it, in one piece
        self.assertEqual(len(heard) % 4, 0)


def tone(hz, seconds, at=0.0, rate=48000):
    """A WAV whose sine goes on from phase `at`. -> (bytes, the phase it ends at)"""
    n = int(rate * seconds)
    f = io.BytesIO()
    with wave.open(f, "wb") as w:
        w.setparams((2, 2, rate, n, "NONE", ""))
        w.writeframes(array.array("h", (int(8000 * math.sin(at + 2 * math.pi * hz * (i // 2) / rate)) for i in range(2 * n))).tobytes())
    return f.getvalue(), at + 2 * math.pi * hz * n / rate


@unittest.skipUnless(HAVE_GST, "no GStreamer")
class Play(unittest.TestCase):
    """The player with real files over HTTP; the sound it writes is read back from a pipe."""

    @classmethod
    def setUpClass(cls):
        cls.files = {"/first.wav": tone(441, 2.013)}
        cls.files["/second.wav"] = tone(441, 1.5, cls.files["/first.wav"][1])
        cls.files["/other.wav"] = tone(882, 2)
        cls.files["/cd.wav"] = tone(441, 1.2, rate=44100)

        class Files(http.server.BaseHTTPRequestHandler):
            def do_GET(self):
                if self.path not in cls.files:
                    return self.send_error(404)
                b = cls.files[self.path][0]
                m = re.fullmatch(r"bytes=(\d+)-", self.headers.get("Range", ""))
                a = int(m[1]) if m else 0
                self.send_response(206 if m else 200)
                self.send_header("Accept-Ranges", "bytes")
                self.send_header("Content-Type", "audio/wav")
                if m:
                    self.send_header("Content-Range", f"bytes {a}-{len(b) - 1}/{len(b)}")
                self.send_header("Content-Length", str(len(b) - a))
                self.end_headers()
                try:
                    self.wfile.write(b[a:])
                except OSError:
                    pass

            def log_message(self, *a):
                pass

        cls.web = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Files)
        threading.Thread(target=cls.web.serve_forever, daemon=True).start()
        cls.at = f"http://127.0.0.1:{cls.web.server_port}"

    @classmethod
    def tearDownClass(cls):
        cls.web.shutdown()
        cls.web.server_close()

    def setUp(self):
        self.rfd, w = os.pipe()
        os.set_blocking(w, False)
        self.heard, self.states = bytearray(), []
        out, over = A.Fifo(w), threading.Event()
        self.p = A.Player(out)

        def feed():
            while not over.wait(0.01):
                out.feed()
        feeder = threading.Thread(target=feed, daemon=True)
        feeder.start()
        self.p.changed = lambda: self.states.append(self.p.state) if self.states[-1:] != [self.p.state] else None
        threading.Thread(target=self.p.loop.run, daemon=True).start()

        def read():
            while b := os.read(self.rfd, 65536):
                self.heard += b
        threading.Thread(target=read, daemon=True).start()

        def end():
            self.p.stop()
            self.p.pb.set_state(Gst.State.NULL)
            self.p.loop.quit()
            over.set()
            feeder.join()
            os.close(w)
        self.addCleanup(end)

    def until(self, ok, s=8):
        end = time.monotonic() + s
        while not ok():
            self.assertLess(time.monotonic(), end, self.states)
            time.sleep(0.01)

    def sound(self):
        """The left channel without the silence around it."""
        x = list(array.array("h", bytes(self.heard[:len(self.heard) // 4 * 4]))[0::2])
        a = next(i for i, v in enumerate(x) if abs(v) > 20)
        b = next(i for i in range(len(x) - 1, 0, -1) if abs(x[i]) > 20)
        return x[a:b + 1]

    def test_two_tracks_without_a_gap(self):
        self.p.set_item(self.at + "/first.wav", "one")
        self.p.play()
        self.p.set_next(self.at + "/second.wav", "two")
        t0 = time.monotonic()
        self.until(lambda: self.p.item.meta == "two")
        self.assertIsNone(self.p.next)
        self.assertGreater(time.monotonic() - t0, 1.5)                          # in real time, told when it is heard
        self.until(lambda: self.p.state == "STOPPED")
        self.assertEqual(self.states, ["STOPPED", "TRANSITIONING", "PLAYING", "STOPPED"])
        time.sleep(0.3)                                                         # the last of it is still on its way
        x = self.sound()
        self.assertAlmostEqual(len(x) / 48000, 3.513, delta=0.002)
        self.assertLess(max(abs(p - q) for p, q in zip(x, x[1:])), 8000 * 2 * math.pi * 441 / 48000 + 20)       # one unbroken sine

    def test_pause_seek_volume(self):
        self.p.set_item(self.at + "/other.wav", "")
        self.p.play()
        self.until(lambda: self.p.position() > 0.3)
        self.p.pause()
        self.assertEqual(self.p.state, "PAUSED_PLAYBACK")
        at = self.p.position()
        time.sleep(0.4)
        self.assertAlmostEqual(self.p.position(), at, delta=0.03)
        self.p.seek(1.0)
        self.p.set_volume(50)
        self.p.play()
        self.until(lambda: self.p.state == "PLAYING" and self.p.position() > 1.2)
        tail = array.array("h", bytes(self.heard[-4 * 2400:]))
        self.assertAlmostEqual(max(tail), 1000, delta=30)                       # half way is an eighth
        self.assertAlmostEqual(self.p.duration(), 2, delta=0.01)
        self.until(lambda: self.p.state == "STOPPED")

    def test_another_song_while_one_plays(self):
        self.p.set_item(self.at + "/other.wav", "")
        self.p.play()
        self.until(lambda: self.p.state == "PLAYING")
        self.p.set_item(self.at + "/cd.wav", "cd")
        self.until(lambda: self.p.state == "PLAYING" and self.p.position() > 0.1)
        self.p.set_next(self.at + "/first.wav", "")
        self.p.set_next("", "")                                                 # thought better of it
        self.until(lambda: self.p.state == "STOPPED")
        self.assertEqual(self.p.item.meta, "cd")

    def test_missing_file(self):
        self.p.set_item(self.at + "/none.wav?api_key=secret", "")
        with mock.patch("builtins.print") as said:
            self.p.play()
            self.until(lambda: self.p.status == "ERROR_OCCURRED")
        self.assertEqual(self.p.state, "STOPPED")
        self.assertNotIn("secret", str(said.mock_calls))
        self.p.set_item(self.at + "/cd.wav", "")                                # and it goes on
        self.p.play()
        self.until(lambda: self.p.state == "PLAYING")
        self.assertEqual(self.p.status, "OK")


if __name__ == "__main__":
    unittest.main()
