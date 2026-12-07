"""ws.read_frame never trusts an announced length: a frame over MAX_FRAME (or cut short) ends the session instead of
being read into memory; ordinary masked frames from a browser still decode."""
import io, os, struct, sys, unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import ws  # noqa: E402


def frame(payload, mask=b"\x01\x02\x03\x04"):
    n = len(payload)
    head = bytes([0x81]) + (bytes([0x80 | n]) if n < 126 else bytes([0x80 | 126]) + struct.pack(">H", n))
    return head + mask + bytes(b ^ mask[i % 4] for i, b in enumerate(payload))


class Frames(unittest.TestCase):
    def test_a_browser_frame(self):
        self.assertEqual(ws.read_frame(io.BytesIO(frame(b'{"type":"set"}'))), (1, b'{"type":"set"}'))
        self.assertEqual(ws.read_frame(io.BytesIO(frame(b"x" * 300)))[1], b"x" * 300)

    def test_a_huge_announced_length_is_not_read(self):
        f = io.BytesIO(bytes([0x82, 0x80 | 127]) + struct.pack(">Q", 2**40) + b"\0" * 4 + b"data")
        self.assertIsNone(ws.read_frame(f))
        self.assertEqual(f.tell(), 10)                    # header only: nothing else was read
        self.assertIsNone(ws.read_frame(io.BytesIO(bytes([0x82, 127]) + struct.pack(">Q", ws.MAX_FRAME + 1))))

    def test_short_reads_end_the_session(self):
        for data in (b"", b"\x81", bytes([0x81, 126, 0]), bytes([0x81, 127, 0, 0])):
            self.assertIsNone(ws.read_frame(io.BytesIO(data)), data)


if __name__ == "__main__":
    unittest.main()
