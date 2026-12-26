#!/usr/bin/env python3
"""Run the casting test on the phone named in $ANDROID_SERIAL. The person taps Round 1 and Round 2 and allows each capture;
this plays the apps, turns the screen off and prints what was captured.

    ANDROID_SERIAL=... nyx-personal/cast-test/drive.py OUT.jsonl            both rounds
    ANDROID_SERIAL=... nyx-personal/cast-test/drive.py OUT.jsonl library    only Round 2: Jellyfin, Symfonium, then Symfonium locked

Nothing is opened before a round is allowed on the phone. The media volume is turned down for the test and put back after.
"""
import functools, http.server, json, os, queue, re, subprocess, sys, threading, time

import watch

HERE = os.path.dirname(os.path.abspath(__file__))
PORT = 8791
PAGE = f"http://localhost:{PORT}/page.html"
rows, events, step, volume = [], queue.Queue(), {"step": "waiting"}, None


def sh(cmd):
    return watch.shell(cmd)


def follow(out):
    p = subprocess.Popen([watch.ADB, "-s", watch.serial, "logcat", "-T", "1", "-v", "raw", "-s", "CastTest:I"], stdout=subprocess.PIPE, text=True)
    for l in p.stdout:
        if l.startswith("{"):
            r = json.loads(l) | watch.now | step
            rows.append(r)
            out.write(json.dumps(r) + "\n")
            out.flush()
            if "event" in r:
                events.put(r["event"])


def wait_for(text, limit):
    end = time.time() + limit
    while time.time() < end:
        try:
            if text in events.get(timeout=max(0.1, end - time.time())):
                return
        except queue.Empty:
            break
    raise SystemExit(f"nobody tapped in {limit // 60} minutes ({text})")


def play(name, seconds, *cmds):
    step["step"] = "-"
    for c in cmds:
        c() if callable(c) else sh(c)
    time.sleep(4)                                       # the app loads
    step["step"] = name
    time.sleep(seconds)
    step["step"] = "-"
    sh("cmd media_session dispatch pause")
    time.sleep(1)


def view(url, pkg):
    return f"am start -a android.intent.action.VIEW -d '{url}' -p {pkg}"


def tap_middle():
    time.sleep(4)
    w, h = map(int, re.search(r"(\d+)x(\d+)\s*$", sh("wm size").strip()).groups())
    sh(f"input tap {w // 2} {h // 2}")


def spotify():
    sh("monkey -p com.spotify.music -c android.intent.category.LAUNCHER 1")
    time.sleep(5)
    sh("cmd media_session dispatch play")


def start(pkg, x, y):
    """Open an app and tap the play button at x, y of its home screen (placed for the S25 Edge, 1080 x 2340)."""
    sh(f"monkey -p {pkg} -c android.intent.category.LAUNCHER 1")
    time.sleep(4)
    sh(f"input tap {x} {y}")
    for _ in range(20):
        if watch.now["playing"] == watch.APPS[pkg]:
            return
        time.sleep(0.5)
    print(watch.APPS[pkg], "did not start playing", flush=True)


def library():
    wait_for("start picture=false", 50 * 60)
    time.sleep(4)                                       # the app's own tone
    quiet()
    play("Jellyfin", 8, lambda: start("org.jellyfin.mobile", 700, 1364))        # first of Continue Watching
    sh("input keyevent KEYCODE_BACK")
    start("app.symfonik.music.player", 106, 893)        # first of Recently added albums
    dark("Symfonium", 35)
    sh("cmd media_session dispatch pause")


def quiet():
    global volume
    volume = re.search(r"volume is (\d+)", sh("cmd media_session volume --stream 3 --get"))[1]
    sh("cmd media_session volume --stream 3 --set 2")


def dark(name, seconds):
    step["step"] = f"{name}, before the lock"
    time.sleep(6)
    step["step"] = f"{name}, screen off"
    sh("input keyevent KEYCODE_SLEEP")
    time.sleep(seconds)
    step["step"] = "-"


def table():
    groups = {}
    for r in rows:
        if "db" in r and r["step"] not in ("-", "waiting"):
            groups.setdefault((r["step"], r["locked"]), []).append(r)
    print(f"{'step':32}{'locked':8}{'s':>4}{'heard s':>9}{'median dB':>11}{'brightness':>12}{'detail':>8}  playing")
    for (name, lock), g in groups.items():
        mid = len(g) // 2
        pick = lambda k: sorted(x[k] for x in g)[mid]  # noqa: E731
        print(f"{name:32}{str(lock):8}{len(g):4}{sum(x['nonzero'] > 0 for x in g):9}{pick('db'):11.1f}{pick('mean'):12.1f}{pick('spread'):8.1f}"
              f"  {', '.join(sorted({str(x['playing']) for x in g}))}")
    for r in rows:
        if "event" in r:
            print(time.strftime("%H:%M:%S", time.localtime(r["t"] / 1000)), r["event"], f"[{r['step']}]")


def main():
    handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=HERE)
    handler.log_message = lambda *a: None
    web = http.server.ThreadingHTTPServer(("127.0.0.1", PORT), handler)
    threading.Thread(target=web.serve_forever, daemon=True).start()
    subprocess.run([watch.ADB, "-s", watch.serial, "reverse", f"tcp:{PORT}", f"tcp:{PORT}"], check=True, stdout=subprocess.DEVNULL)
    out = open(sys.argv[1], "a")
    threading.Thread(target=watch.look, daemon=True).start()
    threading.Thread(target=follow, args=(out,), daemon=True).start()
    try:
        if sys.argv[2:] == ["library"]:
            return library()
        wait_for("start picture=true", 50 * 60)
        time.sleep(5)                                   # the app's own tone
        quiet()
        play("YouTube Music", 15, view("https://music.youtube.com/watch?v=dQw4w9WgXcQ", "com.google.android.apps.youtube.music"))
        play("YouTube", 15, view("https://www.youtube.com/watch?v=aqz-KE-bpKQ", "com.google.android.youtube"))
        play("Chrome", 6, view(PAGE, "com.android.chrome"), tap_middle)
        play("Spotify", 12, spotify)
        sh("cmd media_session dispatch play")
        dark("sound + picture", 25)
        sh("cmd media_session dispatch pause")
        sh("am force-stop house.owl.nyx.casttest")      # whatever the lock did, round 2 starts clean
        sh("am start -n house.owl.nyx.casttest/.MainActivity")
        print("round 1 done", flush=True)
        wait_for("start picture=false", 50 * 60)
        time.sleep(5)
        spotify()
        dark("sound only", 45)
        sh("cmd media_session dispatch pause")
    finally:
        if volume:
            sh(f"cmd media_session volume --stream 3 --set {volume}")
        if volume:
            sh("am force-stop house.owl.nyx.casttest")
        subprocess.run([watch.ADB, "-s", watch.serial, "reverse", "--remove", f"tcp:{PORT}"])
        table()


main()
