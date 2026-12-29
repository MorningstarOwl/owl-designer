#!/usr/bin/env python3
"""A phone's screen on this machine's TV: Phone Nyx sends it, mpv shows it (owl-screen-phone.service). The phone's sound goes the way it
always did, to the room's Phone cast block; this holds the picture back just long enough that the two meet.

One TCP connection (tcp/10740), both ends holding the house's cast key, which neither sends:

  here  -> phone   "OWLSCREEN1 <nonce, 32 hex>\\n"
  phone -> here    "SHOW hevc <nonce, 32 hex> <HMAC-SHA256(key, 'phone screen' + here's nonce + phone's nonce), hex>\\n"
  here  -> phone   "OK <HMAC-SHA256(key, 'node screen' + phone's nonce + here's nonce), hex>\\n"      or "DENY\\n"
  phone -> here    packets: kind (1 byte), time in microseconds on the phone's clock (8), length (4), big-endian, then the data
                     C  codec setup (VPS/SPS/PPS)     K  a picture that stands alone     P  one that needs those before it
                     F  one byte: 1 = fill the TV (cut the sides of a picture wider than it), 0 = show all of it
  here  -> phone   "KEY\\n" for a new picture that stands alone, "BYE\\n" when something else is shown now

Another machine's screen that shows the same (phone.py --watch <this machine>, owl-screen-relay@) says WATCH instead of SHOW, proves the same
key, and gets the phone's packets from here as they come.

The picture is not encrypted. The newest phone that proves the key is shown. While one is, this owns the name house.owl.Screen.Phone on
the user's session bus: that is how the Screen block knows to give it the TV."""
import collections, fcntl, hashlib, hmac, json, os, re, secrets, signal, socket, struct, subprocess, sys, threading, time

PORT = int(os.environ.get("PHONE_PORT", "10740"))
KEY_FILE = os.environ.get("CAST_KEY", "/etc/owl-node/cast.key")
DELAY_S = float(os.environ.get("PHONE_PICTURE_DELAY_MS", "140")) / 1000     # what the sound still has ahead of it when the picture arrives
BUS_NAME = "house.owl.Screen.Phone"
HEAD = struct.Struct(">cqI")
MAX_PACKET, QUIET_S, CALLERS, LATE_S, SETTLE_S = 8 << 20, 10, 4, 0.2, 1.2
MAX_BEHIND = 4 << 20               # bytes that wait for a watching screen before it has to start afresh
CLOSE = b"\0\0\0\1\x46\1\x50"      # ends a picture for the decoder's parser, which otherwise waits for the next one to begin


def log(*a):
    print(*a, flush=True)


class Denied(Exception):
    pass


def read_key():
    try:
        s = open(KEY_FILE).read().strip()
    except OSError as e:
        log(f"{KEY_FILE}: {e.strerror}: no phone can cast here until it holds the key")
        return None
    return bytes.fromhex(s) if re.fullmatch(r"[0-9a-fA-F]{64}", s) else None


def proof(key, who, first, second):
    return hmac.new(key, (who + " screen" + first + second).encode(), hashlib.sha256).hexdigest()


def greet(sock, key):
    """Prove each side to the other; raises Denied. -> SHOW or WATCH"""
    mine, end, line = secrets.token_hex(16), time.monotonic() + 5, b""
    sock.settimeout(5)
    sock.sendall(f"OWLSCREEN1 {mine}\n".encode())
    while not line.endswith(b"\n"):
        left = end - time.monotonic()
        if left <= 0 or len(line) > 200:
            raise Denied("no proper greeting")
        sock.settimeout(left)
        b = sock.recv(1)
        if not b:
            raise Denied("closed before the greeting")
        line += b
    p = line.decode("ascii", "replace").split()
    if len(p) != 4 or p[0] not in ("SHOW", "WATCH") or p[1] != "hevc" or not re.fullmatch(r"[0-9a-f]{32}", p[2]):
        raise Denied("not a phone that casts its screen")
    if key is None or not hmac.compare_digest(p[3].encode(), proof(key, "phone" if p[0] == "SHOW" else "watch", mine, p[2]).encode()):
        raise Denied("wrong key")
    sock.sendall(f"OK {proof(key, 'node', p[2], mine)}\n".encode())
    return p[0]


def introduce(sock, key):
    """The other end of greet(), as a screen that wants to watch."""
    sock.settimeout(5)
    with sock.makefile("rb", buffering=0) as f:
        p, mine = f.readline(200).decode("ascii", "replace").split(), secrets.token_hex(16)
        if len(p) != 2 or p[0] != "OWLSCREEN1":
            raise Denied("not a screen")
        sock.sendall(f"WATCH hevc {mine} {proof(key, 'watch', p[1], mine)}\n".encode())
        a = f.readline(200).decode("ascii", "replace").split()
    if len(a) != 2 or a[0] != "OK" or not hmac.compare_digest(a[1].encode(), proof(key, "node", mine, p[1]).encode()):
        raise Denied("the other screen holds another key")


class Watcher:
    """Another screen that gets the phone's packets too. A slow one misses pictures; it never holds up this one."""

    def __init__(self, sock, ask):
        self.sock, self.ask, self.queue, self.size, self.wait = sock, ask, collections.deque(), 0, True
        self.more, self.over = threading.Condition(), False

    def give(self, kind, packet):
        with self.more:
            if kind == b"P" and self.wait:
                return
            if self.size > MAX_BEHIND:
                self.queue.clear()
                self.size, self.wait = 0, True
                self.ask()
                return
            if kind == b"K":
                self.wait = False
            self.queue.append(packet)
            self.size += len(packet)
            self.more.notify()

    def run(self):
        self.sock.settimeout(QUIET_S)
        threading.Thread(target=self.listen, daemon=True).start()
        try:
            while True:
                with self.more:
                    while not self.queue and not self.over:
                        self.more.wait()
                    if self.over:
                        return
                    p = self.queue.popleft()
                    self.size -= len(p)
                self.sock.sendall(p)
        except OSError:
            pass
        finally:
            try:
                self.sock.shutdown(socket.SHUT_RDWR)     # closing alone says nothing while listen() reads
            except OSError:
                pass

    def listen(self):
        """Its wishes for a fresh picture, and its going away."""
        try:
            while True:
                try:
                    d = self.sock.recv(100)
                except (TimeoutError, socket.timeout):
                    continue
                if not d:
                    break
                if b"KEY" in d:
                    self.ask()
        except OSError:
            pass
        self.end()

    def end(self):
        with self.more:
            self.over = True
            self.more.notify()


class Clock:
    """When to show what the phone stamped with its own clock: a fixed time after it would have arrived on the network's best day of the last
    ten seconds. So a slow packet does not shift the picture, and the two clocks may drift apart."""

    def __init__(self, delay):
        self.delay, self.best = delay, collections.deque()        # [(second, smallest arrival - stamp in it)]

    def due(self, stamp, now):
        d, s = now - stamp, int(now)
        if self.best and self.best[-1][0] == s:
            self.best[-1] = (s, min(d, self.best[-1][1]))
        else:
            self.best.append((s, d))
            while self.best[0][0] < s - 10:
                self.best.popleft()
        return stamp + min(b for _, b in self.best) + self.delay


def mpv(ipc):
    """Shows what comes on its standard input at once: the pace is made here. The decoder's pictures go straight to the screen; drawn the
    usual way (vo=gpu), a Pi 5 manages 37 a second at 4K (2026-12-26). HEVC only, because it has no decoder for H.264."""
    p = subprocess.Popen(
        ["mpv", "--no-config", "--no-terminal", "--fs", "--border=no", "--title=Phone", "--wayland-app-id=owl-screen-phone", "--vo=dmabuf-wayland", "--hwdec=drm",
         "--profile=fast", "--no-audio", "--osc=no", "--osd-level=0", "--cursor-autohide=always", "--input-default-bindings=no",
         "--untimed", "--video-latency-hacks=yes", "--opengl-swapinterval=0", "--swapchain-depth=1", "--framedrop=no", "--cache=no",
         "--demuxer-readahead-secs=0", "--demuxer-max-bytes=100KiB", "--demuxer-donate-buffer=no", "--stream-buffer-size=4k", "--vd-lavc-threads=1", "--demuxer-lavf-format=hevc",
         "--demuxer-lavf-probesize=32", "--demuxer-lavf-analyzeduration=0", "--panscan=1", f"--input-ipc-server={ipc}", "-"],
        stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, bufsize=0)
    fcntl.fcntl(p.stdin, fcntl.F_SETPIPE_SZ, 16384)          # what waits in the pipe is late without us knowing
    return p


def tell(ipc, *command):
    try:
        with socket.socket(socket.AF_UNIX) as s:
            s.settimeout(1)
            s.connect(ipc)
            s.sendall((json.dumps({"command": command}) + "\n").encode())
            s.recv(200)
            return True
    except OSError:
        return False


class Show:
    """One phone's picture, from its first packet to its last."""

    def __init__(self, sock, ipc, player=mpv, delay=DELAY_S, share=lambda kind, packet: None):
        self.share, self.sending = share, threading.Lock()
        self.sock, self.ipc, self.clock = sock, ipc, Clock(delay)
        self.setup, self.queue, self.more = b"", collections.deque(), threading.Condition()
        self.over, self.shown, self.dropped, self.fill = False, 0, 0, 1
        self.wait = True                             # for a picture that stands alone
        self.began, self.settled = None, False
        self.p = player(ipc)
        threading.Thread(target=self.feed, daemon=True).start()

    def recv(self, n):
        b = bytearray()
        while len(b) < n:
            d = self.sock.recv(min(1 << 16, n - len(b)))
            if not d:
                raise EOFError
            b += d
        return bytes(b)

    def run(self):
        """-> why it ended"""
        self.sock.settimeout(QUIET_S)
        try:
            while self.p.poll() is None and not self.over:
                head = self.recv(HEAD.size)
                kind, us, n = HEAD.unpack(head)
                if n > MAX_PACKET:
                    return "a packet too large"
                data, now = self.recv(n), time.monotonic()
                self.share(kind, head + data)
                if kind == b"C":
                    self.setup = data
                elif kind == b"F":
                    self.fill = int(data[:1] == b"\1")
                    tell(self.ipc, "set_property", "panscan", self.fill)
                elif kind in b"KP":
                    due = self.clock.due(us / 1e6, now)
                    with self.more:
                        if kind == b"P" and self.wait:
                            self.dropped += 1
                            continue
                        self.wait = False
                        self.queue.append((due, (self.setup if kind == b"K" else b"") + data + CLOSE))
                        self.more.notify()
            return "another phone took over" if self.over else "the player closed"
        except EOFError:
            return "another phone took over" if self.over else "the phone stopped"
        except (TimeoutError, socket.timeout):
            return f"nothing came for {QUIET_S} s"
        except OSError as e:
            return e.strerror or type(e).__name__
        finally:
            self.close()

    def ask(self):
        """For a picture that stands alone."""
        try:
            with self.sending:
                self.sock.sendall(b"KEY\n")
        except OSError:
            pass                                     # run() notices

    def write(self, data):
        """An unbuffered pipe may take less than all of it."""
        m = memoryview(data)
        while m:
            m = m[self.p.stdin.write(m):]

    def feed(self):
        try:
            while True:
                with self.more:
                    while not self.queue and not self.over:
                        self.more.wait()
                    if self.over:
                        return
                    due, data = self.queue[0]
                left = due - time.monotonic()
                if left > 0.0005:
                    time.sleep(min(left, 0.25))
                    continue
                settle = not self.settled and self.began is not None and time.monotonic() > self.began + SETTLE_S
                if left < -LATE_S or settle:
                    # mpv stalled; or it is up now, and what came in while it opened its window waits in it, making everything after it
                    # late. Leave out what there is, let it run dry, and go on from a fresh picture.
                    with self.more:
                        self.dropped += len(self.queue)
                        self.queue.clear()
                        self.wait = True
                    if settle:
                        self.settled = True
                        time.sleep(LATE_S)
                    self.ask()
                    continue
                self.began = self.began or time.monotonic()
                with self.more:
                    self.queue.popleft()
                self.write(data)
                self.shown += 1
                if self.shown == 30:                 # by now it listens
                    tell(self.ipc, "set_property", "panscan", self.fill)
        except (OSError, ValueError):
            pass                                     # mpv went away; run() notices

    def close(self):
        with self.more:
            self.over = True
            self.more.notify_all()
        if self.p.poll() is None:
            self.p.terminate()                       # also ends a write that waits for it
            try:
                self.p.wait(2)
            except subprocess.TimeoutExpired:
                self.p.kill()
                self.p.wait()


class Server:
    def __init__(self, sock, ipc, on_show=lambda on: None, key=read_key, player=mpv):
        self.sock, self.ipc, self.on_show, self.key, self.player = sock, ipc, on_show, key, player
        self.turn, self.now, self.greeting = threading.Lock(), None, threading.BoundedSemaphore(CALLERS)
        self.watchers, self.last = [], {}            # last: the newest C and F, for a watcher that comes later

    def share(self, kind, packet):
        with self.turn:
            if kind in b"CF":
                self.last[kind] = packet
            for w in self.watchers:
                w.give(kind, packet)

    def ask(self):
        show = self.now
        if show:
            show.ask()

    def watch(self, conn, who):
        w = Watcher(conn, self.ask)
        with self.turn:
            if len(self.watchers) >= CALLERS:
                return
            for k, p in self.last.items():
                w.give(k, p)
            self.watchers.append(w)
        self.ask()
        log(f"{who} watches too")
        w.run()
        with self.turn:
            self.watchers.remove(w)
        log(f"{who} watches no more")

    def serve(self):
        while True:
            conn, peer = self.sock.accept()
            if not self.greeting.acquire(blocking=False):
                conn.close()
                continue
            threading.Thread(target=self.call, args=(conn, peer[0]), daemon=True).start()

    def bye(self):
        """End what is shown, and tell its phone not to come back."""
        if self.now:
            try:
                self.now.sock.sendall(b"BYE\n")
            except OSError:
                pass
            self.now.close()

    def call(self, conn, who):
        with conn:
            try:
                conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
                watch = greet(conn, self.key()) == "WATCH"
            except (Denied, OSError) as e:
                log(f"refused {who}: {e}")
                try:
                    conn.sendall(b"DENY\n")
                except OSError:
                    pass
                return
            finally:
                self.greeting.release()
            if watch:
                return self.watch(conn, who)
            with self.turn:
                self.bye()
                self.last.clear()
                for w in self.watchers:                  # they come back, with a new clock for the new phone
                    w.end()
                show = self.now = Show(conn, self.ipc, self.player, share=self.share)
                self.on_show(True)
            log(f"showing {who}")
            t0 = time.monotonic()
            why = show.run()
            with self.turn:
                if self.now is show:
                    self.now = None
                    self.on_show(False)
                    for w in self.watchers:
                        w.end()
            log(f"{who} ended after {time.monotonic() - t0:.0f} s: {why} ({show.shown} pictures shown, {show.dropped} skipped)")


def owner():
    """-> a function that takes or gives up the name on the session bus"""
    import gi
    gi.require_version("Gio", "2.0")
    from gi.repository import Gio, GLib
    bus = Gio.bus_get_sync(Gio.BusType.SESSION, None)

    def own(on):
        bus.call_sync("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "RequestName" if on else "ReleaseName",
                      GLib.Variant("(su)", (BUS_NAME, 4)) if on else GLib.Variant("(s)", (BUS_NAME,)), None, Gio.DBusCallFlags.NONE, 3000, None)
    return own


def follow(host, ipc, key=read_key, player=mpv, port=PORT):
    """Show the phone that `host` shows. -> why it ended"""
    with socket.create_connection((host, port), 5) as s:
        s.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        introduce(s, key() or b"")
        return Show(s, ipc, player).run()


def main():
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(0))
    if sys.argv[1:2] == ["--watch"]:
        try:
            log(f"{sys.argv[2]}: {follow(sys.argv[2], os.path.join(os.environ['XDG_RUNTIME_DIR'], 'owl-screen-relay.sock'))}")
        except (OSError, Denied) as e:
            log(f"{sys.argv[2]}: {e}")
        sys.exit(1)                                  # the service tries again for as long as that screen shows a phone
    srv = socket.create_server(("0.0.0.0", PORT), backlog=CALLERS)
    read_key()
    s = Server(srv, os.path.join(os.environ["XDG_RUNTIME_DIR"], "owl-screen-phone.sock"), owner())
    log(f"a phone's screen can come to tcp/{PORT}")
    try:
        s.serve()
    finally:
        s.bye()                                      # the Screen block gives the TV to something else


if __name__ == "__main__":
    main()
