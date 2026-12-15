"""A registry that keeps a node but lost its children (2026-12-14: the hub booted with a stale clock, NTP stepped it 16
minutes forward and the registry expired Loud-Owl's and the hub's devices, senders and receivers; their heartbeats kept
the nodes, so two wires of the deployed design stayed pending until the agents were restarted). The agent now asks for
each resource and re-registers the missing ones; a paired registry that stays gone is retried with a growing wait."""
import os, sys, unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode import agent as A  # noqa: E402

BASE = "http://hub:8010"
RES = [("node", {"id": "n1"}), ("device", {"id": "d1"}), ("source", {"id": "s1"}), ("flow", {"id": "f1"}),
       ("sender", {"id": "tx1"}), ("receiver", {"id": "rx1"})]


class FakeRegistry:
    """The IS-04 registration API's resource GET and POST, as nmos-cpp answers them."""
    def __init__(self, held):
        self.held, self.posted = set(held), []

    def http(self, method, url, body=None, timeout=3):
        assert url.startswith(BASE + "/x-nmos/registration/v1.3/resource")
        if method == "GET":
            rid = url.rsplit("/", 1)[1]
            return (200, b"{}") if rid in self.held else (404, b"{}")
        if method == "POST":
            self.posted.append((body["type"], body["data"]["id"]))
            new = body["data"]["id"] not in self.held
            self.held.add(body["data"]["id"])
            return (201 if new else 200), b"{}"
        raise AssertionError(method)


def agent(reg):
    a = A.Agent.__new__(A.Agent)        # no node.yaml, no threads: only the registration helpers
    a.resources = lambda: RES
    a._http = reg.http
    a.registry, a.bad, a.pair_fails, a.pair_logged = BASE, {}, 0, 0
    return a


class Reconcile(unittest.TestCase):
    def setUp(self):
        self.logged = []
        self._log, A.log = A.log, lambda *m: self.logged.append(" ".join(map(str, m)))

    def tearDown(self):
        A.log = self._log

    def test_node_kept_children_lost_are_registered_again_in_order(self):
        reg = FakeRegistry({"n1"})                     # what the hub's registry held after the clock step
        self.assertEqual(agent(reg).reconcile(BASE), 5)
        self.assertEqual(reg.posted, [("device", "d1"), ("source", "s1"), ("flow", "f1"), ("sender", "tx1"),
                                      ("receiver", "rx1")])
        self.assertIn("lost 5 of our resources", self.logged[0])

    def test_one_lost_receiver_is_all_that_is_posted(self):
        reg = FakeRegistry({"n1", "d1", "s1", "f1", "tx1"})
        self.assertEqual(agent(reg).reconcile(BASE), 1)
        self.assertEqual(reg.posted, [("receiver", "rx1")])

    def test_nothing_missing_posts_nothing_and_says_nothing(self):
        reg = FakeRegistry({r["id"] for _, r in RES})
        self.assertEqual(agent(reg).reconcile(BASE), 0)
        self.assertEqual((reg.posted, self.logged), ([], []))

    def test_a_registry_error_is_raised_so_the_registrar_fails_over(self):
        a = agent(FakeRegistry(set()))
        a._http = lambda *x, **k: (500, b"boom")
        with self.assertRaises(RuntimeError):
            a.reconcile(BASE)

    def test_registrar_runs_the_check(self):
        with open(A.__file__) as f:
            src = f.read()
        self.assertIn("self.reconcile(self.registry)", src)


class PairedRetry(unittest.TestCase):
    def setUp(self):
        self.logged = []
        self._log, A.log = A.log, lambda *m: self.logged.append(" ".join(map(str, m)))

    def tearDown(self):
        A.log = self._log

    def test_a_gone_hub_is_retried_ever_more_rarely_and_logged_hourly(self):
        a, pr, t = agent(FakeRegistry(set())), "http://old-hub:8010", 1_000_000.0
        self.assertTrue(a.pair_retry_due(pr, now=t))
        waits = []
        for _ in range(10):
            a.pair_failed(pr, "no answer", now=t)
            w = 1
            while not a.pair_retry_due(pr, now=t + w):
                w += 1
            waits.append(w)
            t += w
        self.assertEqual(waits[:6], [31, 61, 121, 241, 481, 901])
        self.assertEqual(waits[6:], [901] * 4)          # capped at PAIR_RETRY_MAX
        self.assertEqual(len(self.logged), 2)            # the first failure, then once after an hour had passed
        self.assertIn("failed 9 times", self.logged[1])


if __name__ == "__main__":
    unittest.main()
