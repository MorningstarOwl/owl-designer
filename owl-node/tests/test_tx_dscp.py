"""Sender DSCP: AF41 to multicast groups, best effort to unicast (Wi-Fi) receivers, whose access point drops AF41."""
import os, sys, unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode import audio  # noqa: E402


class TxDscp(unittest.TestCase):
    def test_multicast_keeps_af41(self):
        self.assertEqual(audio.tx_dscp("239.69.1.126"), 34)

    def test_unicast_is_best_effort(self):
        self.assertEqual(audio.tx_dscp("192.168.1.195"), 0)

    def test_not_an_address_keeps_the_default(self):
        self.assertEqual(audio.tx_dscp("not-an-ip"), 34)

    def test_override(self):
        os.environ["OWL_TX_DSCP_UNICAST"] = "8"
        try:
            self.assertEqual(audio.tx_dscp("192.168.1.195"), 8)
        finally:
            del os.environ["OWL_TX_DSCP_UNICAST"]


if __name__ == "__main__":
    unittest.main()
