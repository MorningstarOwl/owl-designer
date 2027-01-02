"""install.sh writes /opt/owl-node/.env anew on every run: what was set there before has to come through, the Home
Assistant address and token above all, which have no flag and are only in that file."""
import os, subprocess, tempfile, unittest

HERE = os.path.dirname(os.path.abspath(__file__))
TOKEN = "not-a-real-token.for_the-test=="


def read(name):
    with open(os.path.join(HERE, "..", name)) as f:
        return f.read()


class InstallEnv(unittest.TestCase):
    def write_env(self, old, dry=0):
        """The installer's own lines that read the old .env and write the new one -> (the file, what was printed)."""
        src = read("install.sh")
        put = src[src.index("put() {"):src.index("ETC=/etc/owl-node OPT=")]
        get = src[src.index("envget() {"):src.index('DOCKER="docker"')]
        part = src[src.index('[ -n "$MQTT_URL" ] || MQTT_URL='):src.index('put 0644 "$TMPF"')]
        with tempfile.TemporaryDirectory() as opt:
            env = os.path.join(opt, ".env")
            if old is not None:
                with open(env, "w") as f:
                    f.write(old)
            script = (f'set -euo pipefail\nsudo() {{ "$@"; }}\ngid() {{ echo 1; }}\nOPT="{opt}" HOME=/nonexistent DRY={dry} NAME=hub '
                      'IMAGE=owl-node:test MQTT_URL="" ALLOWED_HOSTS=() VOICE_ALLOW=() PHC_DEV=/dev/null ENABLE=1 '
                      f'UIDN=$(id -u) GIDN=$(id -g)\n{put}\n{get}\n{part}')
            r = subprocess.run(["bash", "-c", script], capture_output=True, text=True, timeout=20)
            self.assertEqual(r.returncode, 0, r.stderr)
            text = None
            if os.path.exists(env):
                self.assertTrue(dry or os.stat(env).st_mode & 0o777 == 0o600)
                with open(env) as f:
                    text = f.read()
            return text, r.stdout + r.stderr

    def values(self, text):
        return dict(l.split("=", 1) for l in text.splitlines() if "=" in l and not l.startswith("#"))

    def test_a_rerun_keeps_home_assistant(self):
        old = f"OWL_MQTT_URL=mqtt://u:p@192.0.2.5:1883\nOWL_HA_TOKEN={TOKEN}\n\n# a note\nOWL_HA_URL=http://192.0.2.5:8123\n"
        once, _ = self.write_env(old)
        twice, _ = self.write_env(once)
        for text in (once, twice):
            v = self.values(text)
            self.assertEqual((v["OWL_HA_URL"], v["OWL_HA_TOKEN"]), ("http://192.0.2.5:8123", TOKEN))
            self.assertEqual(v["OWL_MQTT_URL"], "mqtt://u:p@192.0.2.5:1883")
        self.assertEqual(once, twice)

    def test_a_token_added_below_the_empty_line_counts(self):
        """compose takes the last line of a name, so that is the one in use, and the one to keep."""
        first, _ = self.write_env(None)
        self.assertEqual(self.values(first)["OWL_HA_TOKEN"], "")
        text, _ = self.write_env(first + f"OWL_HA_TOKEN={TOKEN}\n")
        self.assertEqual(text.count("OWL_HA_TOKEN="), 1)
        self.assertEqual(self.values(text)["OWL_HA_TOKEN"], TOKEN)

    def test_a_dry_run_does_not_show_the_mqtt_password(self):
        for pw in ("s3cret", "s3@cr:et"):
            for old in (f"OWL_MQTT_URL=mqtt://ha:{pw}@192.0.2.5:1883\n", f"OWL_MQTT_URL=mqtt://ha:{pw}@192.0.2.5:1883\nOWL_HA_TOKEN={TOKEN}\n"):
                _, out = self.write_env(old, dry=1)
                self.assertNotIn("s3", out)
                self.assertNotIn("cr:et", out)
                self.assertIn("(hidden)@192.0.2.5:1883", out)

    def test_the_version_before_stays_beside_the_new_one(self):
        src = read("install.sh")
        line = next(l for l in src.splitlines() if ".env.old" in l and l.startswith("if "))
        for old_image, kept in (("owl-node:0.1", True), ("owl-node:test", False), ("", False)):
            with tempfile.TemporaryDirectory() as opt:
                with open(os.path.join(opt, ".env"), "w") as f:
                    f.write("x")
                subprocess.run(["bash", "-euc", f'run() {{ "$@"; }}; sudo() {{ "$@"; }}; OPT={opt} IMAGE=owl-node:test OLD_IMAGE={old_image}\n{line}'], check=True)
                self.assertEqual(os.path.exists(os.path.join(opt, ".env.old")), kept, old_image)

    def test_a_dry_run_does_not_show_the_token(self):
        for old in (f"OWL_HA_TOKEN={TOKEN}\n", f"OWL_HA_TOKEN={TOKEN}\nOWL_HA_URL=http://192.0.2.5:8123\n"):
            text, out = self.write_env(old, dry=1)
            self.assertEqual(text, old)                     # nothing written
            self.assertIn("OWL_HA_TOKEN=(hidden)", out)
            self.assertNotIn(TOKEN, out)

    def test_compose_hands_them_to_the_engine(self):
        c = read("docker-compose.yml")
        dsp = c[c.index("\n  dsp:\n"):c.index("\n  registry:\n")]
        for k in ("OWL_HA_URL", "OWL_HA_TOKEN"):
            self.assertIn(k + ": ${" + k + ":-}", dsp)


if __name__ == "__main__":
    unittest.main()
