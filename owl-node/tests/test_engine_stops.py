"""The dsp role ends at once when Docker asks it to, and cleans up: both stop handlers used to wait for the loop they had
interrupted, until Docker killed the process 10 s later (every update, restart and shutdown)."""
import os, signal, socket, subprocess, sys, tempfile, time, unittest, urllib.request

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")


def free_port():
    with socket.socket() as s:
        s.bind(("127.0.0.1", 0))
        return s.getsockname()[1]


class Stops(unittest.TestCase):
    def test_sigterm_ends_a_nodes_engine(self):
        d = tempfile.mkdtemp(prefix="owl-stop-")
        port = free_port()
        start = ("import sys; from types import SimpleNamespace as N; from owlnode import config; config.STATE_DIR = sys.argv[1]; "
                 "config.HUB_FILE = sys.argv[1] + '/hub.json'\n"
                 "from owlnode.dsp import server\n"
                 "class Sd:\n"
                 "    def __init__(s, cfg, taps): s.cfg, s.share = cfg, {}\n"
                 "    def start(s): pass\n"
                 "    def reconcile(s): pass\n"
                 "    def status(s): return {}\n"
                 "    def __getattr__(s, k): return lambda *a, **b: print('called', k, flush=True)\n"
                 "server.ShareDeployer = Sd\n"
                 "server.satellite_main(N(name='kitchen', label='Kitchen', area='', roles=['dsp'], registries=[], raw={}))\n")
        env = dict(os.environ, OWL_DSP_PORT=str(port), PYTHONPATH=ROOT)
        p = subprocess.Popen([sys.executable, "-W", "ignore", "-c", start, d], env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        try:
            for _ in range(100):
                try:
                    with urllib.request.urlopen(f"http://127.0.0.1:{port}/healthz", timeout=1):
                        break
                except OSError:
                    time.sleep(0.1)
            t = time.time()
            p.send_signal(signal.SIGTERM)
            out = p.communicate(timeout=8)[0]
            self.assertLess(time.time() - t, 5, out)
            self.assertIn("called stop", out)
        finally:
            p.kill()


if __name__ == "__main__":
    unittest.main()
