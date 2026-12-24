"""The assistant's state, live from the hub's engine: the WebSocket /api/dsp/ws (owl-node's ws.py), which sends every
Bus event; the Voice satellites publish {"type": "voice", ...status} on each change. Standard library only (the hub has
no websocket package): a small RFC 6455 client, text frames, masked as a client must.

VoiceFeed keeps the latest status of one satellite (satellite None = the primary, the living room's) and whether the
engine is reachable; send_ptt() asks for a command run (tap to talk).
"""
import base64, json, os, socket, struct, threading, time, urllib.request


class VoiceFeed(threading.Thread):
    def __init__(self, host="127.0.0.1", port=8362, satellite=None, log=print):
        super().__init__(daemon=True, name="voice-feed")
        self.host, self.port, self.satellite, self.log = host, port, satellite, log
        self.lock = threading.Lock()
        self.voice = {}               # the latest status of our satellite
        self.connected = False        # the WebSocket is up
        self.changed = time.time()    # when voice or connected last changed
        self.ptt_key = "voice.ptt"    # from the hello listing; the primary's name is the default
        self.cancel_key = "voice.cancel"   # the same, for ending a run (a tap while she listens)
        self.last_ack = None
        self.refused_at = 0.0         # when the engine last refused a request of ours (the face shows "oops")
        self._sock = None
        self._wlock = threading.Lock()
        self._stop = False

    # ------------------------------------------------------------------ reading
    def snapshot(self):
        with self.lock:
            return dict(self.voice), self.connected

    def _mine(self, v):
        return isinstance(v, dict) and v.get("satellite") == self.satellite

    def _update(self, v):
        with self.lock:
            self.voice = v
            self.changed = time.time()

    def _seed(self):
        """The status once over HTTP, so the face is right before the first change arrives."""
        try:
            with urllib.request.urlopen(f"http://{self.host}:{self.port}/api/dsp/status", timeout=3) as r:
                st = json.load(r)
            for v in (st.get("voices") or []) + [st.get("voice")]:
                if self._mine(v):
                    self._update(v)
                    return
        except Exception as e:
            self.log(f"status: {type(e).__name__}: {e}")

    def _on_message(self, m):
        t = m.get("type")
        if t == "voice":
            if self._mine(m):
                self._update({k: v for k, v in m.items() if k != "type"})
        elif t == "hello":
            for c in m.get("controls") or []:
                if c.get("kind") != "voice" or c.get("satellite") != self.satellite:
                    continue
                if c.get("field") == "ptt":
                    self.ptt_key = c.get("key") or self.ptt_key
                elif c.get("field") == "cancel":
                    self.cancel_key = c.get("key") or self.cancel_key
            v = m.get("voice")
            if self._mine(v):
                self._update(v)
        elif t == "error":                 # a set the engine refused (ws.py sends the DeployError's text)
            self.refused_at = time.time()
            self.log(f"engine refused: {m.get('error')}")
        elif t == "ack":
            self.last_ack = m
            if not m.get("ok", True) or m.get("error"):
                self.refused_at = time.time()
                self.log(f"engine refused: {m.get('error')}")

    # ------------------------------------------------------------------ writing
    def send_ptt(self):
        """Ask for a command run: like the wake word, from a tap. False when the engine is not reachable."""
        return self._send_json({"type": "set", "key": self.ptt_key, "value": True, "source": "avatar", "id": "ptt"})

    def send_cancel(self):
        """End the run now and drop its answer (a tap while she listens): owl-node 0.14.2's voice.cancel."""
        return self._send_json({"type": "set", "key": self.cancel_key, "value": True, "source": "avatar",
                                "id": "cancel"})

    def _send_json(self, obj):
        return self._send_frame(json.dumps(obj).encode(), 1)

    def _send_frame(self, data, opcode):
        s = self._sock
        if s is None:
            return False
        mask = os.urandom(4)
        n = len(data)
        hdr = bytes([0x80 | opcode])
        if n < 126:
            hdr += bytes([0x80 | n])
        elif n < 65536:
            hdr += bytes([0x80 | 126]) + struct.pack(">H", n)
        else:
            hdr += bytes([0x80 | 127]) + struct.pack(">Q", n)
        body = bytes(b ^ mask[i % 4] for i, b in enumerate(data))
        try:
            with self._wlock:
                s.sendall(hdr + mask + body)
            return True
        except OSError:
            return False

    # ------------------------------------------------------------------ the connection
    def _connect(self):
        s = socket.create_connection((self.host, self.port), timeout=5)
        key = base64.b64encode(os.urandom(16)).decode()
        s.sendall((f"GET /api/dsp/ws HTTP/1.1\r\nHost: {self.host}:{self.port}\r\nUpgrade: websocket\r\n"
                   f"Connection: Upgrade\r\nSec-WebSocket-Key: {key}\r\nSec-WebSocket-Version: 13\r\n\r\n").encode())
        f = s.makefile("rb")
        status = f.readline().decode(errors="replace")
        if " 101 " not in status:
            raise ConnectionError(f"no WebSocket upgrade: {status.strip()}")
        while f.readline() not in (b"\r\n", b"\n", b""):
            pass
        s.settimeout(60)          # the engine sends meters at 4 Hz: a minute of silence is a dead link
        return s, f

    @staticmethod
    def _read_exact(f, n):
        b = f.read(n)
        if b is None or len(b) < n:
            raise ConnectionError("closed")
        return b

    def _read_frame(self, f):
        h = self._read_exact(f, 2)
        fin, op, n = h[0] & 0x80, h[0] & 0x0F, h[1] & 0x7F
        if n == 126:
            n = struct.unpack(">H", self._read_exact(f, 2))[0]
        elif n == 127:
            n = struct.unpack(">Q", self._read_exact(f, 8))[0]
        if n > 8 * 2**20:
            raise ConnectionError(f"frame of {n} bytes")
        mask = self._read_exact(f, 4) if h[1] & 0x80 else None
        data = self._read_exact(f, n) if n else b""
        if mask:
            data = bytes(b ^ mask[i % 4] for i, b in enumerate(data))
        return bool(fin), op, data

    def run(self):
        delay = 1
        while not self._stop:
            self._seed()
            try:
                s, f = self._connect()
            except Exception as e:
                self.log(f"engine not reachable: {type(e).__name__}: {e}")
                time.sleep(delay)
                delay = min(delay * 2, 15)
                continue
            self._sock, delay = s, 1
            with self.lock:
                self.connected, self.changed = True, time.time()
            self.log(f"connected to ws://{self.host}:{self.port}/api/dsp/ws")
            buf, buf_op = b"", 1
            try:
                while not self._stop:
                    fin, op, data = self._read_frame(f)
                    if op == 8:
                        break
                    if op == 9:
                        self._send_frame(data, 10)
                        continue
                    if op in (1, 2):
                        buf, buf_op = data, op
                    elif op == 0:
                        buf += data
                    else:
                        continue
                    if fin and buf_op == 1:
                        try:
                            self._on_message(json.loads(buf.decode()))
                        except ValueError:
                            pass
            except Exception as e:
                self.log(f"engine link lost: {type(e).__name__}: {e}")
            finally:
                self._sock = None
                with self.lock:
                    self.connected, self.changed = False, time.time()
                try:
                    s.close()
                except OSError:
                    pass
            time.sleep(1)

    def stop(self):
        self._stop = True
        s = self._sock
        if s is not None:
            try:
                s.shutdown(socket.SHUT_RDWR)
            except OSError:
                pass
