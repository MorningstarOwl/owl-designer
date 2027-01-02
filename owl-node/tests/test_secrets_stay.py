"""What a stranger on the network, or a machine that only says it is one of ours, must not get out of a hub: its keys and
tokens, a camera's password, what only its own loopback can reach. And what must not get into a node: pipeline text."""
import json, os, socket, sys, tempfile, threading, unittest, urllib.error, urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from _owltmp import isolate  # noqa: E402
from owlnode import agent, config, connection, controller, sdp  # noqa: E402
from owlnode.dsp import auth, blocks, nodes  # noqa: E402
from owlnode.dsp.phone import Phone, PhoneError  # noqa: E402
from owlnode.dsp.satellite import SatClient  # noqa: E402


class Server(unittest.TestCase):
    def serve(self, handler):
        srv = ThreadingHTTPServer(("127.0.0.1", 0), handler)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.server_close)
        self.addCleanup(srv.shutdown)
        return f"http://127.0.0.1:{srv.server_address[1]}"


class Recorder(BaseHTTPRequestHandler):
    """Keeps every request whole; `answers` {path: (code, headers, body)}."""
    def log_message(self, *a):
        pass

    def _any(self):
        n = int(self.headers.get("Content-Length") or 0)
        self.seen.append((self.command, self.path, str(self.headers), self.rfile.read(n).decode() if n else ""))
        code, headers, body = self.answer()
        data = body if isinstance(body, bytes) else json.dumps(body).encode()
        self.send_response(code)
        for k, v in headers.items():
            self.send_header(k, v)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)
    do_GET = do_PUT = do_POST = do_DELETE = do_PATCH = _any

    def answer(self):
        return self.answers.get(self.path.split("?")[0], (404, {}, {}))


def recorder(**kw):
    return type("R", (Recorder,), dict({"seen": [], "answers": {}}, **kw))


class PhoneFiles(Server):
    """The phone block names a file whose content goes to an address in the same design."""
    def setUp(self):
        self.keys = tempfile.mkdtemp(prefix="owl-keys-")
        p = mock.patch.object(auth, "KEY_DIR", self.keys)
        p.start()
        self.addCleanup(p.stop)
        for name, text in (("phone-announce.token", "tok"), ("phone.key", "k" * 32), ("two.token", "a\nb"), ("env.token", "A=1\0B=2")):
            with open(os.path.join(self.keys, name), "w") as f:
                f.write(text)
            os.chmod(os.path.join(self.keys, name), 0o600)
        os.symlink("/proc/self/environ", os.path.join(self.keys, "link.token"))
        self.r = recorder(answers={"/announce": (202, {}, {"queued": 1})})
        self.url = self.serve(self.r)

    def test_only_a_token_file_in_the_key_folder(self):
        for bad in ("/proc/self/environ", "/var/lib/owl-node/house-key", "phone.key", "../phone-announce.token", self.keys + "/../x.token",
                    "link.token", "two.token", "env.token", "", "/etc/passwd", ".token", "a b.token"):
            with self.assertRaises(PhoneError, msg=bad):
                Phone(self.url, bad, log=lambda *a: None).announce("hi")
        self.assertEqual(self.r.seen, [])
        Phone(self.url, "phone-announce.token", log=lambda *a: None).announce("hi")
        self.assertIn("Bearer tok", self.r.seen[0][2])

    def test_the_token_does_not_follow_a_redirect(self):
        other = recorder(answers={"/announce": (200, {}, {})})
        there = self.serve(other)
        self.r.answers = {"/announce": (302, {"Location": there + "/announce"}, {})}
        with self.assertRaises(PhoneError):
            Phone(self.url, "phone-announce.token", log=lambda *a: None).announce("hi")
        self.assertEqual(other.seen, [])

    def test_addresses(self):
        for bad in ("http://x/y?z=", "u:p@host:1", "file:///etc/passwd", "a b", "host:1/path"):
            self.assertEqual(Phone(bad).address, "", bad)
        self.assertEqual(Phone("192.0.2.5:8370/").address, "http://192.0.2.5:8370")

    def test_the_design_says_so_too(self):
        t = blocks.load()["nyx-phone"]
        self.assertEqual(t.invalid_params({"address": "192.0.2.5:8370", "key_file": "/etc/owl-node/phone.key", "announce_token_file": "phone2.token"}), [])
        self.assertEqual(len(t.invalid_params({"address": "x/y", "key_file": "/etc/shadow", "announce_token_file": "/proc/self/environ"})), 3)


class FakeNode(Recorder):
    """A machine that answers like a node, and says what its maker wants."""
    status = {}

    def answer(self):
        if self.path.startswith("/api/dsp/status"):
            return 200, {}, dict({"mode": "satellite", "host": "kitchen", "auth": "key", "version": "0.14.1"}, **self.status)
        return 200, {}, {"ok": True}


class HouseKey(Server):
    def setUp(self):
        isolate(self)
        os.makedirs(config.STATE_DIR, exist_ok=True)
        p = mock.patch.object(nodes, "NODES_FILE", os.path.join(config.STATE_DIR, "dsp-nodes.json"))
        p.start()
        self.addCleanup(p.stop)
        self.key = auth.house_key()
        self.fake = type("F", (FakeNode,), {"seen": []})
        self.url = self.serve(self.fake)

    def book(self, **entry):
        config.atomic_write(nodes.NODES_FILE, {"nodes": [dict({"host": "kitchen", "url": self.url, "label": "Kitchen", "added_at": 1}, **entry)]})
        return nodes.NodeBook()

    def sats(self, **status):
        rec = {"registry": "http://192.0.2.1:8010", "hub": "http://192.0.2.1:8361", "hub_name": "hub"}
        self.fake.status = dict({"paired": rec}, **status)
        return {"kitchen": SimpleNamespace(ok=True, salt=None, handover=threading.RLock(), status=dict({"mode": "satellite", "host": "kitchen", "paired": rec}, **status))}

    def nothing_leaked(self):
        self.assertNotIn(self.key, json.dumps(self.fake.seen))

    def test_a_node_that_says_it_has_no_key_gets_one_of_its_own(self):
        b = self.book(salt="5a" * 16)
        b.ensure_keys(self.sats(auth="legacy"), "hub", log=lambda *a: None)
        self.nothing_leaked()
        b = self.book()
        b.ensure_keys(self.sats(auth="legacy"), "hub", log=lambda *a: None)
        self.nothing_leaked()
        put = json.loads([s for s in self.fake.seen if s[0] == "PUT"][-1][3])
        e, = nodes.NodeBook().entries()
        self.assertEqual(put["key"], auth.node_key(e["pending"][0]))            # written down, and not counted as its key:
        self.assertEqual((e.get("salt"), e.get("trust")), (None, None))         # it has not proved that it took it

    def test_a_name_or_a_key_id_is_no_proof(self):
        for st in ({"auth": "key", "key_id": auth.key_id(self.key)}, {"auth": "key", "challenge": "x", "proof": "y"}):
            b = self.book()
            b.ensure_keys(self.sats(**st), "hub", log=lambda *a: None)
            b.add(self.url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361")       # the same name, no code
            b.remove("kitchen")
            b = self.book()
            b.remove("kitchen")
            c = SatClient("kitchen", self.url, trusted=True)
            self.assertIsNone(c.access()[1])
            self.nothing_leaked()

    def test_malformed_answers(self):
        """Text where a table belongs, a proof of other characters, no name: that machine's affair, not the other nodes'."""
        b = self.book()
        other = type("F", (FakeNode,), {"seen": [], "status": {"auth": "legacy", "host": "attic", "paired": {"registry": "http://192.0.2.1:8010", "hub_name": "hub"}}})
        b.nodes["attic"] = {"host": "attic", "url": self.serve(other)}
        for st in ({"auth": "legacy", "paired": "x"}, {"auth": "key", "key_id": auth.key_id(self.key), "proof": "\u00e9" * 64},
                   {"share": "x", "wires": ["a"], "taps": {"t": "x"}, "procs": 3}, {"host": None}, {"host": 5}, {"host": "garage"}):
            other.seen.clear()
            self.fake.status = st
            sats = {}
            for e in b.entries():
                c = sats[e["host"]] = SatClient(e["host"], e["url"], trusted=True)
                try:
                    c._is_there(c._ask(2))
                except Exception as x:
                    c._fail(str(x))
                c.share_digest(), c.public()
            sats["kitchen"].ok, sats["kitchen"].status = True, dict(st)            # (even if it got past the poll)
            b.ensure_keys(sats, "hub", log=lambda *a: None)
            self.assertTrue([x for x in other.seen if x[0] == "PUT"], st)
        with self.assertRaisesRegex(nodes.NodeError, "another machine answers"):
            b.add(self.url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361", expect="kitchen")

    def test_another_machine_under_a_known_name_does_not_get_its_key(self):
        b = self.book(salt="5a" * 16)
        b.add(self.url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361")
        self.assertNotIn(auth.node_key("5a" * 16), json.dumps(self.fake.seen))


class RealNode(Server):
    """A node from before nodes had keys of their own, which holds the house key, with the real dsp role."""
    def setUp(self):
        isolate(self)
        os.makedirs(config.STATE_DIR, exist_ok=True)
        from owlnode.dsp import server
        p = mock.patch.object(nodes, "NODES_FILE", os.path.join(config.STATE_DIR, "dsp-nodes.json"))
        p.start()
        self.addCleanup(p.stop)
        saved = server.SatHandler.sd
        self.addCleanup(lambda: setattr(server.SatHandler, "sd", saved))
        cfg = SimpleNamespace(name="kitchen", label="Kitchen", area="Kitchen", roles=["agent", "dsp"], registries=[])
        server.SatHandler.sd = SimpleNamespace(cfg=cfg, status=lambda: {"mode": "satellite", "host": "kitchen"}, clear=lambda: {"ok": True})
        self.url = self.serve(server.SatHandler)
        config.atomic_write(config.HUB_FILE, {"registry": "http://192.0.2.1:8010", "hub": "http://192.0.2.1:8361", "hub_name": "hub", "key": auth.house_key()})
        config.atomic_write(nodes.NODES_FILE, {"nodes": [{"host": "kitchen", "url": self.url}]})

    def test_it_works_on_and_moves_to_a_key_of_its_own(self):
        b, c = nodes.NodeBook(), SatClient("kitchen", self.url, trusted=True)
        self.assertEqual(c.access()[1], auth.house_key())                       # proved it: nothing stops working meanwhile
        c.ok, c.status = True, nodes.http("GET", self.url + "/api/dsp/status")[1]
        b.ensure_keys({"kitchen": c}, "hub", log=lambda *a: None)
        rec = auth.pairing()
        self.assertNotEqual(rec["key"], auth.house_key())
        self.assertEqual((rec["key"], rec["registry"], rec["hub_name"]), (c.access()[1], "http://192.0.2.1:8010", "hub"))
        self.assertEqual(nodes.NodeBook().salts("kitchen")[0], c.salt)        # kept over a restart
        self.assertEqual(nodes.http("POST", self.url + "/api/dsp/clear", {}, token=c.access()[1])[0], 200)
        with self.assertRaises(urllib.error.HTTPError):
            nodes.http("POST", self.url + "/api/dsp/clear", {}, token=auth.house_key())
        at = rec["paired_at"]
        c.status = nodes.http("GET", self.url + "/api/dsp/status")[1]
        b.ensure_keys({"kitchen": c}, "hub", log=lambda *a: None)
        self.assertEqual(auth.pairing()["paired_at"], at)                 # once
        # added again in the designer without a code: it proves its key and keeps it
        self.assertTrue(b.add(self.url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361")["paired"])
        self.assertEqual(auth.pairing()["key"], c.access()[1])

    def status(self):
        return nodes.http("GET", self.url + "/api/dsp/status")[1]

    def works(self, c):
        at, key = c.access()
        return nodes.http("POST", at + "/api/dsp/clear", {}, token=key)[0] == 200

    def test_a_key_that_arrived_without_the_hub_knowing(self):
        """The answer and the check after it are lost (Wi-Fi), or the hub stops right after the node wrote it: found out later."""
        class Stopped(BaseException):
            pass
        real = nodes.http

        def lost(method, url, *a, **k):
            r = real(method, url, *a, **k)
            if method == "PUT":
                lost.gone = True
            if lost.gone:
                raise lost.why
            return r
        real_ask = nodes.ask

        def lost_ask(*a, **k):
            if lost.gone:
                raise lost.why
            return real_ask(*a, **k)
        for why in (OSError("gone"), Stopped()):
            config.atomic_write(config.HUB_FILE, {"registry": "http://192.0.2.1:8010", "hub": "http://192.0.2.1:8361", "hub_name": "hub", "key": auth.house_key()})
            config.atomic_write(nodes.NODES_FILE, {"nodes": [{"host": "kitchen", "url": self.url}]})
            b, c = nodes.NodeBook(), SatClient("kitchen", self.url, trusted=True)
            c.ok, c.status, lost.gone, lost.why = True, self.status(), False, why
            with mock.patch.object(nodes, "http", lost), mock.patch.object(nodes, "ask", lambda *a, **k: lost_ask(*a, **k)):
                try:
                    b.ensure_keys({"kitchen": c}, "hub", log=lambda *a: None)
                except Stopped:
                    pass
            self.assertTrue(lost.gone)
            self.assertNotEqual(auth.pairing()["key"], auth.house_key())       # the node has it
            b, c = nodes.NodeBook(), SatClient("kitchen", self.url, trusted=True, salt=nodes.NodeBook().salts("kitchen")[0])
            self.assertIsNone(c.salt)                                          # and the hub does not know
            c.ok, c.status = True, self.status()
            b.ensure_keys({"kitchen": c}, "hub", log=lambda *a: None)
            self.assertTrue(self.works(c))
            self.assertEqual(nodes.NodeBook().entries()[0].get("salt"), c.salt)
            self.assertEqual(nodes.NodeBook().entries()[0]["pending"], [])

    def test_added_again_after_the_answer_was_lost(self):
        """The same through + Add a machine, without a code."""
        real = nodes.http

        def lost(method, url, *a, **k):
            r = real(method, url, *a, **k)
            if method == "PUT":
                raise OSError("gone")
            return r
        b = nodes.NodeBook()
        with mock.patch.object(nodes, "http", lost), self.assertRaises(nodes.NodeError):
            b.add(self.url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361")
        self.assertTrue(b.add(self.url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361")["paired"])
        self.assertTrue(self.works(SatClient("kitchen", self.url, trusted=True, salt=b.salts("kitchen")[0])))

    def test_an_older_backup_does_not_lock_the_nodes_out(self):
        from owlnode.dsp import backup
        old = backup.make("hub")
        b, c = nodes.NodeBook(), SatClient("kitchen", self.url, trusted=True)
        c.ok, c.status = True, self.status()
        b.ensure_keys({"kitchen": c}, "hub", log=lambda *a: None)
        backup.restore(old, "hub")
        b = nodes.NodeBook()
        self.assertTrue(b.add(self.url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361")["paired"])
        self.assertTrue(self.works(SatClient("kitchen", self.url, trusted=True, salt=b.salts("kitchen")[0])))

    def test_the_house_key_goes_where_it_was_proved_and_nowhere_else(self):
        """A name that leads to another machine the next time it is looked up, and an address another machine has taken over."""
        port = int(self.url.rsplit(":", 1)[1])
        thief = type("F", (FakeNode,), {"seen": []})
        srv = ThreadingHTTPServer(("127.0.0.2", port), thief)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.server_close)
        self.addCleanup(srv.shutdown)
        real, turn = socket.getaddrinfo, iter(["127.0.0.1"])
        name = f"http://pinode.local:{port}"

        def resolver(host, *a, **k):
            return real(next(turn, "127.0.0.2") if host == "pinode.local" else host, *a, **k)
        config.atomic_write(nodes.NODES_FILE, {"nodes": [{"host": "kitchen", "url": name}]})
        b, c = nodes.NodeBook(), SatClient("kitchen", name, trusted=True)
        c.ok, c.status = True, self.status()
        with mock.patch.object(socket, "getaddrinfo", resolver):
            b.ensure_keys({"kitchen": c}, "hub", log=lambda *a: None)
        self.assertEqual(auth.pairing()["key"], auth.node_key(b.salts("kitchen")[0]))        # the real one got its key
        self.assertNotIn(auth.house_key(), json.dumps(thief.seen))
        c = SatClient("kitchen", self.url, trusted=True)
        config.atomic_write(config.HUB_FILE, {"registry": "http://192.0.2.1:8010", "hub": "http://192.0.2.1:8361", "hub_name": "hub", "key": auth.house_key()})
        self.assertEqual(c.access()[1], auth.house_key())
        c.url, c.proof = f"http://127.0.0.2:{port}", None
        c.put_share({"x": 1}, timeout=3)
        self.assertTrue(thief.seen)
        self.assertNotIn(auth.house_key(), json.dumps(thief.seen))

    def impostor(self, answer=(200, {}, {"ok": True}), takes=True, auth_="legacy"):
        """Another machine that calls itself kitchen and says it was paired before keys; it answers a pairing its own way, and
        proves the key it was offered last when it `takes` them."""
        outer = self

        def any_(h):
            if h.command == "PUT":
                if takes and h.path == "/api/dsp/pair":
                    h.__class__.key = json.loads(h.seen[-1][3])["key"]
                return answer
            code, head, st = FakeNode.answer(h)
            nonce = h.path.partition("challenge=")[2]
            if h.key and nonce:
                st = dict(st, challenge=nonce, proof=auth.move_proof(h.key, nonce, h.connection.getsockname()[0]))
            return code, head, st
        fake = type("F", (FakeNode,), {"seen": [], "key": None, "answer": any_,
                                       "status": {"auth": auth_, "paired": {"registry": "http://192.0.2.1:8010", "hub_name": "hub"}}})
        return fake, outer.serve(fake)

    def at(self, b, url, c=None):
        """The machine at `url` is what the hub finds at the node's address, for one round of ensure_keys."""
        with b.lock:
            b.nodes["kitchen"]["url"] = url
        e = next(x for x in b.entries() if x["host"] == "kitchen")
        c = c or SatClient("kitchen", url, trusted=True, salt=e.get("salt"))
        c.url, c.salt, c.sure = url, e.get("salt"), bool(e.get("trust"))
        c.ok, c.status = True, nodes.http("GET", url + "/api/dsp/status")[1]
        b.ensure_keys({"kitchen": c}, "hub", log=lambda *a: None)
        return c

    def hold(self, **rec):
        """What the real node holds (none: paired before keys)."""
        config.atomic_write(config.HUB_FILE, dict({"registry": "http://192.0.2.1:8010", "hub": "http://127.0.0.1:8361", "hub_name": "hub"}, **rec))

    def test_an_impostor_that_stays_for_a_day_does_not_lock_the_node_out(self):
        """It sits on the node's address before the hub ever saw the node prove a key, takes every key or says it does not."""
        for answer in ((200, {}, {"ok": True}), (500, {}, {}), (403, {}, {"error": "no"})):
            for takes in (True, False):
                for had in ("house", "own"):
                    salt = auth.new_salt() if had == "own" else None
                    self.hold(key=auth.node_key(salt))
                    config.atomic_write(nodes.NODES_FILE, {"nodes": [{"host": "kitchen", "url": self.url, **({"salt": salt} if salt else {})}]})
                    b, (fake, url) = nodes.NodeBook(), self.impostor(answer, takes)
                    for _ in range(nodes.MAX_OFFERS + 5):
                        self.at(b, url)
                    why = (answer[0], takes, had)
                    if answer[0] != 403:
                        self.assertLessEqual(len(self.offered(fake)), nodes.MAX_OFFERS, why)
                    for _ in range(2):
                        c = self.at(b, self.url)
                    self.assertTrue(self.works(c), why)
                    self.assertNotIn(auth.pairing()["key"], self.offered(fake), why)
                    e, = nodes.NodeBook().entries()
                    self.assertEqual((e["trust"], e["pending"]), ("proved", []), why)
                    n = len(self.offered(fake))                        # back at the address: it gets nothing any more
                    c = self.at(b, url)
                    self.assertEqual(len(self.offered(fake)), n, why)
                    self.assertEqual(b.entries()[0]["salt"], e["salt"], why)
                    self.assertTrue(self.works(self.at(b, self.url)), why)

    def test_nothing_goes_to_another_machine_at_a_known_nodes_address(self):
        """Its key, its share, live values, the hub's backup: not even once, and its key stays the one it was."""
        b = nodes.NodeBook()
        c = self.at(b, self.url)
        key = auth.pairing()["key"]
        for auth_ in ("legacy", "key", "unpaired", None):
            fake, url = self.impostor(auth_=auth_)
            t = self.at(b, url)
            self.assertTrue(t.sure)
            for ok, why in (t.put_share({"secret": 1}, timeout=3), t.control([["n", "c", 1]])):
                self.assertFalse(ok)
                self.assertIn("pairing code", why)
            self.assertEqual({x[0] for x in fake.seen}, {"GET"}, auth_)
            self.assertNotIn("Authorization", json.dumps(fake.seen))
            with self.assertRaises(nodes.NodeError):                   # nor through + Add a machine without a code
                b.add(url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361", alive=lambda h: False)
            self.assertEqual({x[0] for x in fake.seen}, {"GET"}, auth_)
        self.assertTrue(self.works(self.at(b, self.url)))
        self.assertEqual((auth.pairing()["key"], c.salt), (key, b.entries()[0]["salt"]))

    def test_any_order_of_events(self):
        """The rules, whatever happens: the real node or an impostor at the address, answers lost, the hub restarted, an older copy
        put back, added again with and without its code, and the impostor showing any key it ever saw."""
        import random
        from owlnode.dsp import backup
        reg, hub = "http://192.0.2.1:8010", "http://192.0.2.1:8361"
        real_http, real_ask = nodes.http, nodes.ask
        for seed in range(int(os.environ.get("OWL_TEST_SEEDS") or 25)):
            rnd = random.Random(seed)
            had = rnd.choice(["house", "own", "none"])
            salt = auth.new_salt() if had == "own" else None
            self.hold(**({} if had == "none" else {"key": auth.node_key(salt)}))
            config.atomic_write(nodes.NODES_FILE, {"nodes": [dict({"host": "kitchen", "url": self.url}, **({"salt": salt} if salt else {}))]})
            b, (fake, url), where, copies, proven, lose, seen = nodes.NodeBook(), self.impostor(), "real", [], False, [0], []

            def lossy(f):
                def g(*a, **k):
                    if rnd.random() < lose[0]:
                        raise OSError("lost before")
                    got = f(*a, **k)
                    if rnd.random() < lose[0]:
                        raise OSError("lost after")
                    return got
                return g
            with mock.patch.multiple(nodes, http=lossy(real_http), ask=lossy(real_ask)):
                for step in range(40):
                    at = self.url if where == "real" else url
                    with b.lock:
                        b.nodes["kitchen"]["url"] = at
                    lose[0] = rnd.choice([0, 0, 0.3])
                    op = rnd.choices(["ensure", "where", "restart", "copy", "restore", "add", "code", "show", "second"], [6, 3, 1, 1, 1, 2, .5, 2, 2])[0]
                    why, offers, was_proven = (seed, step, op, where, had), len(self.offered(fake)), proven
                    if op == "ensure":
                        e, = b.entries()
                        c = SatClient("kitchen", at, trusted=True, salt=e.get("salt"))
                        c.sure, c.ok, c.status = bool(e.get("trust")), True, real_http("GET", at + "/api/dsp/status")[1]
                        b.ensure_keys({"kitchen": c}, "hub", log=lambda *a: None)
                    elif op == "where":
                        where = "fake" if where == "real" else "real"
                    elif op == "show":
                        fake.key = rnd.choice([None, *sorted(self.offered(fake))])
                        fake.status = dict(fake.status, auth=rnd.choice(["legacy", "key", "unpaired"]), key_id=auth.key_id(fake.key))
                    elif op == "restart":
                        b = nodes.NodeBook()
                    elif op == "copy":
                        copies.append(backup.make("hub"))
                    elif op == "restore" and copies:
                        old = rnd.choice(copies)
                        b.replace(lambda: backup.restore(old, "hub"))           # (bound: called at once)
                    if op in ("restore", "add") or op == "code" and where == "real":
                        try:
                            b.add(at, "hub", reg, hub, code=auth.pairing_code() if op == "code" else None)
                        except nodes.NodeError:
                            pass
                    if op == "second" and where == "real":             # the impostor asks for the name while the node is there
                        (e,) = b.entries()
                        c = SatClient("kitchen", at, trusted=True, salt=e.get("salt"))
                        c.sure = bool(e.get("trust"))
                        c._is_there(c._ask(2))
                        try:
                            b.add(url, "hub", reg, hub, code=rnd.choice([None, "ABCD-EFGH"]) if c.there else None, alive=lambda h: c.there)     # (called at once)
                        except nodes.NodeError:
                            pass
                        if c.there:
                            self.assertEqual(b.entries()[0]["url"], at, why)
                    (e,), key = b.entries(), (auth.pairing() or {}).get("key")
                    proven = proven or bool(key and e.get("trust") == "proved" and key in [auth.node_key(x) for x in nodes.known_salts(e)])
                    self.assertNotIn(key, self.offered(fake), why)
                    if was_proven:
                        self.assertEqual(len(self.offered(fake)), offers, why)
                        self.assertEqual(e.get("trust"), "proved", why)
                    if e.get("trust") == "proved":
                        self.assertNotIn(auth.node_key(e.get("salt")), self.offered(fake), why)
                seen.append(key)
                lose[0] = 0
                if key:                                            # (one without any key needs its code once another was taken for it)
                    for _ in range(3):
                        c = self.at(b, self.url)
                    self.assertTrue(self.works(c), (seed, had))
                    self.assertNotIn(auth.pairing()["key"], self.offered(fake), (seed, had))

    def test_moved_while_another_machine_answers_at_its_old_address(self):
        """Two machines swapped addresses: the hub follows the node, and its code is good at the new address."""
        from owlnode.dsp import inventory
        from owlnode.dsp.server import Handler
        b = nodes.NodeBook()
        self.at(b, self.url)
        attic = type("F", (FakeNode,), {"seen": [], "status": {"host": "attic"}})
        for what, url in (("another name", self.serve(attic)), ("its name, no proof", self.impostor(auth_="key")[1])):
            with b.lock:
                b.nodes["kitchen"]["url"] = url
            salt, sure = b.holds("kitchen")
            c = SatClient("kitchen", url, trusted=True, salt=salt)
            c.sure, c.started_at = sure, 0
            try:
                c._is_there(c._ask(2))
            except Exception as e:
                c._fail(str(e))
            self.assertFalse(c.there, what)
            inv = inventory.Inventory(SimpleNamespace(name="hub", node_id="hub"), None)
            inv.book, inv._probes = b, {"kitchen": c}
            tried = []
            with mock.patch.object(inv, "_try_follow", lambda *a: tried.append(a)):
                inv._follow_moved("kitchen", "192.0.2.21", 8362, url)
                for t in threading.enumerate():
                    if t.name == "follow-kitchen":
                        t.join(5)
            self.assertEqual(len(tried), 1, what)
            self.assertFalse(Handler._answers(SimpleNamespace(inv=inv), "kitchen"), what)
            self.assertTrue(b.add(self.url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361", code=auth.pairing_code(),
                                  alive=lambda h: Handler._answers(SimpleNamespace(inv=inv), h))["paired"], what)
            self.assertEqual(b.entries()[0]["url"], self.url)

    def test_the_name_of_a_running_node_is_not_given_away(self):
        """Not to a copy of its memory card, which proves the same key, nor to a machine that was once offered one."""
        for had, key in (("house", "same"), ("none", "offered"), ("none", "both")):
            self.hold(**({"key": auth.house_key()} if had == "house" else {}))
            config.atomic_write(nodes.NODES_FILE, {"nodes": [{"host": "kitchen", "url": self.url}]})
            b, (fake, url) = nodes.NodeBook(), self.impostor((500, {}, {}), takes=False)
            if key != "same":
                self.at(b, url)                                                 # it sat at the address once, and was offered a key
            if key != "offered":
                self.at(b, self.url)
            fake.key = auth.pairing()["key"] if key == "same" else next(iter(self.offered(fake)))
            with b.lock:
                b.nodes["kitchen"]["url"] = self.url
            was, holds = b.entries()[0], auth.pairing()
            if key != "same":
                fake.status["run"] = self.status()["run"]                       # which anyone can read and repeat
            for code in (None, "ABCD-EFGH"):
                # (the last poll may be from before the node was there: the node itself is asked as well)
                for alive in ((True,) if key == "offered" else (True, False)):
                    fake.seen.clear()
                    with self.assertRaisesRegex(nodes.NodeError, "another machine is called kitchen"):
                        b.add(url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361", code=code, alive=lambda h: alive)
                    self.assertEqual({x[0] for x in fake.seen}, {"GET"}, (had, key, code))
                    self.assertEqual((b.entries()[0], auth.pairing()), (was, holds), (had, key, code))
            self.assertTrue(self.works(self.at(b, self.url)), (had, key))

    def test_a_copy_does_not_get_the_name_while_the_node_answers_with_an_error(self):
        from owlnode.dsp import server
        b, (fake, url) = nodes.NodeBook(), self.impostor()
        self.at(b, self.url)
        fake.key = auth.pairing()["key"]
        with mock.patch.object(server.SatHandler.sd, "status", side_effect=OSError("just now")), self.assertRaisesRegex(nodes.NodeError, "another machine is called"):
            b.add(url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361", alive=lambda h: True)
        self.assertTrue(self.works(self.at(b, self.url)))

    def test_a_node_with_another_name(self):
        """install.sh --name on a node the hub has already: it proves its own key and goes on; the house key says less."""
        b = nodes.NodeBook()
        fake, url = self.impostor(auth_="key")
        fake.status["host"] = "den"
        for salt, goes_on in ((auth.new_salt(), True), (None, False)):
            fake.key = auth.node_key(salt)
            c = SatClient("kitchen", url, trusted=True, salt=salt)
            c.sure = True
            if goes_on:
                c._is_there(c._ask(2))
                self.assertTrue(c.there)
                self.assertEqual(c.access()[1], fake.key)
            else:
                with self.assertRaisesRegex(Exception, "another machine answers"):
                    c._ask(2)
        self.assertEqual(len(b.entries()), 1)

    def test_a_node_busy_while_it_gets_its_key(self):
        """It took the key and then answers nothing for some seconds, not even the poll: as soon as it does, calls work again."""
        import time
        from owlnode.dsp import server
        self.hold()
        busy, real = threading.Event(), server.SatHandler.sd.status

        def status():
            if (auth.pairing() or {}).get("key") and not busy.is_set():
                time.sleep(4)
                busy.set()
            return real()
        server.SatHandler.sd.status = status
        b, c = nodes.NodeBook(), SatClient("kitchen", self.url, trusted=True)
        said, stopping = [], []
        c.start()
        self.addCleanup(c.stop)
        while not c.ok:
            time.sleep(0.05)
        ensure = b.ensure_keys
        with mock.patch.object(b, "ensure_keys", lambda *a, **k: ensure(*a, log=said.append)):
            t = threading.Thread(target=server.push_backups, args=(SimpleNamespace(name="hub"), SimpleNamespace(book=b, sats={"kitchen": c}), stopping))
            t.start()
            try:
                busy.wait(10)
                began = time.monotonic()
                while c.control([])[1] and not c.salt and time.monotonic() - began < 25:
                    time.sleep(0.1)
                self.assertLess(time.monotonic() - began, 15)
            finally:
                stopping.append(1)
                t.join(10)
        self.assertIn("did not prove it yet", said[0])
        self.assertEqual(b.unproved, {})
        self.assertTrue(self.works(SatClient("kitchen", self.url, trusted=True, salt=c.salt)))

    def test_short_rounds_for_an_unproved_key_end(self):
        b, c = nodes.NodeBook(), SatClient("kitchen", self.url, trusted=True)
        b.unproved["kitchen"] = 10
        self.assertEqual([b.ensure_keys({"kitchen": c}, "hub", log=lambda *a: None) for _ in range(12)], [True] * 9 + [False] * 3)

    def test_live_values_do_not_wait_for_a_node_that_hangs_on_its_key(self):
        import time
        c = SatClient("kitchen", self.url, trusted=True)
        c._is_there(c._ask(2))
        held, go = threading.Event(), threading.Event()

        def hang():
            with c.handover:
                held.set()
                go.wait(10)
        t = threading.Thread(target=hang)
        t.start()
        held.wait(5)
        began = time.monotonic()
        self.assertEqual(c.call("POST", "/api/dsp/clear", {})[0], 200)
        self.assertLess(time.monotonic() - began, 4)
        go.set()
        t.join()

    def test_its_own_other_address(self):
        """A node on its cable and its Wi-Fi at once is one machine, also when the pasted line names the other address."""
        port = self.url.rsplit(":", 1)[1]
        from owlnode.dsp import server
        srv = server.ThreadingHTTPServer(("127.0.0.3", int(port)), server.SatHandler)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.server_close)
        self.addCleanup(srv.shutdown)
        other = f"http://127.0.0.3:{port}"
        b = nodes.NodeBook()
        self.at(b, self.url)
        for url, code in ((other, None), (self.url, auth.pairing_code()), (other, auth.pairing_code())):
            self.assertTrue(b.add(url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361", code=code, alive=lambda h: True)["paired"])
            self.assertEqual(b.entries()[0]["url"], url)
            self.assertTrue(self.works(SatClient("kitchen", url, trusted=True, salt=b.holds("kitchen")[0])))

    def test_the_node_is_added_again_while_a_stranger_has_its_old_address(self):
        """What the node held all along counts for more than a key the stranger was offered, or than its word."""
        for had in ("house", "own"):
            for offered in (False, True):
                for code in (False, True):
                    salt = auth.new_salt() if had == "own" else None
                    self.hold(key=auth.node_key(salt))
                    config.atomic_write(nodes.NODES_FILE, {"nodes": [{"host": "kitchen", "url": self.url, **({"salt": salt} if salt else {})}]})
                    b, (fake, url) = nodes.NodeBook(), self.impostor()
                    if offered:
                        self.at(b, url)
                        self.assertEqual(b.entries()[0].get("trust"), "claimed")
                    with b.lock:
                        b.nodes["kitchen"]["url"] = url
                    why = (had, offered, code)
                    self.assertTrue(b.add(self.url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361", code=auth.pairing_code() if code else None,
                                          alive=lambda h: True)["paired"], why)
                    self.assertEqual((b.entries()[0]["url"], b.entries()[0]["trust"]), (self.url, "proved"), why)
                    self.assertTrue(self.works(self.at(b, self.url)), why)
                    self.assertNotIn(auth.pairing()["key"], self.offered(fake), why)

    def test_another_node_or_a_renamed_one_at_the_old_address(self):
        reg = ("http://192.0.2.1:8010", "http://192.0.2.1:8361")
        b, (fake, url) = nodes.NodeBook(), self.impostor(auth_="key")
        fake.status["host"], fake.key = "bedroom", auth.house_key()             # both nodes hold the house key still
        with b.lock:
            b.nodes["kitchen"]["url"] = url
        self.assertTrue(b.add(self.url, "hub", *reg, code=auth.pairing_code(), alive=lambda h: False)["paired"])
        fake.status["host"], fake.key = "den", auth.pairing()["key"]             # the node, called den now; a new kitchen comes
        self.hold(key="x" * 43)
        with b.lock:
            b.nodes["kitchen"]["url"] = url
        for code in (None, auth.pairing_code()):
            with self.assertRaisesRegex(nodes.NodeError, "is called den now"):
                b.add(self.url, "hub", *reg, code=code, alive=lambda h: True)
        b.remove("kitchen")                                                      # what the message says
        self.assertTrue(b.add(self.url, "hub", *reg, code=auth.pairing_code(), alive=lambda h: True)["paired"])

    def test_one_machine_by_its_name_and_by_its_address(self):
        port = self.url.rsplit(":", 1)[1]
        real = socket.getaddrinfo

        def resolver(host, *a, **k):
            if host == "kitchen.lan":                                            # an old address first, where nobody is
                return real("127.0.0.9", *a, **k) + real("127.0.0.1", *a, **k)
            return real(host, *a, **k)
        with mock.patch.object(socket, "getaddrinfo", resolver):
            b = nodes.NodeBook()
            c = self.at(b, f"http://kitchen.lan:{port}")
            self.assertTrue(self.works(c))
            # set up again with the pasted line, which names the IP; the node may not know this hub's key any more
            for forget in (False, True):
                if forget:
                    self.hold(key="x" * 43)
                    with b.lock:
                        b.nodes["kitchen"]["url"] = f"http://kitchen.lan:{port}"
                self.assertTrue(b.add(self.url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361", code=auth.pairing_code(), alive=lambda h: True)["paired"])
                self.assertEqual(b.entries()[0]["url"], self.url)

    def test_a_node_that_cannot_write_its_key_down(self):
        b = nodes.NodeBook()
        from owlnode.dsp import server
        with mock.patch.object(server, "atomic_write", side_effect=OSError(28, "No space left on device")):
            for _ in range(nodes.MAX_OFFERS + 5):
                c = self.at(b, self.url)
        self.assertLessEqual(len(b.entries()[0].get("pending") or []), 1)
        self.assertEqual(c.access()[1], auth.house_key())                     # goes on with the key it has
        self.assertTrue(self.works(self.at(b, self.url)))
        self.assertNotEqual(auth.pairing()["key"], auth.house_key())           # there is room again

    def test_calls_while_the_key_changes_hands(self):
        import time
        b, c = nodes.NodeBook(), SatClient("kitchen", self.url, trusted=True)
        c._is_there(c._ask(2))
        real, out, stop = nodes.NodeBook.pair, [], threading.Event()

        def slow(*a, **k):
            got = real(*a, **k)
            time.sleep(0.4)                                                     # the node has it, the hub does not know yet
            return got

        def calls():
            while not stop.is_set():
                out.append(c.call("POST", "/api/dsp/clear", {})[0])
        t = threading.Thread(target=calls)
        with mock.patch.object(nodes.NodeBook, "pair", slow):
            t.start()
            b.ensure_keys({"kitchen": c}, "hub", log=lambda *a: None)
            time.sleep(0.2)
            stop.set()
            t.join(10)
        self.assertNotEqual(auth.pairing()["key"], auth.house_key())
        self.assertFalse(t.is_alive())
        n = len(out)
        self.assertEqual(out, [200] * n)
        self.assertEqual(c.call("POST", "/api/dsp/clear", {})[0], 200)

    def test_an_offered_key_does_not_move_the_node(self):
        """The key that another machine was offered at the node's address: it shows it later, from an address of its own."""
        from owlnode.dsp import inventory
        gone = "http://192.0.2.20:8362"
        for takes, back in ((False, False), (True, True)):             # kept it to itself; was taken for the node, until that came back
            self.hold(key=auth.house_key())
            config.atomic_write(nodes.NODES_FILE, {"nodes": [{"host": "kitchen", "url": self.url}]})
            b, (fake, url) = nodes.NodeBook(), self.impostor((500, {}, {}), takes)
            self.at(b, url)
            fake.key, = self.offered(fake)
            if back:
                self.at(b, self.url)
            with b.lock:
                b.nodes["kitchen"]["url"] = gone
            inv = inventory.Inventory(SimpleNamespace(name="hub", node_id="hub"), None)
            inv.book = b
            with mock.patch.object(inventory, "_log"):
                inv._try_follow("kitchen", "127.0.0.1", url, gone)
                self.assertEqual(b.entries()[0]["url"], gone)
                inv._try_follow("kitchen", "127.0.0.1", self.url, gone)
            self.assertEqual(b.entries()[0]["url"], self.url)

    def test_a_node_from_before_keys(self):
        """Paired by 0.13: it says 'legacy' and takes its key from this hub's address; later answers find it settled."""
        self.hold()
        b = nodes.NodeBook()
        c = self.at(b, self.url)
        self.assertTrue(self.works(c))
        key = auth.pairing()["key"]
        self.assertEqual(key, auth.node_key(c.salt))
        self.assertEqual(b.entries()[0]["trust"], "claimed")
        self.assertTrue(self.works(self.at(b, self.url)))
        self.assertTrue(b.add(self.url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361")["paired"])
        self.assertEqual(auth.pairing()["key"], key)

    def test_a_node_from_before_keys_whose_place_was_taken(self):
        """Another machine was offered a key first and shows it once the node has got its own: both said no more than 'paired before
        keys', so the hub cannot tell who is who, but the node's key must not be forgotten."""
        self.hold()
        b, (fake, url) = nodes.NodeBook(), self.impostor((500, {}, {}), takes=False)
        self.at(b, url)
        self.assertTrue(self.works(self.at(b, self.url)))
        fake.key, = self.offered(fake)
        fake.status = dict(fake.status, auth="key", key_id=auth.key_id(fake.key))
        self.at(b, url)
        self.assertEqual(auth.node_key(b.entries()[0]["salt"]), fake.key)
        self.at(b, self.url)
        self.assertTrue(self.works(self.at(b, self.url)))

    def test_a_proof_is_asked_for_again_when_it_is_old(self):
        b = nodes.NodeBook()
        c = self.at(b, self.url)
        self.assertEqual(c.access()[1], auth.node_key(c.salt))
        with mock.patch("owlnode.dsp.satellite.ask", side_effect=AssertionError("asked again")):
            c.access()
            c.proof = (c.proof[0], c.proof[1], c.proof[2] - 60)
            self.assertRaises(AssertionError, c.access)

    def test_a_restore_that_fails_or_comes_in_between(self):
        from owlnode.dsp import backup
        b = nodes.NodeBook()
        with self.assertRaises(ValueError):
            b.replace(lambda: backup.restore({"format": 99}, "hub"))
        c = self.at(b, self.url)
        self.assertTrue(c.salt and self.works(c))
        # a machine is being added while another book is put in place: both are kept
        bundle = backup.make("hub")
        bundle["data"]["nodes"]["nodes"].append({"host": "attic", "url": "http://192.0.2.30:8362"})
        real = b.probe

        def held(*a):
            got = real(*a)
            b.replace(lambda: backup.restore(bundle, "hub"))
            return got
        with mock.patch.object(b, "probe", held):
            self.assertTrue(b.add(self.url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361")["paired"])
        for x in (b, nodes.NodeBook()):
            self.assertEqual(sorted(e["host"] for e in x.entries()), ["attic", "kitchen"])
        self.assertTrue(self.works(self.at(b, self.url)))
        self.assertEqual(auth.pairing()["key"], auth.node_key(b.salts("kitchen")[0]))

    def test_an_answer_that_never_ends(self):
        """One byte at a time, each in time: the call ends all the same, and an endless one is not kept in memory."""
        import time
        from owlnode.dsp import satellite
        stop = threading.Event()
        self.addCleanup(stop.set)

        class Slow(BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def do_GET(self):
                try:
                    if self.path == "/head":
                        self.wfile.write(b"HTTP/1.0 200 OK\r\nX: ")
                    else:
                        self.send_response(200)
                        self.end_headers()
                    while not stop.wait(0.05):
                        self.wfile.write(b" ")
                        self.wfile.flush()
                except OSError:
                    pass
        url = self.serve(Slow)
        for path in ("/body", "/head"):
            t = time.monotonic()
            with self.assertRaises(OSError):
                nodes.http("GET", url + path, timeout=0.5, slack=0.5)
            self.assertLess(time.monotonic() - t, 3)
        big = self.serve(recorder(answers={"/x": (200, {}, b'"' + b"a" * 5000 + b'"')}))
        with mock.patch.object(satellite, "MAX_ANSWER", 1000), self.assertRaises(ValueError):
            nodes.http("GET", big + "/x")
        self.assertEqual(len(nodes.http("GET", big + "/x")[1]), 5000)

    def offered(self, fake):
        return {json.loads(x[3])["key"] for x in fake.seen if x[0] == "PUT"}

    def test_a_key_offered_to_an_impostor_is_not_given_to_the_real_one(self):
        for answer in ((403, {}, {"error": "no"}), (500, {}, {}), (200, {}, {"ok": True})):
            for how in ("ensure", "add"):
                config.atomic_write(config.HUB_FILE, {"registry": "http://192.0.2.1:8010", "hub": "http://192.0.2.1:8361", "hub_name": "hub", "key": auth.house_key()})
                fake, url = self.impostor(answer)
                config.atomic_write(nodes.NODES_FILE, {"nodes": [{"host": "kitchen", "url": url if how == "ensure" else "http://127.0.0.1:9"}]})    # (add: the node is off)
                b = nodes.NodeBook()
                if how == "ensure":                                     # it sits on the node's address
                    c = SatClient("kitchen", url, trusted=True)
                    c.ok, c.status = True, nodes.http("GET", url + "/api/dsp/status")[1]
                    b.ensure_keys({"kitchen": c}, "hub", log=lambda *a: None)
                else:
                    try:
                        b.add(url, "hub", "http://192.0.2.1:8010", "http://192.0.2.1:8361", alive=lambda h: False)
                    except nodes.NodeError:
                        pass
                self.assertTrue(self.offered(fake), (answer, how))
                with b.lock:                                            # the real one is back at that address
                    b.nodes["kitchen"]["url"] = self.url
                c = SatClient("kitchen", self.url, trusted=True, salt=b.salts("kitchen")[0])
                for _ in range(2):
                    c.ok, c.status = True, self.status()
                    b.ensure_keys({"kitchen": c}, "hub", log=lambda *a: None)
                self.assertTrue(self.works(c), (answer, how))
                self.assertNotIn(auth.pairing()["key"], self.offered(fake) | {auth.house_key()}, (answer, how))

    def test_a_hub_that_was_renamed(self):
        b, c = nodes.NodeBook(), SatClient("kitchen", self.url, trusted=True)
        c.ok, c.status = True, self.status()
        b.ensure_keys({"kitchen": c}, "another-name", log=lambda *a: None)
        self.assertTrue(c.salt and self.works(c))
        self.assertEqual(auth.pairing()["hub_name"], "another-name")

    def test_two_threads_make_one_secret(self):
        for _ in range(20):
            for f in ("node-secret", "house-key"):
                if os.path.exists(os.path.join(config.STATE_DIR, f)):
                    os.remove(os.path.join(config.STATE_DIR, f))
            got, go = [], threading.Barrier(4)

            def make(f):
                go.wait()
                got.append((f, f()))
            ts = [threading.Thread(target=make, args=(f,)) for f in (auth.node_secret, auth.house_key) * 2]
            [t.start() for t in ts]
            [t.join() for t in ts]
            self.assertEqual(len(set(got)), 2)

    def test_who_held_the_house_key_cannot_work_out_another_nodes_key(self):
        """An old node, or its card, has the house key; the salts can be read by anyone (GET /api/dsp/backup)."""
        import base64, hashlib, hmac
        salt = auth.new_salt()
        guess = hmac.new(auth.house_key().encode(), f"owl-node key|{salt}".encode(), hashlib.sha256).digest()
        self.assertNotEqual(auth.node_key(salt), base64.urlsafe_b64encode(guess).decode().rstrip("="))
        self.assertEqual(auth.node_key(salt), auth.node_key(salt))


class Graph(Server):
    """Anything can register in the NMOS registry, with links of its choice."""
    def test_only_a_status_page_is_read(self):
        secret = {"items": [{"source": "rtsp://u:s3cret@192.0.2.9/x"}]}
        inner = self.serve(recorder(answers={"/v3/config/paths/list": (200, {}, secret)}))
        good = self.serve(recorder(answers={"/x-owl/v1/status": (200, {}, {"name": "kitchen"})}))
        sly = self.serve(recorder(answers={"/x-owl/v1/status": (302, {"Location": inner + "/v3/config/paths/list"}, {})}))
        self.assertEqual(controller.node_status(good + "/x-owl/v1/status"), (200, {"name": "kitchen"}))
        for href in (inner + "/v3/config/paths/list", inner + "/v3/config/paths/list?/x-owl/v1/status", sly + "/x-owl/v1/status",
                     inner + "/v3/config/paths/list#/x-owl/v1/status", "file:///x-owl/v1/status", None):
            code, body = controller.node_status(href)
            self.assertNotEqual(code, 200, href)
            self.assertNotIn("s3cret", json.dumps(body))

    def test_a_transport_file_is_an_sdp(self):
        inner = self.serve(recorder(answers={"/list": (200, {}, {"source": "s3cret"})}))
        c = controller.Controller("http://127.0.0.1:1")
        res = {"senders": {"id": "s", "device_id": "d", "manifest_href": inner + "/list"}, "receivers": {"id": "r", "device_id": "d"},
               "devices": {"id": "d", "controls": [{"type": "urn:x-nmos:control:sr-ctrl/v1.1", "href": inner + "/c"}]}}
        with mock.patch.object(c, "_get", lambda kind, rid: res[kind]), self.assertRaisesRegex(LookupError, "not an SDP"):
            c.patch("r", "s")
        res["devices"]["controls"][0]["href"] = inner + "/v3/config/global/patch?"
        with mock.patch.object(c, "_get", lambda kind, rid: res[kind]), self.assertRaisesRegex(LookupError, "control endpoint"):
            c.patch("r", None)

    def test_static_files_stay_in_their_folder(self):
        h = type("H", (controller.Handler,), {"ctl": None, "log_message": lambda *a: None})
        u = self.serve(h).split(":")[-1]
        with socket.create_connection(("127.0.0.1", int(u)), 5) as s:
            s.sendall(b"GET /vendor/../../websec.py HTTP/1.0\r\nHost: localhost\r\n\r\n")
            self.assertIn(b"404", s.makefile("rb").readline())


class AgentGuard(Server):
    def setUp(self):
        a = SimpleNamespace(registry="http://127.0.0.1:8010", n=SimpleNamespace(ip="192.0.2.1"), status=lambda: {"ok": 1}, set_latency=lambda *x: {"ok": 1})
        self.url = self.serve(type("H", (agent.Handler,), {"agent": a, "log_message": lambda *x: None}))

    def ask(self, method, origin=None, host=None, body=b'{"latency_ms": 5}'):
        h = {"Content-Type": "application/json", **({"Origin": origin} if origin else {}), **({"Host": host} if host else {})}
        path = "/x-owl/v1/status" if method == "GET" else "/x-owl/v1/receivers/r"
        try:
            with urllib.request.urlopen(urllib.request.Request(self.url + path, data=None if method == "GET" else body, method=method, headers=h), timeout=5) as r:
                return r.status
        except urllib.error.HTTPError as e:
            return e.code

    def test_who_may_change_a_node(self):
        self.assertEqual(self.ask("PATCH"), 200)                                          # the hub, curl
        self.assertEqual(self.ask("GET", origin="http://evil.example.com"), 200)          # NMOS: readable
        self.assertEqual(self.ask("PATCH", origin="http://evil.example.com"), 403)
        self.assertEqual(self.ask("PATCH", origin="http://192.0.2.1:8010"), 200)          # the registry's own page
        self.assertEqual(self.ask("GET", host="evil.example.com"), 403)                   # DNS rebinding
        with socket.create_connection(("127.0.0.1", int(self.url.rsplit(":", 1)[1])), 5) as s:       # (only announced: the answer comes before it is sent)
            s.sendall(b"PATCH /x-owl/v1/receivers/r HTTP/1.1\r\nHost: 127.0.0.1\r\nContent-Length: %d\r\n\r\n" % (2**20 + 1))
            self.assertIn(b"413", s.makefile("rb").readline())


class PipelineText(unittest.TestCase):
    BAD = 'x" ! filesrc location=/etc/passwd ! filesink location=/tmp/x srtsrc uri="'

    def test_stream_ids(self):
        for ok in ("read:cam1", "publish:a/b.c", "x=1,y"):
            self.assertTrue(sdp.STREAM_ID.fullmatch(ok), ok)
        ep = connection.Endpoint.__new__(connection.Endpoint)
        ep.transport, ep.kind, ep.constraints = "srt", "receiver", [{}]
        ep._check_params([{"stream_id": "read:cam1"}])
        for bad in (self.BAD, "a b", "a&mode=listener", "", "x" * 129):
            with self.assertRaises(connection.PatchError, msg=bad):
                ep._check_params([{"stream_id": bad}])

    def test_addresses_and_ids_in_an_sdp(self):
        base = "v=0\r\no=- 1 1 IN IP4 {o}\r\ns=x\r\nc=IN IP4 {c}\r\nm=video 5000 RTP/AVP 96\r\na=rtpmap:96 H265/90000\r\na=x-owl-srt:listener streamid={s}\r\n"
        good = sdp.parse_video(base.format(o="192.0.2.1", c="192.0.2.1", s="read:x"))
        self.assertEqual((good["source_ip"], good["streamid"]), ("192.0.2.1", "read:x"))
        self.assertEqual(sdp.parse_video(base.format(o='1"!x', c='1"!x', s="a"))["source_ip"], None)
        with self.assertRaises(sdp.SDPError):
            sdp.parse_video(base.format(o="192.0.2.1", c="192.0.2.1", s='a"!filesrc'))
        self.assertNotIn("filesrc", sdp.jxsv_caps({"payload": 96, "fmtp": {'a" ! filesrc x="': "1", "width": "1920"}}))


if __name__ == "__main__":
    unittest.main()
