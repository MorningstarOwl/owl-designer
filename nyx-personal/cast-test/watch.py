#!/usr/bin/env python3
"""Follow the casting test on the phone named in $ANDROID_SERIAL and say, per app, what could be captured.

    ANDROID_SERIAL=... nyx-personal/cast-test/watch.py OUT.jsonl      (Ctrl+C or the end of a test prints the table)

The phone app measures; this adds which of the apps below was playing and on screen. Any other app is noted as "other".
"""
import collections, json, os, re, signal, subprocess, sys, threading, time

ADB = os.path.expanduser("~/Android/Sdk/platform-tools/adb")
APPS = {"com.google.android.apps.youtube.music": "YouTube Music", "com.google.android.youtube": "YouTube",
        "com.spotify.music": "Spotify", "com.android.chrome": "Chrome", "com.netflix.mediaclient": "Netflix",
        "com.sec.android.gallery3d": "Gallery", "com.google.android.apps.photos": "Photos", "org.jellyfin.mobile": "Jellyfin", "app.symfonik.music.player": "Symfonium",
        "com.disney.disneyplus": "Disney+", "com.amazon.avod.thirdpartyclient": "Prime Video", "com.audible.application": "Audible",
        "house.owl.nyx.casttest": "the test app"}
serial = os.environ.get("ANDROID_SERIAL") or sys.exit("set ANDROID_SERIAL to the S25 Edge")
now = {"playing": None, "front": None}


def shell(cmd):
    return subprocess.run([ADB, "-s", serial, "shell", cmd], capture_output=True, text=True, timeout=10).stdout


def look():
    while True:
        try:
            s = shell("dumpsys media_session")
            playing = [p for p, body in re.findall(r"\n\s+package=(\S+)(.*?)(?=\n\s+package=|\Z)", s, re.S)
                       if re.search(r"state=PLAYING|state=3\b", body)]
            now["playing"] = APPS.get(playing[0], "other") if playing else None
            m = re.search(r"ResumedActivity.*? (\S+)/", shell("dumpsys activity activities | grep -m1 ResumedActivity"))
            now["front"] = APPS.get(m[1], "other") if m else None
        except Exception as e:  # noqa: BLE001 - a missed look is only a gap
            print("look:", e, file=sys.stderr)
        time.sleep(1)


def table(rows):
    groups = collections.defaultdict(list)
    for r in rows:
        if "db" in r:
            groups[(r["playing"] or f"nothing ({r['front']} on screen)", r["locked"])].append(r)
    print(f"\n{'playing':34}{'locked':8}{'s':>4}{'heard s':>9}{'median dB':>11}{'brightness':>12}{'detail':>8}")
    for (app, lock), g in groups.items():
        db, mid = sorted(r["db"] for r in g), len(g) // 2
        pick = lambda k: sorted(r[k] for r in g)[mid]  # noqa: E731
        print(f"{app:34}{str(lock):8}{len(g):4}{sum(r['nonzero'] > 0 for r in g):9}{db[mid]:11.1f}{pick('mean'):12.1f}{pick('spread'):8.1f}")
    for r in rows:
        if "event" in r:
            print(time.strftime("%H:%M:%S", time.localtime(r["t"] / 1000)), r["event"])


def main():
    signal.signal(signal.SIGTERM, lambda *_: (_ for _ in ()).throw(KeyboardInterrupt()))
    threading.Thread(target=look, daemon=True).start()
    p = subprocess.Popen([ADB, "-s", serial, "logcat", "-T", "1", "-v", "raw", "-s", "CastTest:I"], stdout=subprocess.PIPE, text=True)
    rows = []
    with open(sys.argv[1], "a") as out:
        try:
            for l in p.stdout:
                if l.startswith("{"):
                    rows.append(json.loads(l) | now)
                    out.write(json.dumps(rows[-1]) + "\n")
                    out.flush()
        except KeyboardInterrupt:
            pass
        finally:
            p.terminate()
    table(rows)


if __name__ == "__main__":
    main()
