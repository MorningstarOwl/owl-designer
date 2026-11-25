"""Stream out block: compiles to a hub process with an HTTP stream, and the process's stream logic (pacing, silence
fill, buffer bounds, listeners) and HTTP server behave. No PipeWire needed: the FIFO side is fed directly."""
import json, os, struct, sys, threading, time, unittest, urllib.request

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from owlnode.dsp import blocks as B  # noqa: E402
from owlnode.dsp import stream_out as S  # noqa: E402
from owlnode.dsp.compiler import CompileError, compile_design  # noqa: E402
from test_compiler_senders import FakeInv  # noqa: E402

TYPES = B.load([os.path.join(os.path.dirname(__file__), "..", "dsp", "blocks")])


def design(blocks, wires):
    return {"name": "t", "blocks": blocks, "wires": [{"id": f"w{i}", "from": f, "to": t} for i, (f, t) in enumerate(wires)]}


def compile_(dsg):
    try:
        return compile_design(dsg, FakeInv(), TYPES, hub="hub")
    except CompileError as e:
        return e


class Compile(unittest.TestCase):
    def test_palette_and_path(self):
        bt = TYPES["streamout"]
        self.assertEqual(bt.engine, "stream")
        self.assertTrue(bt.palette()["hub_only"])
        self.assertEqual(B.stream_path("", "so1"), "so1")
        self.assertEqual(B.stream_path("bedroom.wav", "so1"), "bedroom")
        self.assertIsNone(B.stream_path("bad name", "so1"))

    def test_hub_process_and_link(self):
        d = compile_(design([{"id": "music", "type": "gain"}, {"id": "so1", "type": "streamout", "params": {"path": "bedroom"}}],
                            [("music|out", "so1|in")]))
        self.assertNotIsInstance(d, Exception, d)
        self.assertEqual(d.streams, {"so1": {"path": "bedroom", "port": 8370, "label": "Stream out"}})
        conf = d.procs["so1"]
        self.assertTrue(conf.startswith(B.CMD_PREFIX))
        argv = json.loads(conf[len(B.CMD_PREFIX):])
        self.assertIn("owlnode.dsp.stream_out", argv)
        self.assertEqual(argv[argv.index("--path") + 1], "bedroom")
        self.assertEqual(argv[argv.index("--node") + 1], "owl-so1")
        self.assertIn("owl-so1", d.block_nodes["so1"])
        self.assertTrue(any(l["dst"]["node"] == "owl-so1" for l in d.links))

    def test_errors(self):
        bad = compile_(design([{"id": "so1", "type": "streamout", "params": {"path": "no spaces"}}], []))
        self.assertIsInstance(bad, CompileError)
        clash = compile_(design([{"id": "a", "type": "streamout"}, {"id": "b", "type": "streamout"}], []))
        self.assertIsInstance(clash, CompileError)
        self.assertIn("port 8370", str(clash))
        sat = compile_(design([{"id": "so1", "type": "streamout", "host": "kitchen"}], []))
        self.assertIsInstance(sat, CompileError)
        self.assertIn("hub only", str(sat))


class StreamLogic(unittest.TestCase):
    def test_header(self):
        h = S.wav_header()
        self.assertEqual(len(h), 44)
        self.assertEqual(h[:4], b"RIFF")
        self.assertEqual(h[8:16], b"WAVEfmt ")
        fmt = struct.unpack("<IHHIIHH", h[16:36])
        self.assertEqual(fmt, (16, 1, 2, 48000, 192000, 4, 16))
        self.assertEqual(h[36:40], b"data")

    def test_silence_until_primed_then_audio(self):
        s = S.Stream(buffer_ms=40)
        self.assertEqual(s.tick(), bytes(S.TICK))                     # nothing yet: silence
        s.feed(b"\x01" * S.TICK)                                       # 20 ms < 40 ms target: still priming
        self.assertEqual(s.tick(), bytes(S.TICK))
        s.feed(b"\x01" * S.TICK)
        self.assertEqual(s.tick(), b"\x01" * S.TICK)                  # primed: audio flows
        self.assertEqual(s.tick(), b"\x01" * S.TICK)
        self.assertEqual(s.tick(), bytes(S.TICK))                     # ran dry: silence, one underrun
        self.assertEqual(s.status()["underruns"], 1)

    def test_buffer_is_bounded(self):
        s = S.Stream(buffer_ms=40)
        s.feed(b"\x02" * (S.TICK * 20))                                # 400 ms at once
        st = s.status()
        self.assertLessEqual(st["buffered_ms"], 4 * 40)
        self.assertGreater(st["dropped_ms"], 0)
        self.assertEqual(len(s.buf) % S.FRAME, 0)

    def test_listeners_get_every_chunk_and_slow_ones_are_dropped(self):
        s = S.Stream()
        lid, q = s.add()
        s.tick()
        self.assertEqual(q.get_nowait(), bytes(S.TICK))
        for _ in range(int(S.MAX_BEHIND_S / S.TICK_S) + 2):           # nobody reads: it falls behind
            s.tick()
        self.assertEqual(s.status()["listeners"], 0)


class Http(unittest.TestCase):
    def test_stream_and_status(self):
        s = S.Stream(buffer_ms=20)
        srv = S.make_server(s, "bedroom", 0, host="127.0.0.1")
        port = srv.server_address[1]
        stop = threading.Event()
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        threading.Thread(target=S.run_clock, args=(s, stop), daemon=True).start()
        self.addCleanup(lambda: (stop.set(), srv.shutdown(), srv.server_close()))
        s.feed(b"\x05\x00" * (S.TICK // 2) * 3)
        r = urllib.request.urlopen(f"http://127.0.0.1:{port}/bedroom.wav", timeout=5)
        self.assertEqual(r.headers["Content-Type"], "audio/wav")
        t0 = time.monotonic()
        data = r.read(44 + S.TICK * 10)                                # header + 200 ms
        self.assertEqual(data[:4], b"RIFF")
        self.assertEqual(len(data), 44 + S.TICK * 10)
        self.assertGreater(time.monotonic() - t0, 0.12)               # paced in real time, not a burst
        st = json.load(urllib.request.urlopen(f"http://127.0.0.1:{port}/status", timeout=5))
        self.assertEqual(st["listeners"], 1)
        self.assertEqual(st["path"], "/bedroom.wav")
        r.close()
        with self.assertRaises(urllib.error.HTTPError) as e:
            urllib.request.urlopen(f"http://127.0.0.1:{port}/other.wav", timeout=5)
        self.assertEqual(e.exception.code, 404)
        e.exception.close()



class HomeAssistant(unittest.TestCase):
    """The hub reads each Stream out block's /status and publishes its listener count over MQTT."""

    def test_controls_reads_status_and_mqtt_publishes_it(self):
        from types import SimpleNamespace
        from owlnode.dsp import controls as C
        from owlnode.dsp import mqtt as M
        s = S.Stream()
        srv = S.make_server(s, "bedroom", 0, host="127.0.0.1")
        port = srv.server_address[1]
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(lambda: (srv.shutdown(), srv.server_close()))
        ctl = C.Controls.__new__(C.Controls)
        ctl.dep = SimpleNamespace(desired=SimpleNamespace(streams={"bedso": {"label": "Bedroom stream", "path": "bedroom", "port": port},
                                                                   "gone": {"label": "Gone", "path": "gone", "port": 1}}))
        v = ctl.stream_values()
        self.assertTrue(v["bedso"]["ok"])
        self.assertEqual(v["bedso"]["listeners"], 0)
        self.assertFalse(v["gone"]["ok"])

        sent = {}
        b = M.Bridge.__new__(M.Bridge)
        b.base, b.connected, b._last_stream = "owl-dsp/hub", True, {}
        b.client = SimpleNamespace(publish=lambda t, p, qos=0, retain=False: sent.__setitem__(t, p))
        b.publish_streams(v)
        self.assertEqual(sent["owl-dsp/hub/stream/bedso/listeners"], "0")
        self.assertEqual(sent["owl-dsp/hub/stream/gone/listeners"], "unknown")
        self.assertEqual(json.loads(sent["owl-dsp/hub/stream/bedso/attributes"])["path"], "bedroom")
        sent.clear()
        b.publish_streams(v)                                          # unchanged and recent: nothing re-sent
        self.assertEqual(sent, {})

if __name__ == "__main__":
    unittest.main()
