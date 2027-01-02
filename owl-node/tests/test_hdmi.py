"""The TV on a machine's HDMI (hdmi.py): what its EDID says, and finding the same TV and input in Home Assistant."""
import base64, json, os, subprocess, sys, tempfile, unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import hdmi as H  # noqa: E402

# two real TVs, read over the cable: a Roku on its second input, an LG on its third
ROKU = base64.b64decode("AP///////wA2gwAAAAAAABIiAQOAXzZ4CtuBo1dSmiUMUFStzwBxT4FAgYCBAJUAswDRwIHABHQAMPJwWoCwWIoAIMIxAAAeAjqAGHE4LUBYLEUAIMIxAAAeAAAA/AAxMDAwMTI1ODQKICAgAAAA/QAXTA9RIgAKICAgICAgAWsCAzFxTl9dZGIQIiAFBD48AgEGLAkHBxUHUFcHAGcEAG0DDAAgALhEIABgAQME4gDPAR0AclHQHiBuKFUAIMIxAAAeZiFQsFEAGzBAcDYAAAAAAAAYAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAANg==")
LG = base64.b64decode("AP///////wAebQEAAQEBAQEjAQOAoFp4Cu6Ro1RMmSYPUFShCAAxQEVAYUBxQIGA0cABAQEBCOgAMPJwWoCwWIoAQIRjAAAeVl4AoKCgKVAwIDUAQIRjAAAeAAAA/QAYeB63PAAKICAgICAgAAAA/ABMRyBUViBTU0NSMgogARQCA0jxV2FgEB9mZQQTBRQDAhIgISIVXV5fYmNkIwlXB24DDAAwALhELACAAQIDBGrYXcQBeIALAjAA4gDP4wXAAOMGDQHiDzMAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAuA==")


class Cable(unittest.TestCase):
    def test_what_two_tvs_say(self):
        self.assertEqual(H.parse(ROKU), {"name": None, "input": 2})
        self.assertEqual(H.parse(LG), {"name": "LG TV SSCR2", "input": 3})

    def test_odd_data(self):
        for bad in (b"", b"\0" * 256, LG[:100]):
            self.assertIsNone(H.parse(bad))
        self.assertEqual(H.parse(LG[:128]), {"name": "LG TV SSCR2", "input": None})         # a monitor: no HDMI block
        for cut in range(128, 257):
            H.parse(LG[:cut])
        for i in range(128, 256):                                                           # lengths that lie
            H.parse(LG[:i] + b"\xff" + LG[i + 1:])

    def drm(self, **outs):
        d = tempfile.TemporaryDirectory()
        self.addCleanup(d.cleanup)
        for o, (st, edid) in outs.items():
            p = os.path.join(d.name, o.replace("_", "-"))
            os.makedirs(p)
            with open(os.path.join(p, "status"), "w") as f:
                f.write(st + "\n")
            with open(os.path.join(p, "edid"), "wb") as f:
                f.write(edid)
        return d.name

    def test_the_output_in_use(self):
        d = self.drm(card1_HDMI_A_1=("disconnected", b""), card1_HDMI_A_2=("connected", LG), card1_DP_1=("connected", ROKU))
        self.assertEqual(H.connected(d), {"name": "LG TV SSCR2", "input": 3, "output": "HDMI-A-2"})
        self.assertIsNone(H.connected(self.drm(card1_HDMI_A_1=("disconnected", b""))))
        self.assertEqual(H.connected(self.drm(card0_HDMI_A_1=("connected", b"")))["name"], None)

    def test_the_status_of_a_node(self):
        d, t = self.drm(card1_HDMI_A_2=("connected", LG)), [0.0]
        tv = H.Tv(d, d, clock=lambda: t[0])
        self.assertIsNone(tv.look()["programs"])
        with open(os.path.join(d, H.PROGRAMS), "w") as f:
            json.dump({"sink": "screen", "moonlight": True, "phones": False}, f)
        self.assertIsNone(tv.look()["programs"])                    # not looked again yet
        t[0] += H.LOOK_S
        self.assertEqual(tv.look()["programs"], {"sink": "screen", "moonlight": True, "phones": False, "jellyfin": False})
        self.assertEqual(H.reported({"tv": json.loads(json.dumps(tv.look()))}), tv.look())

    def test_a_node_is_not_believed_blindly(self):
        self.assertIsNone(H.reported({}))
        r = H.reported({"tv": {"connected": {"name": "a\x1b[31m<b>" + "x" * 99, "input": True, "output": 5}, "programs": {"sink": "../x", "moonlight": True}}})
        self.assertEqual((r["connected"]["input"], r["connected"]["output"], r["programs"]), (None, "5", None))
        self.assertLessEqual(len(r["connected"]["name"]), 60)
        self.assertNotIn("\x1b", r["connected"]["name"])

    def test_it_runs_by_itself(self):
        r = subprocess.run([sys.executable, "-I", H.__file__], capture_output=True, text=True, timeout=10)
        self.assertEqual((r.returncode, r.stderr), (0 if r.stdout.strip() else 1, ""))


class Matching(unittest.TestCase):
    ROKU = ["Home", "AV", "HDMI\xa01", "HDMI\xa02", "HDMI\xa03\xa0(eARC)", "Live\xa0TV"]

    def test_the_input(self):
        self.assertEqual([H.match_input(self.ROKU, n) for n in (1, 2, 3, 4, None)], ["HDMI\xa01", "HDMI\xa02", "HDMI\xa03\xa0(eARC)", None, None])
        self.assertEqual(H.match_input(["HDMI 1", "HDMI 12"], 1), "HDMI 1")
        self.assertEqual(H.match_input(["hdmi2"], 2), "hdmi2")
        self.assertIsNone(H.match_input(["HDMI 1", "HDMI 2", "PC"], 3))             # it has a name of its own: a person says which
        self.assertIsNone(H.match_input(["HDMI 2", "HDMI 2 (PC)"], 2))

    def test_the_tv(self):
        tv = lambda e, name, inputs=("HDMI 1",), used=None: {"entity": e, "name": name, "inputs": list(inputs), "used_by": used}      # noqa: E731
        lg, roku, echo = tv("a", "LG webOS TV 50UA"), tv("b", "Bedroom TV"), tv("c", "[LG] webOS TV", ())
        self.assertEqual(H.suggest([lg, roku, echo], "LG TV SSCR2"), "a")
        self.assertIsNone(H.suggest([lg, roku], None))
        self.assertEqual(H.suggest([dict(lg, used_by="Living room TV"), roku, echo], "100012584"), "b")     # the only one that is free
        self.assertIsNone(H.suggest([], "x"))


if __name__ == "__main__":
    unittest.main()
