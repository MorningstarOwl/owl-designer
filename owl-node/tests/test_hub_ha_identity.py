"""A hub's Home Assistant identity (install.sh --ha-name / --ha-label, node.yaml ha_name / ha_label): the MQTT device,
entity ids and topics, and the voice satellites' mDNS and HA names follow it instead of the hostname, so a hub moved to
a new machine (the media machine `livingroom` -> parliament) keeps every Home Assistant entity and satellite."""
import os, shutil, subprocess, sys, tempfile, unittest
from types import SimpleNamespace
from unittest import mock

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode import config  # noqa: E402
from owlnode.dsp import mqtt as M  # noqa: E402
from owlnode.dsp import voice as V  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))


def node(yaml_text):
    d = tempfile.mkdtemp(prefix="owl-ha-id-")
    p = os.path.join(d, "node.yaml")
    with open(p, "w") as f:
        f.write(yaml_text)
    try:
        return config.Node(p)
    finally:
        shutil.rmtree(d)


class NodeYaml(unittest.TestCase):
    def test_default_is_the_node_itself(self):
        n = node('name: "livingroom"\nlabel: "Living Room"\n')
        self.assertEqual((n.ha_name, n.ha_label), ("livingroom", "Living Room"))

    def test_moved_hub_keeps_the_old_identity(self):
        n = node('name: "parliament"\nlabel: "Parliament"\nha_name: "livingroom"\nha_label: "Living Room"\n')
        self.assertEqual((n.name, n.label), ("parliament", "Parliament"))
        self.assertEqual((n.ha_name, n.ha_label), ("livingroom", "Living Room"))

    def test_name_without_label_is_its_own_label(self):
        n = node('name: "parliament"\nlabel: "Parliament"\nha_name: "Living Room"\n')
        self.assertEqual((n.ha_name, n.ha_label), ("living-room", "living-room"))


def moved():
    return SimpleNamespace(name="parliament", label="Parliament", area="", ip="127.0.0.1",
                           ha_name="livingroom", ha_label="Living Room")


class Voice(unittest.TestCase):
    def setUp(self):
        self._saved, config.STATE_DIR = config.STATE_DIR, tempfile.mkdtemp(prefix="owl-ha-id-")

    def tearDown(self):
        shutil.rmtree(config.STATE_DIR)
        config.STATE_DIR = self._saved

    def dep(self):
        return SimpleNamespace(desired=None, design=None, state={}, on_change=None)

    def test_satellites_keep_their_names_on_the_new_machine(self):
        v = V.Voice(moved(), self.dep(), None)
        self.assertEqual((v.mdns, v.name), ("owl-dsp-livingroom", "Owl DSP Living Room"))
        r = V.Voice(moved(), self.dep(), None, port=10701, block="assistb", label="Bedroom assistant")
        self.assertEqual((r.mdns, r.name), ("owl-dsp-livingroom-assistb", "Owl DSP Living Room Bedroom assistant"))

    def test_a_cfg_without_the_fields_uses_the_node(self):
        v = V.Voice(SimpleNamespace(name="kitchen", label="Kitchen", area="", ip="127.0.0.1"), self.dep(), None)
        self.assertEqual((v.mdns, v.name), ("owl-dsp-kitchen", "Owl DSP Kitchen"))


class Mqtt(unittest.TestCase):
    def test_entities_and_topics_keep_the_old_hub(self):
        with tempfile.TemporaryDirectory() as d, mock.patch.object(M, "PUBLISHED", os.path.join(d, "p.json")), \
                mock.patch.object(M, "load_config", lambda: None):
            b = M.Bridge(None, moved())
        b.ip = "192.168.1.241"
        self.assertEqual((b.hub, b.base, b.node_id), ("livingroom", "owl-dsp/livingroom", "owl_dsp_livingroom"))
        dev = b.device()
        self.assertEqual((dev["identifiers"], dev["name"]), (["owl-dsp-livingroom"], "Owl DSP Living Room"))
        self.assertEqual(dev["configuration_url"], "http://192.168.1.241:8361/")


class InstallSh(unittest.TestCase):
    """--ha-name / --ha-label are parsed, kept from node.yaml on a re-run, and written only when set."""

    def run_snippet(self, args, node_yaml=None):
        with open(os.path.join(HERE, "..", "install.sh")) as f:
            src = f.read()
        start = src.index('NAME="" LABEL=""')
        parse = src[start:src.index("done", src.index("while [ $# -gt 0 ]", start)) + 4]
        keep = src[src.index("yget() {"):src.index('[ -n "$NAME" ] || NAME=$(hostname -s)')]
        write = "\n".join(l for l in src.splitlines() if "HA_NAME" in l and "echo" in l or "HA_LABEL" in l and "echo" in l)
        with tempfile.TemporaryDirectory() as etc:
            if node_yaml:
                with open(os.path.join(etc, "node.yaml"), "w") as f:
                    f.write(node_yaml)
            script = (f'set -e\nETC={etc}\nsay() {{ :; }}\nyq() {{ printf "%s" "$1"; }}\n{parse}\n{keep}\n{write}\n')
            return subprocess.run(["bash", "-c", script, "install.sh", *args], capture_output=True, text=True, check=True).stdout

    def test_flags_are_written(self):
        out = self.run_snippet(["--hub", "--ha-name", "livingroom", "--ha-label", "Living Room"])
        self.assertIn('ha_name: "livingroom"', out)
        self.assertIn('ha_label: "Living Room"', out)

    def test_rerun_keeps_them(self):
        out = self.run_snippet([], 'name: "parliament"\nha_name: "livingroom"   # comment\nha_label: "Living Room"\n')
        self.assertIn('ha_name: "livingroom"', out)
        self.assertIn('ha_label: "Living Room"', out)

    def test_nothing_written_by_default(self):
        self.assertEqual(self.run_snippet([], 'name: "loud-owl"\n').strip(), "")



class InstallRoleChange(unittest.TestCase):
    """A hub that becomes a node (or a node that becomes the hub) changes its PTP role with it, and a node.yaml change
    recreates the containers (they read it only when they start)."""

    def src(self):
        with open(os.path.join(HERE, "..", "install.sh")) as f:
            return f.read()

    def ptp(self, hub, was_hub, unit_cfg):
        src = self.src()
        fn = src[src.index("ptp_default() {"):src.index('if [ -z "$PTP" ]; then\n  ptp_default')]
        unit = f"ExecStart=/usr/sbin/ptp4l -f /etc/linuxptp/{unit_cfg} -i eth0" if unit_cfg else ""
        script = (f'systemctl() {{ [ -n "$UNIT" ] && printf "%s\\n" "$UNIT"; }}\nUNIT="{unit}" PHC_IF=eth0 HUB={hub} '
                  f'WAS_HUB={was_hub}\n{fn}\nptp_default\necho "$PTP"')
        return subprocess.run(["bash", "-c", script], capture_output=True, text=True, check=True).stdout.strip()

    def test_a_node_that_becomes_the_hub_turns_grandmaster(self):
        self.assertEqual(self.ptp(1, 0, "owl-aes67-backup.cfg"), "grandmaster")
        self.assertEqual(self.ptp(1, 0, "owl-aes67-follower.cfg"), "grandmaster")

    def test_a_hub_that_becomes_a_node_turns_backup(self):
        self.assertEqual(self.ptp(0, 1, "owl-aes67-grandmaster.cfg"), "backup")

    def test_no_role_change_keeps_the_clock(self):
        self.assertEqual(self.ptp(1, 1, "owl-aes67-grandmaster.cfg"), "keep")
        self.assertEqual(self.ptp(0, 0, "owl-aes67-grandmaster.cfg"), "keep")   # a node kept as the clock on purpose
        self.assertEqual(self.ptp(1, 0, "my-own-ptp4l.cfg"), "keep")             # a unit install.sh did not write

    def test_no_unit_yet(self):
        self.assertEqual(self.ptp(1, 0, ""), "grandmaster")
        self.assertEqual(self.ptp(0, 0, ""), "backup")

    def digest(self, text):
        src = self.src()
        fn = next(l for l in src.splitlines() if l.startswith("cfg_digest() {"))
        with tempfile.NamedTemporaryFile("w", suffix=".yaml", delete=False) as f:
            f.write(text)
        try:
            return subprocess.run(["bash", "-c", f'{fn}\ncfg_digest "$1"', "x", f.name], capture_output=True, text=True,
                                  check=True).stdout.strip()
        finally:
            os.unlink(f.name)

    def test_digest_ignores_comments_but_not_roles(self):
        a = self.digest('# written by install.sh\nroles: [agent, audio, hub]\nregistry: []   # none: paired\n')
        b = self.digest('# a newer comment\nroles: [agent, audio, hub]\nregistry: []   # none: the hub pairs it\n')
        c = self.digest('# written by install.sh\nroles: [agent, audio, dsp]\nregistry: []   # none: paired\n')
        self.assertEqual(a, b)
        self.assertNotEqual(a, c)
        self.assertEqual(len(a), 16)

if __name__ == "__main__":
    unittest.main()
