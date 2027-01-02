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
        for pw in ("mqtt-secret", "mqtt-secret@cr:et"):
            for old in (f"OWL_MQTT_URL=mqtt://ha:{pw}@192.0.2.5:1883\n", f"OWL_MQTT_URL=mqtt://ha:{pw}@192.0.2.5:1883\nOWL_HA_TOKEN={TOKEN}\n"):
                _, out = self.write_env(old, dry=1)
                self.assertNotIn("mqtt-secret", out)
                self.assertNotIn("cr:et", out)
                self.assertIn("(hidden)@192.0.2.5:1883", out)

    def test_the_version_before_stays_beside_the_new_one(self):
        src = read("install.sh")
        line = next(l for l in src.splitlines() if ".env.old" in l and l.startswith("if "))
        for old_image, kept in (("owl-node:0.1", True), ("owl-node:test", False), ("", False)):
            with tempfile.TemporaryDirectory() as opt:
                with open(os.path.join(opt, ".env"), "w") as f:
                    f.write("x")
                subprocess.run(["bash", "-euc", f'run() {{ "$@"; }}; sudo() {{ "$@"; }}; OPT={opt} UIDN=$(id -u) GIDN=$(id -g) IMAGE=owl-node:test OLD_IMAGE={old_image}\n{line}'], check=True)
                was = os.path.join(opt, ".env.old")
                self.assertEqual(os.path.exists(was), kept, old_image)
                self.assertTrue(not kept or os.stat(was).st_mode & 0o777 == 0o600)       # (0.12.1 left it readable by all)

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


class InstallKeeps(unittest.TestCase):
    """What the last install settled on, read back from its node.yaml on a re-run."""
    SRC = read("install.sh")

    def run_part(self, yaml, script, **env):
        with tempfile.TemporaryDirectory() as etc:
            with open(os.path.join(etc, "node.yaml"), "w") as f:
                f.write(yaml)
            r = subprocess.run(["bash", "-c", f'set -euo pipefail\nETC="{etc}"\nsay() {{ :; }}\n{script}'], capture_output=True, text=True,
                               timeout=20, env=dict(os.environ, **env))
        self.assertEqual(r.returncode, 0, r.stderr)
        return r.stdout

    def part(self, a, b):
        return self.SRC[self.SRC.index(a):self.SRC.index(b)]

    def test_names_come_back_as_they_were(self):
        yq = next(l for l in self.SRC.splitlines() if l.startswith("yq()"))
        yget = self.part("yget() {", "yflow() {")
        for name in ("Kitchen", "Kitchen #2", 'Bar "A" # 3', "back\\slash", 'both \\"x\\', "", "Küche & Bad"):
            line = self.run_part("", f'{yq}\nprintf \'label: "%s"   # a note "here"\\n\' "$(yq "$V")"', V=name)
            self.assertEqual(self.run_part(line, yget + "yget label"), name)
        self.assertEqual(self.run_part("label: Den   # by hand\n", yget + "yget label"), "Den")
        self.assertEqual(self.run_part("label: Den\n", yget + "yget area"), "")
        self.assertEqual(self.run_part("label: 'Mum''s # room'   # by hand\n", yget + "yget label"), "Mum's # room")
        yflow = self.part("yflow() {", "# a re-run keeps the installed name")
        for line in ("{media: eth1}", '{media: "eth1"}', "{ phc: eth0, media: 'eth1' }"):
            self.assertEqual(self.run_part(f"interfaces: {line}\n", yflow + "yflow interfaces media").strip(), "eth1")

    def choose(self, media, phc, ptp="", now="agent,audio,dsp", was_hub=0, clocks="eth0 eth1", up="eth0 eth1", given="", given_phc=""):
        """-> media/phc/ptp as settled before detection, and the clock line for the new node.yaml."""
        part = self.part("yflow() {", "# a re-run keeps the installed name") + self.part("# the cable and the sound clock", 'if [ -z "$MEDIA_IF" ]; then\n')
        line = next(l for l in self.SRC.splitlines() if l.startswith('  echo "clock: '))
        return self.run_part(
            f"interfaces: {{media: {media}}}\nclock: {{phc_if: {phc}}}\n",
            f'ip() {{ [[ " {up} " != *" $6 "* ]] || echo inet; }}\nphc_of() {{ [[ " {clocks} " != *" $1 "* ]] || echo /dev/ptp0; }}\n'
            f'ROLES={now} WAS_HUB={was_hub} MEDIA_IF="{given}" PHC_IF="{given_phc}" PTP="{ptp}"\n{part}\n'
            f'echo "$MEDIA_IF/$PHC_IF/$PTP"\n{line}').strip().split("\n")

    def test_the_cable_and_the_clock_stay(self):
        for want, a, k in [
            ("eth1/eth1/", ("eth1", "eth1"), {}),
            ("br0/eth1/", ("br0", "eth1"), {"up": "br0"}),
            ("br-lan//", ("br-lan", "none"), {"up": "br-lan", "clocks": ""}),      # chosen by name once, though never detected
            ("eth0//", ("eth1", "eth1"), {"given": "eth0"}),
            ("//", ("eth9", "eth9"), {}),                                          # the card is gone: look again
            ("eth1//", ("eth1", "eth1"), {"clocks": "eth0"}),
        ]:
            self.assertEqual(self.choose(*a, **k)[0], want, (a, k))

    def test_no_sound_clock_stays_when_it_was_chosen(self):
        chosen = "none, ptp: none"
        for want, a, k in [
            ("eth1/none/none", ("eth1", chosen), {}),
            ("br0/none/none", ("br0", chosen), {"up": "br0"}),                     # the clock is on a member of the bridge
            ("br0/none/none", ("br0", chosen), {"up": "br0", "now": "agent,audio,hub", "was_hub": 1}),
            ("eth1/eth1/none", ("eth1", "eth1"), {"ptp": "none"}),                 # now (phc_if turns none further on)
            ("eth1/none/", ("eth1", "eth1"), {"given_phc": "none"}),
        ]:
            got = self.choose(*a, **k)
            self.assertEqual(got[0], want, (a, k))
            self.assertIn("ptp: none}", got[1], (a, k))
        for want, a, k in [
            ("eth1//", ("eth1", "none"), {}),                                      # none was found: there may be one now
            ("eth1//backup", ("eth1", chosen), {"ptp": "backup"}),                 # asked for
            ("eth1//", ("eth1", chosen), {"now": "agent,audio,hub"}),              # a new hub needs one
        ]:
            got = self.choose(*a, **k)
            self.assertEqual(got[0], want, (a, k))
            self.assertNotIn("ptp:", got[1], (a, k))

    def test_no_sound_clock_turns_off_the_one_that_ran(self):
        part = self.part('if [ "$NO_CLOCK" = 1 ]; then    # chosen', 'put 0644 "$BOOT_UNIT"')
        for mine, chosen in ((True, 1), (False, 1), (True, 0)):
            with tempfile.TemporaryDirectory() as d:
                for u in ("owl-ptp4l", "owl-ptp4l-udpv4", "owl-node-ptpstat"):
                    with open(os.path.join(d, u + ".service"), "w") as f:
                        f.write(f"[Unit]\nDescription={'owl-node PTP' if mine else 'my clock'} x\n")
                for x in ("udp.cfg", "ptp.json"):
                    open(os.path.join(d, x), "w").close()
                r = subprocess.run(["bash", "-c", 'set -euo pipefail\nsay() { :; }\nrun() { "$@"; }\nsudo() { if [ "$1" = systemctl ]; then echo "$*"; else "$@"; fi; }\n'
                                    f'PTP_UDP_CFG={d}/udp.cfg RUNDIR={d} NO_CLOCK={chosen}\n' + part.replace("/etc/systemd/system", d)], capture_output=True, text=True, timeout=20)
                self.assertEqual(r.returncode, 0, r.stderr)
                left = [x for x in os.listdir(d) if x.endswith(".service")]
                self.assertEqual((len(left), r.stdout.count("disable --now")), (0, 3) if mine and chosen else (3, 0), (mine, chosen))
                self.assertEqual(os.path.exists(os.path.join(d, "ptp.json")), not chosen)

    def test_remove_twice(self):
        part = self.part("  # what it keeps: designs", "  exit 0\nfi\n")
        with tempfile.TemporaryDirectory() as d:
            for x in ("state", "opt", "etc"):
                os.mkdir(os.path.join(d, x))
                open(os.path.join(d, x, x + ".txt"), "w").close()
            script = ('set -euo pipefail\nrun() { "$@"; }\nsudo() { [ "$1" = systemctl ] || "$@"; }\n'
                      f'STATE={d}/state OPT={d}/opt ETC={d}/etc IMAGE=x\n{part}')
            out = [subprocess.run(["bash", "-c", script], capture_output=True, text=True, timeout=20) for _ in range(2)]
            self.assertEqual([o.returncode for o in out], [0, 0], out[-1].stderr)
            kept, = os.listdir(d)
            at = os.path.join(d, kept)
            self.assertEqual(sorted(os.listdir(at)), ["etc", "opt", "state.txt"])
            self.assertEqual(os.stat(at).st_mode & 0o777, 0o700)
            self.assertIn("removed owl-node", out[0].stdout)
            self.assertNotIn("removed owl-node", out[1].stdout)
            self.assertIn(at, out[1].stdout)


if __name__ == "__main__":
    unittest.main()
