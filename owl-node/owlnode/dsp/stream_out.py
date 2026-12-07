"""The Stream out block's process: its input as an endless WAV stream over HTTP, for players that pull a URL (an ESPHome
speaker such as the Home Assistant Connect AUX-2, a Home Assistant media player, VLC). Run and restarted by the dsp
deployer like a block process:

  python3 -m owlnode.dsp.stream_out --node owl-<id> --desc "<label>: in" --block <id> --path NAME --port 8370

The input is PipeWire's pipe-tunnel module in sink mode, in a `pipewire -c` child (like the RTSP block's source): the
graph writes interleaved S16LE stereo into a FIFO without ever blocking on it, and this process drains the FIFO all
the time, listeners or not. A clock thread hands out 20 ms of audio every 20 ms of wall-clock time to every listener:
what the graph wrote, or silence when it wrote nothing (a source that paused, a graph that suspended the idle sink).
The stream so never stalls, and a player told to play the URL keeps it open instead of reaching its end and going idle.
The graph's clock and the wall clock drift apart by a few ppm; the buffer between them is kept between --buffer-ms and
four times that by dropping the oldest audio, which is inaudible at that rate.

  GET /<path>.wav   44-byte WAV header (sizes at their maximum: "until the end") then PCM, for as long as the
                    listener stays. A listener that falls 20 s behind (a stalled network) is dropped; it reconnects.
                    Not less: Home Assistant's ESPHome media proxy (ffmpeg) reads in bursts while the speaker's
                    buffer is full, and a 2 s limit dropped it every ~10 s.
  GET /status       JSON: path, listeners, buffered ms, underruns, uptime.

48 kHz 16-bit stereo is about 1.5 Mbit/s per listener: fine on a wired LAN. An ESPHome speaker reads the WAV header's
data size as the end of the stream, so it stops after 2^32 bytes (6 h 12 min) and needs to be told to play again; a
Home Assistant automation that re-plays the URL when the player goes idle covers that and a player restart alike."""
import argparse, ctypes, json, os, queue, signal, stat, struct, subprocess, sys, threading, time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from .. import websec

RATE, CH, WIDTH = 48000, 2, 2
FRAME = CH * WIDTH                         # bytes per sample frame
TICK_S = 0.02
TICK = int(RATE * TICK_S) * FRAME          # 20 ms of audio: 3840 bytes
MAX_BEHIND_S = 20.0                        # a listener this far behind is dropped (HA's ffmpeg proxy reads in bursts)
MAX_LISTENERS = 8


def log(*a):
    print(time.strftime("%H:%M:%S"), "stream-out:", *a, flush=True)


def wav_header(rate=RATE, channels=CH, width=WIDTH):
    """A WAV header for a stream of unknown length: RIFF and data sizes at their maximum."""
    data = 0xFFFFFFFF - 36
    return (b"RIFF" + struct.pack("<I", 0xFFFFFFFF) + b"WAVE"
            + b"fmt " + struct.pack("<IHHIIHH", 16, 1, channels, rate, rate * channels * width, channels * width, width * 8)
            + b"data" + struct.pack("<I", data))


class Stream:
    """The audio between the FIFO and the listeners. feed() is the reader's side, tick() the clock's: it returns the next
    20 ms (audio, or silence when there is not enough) and gives it to every listener."""

    def __init__(self, buffer_ms=80):
        self.lock = threading.Lock()
        self.buf = bytearray()
        self.target = max(TICK, int(RATE * buffer_ms / 1000) * FRAME)
        self.limit = self.target * 4
        self.priming = True                # after a gap, wait for `target` bytes before playing again
        self.listeners = {}                # id -> queue of chunks
        self.next_id = 0
        self.underruns = 0
        self.dropped_bytes = 0
        self.started = time.time()

    def feed(self, data):
        with self.lock:
            self.buf += data
            if len(self.buf) > self.limit:
                cut = len(self.buf) - self.target
                cut -= cut % FRAME
                del self.buf[:cut]
                self.dropped_bytes += cut

    def tick(self):
        with self.lock:
            if self.priming and len(self.buf) >= self.target:
                self.priming = False
            if not self.priming and len(self.buf) >= TICK:
                chunk = bytes(self.buf[:TICK])
                del self.buf[:TICK]
            else:
                if not self.priming:
                    self.underruns += 1
                    self.priming = True
                chunk = bytes(TICK)
            listeners = list(self.listeners.items())
        for lid, q in listeners:
            try:
                q.put_nowait(chunk)
            except queue.Full:
                self.remove(lid)
                log(f"listener {lid} fell {MAX_BEHIND_S:.0f} s behind: dropped")
        return chunk

    def add(self):
        with self.lock:
            if len(self.listeners) >= MAX_LISTENERS:
                return None, None
            self.next_id += 1
            q = queue.Queue(maxsize=int(MAX_BEHIND_S / TICK_S))
            self.listeners[self.next_id] = q
            return self.next_id, q

    def remove(self, lid):
        with self.lock:
            q = self.listeners.pop(lid, None)
        if q is not None:
            try:
                q.put_nowait(None)         # wake its writer so it notices
            except queue.Full:
                pass

    def status(self):
        with self.lock:
            return {"listeners": len(self.listeners), "buffered_ms": round(len(self.buf) / FRAME / RATE * 1000),
                    "target_ms": round(self.target / FRAME / RATE * 1000), "underruns": self.underruns,
                    "dropped_ms": round(self.dropped_bytes / FRAME / RATE * 1000),
                    "uptime_s": round(time.time() - self.started)}


def run_clock(stream, stop):
    """tick() every 20 ms of monotonic time; catches up after a late wake-up instead of drifting."""
    nxt = time.monotonic()
    while not stop.is_set():
        nxt += TICK_S
        stream.tick()
        delay = nxt - time.monotonic()
        if delay > 0:
            stop.wait(delay)
        elif delay < -1.0:                 # suspended or starved for a second: start over rather than burst
            nxt = time.monotonic()


def make_server(stream, path, port, host="0.0.0.0"):
    url_path = "/" + path + ".wav"

    class Handler(websec.Guard, BaseHTTPRequestHandler):
        # websec.Guard: players fetch by address or local name; a public name in Host is DNS rebinding (a web page
        # reading the house's audio), refused
        protocol_version = "HTTP/1.0"      # no keep-alive: the body ends when the connection does

        def log_message(self, fmt, *args):
            pass

        def _head(self, code, ctype, extra=None):
            self.send_response(code)
            self.send_header("Content-Type", ctype)
            self.send_header("Cache-Control", "no-cache, no-store")
            for k, v in (extra or {}).items():
                self.send_header(k, v)
            self.end_headers()

        def do_HEAD(self):
            if self.path.split("?")[0] in (url_path, "/" + path):
                return self._head(200, "audio/wav")
            self._head(404, "text/plain")

        def do_GET(self):
            p = self.path.split("?")[0]
            if p == "/status":
                body = json.dumps(dict(stream.status(), path=url_path)).encode()
                self._head(200, "application/json", {"Content-Length": str(len(body))})
                self.wfile.write(body)
                return
            if p not in (url_path, "/" + path):
                body = f"not found; the stream is {url_path}\n".encode()
                self._head(404, "text/plain", {"Content-Length": str(len(body))})
                self.wfile.write(body)
                return
            lid, q = stream.add()
            if lid is None:
                self._head(503, "text/plain")
                return
            peer = self.client_address[0]
            log(f"listener {lid} from {peer}")
            try:
                self._head(200, "audio/wav")
                self.wfile.write(wav_header())
                while True:
                    chunk = q.get()
                    if chunk is None:
                        break
                    self.wfile.write(chunk)
            except (BrokenPipeError, ConnectionResetError, TimeoutError, OSError):
                pass
            finally:
                stream.remove(lid)
                log(f"listener {lid} from {peer} left")

    srv = ThreadingHTTPServer((host, port), Handler)
    srv.daemon_threads = True
    return srv


def die_with_parent():
    """In the pipewire child: SIGTERM it when this process dies, even by SIGKILL, so no tunnel outlives its block."""
    try:
        ctypes.CDLL("libc.so.6", use_errno=True).prctl(1, signal.SIGTERM)    # PR_SET_PDEATHSIG
    except OSError:
        pass


def tunnel_conf(fifo, node, desc, block):
    from .blocks import COMMON
    esc = lambda v: str(v).replace('"', "'")
    return COMMON + f"""    {{ name = libpipewire-module-pipe-tunnel
        args = {{
            tunnel.mode = sink
            pipe.filename = "{fifo}"
            audio.format = S16LE
            audio.rate = {RATE}
            audio.channels = {CH}
            audio.position = [ FL FR ]
            stream.props = {{
                node.name = "{esc(node)}"
                node.description = "{esc(desc)}"
                media.class = Audio/Sink
                node.autoconnect = false
                priority.session = 0
                priority.driver = 0
                owl.dsp.block = "{esc(block)}"
            }}
        }}
    }}
]
"""


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--node", required=True)
    ap.add_argument("--desc", default="Stream out: in")
    ap.add_argument("--block", default="")
    ap.add_argument("--path", required=True)
    ap.add_argument("--port", type=int, default=8370)
    ap.add_argument("--buffer-ms", type=int, default=80)
    a = ap.parse_args()
    base = f"/tmp/owl-stream-{a.block or a.node}"
    fifo, conf = base + ".fifo", base + ".conf"
    if os.path.exists(fifo) and not stat.S_ISFIFO(os.stat(fifo).st_mode):
        os.unlink(fifo)
    if not os.path.exists(fifo):
        os.mkfifo(fifo, 0o600)
    with open(conf, "w") as f:
        f.write(tunnel_conf(fifo, a.node, a.desc, a.block))

    stream = Stream(a.buffer_ms)
    stop = threading.Event()
    try:
        srv = make_server(stream, a.path, a.port)
    except OSError as e:
        log(f"cannot listen on port {a.port}: {e}")
        sys.exit(1)
    pw = subprocess.Popen(["pipewire", "-c", conf], start_new_session=True, preexec_fn=die_with_parent)
    rfd = os.open(fifo, os.O_RDWR)         # O_RDWR: never blocks on open and never sees EOF when the tunnel restarts
    stopped = []                           # set when we were told to stop (exit 0), not when the tunnel died (exit 1)

    def on_term(_sig, _frm):
        stopped.append(True)
        stop.set()
        threading.Thread(target=srv.shutdown, daemon=True).start()

    signal.signal(signal.SIGTERM, on_term)

    def reader():
        while not stop.is_set():
            try:
                data = os.read(rfd, 16384)
            except OSError:
                break
            if data:
                stream.feed(data)

    def watch_pw():
        pw.wait()
        log("the pipe-tunnel process exited")
        stop.set()
        srv.shutdown()

    for fn in (reader, watch_pw):
        threading.Thread(target=fn, daemon=True).start()
    threading.Thread(target=run_clock, args=(stream, stop), daemon=True).start()
    log(f"serving {a.node} as http://<hub>:{a.port}/{a.path}.wav")
    try:
        srv.serve_forever(poll_interval=0.5)
    except KeyboardInterrupt:
        stopped.append(True)
    stop.set()
    srv.server_close()
    pw.terminate()
    try:
        pw.wait(3)
    except subprocess.TimeoutExpired:
        pw.kill()
    try:
        os.close(rfd)
    except OSError:
        pass
    sys.exit(0 if stopped else 1)


if __name__ == "__main__":
    main()
