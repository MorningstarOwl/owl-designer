#!/usr/bin/env python3
"""The phone's half of casting (CastWire) against the node's half (owl-node's cast_audio and screen/phone.py), on the computer. No phone, no
PipeWire, no mpv."""
import array, glob, importlib.util, os, secrets, socket, subprocess, sys, tempfile, threading

APP = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
sys.path.insert(0, os.path.join(APP, "..", "..", "owl-node"))
from owlnode.dsp import cast_audio  # noqa: E402

JDK = os.environ.get("JAVA_HOME") or sorted(glob.glob(os.path.expanduser("~/.local/jdk/jdk-21*")))[0]
key = secrets.token_bytes(32)
r, w = os.pipe()
os.set_blocking(w, False)
srv = socket.create_server(("127.0.0.1", 0))
threading.Thread(target=cast_audio.Server(srv, w, key=lambda: key).serve, daemon=True).start()
spec = importlib.util.spec_from_file_location("phone", os.path.join(APP, "..", "..", "owl-node", "screen", "phone.py"))
phone = importlib.util.module_from_spec(spec)
spec.loader.exec_module(phone)
seen = tempfile.NamedTemporaryFile()
tv = socket.create_server(("127.0.0.1", 0))
tee = lambda ipc: subprocess.Popen(["tee", "-a", seen.name], stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, bufsize=0)  # noqa: E731
threading.Thread(target=phone.Server(tv, "/nonexistent", key=lambda: key, player=tee).serve, daemon=True).start()
with tempfile.TemporaryDirectory() as t:
    subprocess.run([f"{JDK}/bin/javac", "-encoding", "UTF-8", "-sourcepath", f"{APP}/src", "-d", t, f"{APP}/tests/CastExam.java"], check=True)
    bad = subprocess.run([f"{JDK}/bin/java", "-cp", t, "CastExam", str(srv.getsockname()[1]), str(tv.getsockname()[1]), key.hex()], timeout=30).returncode
ramp = [i * 68 - 32768 for i in range(960)]
got = array.array("h", os.read(r, 3840))
whole = list(got[:960]) == ramp and all(abs(2 * a - b) <= 1 for a, b in zip(got[960:], ramp))
print("ok  " if whole else "FAIL", "the sound arrives as it was sent, and half as loud when asked")
shown = open(seen.name, "rb").read() == b"setup" + b"\7" * 500_000 + phone.CLOSE
print("ok  " if shown else "FAIL", "the picture arrives as it was sent, and the late one is left out")
sys.exit(bad or not whole or not shown)
