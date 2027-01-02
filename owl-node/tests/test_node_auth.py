"""A node's dsp role takes its share, live controls, the injector and the hub backup only from the hub it is paired
with (auth.py): paired once with the node's pairing code, then by the house key. A node paired before 0.14 trusts only
its hub's address, and takes the key from it. Runs the real SatHandler against a stub executor (no PipeWire)."""
import json, os, stat, sys, threading, unittest, urllib.error, urllib.request
from http.server import ThreadingHTTPServer
from types import SimpleNamespace

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from _owltmp import isolate  # noqa: E402
from owlnode import config  # noqa: E402
from owlnode.dsp import auth  # noqa: E402
from owlnode.dsp.satellite import SatClient  # noqa: E402
from owlnode.dsp import backup as BK  # noqa: E402

KEY = "k" * 43
OTHER = "o" * 43


class StubExecutor:
    def __init__(self):
        self.cfg = SimpleNamespace(name="kitchen", label="Kitchen", area="Kitchen", roles=["agent", "audio", "dsp"], registries=[])
        self.share, self.applied_at, self.error, self.calls = {"design": None}, None, None, []

    def status(self):
        return {"mode": "satellite", "host": self.cfg.name}

    def apply(self, share, restore=False):
        self.calls.append(("apply", share))
        return {"ok": True, "digest": "d"}

    def control(self, sets, params=None, procs=None, popup=()):
        self.calls.append(("control", sets, params))
        return {"ok": True, "controls_set": len(sets)}

    def clear(self):
        self.calls.append(("clear",))
        return {"ok": True}


class NodeAuth(unittest.TestCase):
    def setUp(self):
        isolate(self)
        os.makedirs(config.STATE_DIR, exist_ok=True)
        from owlnode.dsp import server
        self.server = server
        self.saved = server.SatHandler.sd, BK.HUB_BACKUP
        self.sd = server.SatHandler.sd = StubExecutor()
        BK.HUB_BACKUP = os.path.join(config.STATE_DIR, "hub-backup.json")
        self.code = auth.pairing_code()
        self.srv = ThreadingHTTPServer(("127.0.0.1", 0), server.SatHandler)
        threading.Thread(target=self.srv.serve_forever, daemon=True).start()
        self.base = f"http://127.0.0.1:{self.srv.server_address[1]}"

    def tearDown(self):
        self.srv.shutdown()
        self.srv.server_close()
        self.server.SatHandler.sd, BK.HUB_BACKUP = self.saved

    def call(self, method, path, body=None, key=None, headers=None):
        h = dict(headers or {})
        if body is not None:
            h["Content-Type"] = "application/json"
        if key:
            h["Authorization"] = f"Bearer {key}"
        req = urllib.request.Request(self.base + path, method=method, headers=h,
                                     data=json.dumps(body).encode() if body is not None else None)
        try:
            with urllib.request.urlopen(req, timeout=5) as r:
                return r.status, json.loads(r.read() or b"null")
        except urllib.error.HTTPError as e:
            return e.code, json.loads(e.read() or b"null")

    def pair(self, key=KEY, code=None, auth_key=None):
        body = {"registry": "http://192.0.2.10:8010", "hub": "http://192.0.2.10:8361", "hub_name": "livingroom", "key": key}
        if code is not None:
            body["code"] = code
        return self.call("PUT", "/api/dsp/pair", body, key=auth_key)

    def test_unpaired_takes_nothing_but_a_pairing_with_its_code(self):
        self.assertEqual(self.call("PUT", "/api/dsp/share", {"share": {}})[0], 401)
        self.assertEqual(self.call("POST", "/api/dsp/control", {"set": []})[0], 401)
        self.assertEqual(self.call("POST", "/api/dsp/clear", {})[0], 401)
        self.assertEqual(self.call("POST", "/api/dsp/inject", {"node": "x"})[0], 401)
        self.assertEqual(self.call("PUT", "/api/dsp/hub-backup", {"format": 1})[0], 401)
        code, r = self.pair()
        self.assertEqual(code, 401)
        self.assertIn("pairing code required", r["error"])
        self.assertEqual(self.pair(code="AAAA-AAAA")[0], 401)
        self.assertEqual(self.sd.calls, [])
        self.assertIsNone(auth.pairing())

    def test_pairing_then_only_the_key(self):
        code, r = self.pair(code=self.code.lower().replace("-", " "))       # typed sloppily on a phone
        self.assertEqual(code, 200, r)
        self.assertEqual((r["auth"], r["key_id"]), ("key", auth.key_id(KEY)))
        self.assertNotIn("key", r["paired"])
        self.assertEqual(stat.S_IMODE(os.stat(config.HUB_FILE).st_mode), 0o600)
        st = self.call("GET", "/api/dsp/status")[1]
        self.assertEqual(st["auth"], "key")
        self.assertNotIn(KEY, json.dumps(st))
        self.assertEqual(self.call("PUT", "/api/dsp/share", {"share": {"blocks": {}}})[0], 401)
        self.assertEqual(self.call("PUT", "/api/dsp/share", {"share": {"blocks": {}}}, key=OTHER)[0], 401)
        self.assertEqual(self.call("GET", "/api/dsp/share")[0], 401)
        self.assertEqual(self.call("PUT", "/api/dsp/share", {"share": {"blocks": {}}}, key=KEY)[0], 200)
        self.assertEqual(self.call("POST", "/api/dsp/control", {"set": [["n", "c", 1]], "params": {"g": {}}}, key=KEY)[0], 200)
        self.assertEqual([c[0] for c in self.sd.calls], ["apply", "control"])
        self.assertEqual(self.sd.calls[1][2], {"g": {}})

    def test_repairing(self):
        self.assertEqual(self.pair(code=self.code)[0], 200)
        self.assertEqual(self.pair(key=KEY, auth_key=KEY)[0], 200)            # the same hub (new registry URL)
        code, r = self.pair(key=OTHER)                                       # another hub without the code
        self.assertEqual(code, 401)
        self.assertIn("paired with a hub already", r["error"])
        self.assertEqual(self.pair(key=OTHER, code=self.code)[0], 200)       # with the code
        self.assertEqual(auth.pairing()["key"], OTHER)

    def test_a_hub_older_than_0_14_cannot_pair(self):
        code, r = self.call("PUT", "/api/dsp/pair", {"registry": "http://192.0.2.10:8010", "code": self.code})
        self.assertEqual(code, 400)
        self.assertIn("update the hub", r["error"])

    def test_paired_before_0_14_trusts_its_hub_address_then_takes_the_key(self):
        config.atomic_write(config.HUB_FILE, {"registry": "http://127.0.0.1:8010", "hub": "http://127.0.0.1:8362", "hub_name": "livingroom"})
        self.assertEqual(self.call("GET", "/api/dsp/status")[1]["auth"], "legacy")
        self.assertEqual(self.call("PUT", "/api/dsp/share", {"share": {"blocks": {}}})[0], 200)     # from its hub's address
        self.assertEqual(self.pair()[0], 200)                                 # the upgraded hub hands over its key
        self.assertEqual(auth.state(), "key")
        self.assertEqual(self.call("PUT", "/api/dsp/share", {"share": {"blocks": {}}})[0], 401)
        self.assertEqual(self.call("PUT", "/api/dsp/share", {"share": {"blocks": {}}}, key=KEY)[0], 200)

    def test_paired_before_0_14_refuses_everyone_else(self):
        config.atomic_write(config.HUB_FILE, {"registry": "http://192.0.2.10:8010", "hub": "http://192.0.2.10:8362"})
        self.assertEqual(self.call("PUT", "/api/dsp/share", {"share": {"blocks": {}}})[0], 401)
        self.assertEqual(self.pair()[0], 401)

    def test_hub_backup_for_the_hub_or_the_pairing_code(self):
        self.assertEqual(self.pair(code=self.code)[0], 200)
        bundle = {"format": 1, "hub": "livingroom", "made_at": 1, "data": {"design": {"name": "x"}, "house_key": KEY}}
        self.assertEqual(self.call("PUT", "/api/dsp/hub-backup", bundle, key=KEY)[0], 200)
        self.assertEqual(stat.S_IMODE(os.stat(BK.HUB_BACKUP).st_mode), 0o600)
        self.assertEqual(self.call("GET", "/api/dsp/hub-backup")[0], 401)
        self.assertEqual(self.call("GET", "/api/dsp/hub-backup", headers={"X-Owl-Pairing-Code": "AAAA-AAAA"})[0], 401)
        code, got = self.call("GET", "/api/dsp/hub-backup", headers={"X-Owl-Pairing-Code": self.code})
        self.assertEqual((code, got["data"]["house_key"]), (200, KEY))
        self.assertEqual(self.call("GET", "/api/dsp/hub-backup", key=KEY)[0], 200)

    def test_unpair_with_the_key_or_the_code(self):
        self.assertEqual(self.pair(code=self.code)[0], 200)
        self.assertEqual(self.call("DELETE", "/api/dsp/pair")[0], 401)
        self.assertEqual(self.call("DELETE", "/api/dsp/pair", headers={"X-Owl-Pairing-Code": self.code})[0], 200)
        self.assertIsNone(auth.pairing())


class BackupPush(unittest.TestCase):
    """The hub's backup goes only to nodes added in the designer, and never with the house key or a camera's link."""

    def test_who_gets_what(self):
        from http.server import BaseHTTPRequestHandler
        from owlnode.dsp import server
        isolate(self)
        got = []

        class Recorder(BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def do_PUT(self):
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                got.append((self.path.split("/")[1], self.headers.get("Authorization"), body))
                self.send_response(200)
                self.send_header("Content-Length", "2")
                self.end_headers()
                self.wfile.write(b"{}")
        rec = ThreadingHTTPServer(("127.0.0.1", 0), Recorder)
        threading.Thread(target=rec.serve_forever, daemon=True).start()
        base = f"http://127.0.0.1:{rec.server_address[1]}"
        key = auth.house_key()

        def node(name, status, trusted=True, salt=None):
            c = SatClient(name, f"{base}/{name}", trusted=trusted, salt=salt)
            c.ok, c.status, c.access = True, status, lambda: (f"{base}/{name}", key if trusted else None)
            return c
        inv = SimpleNamespace(book=None, sats={"new": node("new", {"mode": "satellite", "auth": "key"}),
                                               "old": node("old", {"mode": "satellite"}),
                                               "own": node("own", {"mode": "satellite", "auth": "key"}, salt="s"),
                                               "found": node("found", {"mode": "satellite", "auth": "key"}, trusted=False)})
        server.BACKUP_PUSHED.clear()
        config.atomic_write(os.path.join(config.STATE_DIR, "dsp-design.json"), {"blocks": [
            {"id": "cam", "type": "rtsp", "params": {"url": "rtsp://u:s3cret@192.0.2.9/x"}}], "wires": []})
        from owlnode.dsp import blocks, hidden
        links = hidden.Links(blocks.load())
        stopping = []
        t = threading.Thread(target=server.push_backups, args=(SimpleNamespace(name="livingroom"), inv, stopping, 1, links), daemon=True)
        t.start()
        try:
            for _ in range(100):
                if len(got) >= 3:
                    break
                threading.Event().wait(0.05)
        finally:
            stopping.append(1)
            t.join(5)
            rec.shutdown()
            rec.server_close()
        by = {name: (authz, body) for name, authz, body in got}
        self.assertEqual(sorted(by), ["new", "old", "own"])                   # never to a node merely found
        for _, body in by.values():
            self.assertNotIn(key, json.dumps(body))
            self.assertNotIn("s3cret", json.dumps(body))
            self.assertIn("#hidden:", json.dumps(body))
        self.assertEqual(by["new"][0], f"Bearer {key}")


class Keys(unittest.TestCase):
    def setUp(self):
        isolate(self)

    def test_house_key_and_code_files_are_owner_only_and_stable(self):
        k = auth.house_key()
        self.assertEqual(auth.house_key(), k)
        self.assertTrue(auth.KEY_RE.match(k))
        c = auth.pairing_code()
        self.assertRegex(c, r"^[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}$")
        self.assertEqual(auth.pairing_code(), c)
        for name in ("house-key", "pairing-code"):
            self.assertEqual(stat.S_IMODE(os.stat(os.path.join(config.STATE_DIR, name)).st_mode), 0o600)

    def test_a_backup_never_carries_the_key_but_an_old_one_still_brings_it(self):
        k = auth.house_key()
        bundle = BK.make("livingroom")
        self.assertNotIn(k, json.dumps(bundle))
        bundle["data"]["house_key"] = k                                     # a node's copy from 0.14.1
        isolate(self)                                                       # a replacement machine
        self.assertNotEqual(auth.house_key(), k)
        r = BK.restore(bundle, "newhub")
        self.assertIn("house_key", r["restored"])
        self.assertEqual(auth.house_key(), k)

    def test_tighten_makes_old_files_owner_only(self):
        os.makedirs(config.STATE_DIR, exist_ok=True)
        p = os.path.join(config.STATE_DIR, "hub-backup.json")
        config.atomic_write(p, {"x": 1}, mode=0o644)
        auth.tighten()
        self.assertEqual(stat.S_IMODE(os.stat(p).st_mode), 0o600)

    def test_atomic_write_is_owner_only_by_default(self):
        p = os.path.join(config.STATE_DIR, "state.json")
        config.atomic_write(p, {"a": 1})
        self.assertEqual(stat.S_IMODE(os.stat(p).st_mode), 0o600)


if __name__ == "__main__":
    unittest.main()
