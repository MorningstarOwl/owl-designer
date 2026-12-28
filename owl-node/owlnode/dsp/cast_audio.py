"""Phone cast: a phone's sound as a PipeWire source on the machine it is sent to. Run and restarted (with backoff) by the
dsp deployer like any block process, on the hub or on a node:

  python3 -m owlnode.dsp.cast_audio --node owl-<id>-out --desc "<label>: out" --block id --room "Living room" --port 10720

Protocol, on one TCP connection (both ends hold the same 32-byte key; neither ever sends it):

  node  -> phone   "OWLCAST1 <node nonce, 32 hex>\\n"
  phone -> node    "CAST <phone nonce, 32 hex> <HMAC-SHA256(key, 'phone' + node nonce + phone nonce), hex>\\n"
  node  -> phone   "OK <HMAC-SHA256(key, 'node' + phone nonce + node nonce), hex>\\n"      or "DENY\\n"
  phone -> node    S16LE stereo at 48 kHz until it closes
  node  -> phone   "BYE\\n" when another phone takes over: do not come back (any other end: it may try again)

The phone checks the node's answer before it sends any sound, so something else announcing itself on the network under a
room's name is sent nothing. The nonces make a recorded greeting useless. The sound itself is not encrypted.

One phone plays at a time: a phone that proves the key takes over from the one before it. The pipe-tunnel module keeps about
170 ms in hand, follows the phone's clock, plays silence when nothing arrives and jumps ahead when far too much does; so
this only moves whole frames from the socket to its FIFO.

Exit 1 = the socket or the tunnel failed (the deployer restarts with backoff).
"""
from __future__ import annotations

import argparse
import hashlib
import hmac
import os
import re
import secrets
import select
import signal
import socket
import threading
import time

from .phone_audio import make_fifo, tunnel

RATE, FRAME = 48000, 4                 # stereo S16LE
CHUNK = RATE // 50 * FRAME             # 20 ms
KEY_FILE = "/etc/owl-node/cast.key"
SERVICE = "_owl-cast._tcp.local."
GREET_S = 5                            # a caller has this long to prove the key
QUIET_S = 10                           # a phone sends silence as sound; nothing at all this long means it has gone
CALLERS = 4                            # greetings at once


def log(*a):
    print(time.strftime("%H:%M:%S"), "cast:", *a, flush=True)


class Denied(Exception):
    pass


def read_key(path=KEY_FILE):
    """The shared key, or None with the reason in the log. Read for every caller, so a new key needs no restart."""
    try:
        with open(path) as f:
            s = f.read().strip()
    except OSError as e:
        log(f"{path}: {e.strerror}: no phone can cast here until it holds the key")
        return None
    if not re.fullmatch(r"[0-9a-fA-F]{64}", s):
        log(f"{path} does not hold a key (one line of 64 hex characters)")
        return None
    return bytes.fromhex(s)


def proof(key: bytes, who: str, first: str, second: str) -> str:
    return hmac.new(key, (who + first + second).encode(), hashlib.sha256).hexdigest()


def read_line(sock: socket.socket, deadline: float, limit: int = 200) -> str:
    """One line, byte by byte (the sound follows it), within the deadline however slowly it comes."""
    buf = b""
    while not buf.endswith(b"\n"):
        left = deadline - time.monotonic()
        if left <= 0:
            raise Denied("too slow")
        if len(buf) >= limit:
            raise Denied("greeting too long")
        sock.settimeout(left)
        b = sock.recv(1)
        if not b:
            raise Denied("closed before the greeting")
        buf += b
    return buf.decode("ascii", "replace").strip()


def greet(sock: socket.socket, key: bytes | None) -> None:
    """Prove each side to the other; raises Denied."""
    mine = secrets.token_hex(16)
    sock.settimeout(GREET_S)
    sock.sendall(f"OWLCAST1 {mine}\n".encode())
    parts = read_line(sock, time.monotonic() + GREET_S).split()
    if len(parts) != 3 or parts[0] != "CAST" or not re.fullmatch(r"[0-9a-f]{32}", parts[1]):
        raise Denied("not a phone that casts")
    if key is None:
        raise Denied("this machine has no key")
    if not hmac.compare_digest(parts[2].encode(), proof(key, "phone", mine, parts[1]).encode()):
        raise Denied("wrong key")
    sock.sendall(f"OK {proof(key, 'node', parts[1], mine)}\n".encode())


def pump(sock: socket.socket, wfd: int, turn: threading.Lock, current) -> str:
    """The phone's sound into the FIFO in whole frames, for as long as `current()`; returns why it ended. The FIFO is
    opened without blocking: when the graph does not read (PipeWire restarting) sound is dropped, never kept waiting."""
    sock.settimeout(QUIET_S)
    buf = bytearray()
    while True:
        try:
            data = sock.recv(CHUNK)
        except (TimeoutError, socket.timeout):
            return f"nothing came for {QUIET_S} s"
        except OSError as e:
            return e.strerror or type(e).__name__
        if not data:
            return "the phone stopped" if current() else "another phone took over"
        buf += data
        whole = len(buf) - len(buf) % FRAME
        # a write no larger than PIPE_BUF goes in whole or not at all, so left and right never swap
        with turn:
            if not current():
                return "another phone took over"
            for at in range(0, whole, 4096):
                try:
                    os.write(wfd, bytes(buf[at:min(at + 4096, whole)]))
                except BlockingIOError:
                    break
        del buf[:whole]


class Server:
    """Accepts phones; the newest one that proves the key plays."""

    def __init__(self, sock, wfd, key=read_key):
        self.sock, self.wfd, self.key = sock, wfd, key
        self.turn = threading.Lock()                    # who may write, and the write itself
        self.playing = None
        self.greeting = threading.BoundedSemaphore(CALLERS)

    def serve(self):
        while True:
            conn, peer = self.sock.accept()
            if not self.greeting.acquire(blocking=False):
                conn.close()
                continue
            threading.Thread(target=self.call, args=(conn, peer[0]), daemon=True).start()

    def call(self, conn, who):
        try:
            try:
                conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                greet(conn, self.key())
            except (Denied, OSError) as e:
                log(f"refused {who}: {e}")
                try:
                    conn.sendall(b"DENY\n")
                except OSError:
                    pass
                return
            finally:
                self.greeting.release()
            with self.turn:
                before, self.playing = self.playing, conn
            if before is not None:
                try:
                    before.sendall(b"BYE\n")
                    before.shutdown(socket.SHUT_WR)
                except OSError:
                    pass
            log(f"playing from {who}")
            t0 = time.monotonic()
            why = pump(conn, self.wfd, self.turn, lambda: self.playing is conn)
            with self.turn:
                if self.playing is conn:
                    self.playing = None
            log(f"{who} ended after {time.monotonic() - t0:.0f} s: {why}")
            # closing on unread sound resets the connection, which can overtake the BYE: let the phone close first
            end = time.monotonic() + 2
            conn.settimeout(0.5)
            while why.startswith("another") and time.monotonic() < end and conn.recv(65536):
                pass
        except OSError:
            pass
        finally:
            conn.close()


def announce(room, block, port, service=SERVICE):
    """Put the room on the network for phones to find. -> the Zeroconf to close, or None (the block still plays)."""
    try:
        from zeroconf import IPVersion, ServiceInfo, Zeroconf

        from ..config import Node
        me = Node()
        host, ip = me.name, me.ip
        zc = Zeroconf(interfaces=[ip], ip_version=IPVersion.V4Only)
        # the instance name is unique by machine and block; the name to show is in the text, where dots are allowed
        name = f"{host}-{block}"
        zc.register_service(ServiceInfo(service, f"{name}.{service}", addresses=[socket.inet_aton(ip)], port=port,
                                        properties={"v": "1", "room": room, "host": host}, server=f"owl-cast-{name}.local."),
                            allow_name_change=True)
        return zc
    except Exception as e:  # noqa: BLE001 - whatever mDNS trips over, the block goes on without it
        log(f"cannot announce {room!r} on the network: {type(e).__name__}: {e}")
        return None


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--node", required=True)
    ap.add_argument("--desc", default="Phone cast")
    ap.add_argument("--block", required=True)
    ap.add_argument("--room", required=True)
    ap.add_argument("--port", type=int, default=10720)
    a = ap.parse_args()

    def _term(_signum, _frame):
        raise KeyboardInterrupt                         # so the tunnel is stopped here, not left holding the node's name

    signal.signal(signal.SIGTERM, _term)
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    pw = zc = wfd = None
    try:
        srv.bind(("0.0.0.0", a.port))
        srv.listen(CALLERS)
        fifo = make_fifo(f"/tmp/owl-cast-{a.block}.fifo")
        pw = tunnel(a.node, a.desc, a.block, fifo, "source")
        wfd = os.open(fifo, os.O_RDWR | os.O_NONBLOCK)  # O_RDWR: opens whether or not the tunnel has it open yet
        read_key()                                      # says so now if no phone will be able to cast
        zc = announce(a.room, a.block, a.port)
        log(f"{a.room!r} ({a.node}) listens on tcp/{a.port}")
        threading.Thread(target=Server(srv, wfd).serve, daemon=True).start()
        while pw.poll() is None:
            select.select([], [], [], 1)
        log("the pipe-tunnel process exited")
        return 1
    except KeyboardInterrupt:
        return 0
    except OSError as e:
        log(f"failed: {e}")
        return 1
    finally:
        signal.signal(signal.SIGTERM, signal.SIG_IGN)
        srv.close()
        if pw is not None:
            pw.terminate()
            try:
                pw.wait(3)
            except Exception:  # noqa: BLE001 - subprocess.TimeoutExpired
                pw.kill()
        if zc is not None:
            zc.close()                                  # says goodbye, so phones drop the room


if __name__ == "__main__":
    raise SystemExit(main())
