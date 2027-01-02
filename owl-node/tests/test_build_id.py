"""The build id: the same on two machines exactly when they run the same code (owlnode.build_id)."""
import os, shutil, subprocess, sys, tempfile, unittest

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")


def build(root):
    return subprocess.run([sys.executable, "-c", "import owlnode; print(owlnode.build_id())"], cwd=root, check=True,
                          env=dict(os.environ, PYTHONPATH=root), capture_output=True, text=True).stdout.strip()


class BuildId(unittest.TestCase):
    def test_same_code_same_id_other_code_another(self):
        with tempfile.TemporaryDirectory() as d:
            for x in ("owlnode", "dsp"):
                shutil.copytree(os.path.join(ROOT, x), os.path.join(d, x), ignore=shutil.ignore_patterns("__pycache__"))
            a = build(d)
            self.assertRegex(a, r"^[0-9a-f]{8}$")
            self.assertEqual(a, build(d))                       # running it leaves __pycache__ behind: does not count
            self.assertEqual(a, build(os.path.abspath(ROOT)))   # where it is installed does not matter
            with open(os.path.join(d, "owlnode", "web", "devices.js"), "a") as f:
                f.write("\n")
            b = build(d)
            self.assertNotEqual(a, b)
            with open(os.path.join(d, "dsp", "new-type.yaml"), "w") as f:
                f.write("x: 1\n")
            self.assertNotIn(build(d), (a, b))


if __name__ == "__main__":
    unittest.main()
