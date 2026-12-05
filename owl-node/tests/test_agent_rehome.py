"""A node that moved (install.sh --wifi, a new --media-if, a DHCP change) kept its old address in state.json: the
sender's source_ip and the receiver's interface_ip named an address the node no longer had, so it sent nothing and its
receiver joined on no interface (sleepy-owl, 2026-12-01). The agent now points them at its current address."""
import os, sys, unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.agent import rehome  # noqa: E402


def saved(old):
    return {"senders": {"tx1": {"transport_params": [{"source_ip": old, "destination_ip": "239.69.1.194", "source_port": 5004}]}},
            "receivers": {"rx1": {"transport_params": [{"interface_ip": old, "multicast_ip": "239.69.1.126", "source_ip": "192.168.1.126"}]}},
            "video_receivers": {"vrx1": {"transport_params": [{"interface_ip": old}]}}}


class Rehome(unittest.TestCase):
    def test_old_own_addresses_follow_the_node(self):
        st, said = saved("192.168.1.194"), []
        self.assertEqual(rehome(st, "192.168.1.195", said.append), 3)
        self.assertEqual(st["senders"]["tx1"]["transport_params"][0]["source_ip"], "192.168.1.195")
        self.assertEqual(st["receivers"]["rx1"]["transport_params"][0]["interface_ip"], "192.168.1.195")
        self.assertEqual(st["video_receivers"]["vrx1"]["transport_params"][0]["interface_ip"], "192.168.1.195")
        self.assertEqual(len(said), 3)

    def test_other_machines_addresses_are_left_alone(self):
        st = saved("192.168.1.194")
        rehome(st, "192.168.1.195", lambda *_: None)
        rx = st["receivers"]["rx1"]["transport_params"][0]
        self.assertEqual((rx["source_ip"], rx["multicast_ip"]), ("192.168.1.126", "239.69.1.126"))   # the hub's
        self.assertEqual(st["senders"]["tx1"]["transport_params"][0]["destination_ip"], "239.69.1.194")

    def test_current_address_and_auto_are_untouched(self):
        st = saved("192.168.1.195")
        st["receivers"]["rx1"]["transport_params"][0]["interface_ip"] = "auto"
        self.assertEqual(rehome(st, "192.168.1.195", lambda *_: None), 0)
        self.assertEqual(rehome({}, "192.168.1.195", lambda *_: None), 0)


if __name__ == "__main__":
    unittest.main()
