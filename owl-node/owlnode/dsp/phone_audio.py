"""The phone as a pair of PipeWire nodes at the hub: Nyx's ears and mouth in her own room.

Run and restarted (with backoff) by the dsp deployer like any block process:

  python3 -m owlnode.dsp.phone_audio --node-mic owl-<id>-mic --node-spk owl-<id>-spk \
      --desc "<label>: phone" --block id --port 10710 --key-file /etc/owl-node/phone.key

The phone opens the connection for **one turn**: its own wake word fires, it connects, streams its microphone and plays
what comes back, then closes. It is never an always-on stream — continuous 48 kHz audio would be ~340 MB an hour and
would empty the battery — so an idle phone costs the graph nothing: the pipe-tunnel source plays silence while nobody is
connected, exactly as the RTSP block's does.

Protocol, on one TCP connection:

  phone -> hub   "NYX1 <key-hex> <rate> <channels>\\n"        e.g. NYX1 9f3a… 48000 1
  hub -> phone   "OK\\n"  or "DENY\\n"
  phone -> hub   S16LE frames of its microphone at <rate>, <channels>
  hub -> phone   S16LE 48 kHz stereo — everything the design sends to the block's `speaker` port

A mono microphone is upmixed here (each sample doubled) so the node is 48 kHz stereo like every other device node; the
phone keeps its own rate so it does no resampling. The key is compared in constant time against `--key-file` (0600);
with no key file the process refuses to start, because this socket carries the microphone of the house.

Threads: one reply reader that runs for the life of the process (so the graph never blocks on an unread sink, and an
idle turn is simply discarded), then per connection a mic pump and a sender. The sender's queue is bounded: a phone
that stops reading loses the oldest audio rather than growing a queue of minutes of speech.

Exit 1 = the socket or a tunnel failed (the deployer restarts with backoff).
"""
from __future__ import annotations

import argparse
import hmac
import os
import queue
import re
import signal
import socket
import stat
import subprocess
import threading
import time

RATE, CH = 48000, 2
CHUNK = RATE // 50 * CH * 2            # 20 ms of 48 kHz stereo
REPLY_QUEUE_CHUNKS = 50                # ~1 s; the newest wins when the phone is slow


def log(*a):
    print(time.strftime("%H:%M:%S"), "phone-audio:", *a, flush=True)


# ---------------------------------------------------------------------------- the protocol
class Denied(Exception):
    pass


def read_hello(sock: socket.socket, key: bytes) -> tuple[int, int]:
    """Read and check the first line. Returns (rate, channels); raises Denied on anything unexpected."""
    buf = b""
    while b"\n" not in buf:
        if len(buf) > 200:
            raise Denied("hello line too long")
        chunk = sock.recv(1)
        if not chunk:
            raise Denied("closed before hello")
        buf += chunk
    parts = buf.decode("ascii", "replace").strip().split()
    if len(parts) != 4 or parts[0] != "NYX1":
        raise Denied(f"bad hello {buf[:40]!r}")
    if not hmac.compare_digest(parts[1].lower(), key.hex().lower()):
        raise Denied("bad key")
    try:
        rate, ch = int(parts[2]), int(parts[3])
    except ValueError:
        raise Denied("bad rate/channels")
    if not (8000 <= rate <= 96000) or ch not in (1, 2):
        raise Denied(f"unsupported {rate} Hz {ch} ch")
    return rate, ch


def upmix(pcm: bytes, channels: int) -> bytes:
    """S16LE at `channels` in, 48 kHz stereo out. Mono is duplicated; stereo passes through."""
    if channels == CH:
        return pcm
    if channels != 1:
        raise ValueError(channels)
    out = bytearray(len(pcm) * 2)
    out[0::4] = pcm[0::2]                       # left  = the mono sample
    out[1::4] = pcm[1::2]
    out[2::4] = pcm[0::2]                      # right = the same
    out[3::4] = pcm[1::2]
    return bytes(out)


def key_from(path: str) -> bytes:
    try:
        path = auth.key_file(path, ".key")
    except ValueError as e:
        raise SystemExit(f"phone-audio: {e}")
    with open(path, "rb") as f:
        raw = f.read().strip()
    if len(raw) < 16:
        raise SystemExit(f"phone-audio: {path} holds no usable key (need at least 16 bytes)")
    return raw if re.fullmatch(rb"[0-9a-fA-F]+", raw) is None else bytes.fromhex(raw.decode())


# ---------------------------------------------------------------------------- the tunnels
# The client modules a block process needs (protocol-native, client-node, adapter): the same header every block process
# uses, from blocks.py — a process without them starts and silently creates no nodes.
from . import auth  # noqa: E402
from .blocks import COMMON  # noqa: E402


def tunnel_conf(node: str, desc: str, block: str, fifo_path: str, mode: str) -> str:
    esc = lambda v: str(v).replace('"', "'")
    return COMMON + f"""    {{ name = libpipewire-module-pipe-tunnel
        args = {{
            tunnel.mode = {mode}
            pipe.filename = "{fifo_path}"
            audio.format = S16LE
            audio.rate = {RATE}
            audio.channels = {CH}
            audio.position = [ FL FR ]
            stream.props = {{
                node.name = "{esc(node)}"
                node.description = "{esc(desc)}"
                media.class = {"Audio/Source" if mode == "source" else "Audio/Sink"}
                node.autoconnect = false
                owl.dsp.block = "{esc(block)}"
            }}
        }}
    }}
]
"""


def _die_with_parent() -> None:
    """In the child: SIGTERM when we die, even on SIGKILL (the deployer's stop() only terminates the python)."""
    try:
        import ctypes

        ctypes.CDLL("libc.so.6").prctl(1, 15)      # PR_SET_PDEATHSIG, SIGTERM
    except Exception:  # noqa: BLE001 - a missing prctl is not worth failing the block over
        pass


def tunnel(node: str, desc: str, block: str, fifo_path: str, mode: str) -> subprocess.Popen:
    conf = fifo_path + ".conf"
    with open(conf, "w") as f:
        f.write(tunnel_conf(node, desc, block, fifo_path, mode))
    return subprocess.Popen(["pipewire", "-c", conf], start_new_session=True, preexec_fn=_die_with_parent)


def make_fifo(path: str) -> str:
    if os.path.exists(path) and not stat.S_ISFIFO(os.stat(path).st_mode):
        os.unlink(path)
    if not os.path.exists(path):
        os.mkfifo(path, 0o600)
    return path


# ---------------------------------------------------------------------------- the pumps
def pump_in(sock: socket.socket, wfd: int, rate: int, channels: int, stop: threading.Event) -> None:
    """The phone's microphone into the graph, in whole samples (a short recv must not shift the next one)."""
    frame = max(2, int(rate * 0.02)) * channels * 2
    sample = 2 * channels
    buf = bytearray()
    while not stop.is_set():
        try:
            data = sock.recv(frame)
        except OSError:
            break
        if not data:
            break
        buf += data
        whole = len(buf) - len(buf) % sample
        if whole:
            try:
                os.write(wfd, upmix(bytes(buf[:whole]), channels))
            except OSError:
                break
            del buf[:whole]
    stop.set()


def reply_reader(rfd: int, out: queue.Queue, live: dict, stop: threading.Event) -> None:
    """Runs for the life of the process: keeps the sink's FIFO moving, discards what nobody is listening to."""
    while not stop.is_set():
        try:
            data = os.read(rfd, CHUNK)
        except OSError:
            break
        if not data:
            break
        if not live.get("on"):
            continue                            # no phone connected: the graph's reply is not for anyone
        if out.full():
            try:
                out.get_nowait()                # a slow phone loses the oldest audio, never the newest
            except queue.Empty:
                pass
        out.put_nowait(data)


def pump_send(sock: socket.socket, out: queue.Queue, stop: threading.Event) -> None:
    while not stop.is_set():
        try:
            data = out.get(timeout=0.1)
        except queue.Empty:
            continue
        try:
            sock.sendall(data)
        except OSError:
            break
    stop.set()


# ---------------------------------------------------------------------------- the process
def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--node-mic", required=True)
    ap.add_argument("--node-spk", required=True)
    ap.add_argument("--desc", default="Nyx: phone")
    ap.add_argument("--block", default="")
    ap.add_argument("--port", type=int, default=10710)
    ap.add_argument("--key-file", required=True)
    ap.add_argument("--latency", type=int, default=80, help="reserved for a jitter buffer")
    a = ap.parse_args()

    key = key_from(a.key_file)
    base = f"/tmp/owl-phone-{a.block or a.port}"
    mic_fifo, spk_fifo = make_fifo(base + "-mic.fifo"), make_fifo(base + "-spk.fifo")
    pw_mic = tunnel(a.node_mic, f"{a.desc}: mic", a.block, mic_fifo, "source")
    pw_spk = tunnel(a.node_spk, f"{a.desc}: speaker", a.block, spk_fifo, "sink")

    # The deployer stops a block with SIGTERM to this process: turn it into an exception so the tunnels are terminated
    # here rather than left holding the node names (learned by killing a test instance and finding two orphan nodes).
    def _term(_signum, _frame):
        raise KeyboardInterrupt

    signal.signal(signal.SIGTERM, _term)
    wfd = os.open(mic_fifo, os.O_RDWR)          # O_RDWR: never blocks on open, never sees EOF
    rfd = os.open(spk_fifo, os.O_RDWR)
    log(f"nodes {a.node_mic} (source) and {a.node_spk} (sink) up; listening on tcp/{a.port}")

    out: queue.Queue = queue.Queue(maxsize=REPLY_QUEUE_CHUNKS)
    live: dict = {"on": False}
    stop_all = threading.Event()
    threading.Thread(target=reply_reader, args=(rfd, out, live, stop_all), daemon=True).start()

    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("0.0.0.0", a.port))
    srv.listen(1)
    try:
        while True:
            conn, peer = srv.accept()
            conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            try:
                rate, ch = read_hello(conn, key)
            except Denied as err:
                log(f"denied {peer[0]}: {err}")
                try:
                    conn.sendall(b"DENY\n")
                except OSError:
                    pass
                conn.close()
                continue
            conn.sendall(b"OK\n")
            log(f"turn from {peer[0]}: {rate} Hz {ch} ch")
            stop = threading.Event()
            live["on"] = True
            t_in = threading.Thread(target=pump_in, args=(conn, wfd, rate, ch, stop), daemon=True)
            t_send = threading.Thread(target=pump_send, args=(conn, out, stop), daemon=True)
            t_in.start()
            t_send.start()
            t_in.join()
            live["on"] = False
            stop.set()
            t_send.join(timeout=1.0)
            conn.close()
            log(f"turn from {peer[0]} ended")
    except KeyboardInterrupt:
        pass
    finally:
        stop_all.set()
        srv.close()
        os.close(wfd)
        os.close(rfd)
        for p in (pw_mic, pw_spk):
            p.terminate()
            try:
                p.wait(3)
            except subprocess.TimeoutExpired:
                p.kill()


if __name__ == "__main__":
    main()
