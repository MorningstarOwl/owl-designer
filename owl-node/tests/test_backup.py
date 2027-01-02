"""The hub's backup bundle: what it carries (never the MQTT password), the old hub's name moved to the new one on
restore, a satellite keeping and serving the latest bundle."""
import json, os, sys, tempfile, threading, unittest, urllib.request
from http.server import ThreadingHTTPServer

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode import config  # noqa: E402
from owlnode.dsp import backup as BK  # noqa: E402

DESIGN = {"name": "Living room", "blocks": [{"id": "vol", "type": "gain", "host": "oldhub"}, {"id": "k", "type": "gain", "host": "kitchen"}],
          "wires": [{"id": "w", "from": "pw:oldhub:alsa_input.mic|out", "to": "vol|in"},
                    {"id": "x", "from": "vol|out", "to": "pw:kitchen:alsa_output.k|in"}],
          "layout": {"pw:oldhub:alsa_input.mic": {"x": 1}}, "devices": {"pw:oldhub:alsa_input.mic": {"label": "Room mic"}},
          "panels": [{"items": [{"key": "vol.gain_db"}]}]}


class Bundle(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp(prefix="owl-bk-")
        self._saved = config.STATE_DIR
        config.STATE_DIR = self.dir
        config.atomic_write(os.path.join(self.dir, "dsp-design.json"), DESIGN)
        config.atomic_write(os.path.join(self.dir, "dsp-nodes.json"), {"nodes": [{"host": "kitchen", "url": "http://192.0.2.20:8362"},
                                                                                 {"host": "newhub", "url": "http://192.0.2.30:8362"}], "removed": []})
        config.atomic_write(os.path.join(self.dir, "mqtt.json"), {"host": "broker", "username": "ha", "password": "s3cret"})

    def tearDown(self):
        config.STATE_DIR = self._saved

    def test_make_leaves_out_the_mqtt_password(self):
        b = BK.make("oldhub")
        self.assertEqual(b["data"]["design"], DESIGN)
        self.assertEqual(b["data"]["mqtt"], {"host": "broker", "username": "ha"})
        self.assertNotIn("s3cret", json.dumps(b))
        self.assertIsNone(b["data"]["prev"])

    def test_digest_ignores_the_time(self):
        a, b = BK.make("oldhub"), BK.make("oldhub")
        b["made_at"] += 100
        self.assertEqual(BK.digest(a), BK.digest(b))

    def test_restore_moves_the_old_hub_name_and_keeps_a_local_password(self):
        bundle = BK.make("oldhub")
        fresh = tempfile.mkdtemp(prefix="owl-bk2-")
        config.STATE_DIR = fresh
        config.atomic_write(os.path.join(fresh, "mqtt.json"), {"host": "broker", "username": "ha", "password": "local"})
        r = BK.restore(bundle, "newhub")
        self.assertTrue(r["renamed"])
        d = config.read_json(os.path.join(fresh, "dsp-design.json"))
        self.assertNotIn("host", d["blocks"][0])                       # was on the old hub: now on the hub
        self.assertEqual(d["blocks"][1]["host"], "kitchen")
        self.assertEqual(d["wires"][0]["from"], "pw:newhub:alsa_input.mic|out")
        self.assertEqual(d["wires"][1]["to"], "pw:kitchen:alsa_output.k|in")
        self.assertEqual(list(d["layout"]), ["pw:newhub:alsa_input.mic"])
        self.assertEqual(list(d["devices"]), ["pw:newhub:alsa_input.mic"])
        self.assertEqual(config.read_json(os.path.join(fresh, "mqtt.json")), {"host": "broker", "username": "ha", "password": "local"})
        # the new hub was one of the old hub's nodes: it is not its own node now
        self.assertEqual([n["host"] for n in config.read_json(os.path.join(fresh, "dsp-nodes.json"))["nodes"]], ["kitchen"])

    def test_a_password_is_not_taken_to_another_broker(self):
        bundle = BK.make("oldhub")
        for other in ({"host": "elsewhere"}, {"tls": True}, {"port": 1}, {"username": "x"}):
            b = json.loads(json.dumps(bundle))
            b["data"]["mqtt"].update(other, password="sent along")
            BK.restore(b, "newhub")
            self.assertNotIn("password", config.read_json(os.path.join(self.dir, "mqtt.json")), other)
            config.atomic_write(os.path.join(self.dir, "mqtt.json"), {"host": "broker", "username": "ha", "password": "s3cret"})

    def test_restore_keeps_the_names_when_the_old_hub_stays(self):
        # moving the hub to a new machine while the old one stays on as a node: its blocks and devices stay its own
        bundle = BK.make("oldhub")
        fresh = tempfile.mkdtemp(prefix="owl-bk3-")
        config.STATE_DIR = fresh
        r = BK.restore(bundle, "newhub", keep_names=True)
        self.assertFalse(r["renamed"])
        d = config.read_json(os.path.join(fresh, "dsp-design.json"))
        self.assertEqual(d["blocks"][0]["host"], "oldhub")
        self.assertEqual(d["wires"][0]["from"], "pw:oldhub:alsa_input.mic|out")
        self.assertEqual(list(d["devices"]), ["pw:oldhub:alsa_input.mic"])
        self.assertEqual([n["host"] for n in config.read_json(os.path.join(fresh, "dsp-nodes.json"))["nodes"]], ["kitchen"])

    def test_restore_refuses_other_json(self):
        with self.assertRaises(ValueError):
            BK.restore({"design": {}}, "x")


class SatelliteKeepsIt(unittest.TestCase):
    """A paired node keeps its hub's latest bundle and hands it back to its hub (0.14: only with the house key;
    test_node_auth covers the refusals and the pairing-code path)."""

    def test_put_then_get(self):
        from _owltmp import isolate
        from owlnode.dsp import server
        isolate(self)
        key = "k" * 43
        config.atomic_write(config.HUB_FILE, {"registry": "http://192.0.2.10:8010", "hub_name": "oldhub", "key": key})
        saved = BK.HUB_BACKUP
        BK.HUB_BACKUP = os.path.join(config.STATE_DIR, "hub-backup.json")
        srv = ThreadingHTTPServer(("127.0.0.1", 0), server.SatHandler)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        base = f"http://127.0.0.1:{srv.server_address[1]}/api/dsp/hub-backup"
        auth = {"Authorization": f"Bearer {key}"}
        try:
            with self.assertRaises(urllib.error.HTTPError):
                urllib.request.urlopen(urllib.request.Request(base, headers=auth))         # nothing stored yet: 404
            bundle = {"format": 1, "hub": "oldhub", "made_at": 1, "data": {"design": DESIGN}}
            req = urllib.request.Request(base, data=json.dumps(bundle).encode(), method="PUT",
                                         headers=dict(auth, **{"Content-Type": "application/json"}))
            self.assertEqual(json.loads(urllib.request.urlopen(req).read())["digest"], BK.digest(bundle))
            got = json.loads(urllib.request.urlopen(urllib.request.Request(base, headers=auth)).read())
            self.assertEqual((got["hub"], got["data"]["design"]["name"]), ("oldhub", "Living room"))
        finally:
            srv.shutdown()
            srv.server_close()
            BK.HUB_BACKUP = saved


if __name__ == "__main__":
    unittest.main()
