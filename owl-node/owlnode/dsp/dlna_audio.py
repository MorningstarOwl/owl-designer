"""DLNA player: music apps send this machine an address, and it fetches and plays the music itself, as a PipeWire source. Run and
restarted (with backoff) by the dsp deployer like any block process, on the hub or on a node:

  python3 -m owlnode.dsp.dlna_audio --node owl-<id>-out --desc "<label>: out" --block id --room "Living room" --port 10730

dlna.py is the network side. GStreamer (playbin3) fetches and decodes; the sound goes in real time into the FIFO of a pipe-tunnel
source, as in cast_audio.py. The next track is handed to playbin3 while the last one ends, so albums play without gaps.

Exit 1 = the socket, GStreamer or the tunnel failed (the deployer restarts with backoff).
"""
from __future__ import annotations

import argparse
import os
import re
import signal
import socket
import threading
import time
import xml.etree.ElementTree as ET

from . import dlna
from .phone_audio import make_fifo, tunnel

RATE, FRAME = 48000, 4                                  # stereo S16LE
CAPS = f"audio/x-raw,rate={RATE},channels=2,layout=interleaved,format="
SINK = (f"audioconvert ! audioresample quality=8 ! {CAPS}F32LE ! volume name=vol ! audioconvert ! {CAPS}S16LE ! "
        "audiobuffersplit output-buffer-duration=1/50 ! appsink name=out sync=true max-buffers=4 emit-signals=true")


def log(*a):
    print(time.strftime("%H:%M:%S"), "dlna:", *a, flush=True)


class Item:
    def __init__(self, uri: str, meta: str = ""):
        self.uri, self.meta, self.duration = uri, meta, 0.0
        try:
            if "<!" not in meta:
                for e in ET.fromstring(meta).iter():
                    if e.tag.rsplit("}", 1)[-1] == "res" and e.get("duration"):
                        self.duration = dlna.seconds(e.get("duration"))
                        break
        except (ET.ParseError, ValueError, dlna.Fault):
            pass


class Fifo:
    """Sound into the tunnel at an even pace, and silence whenever there is none. The tunnel follows our clock by how much it has in
    hand and takes seconds to settle after any jump of that: a song that starts after nothing, or one piece early, plays up to 0.8 %
    or 0.3 % fast at first. So `write` only puts sound by, and `feed`, called all the time, passes on what is due."""
    MARGIN = RATE // 25 * FRAME                         # 40 ms: sound comes in pieces of 20

    def __init__(self, fd: int):
        self.fd, self.lock, self.kept = fd, threading.Lock(), bytearray()
        self.since, self.sent, self.came, self.flowing = time.monotonic(), 0, 0.0, False

    def write(self, data: bytes):
        with self.lock:
            self.came = time.monotonic()
            self.kept += data

    def feed(self):
        now = time.monotonic()
        due = int((now - self.since) * RATE) - self.sent
        if due > RATE:                                  # this machine slept or was stopped
            self.since, self.sent, due = now, 0, RATE // 50
        if due <= 0:
            return
        size = due * FRAME
        with self.lock:
            if not self.flowing:                        # begin with a little in hand; the end of a song has no more to wait for
                self.flowing = len(self.kept) >= self.MARGIN or bool(self.kept) and now - self.came > 0.1
            data = b""
            if self.flowing:
                data = bytes(self.kept[:size])
                del self.kept[:size]
                self.flowing = len(data) == size
        self.sent += due
        data += bytes(size - len(data))
        # a write no larger than PIPE_BUF goes in whole or not at all, so left and right never swap
        for at in range(0, size, 4096):
            try:
                os.write(self.fd, data[at:at + 4096])
            except BlockingIOError:
                return                                  # the graph does not read (PipeWire restarting)


class Player:
    """All of it happens on the GLib loop; the network side calls in through `on_loop`."""

    def __init__(self, fifo: Fifo, changed=lambda: None):
        import gi
        gi.require_version("Gst", "1.0")
        from gi.repository import GLib, Gst
        Gst.init(None)
        self.Gst, self.GLib = Gst, GLib
        self.fifo, self.changed = fifo, changed
        self.item = self.next = self.queued = None
        self.state, self.status = "NO_MEDIA_PRESENT", "OK"
        self.volume, self.mute = 100, False
        self.started = self.wanted = self.waiting = False
        self.pb = Gst.ElementFactory.make("playbin3")
        sink = Gst.parse_bin_from_description(SINK, True)
        self.vol = sink.get_by_name("vol")
        sink.get_by_name("out").connect("new-sample", self._sample)
        self.pb.set_property("audio-sink", sink)
        self.pb.set_property("flags", 0x2)              # the sound only, whatever else the file holds
        self.pb.set_property("buffer-duration", 10 * Gst.SECOND)            # what a hiccup of the network may last
        self.pb.set_property("buffer-size", 16 << 20)
        self.pb.connect("about-to-finish", self._about_to_finish)
        self.pb.connect("source-setup", self._source)
        bus = self.pb.get_bus()
        bus.add_signal_watch()
        bus.connect("message", self._message)
        self.loop = GLib.MainLoop()

    def on_loop(self, fn, *a):
        """Run it on the loop and wait: the caller's answer is true when it gets it."""
        done, out = threading.Event(), []

        def run():
            try:
                out.append((True, fn(*a)))
            except Exception as e:  # noqa: BLE001 - it is the caller's
                out.append((False, e))
            done.set()
            return False

        self.GLib.idle_add(run, priority=self.GLib.PRIORITY_DEFAULT)
        if not done.wait(8):
            raise dlna.Fault(501, "Action Failed")
        ok, r = out[0]
        if not ok:
            raise r
        return r

    # ---- asked from the network
    def set_item(self, uri, meta):
        self.on_loop(self._set_item, uri, meta)

    def set_next(self, uri, meta):
        self.on_loop(self._set_next, uri, meta)

    def play(self):
        self.on_loop(self._play)

    def pause(self):
        self.on_loop(self._pause)

    def stop(self):
        self.on_loop(self._stop)

    def skip(self):
        self.on_loop(self._skip)

    def seek(self, s):
        self.on_loop(self._seek, s)

    def set_volume(self, v):
        self.volume = v
        self.vol.set_property("volume", (v / 100) ** 3)      # even steps to the ear
        self.changed()

    def set_mute(self, m):
        self.mute = m
        self.vol.set_property("mute", m)
        self.changed()

    def position(self) -> float:
        if self.state not in ("PLAYING", "PAUSED_PLAYBACK"):
            return 0
        ok, t = self.pb.query_position(self.Gst.Format.TIME)
        return t / self.Gst.SECOND if ok and t > 0 else 0

    def duration(self) -> float:
        if not self.item or self.item.duration or self.state not in ("PLAYING", "PAUSED_PLAYBACK"):
            return self.item.duration if self.item else 0           # what the app said: of an Ogg file GStreamer only guesses at first
        ok, t = self.pb.query_duration(self.Gst.Format.TIME)
        return t / self.Gst.SECOND if ok and t > 0 else 0

    # ---- on the loop
    def _to(self, state):
        if state != self.state:
            self.state = state
            self.changed()

    def _set_item(self, uri, meta):
        going = self.wanted
        self._halt()
        self.item, self.next, self.status = Item(uri, meta) if uri else None, None, "OK"
        if going and self.item:
            self._start()
        else:
            self._to("STOPPED" if self.item else "NO_MEDIA_PRESENT")
        self.changed()

    def _set_next(self, uri, meta):
        self.next = Item(uri, meta) if uri else None
        self.changed()

    def _play(self):
        if not self.item:
            raise dlna.Fault(701, "Transition not available")
        if self.wanted:
            return
        if self.state == "PAUSED_PLAYBACK":
            self.wanted = True
            self.pb.set_state(self.Gst.State.PLAYING)
        else:
            self._start()

    def _start(self):
        self._halt()
        self.wanted, self.status = True, "OK"
        self.pb.set_property("uri", self.item.uri)
        self._to("TRANSITIONING")
        self.pb.set_state(self.Gst.State.PLAYING)
        log("playing")

    def _halt(self):
        self.wanted = self.waiting = self.started = False
        self.queued = None
        self.pb.set_state(self.Gst.State.READY)

    def _pause(self):
        if self.state not in ("PLAYING", "TRANSITIONING", "PAUSED_PLAYBACK"):
            raise dlna.Fault(701, "Transition not available")
        self.wanted = False
        self.pb.set_state(self.Gst.State.PAUSED)
        self._to("PAUSED_PLAYBACK")

    def _stop(self):
        self._halt()
        self._to("STOPPED" if self.item else "NO_MEDIA_PRESENT")

    def _skip(self):
        if not self.next:
            raise dlna.Fault(711, "Illegal seek target")
        self.item, self.next = self.next, None
        self._start()
        self.changed()

    def _seek(self, s):
        G = self.Gst
        if self.state not in ("PLAYING", "PAUSED_PLAYBACK"):
            raise dlna.Fault(701, "Transition not available")
        if not self.pb.seek_simple(G.Format.TIME, G.SeekFlags.FLUSH | G.SeekFlags.ACCURATE, int(s * G.SECOND)):
            raise dlna.Fault(711, "Illegal seek target")

    # ---- from GStreamer's threads
    def _sample(self, sink):
        s = sink.emit("pull-sample")
        if s is not None:
            b = s.get_buffer()
            self.fifo.write(b.extract_dup(0, b.get_size()))
        return self.Gst.FlowReturn.OK

    def _source(self, _pb, src):
        if src.find_property("user-agent"):
            src.set_property("user-agent", "owl-node")
        if src.find_property("timeout"):
            src.set_property("timeout", 15)

    def _about_to_finish(self, pb):
        n = self.next
        if n and not self.queued:
            self.queued = n
            pb.set_property("uri", n.uri)

    # ---- its messages, on the loop
    def _message(self, _bus, m):
        T = self.Gst.MessageType
        if m.type == T.STREAM_START:
            if not self.started:
                self.started = True
            elif self.queued:                           # the next track has reached the speakers
                was, self.queued = self.queued, None
                if self.next is was:
                    self.item, self.next = was, None
                    self.changed()
                elif self.next:                         # changed at the last moment
                    self._skip()
                else:
                    self._stop()
        elif m.type == T.STATE_CHANGED and m.src == self.pb:
            if m.parse_state_changed()[1] == self.Gst.State.PLAYING and self.wanted:
                self._to("PLAYING")
        elif m.type == T.DURATION_CHANGED:
            self.changed()
        elif m.type == T.BUFFERING:
            self._buffering(m.parse_buffering())
        elif m.type == T.EOS:
            if self.next:
                self._skip()
            else:
                log("finished")
                self._stop()
        elif m.type == T.ERROR:
            e, _ = m.parse_error()
            log(f"cannot play: {re.sub(r'https?://[^ ]+', '(address)', e.message)[:200]}")
            self._halt()
            self.status = "ERROR_OCCURRED"
            self._to("STOPPED")
            self.changed()

    def _buffering(self, percent):
        """The network is slower than the music: wait for it, or what comes late would be played in a rush."""
        if not self.wanted:
            return
        if percent < 1 and self.state == "PLAYING" and not self.waiting:
            self.waiting = True
            self.pb.set_state(self.Gst.State.PAUSED)
        elif percent >= 100 and self.waiting:
            self.waiting = False
            self.pb.set_state(self.Gst.State.PLAYING)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--node", required=True)
    ap.add_argument("--desc", default="DLNA player")
    ap.add_argument("--block", required=True)
    ap.add_argument("--room", required=True)
    ap.add_argument("--port", type=int, default=10730)
    a = ap.parse_args()

    def _term(_signum, _frame):
        raise KeyboardInterrupt                         # so the tunnel is stopped here, not left holding the node's name

    signal.signal(signal.SIGTERM, _term)
    pw = ssdp = None
    try:
        from ..config import Node
        me = Node()
        fifo = make_fifo(f"/tmp/owl-dlna-{a.block}.fifo")
        pw = tunnel(a.node, a.desc, a.block, fifo, "source")
        out = Fifo(os.open(fifo, os.O_RDWR | os.O_NONBLOCK))                # O_RDWR: opens whether or not the tunnel has it open yet
        player = Player(out)
        renderer = dlna.Renderer(player, a.room, me.ip, a.port, f"{me.name}/{a.block}")
        player.changed = renderer.changed
        web = dlna.HTTP(renderer)
        threading.Thread(target=web.serve_forever, daemon=True).start()
        ssdp = dlna.SSDP(renderer)
        ssdp.start()
        log(f"{a.room!r} ({a.node}) at {me.ip}:{a.port}")
        threading.Thread(target=player.loop.run, daemon=True).start()
        while pw.poll() is None:
            out.feed()
            time.sleep(0.01)
        log("the pipe-tunnel process exited")
        return 1
    except KeyboardInterrupt:
        return 0
    except (OSError, socket.error, ImportError, ValueError) as e:
        log(f"failed: {e}")
        return 1
    finally:
        signal.signal(signal.SIGTERM, signal.SIG_IGN)
        if ssdp is not None:
            ssdp.close()                                # says goodbye, so the apps drop the room
        if pw is not None:
            pw.terminate()
            try:
                pw.wait(3)
            except Exception:  # noqa: BLE001 - subprocess.TimeoutExpired
                pw.kill()


if __name__ == "__main__":
    raise SystemExit(main())
