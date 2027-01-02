"""The phone's audio link: the handshake, the mono upmix, and the two pumps, without PipeWire.

The tunnels themselves are PipeWire's pipe-tunnel module (as in `rtsp_audio.py`); what is worth pinning here is the part
that carries the house's microphone: the key, the frame arithmetic, and the rule that a reply reader never blocks the
graph and never grows without bound.
"""
import os
import queue
import socket
import sys
import threading
import time
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))
from owlnode.dsp import phone_audio as P  # noqa: E402
from owlnode.dsp import auth  # noqa: E402
from unittest import mock  # noqa: E402

KEY = bytes.fromhex("00112233445566778899aabbccddeeff")


def hello(key=KEY, rate=48000, ch=1, verb="NYX1"):
    return f"{verb} {key.hex()} {rate} {ch}\n".encode()


class Handshake(unittest.TestCase):
    def ask(self, line, key=KEY):
        a, b = socket.socketpair()
        try:
            b.sendall(line)
            return P.read_hello(a, key)
        finally:
            a.close()
            b.close()

    def test_a_good_hello(self):
        self.assertEqual(self.ask(hello()), (48000, 1))

    def test_a_wrong_key_is_denied(self):
        with self.assertRaises(P.Denied) as e:
            self.ask(hello(key=b"\xff" * 16))
        self.assertIn("bad key", str(e.exception))

    def test_a_wrong_verb_is_denied(self):
        with self.assertRaises(P.Denied):
            self.ask(hello(verb="HELLO"))

    def test_an_impossible_format_is_denied(self):
        with self.assertRaises(P.Denied):
            self.ask(hello(rate=4000))
        with self.assertRaises(P.Denied):
            self.ask(hello(ch=6))

    def test_a_silent_peer_is_denied_not_hung(self):
        a, b = socket.socketpair()
        b.close()
        try:
            with self.assertRaises(P.Denied):
                P.read_hello(a, KEY)
        finally:
            a.close()


class Upmix(unittest.TestCase):
    def test_mono_is_duplicated_into_both_channels(self):
        mono = b"\x01\x00\x02\x00"                       # samples 1 and 2
        self.assertEqual(P.upmix(mono, 1), b"\x01\x00\x01\x00\x02\x00\x02\x00")

    def test_stereo_passes_through(self):
        pcm = b"\x01\x00\x02\x00\x03\x00\x04\x00"
        self.assertEqual(P.upmix(pcm, 2), pcm)

    def test_a_negative_sample_keeps_its_sign(self):
        self.assertEqual(P.upmix(b"\xff\xff", 1), b"\xff\xff\xff\xff")


class Pumps(unittest.TestCase):
    def test_the_mic_pump_upmixes_and_keeps_samples_aligned_across_short_reads(self):
        a, b = socket.socketpair()
        r, w = os.pipe()
        stop = threading.Event()
        t = threading.Thread(target=P.pump_in, args=(a, w, 48000, 1, stop), daemon=True)
        t.start()
        mono = b"\x10\x00" * 96                         # 2 ms
        b.sendall(mono[:3])                             # a short read: one sample and a half
        time.sleep(0.05)
        b.sendall(mono[3:])
        time.sleep(0.1)
        b.close()
        t.join(2)
        got = os.read(r, 65536)
        self.assertEqual(len(got), len(mono) * 2)       # every mono sample became a stereo one
        self.assertEqual(got[:4], b"\x10\x00\x10\x00")
        os.close(r)
        os.close(w)
        a.close()

    def test_the_reply_reader_discards_while_no_phone_is_connected(self):
        r, w = os.pipe()
        out: queue.Queue = queue.Queue(maxsize=4)
        live = {"on": False}
        stop = threading.Event()
        t = threading.Thread(target=P.reply_reader, args=(r, out, live, stop), daemon=True)
        t.start()
        os.write(w, b"\x01" * P.CHUNK)
        time.sleep(0.1)
        self.assertTrue(out.empty)
        live["on"] = True
        os.write(w, b"\x02" * P.CHUNK)
        time.sleep(0.1)
        self.assertEqual(out.qsize(), 1)
        stop.set()
        os.close(w)
        os.close(r)
        t.join(2)

    def test_the_reply_queue_keeps_the_newest_when_the_phone_is_slow(self):
        r, w = os.pipe()
        out: queue.Queue = queue.Queue(maxsize=2)
        live = {"on": True}
        stop = threading.Event()
        t = threading.Thread(target=P.reply_reader, args=(r, out, live, stop), daemon=True)
        t.start()
        for tag in (1, 2, 3, 4):
            os.write(w, bytes([tag]) * P.CHUNK)
            time.sleep(0.05)
        stop.set()
        os.close(w)
        os.close(r)
        t.join(2)
        self.assertEqual(out.qsize(), 2)
        kept = [out.get_nowait()[:1] for _ in range(out.qsize())]
        self.assertEqual(kept, [b"\x03", b"\x04"])       # the oldest went first


class Key(unittest.TestCase):
    def test_hex_and_raw_keys(self):
        import tempfile
        with tempfile.NamedTemporaryFile("w", suffix=".key", delete=False) as f:
            f.write(KEY.hex() + "\n")
            p = f.name
        try:
            with mock.patch.object(auth, "KEY_DIR", os.path.dirname(p)):
                self.assertEqual(P.key_from(p), KEY)
            with self.assertRaises(SystemExit):
                P.key_from(p)                                   # a file anywhere else is not a key file
        finally:
            os.unlink(p)


class TheBlock(unittest.TestCase):
    """The block must reach the deployer as a *process*, with its two nodes: a `phone` engine that falls through the
    compiler's pipewire branch starts nothing at all (which is how it shipped its first afternoon)."""

    def test_a_phone_block_becomes_a_process_with_two_nodes(self):
        from owlnode.dsp.compiler import compile_design
        from test_compiler_senders import FakeInv, TYPES
        des = {"name": "house",
               "blocks": [{"id": "ph1", "type": "nyx-phone", "label": "Nyx phone",
                           "params": {"port": 10711, "address": "192.168.1.247:8370"}}],
               "wires": []}
        d = compile_design(des, FakeInv(), TYPES)
        self.assertFalse(d.errors, d.errors)
        self.assertIn("ph1", d.procs)                       # a process, not just a block on the canvas
        self.assertIn("owlnode.dsp.phone_audio", d.procs["ph1"])
        self.assertIn("10711", d.procs["ph1"])
        self.assertEqual(sorted(d.block_nodes["ph1"]), ["owl-ph1-mic", "owl-ph1-spk"])


if __name__ == "__main__":
    unittest.main()
