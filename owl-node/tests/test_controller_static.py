"""The controller serves the designer page and its code and styles (split out of designer.html), and nothing outside
its web folder."""
import os, sys, threading, unittest, urllib.error, urllib.request
from http.server import ThreadingHTTPServer

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode import controller  # noqa: E402


class Static(unittest.TestCase):
    def setUp(self):
        self.srv = ThreadingHTTPServer(("127.0.0.1", 0), controller.Handler)
        threading.Thread(target=self.srv.serve_forever, daemon=True).start()
        self.base = f"http://127.0.0.1:{self.srv.server_address[1]}"

    def tearDown(self):
        self.srv.shutdown()
        self.srv.server_close()

    def get(self, path):
        with urllib.request.urlopen(self.base + path) as r:
            return r.headers["Content-Type"], r.read().decode()

    def test_page_code_and_styles(self):
        ct, html = self.get("/")
        self.assertTrue(ct.startswith("text/html"))
        self.assertIn('<script type="module" src="designer.js">', html)
        self.assertIn('href="designer.css"', html)
        ct, js = self.get("/designer.js")
        self.assertEqual(ct, "application/javascript")
        self.assertIn('from "./designer/app.js"', js)
        self.assertEqual(self.get("/designer.css")[0], "text/css")
        self.assertIn('src="wires.js"', html)
        ct, js = self.get("/wires.js")
        self.assertEqual(ct, "application/javascript")
        self.assertIn("function organize", js)
        self.assertIn('src="devices.js"', html)
        ct, js = self.get("/devices.js")
        self.assertEqual(ct, "application/javascript")
        self.assertIn("function lookalike", js)
        self.assertIn('src="cards.js"', html)
        ct, js = self.get("/cards.js")
        self.assertEqual(ct, "application/javascript")
        self.assertIn("function layoutCard", js)

    def test_page_modules(self):
        """designer.js imports the page's code from designer/ (native ES modules): every module there is served, as
        JavaScript and not cached, like designer.js."""
        web = os.path.join(os.path.dirname(controller.__file__), "web", "designer")
        names = sorted(f for f in os.listdir(web) if f.endswith(".js"))
        self.assertIn("app.js", names)
        for f in names:
            with urllib.request.urlopen(f"{self.base}/designer/{f}") as r:
                self.assertEqual(r.headers["Content-Type"], "application/javascript", f)
                self.assertEqual(r.headers["Cache-Control"], "no-store", f)
                with open(os.path.join(web, f), encoding="utf-8") as src:
                    self.assertEqual(r.read().decode(), src.read(), f)
        self.assertIn("function InjectPanel", self.get("/designer/probe.js")[1])

    def test_nothing_outside_the_web_folder(self):
        for p in ("/vendor/../../controller.py", "/vendor/%2e%2e/%2e%2e/controller.py", "/controller.py",
                  "/designer/../../controller.py", "/designer/%2e%2e/%2e%2e/controller.py", "/designer/../designer.html.js",
                  "/designer/", "/designer/missing.js"):
            with self.assertRaises(urllib.error.HTTPError) as e:
                self.get(p)
            self.assertEqual(e.exception.code, 404, p)


if __name__ == "__main__":
    unittest.main()
