"""The alarm clock's rules, without a screen, a hub or an alarm that rings:

  python3 -m unittest discover -s tests        (from owl-avatar/, wherever pygame is: parliament has it)
"""
import json, os, sys, tempfile, threading, time, unittest
from http.server import BaseHTTPRequestHandler, HTTPServer

os.environ["SDL_VIDEODRIVER"] = "dummy"
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import pygame

from owl_avatar import alarms, clock_words as words, cron, skin
from owl_avatar.app import clock_lines
from owl_avatar.clock_face import NEVER, ClockMode, Schedule
from owl_avatar.clock_screen import ClockScreen
from owl_avatar.menu import Menu

pygame.init()
quiet = lambda *a: None


def at(h, m=0, day=23):
    return time.mktime((2026, 12, day, h, m, 0, 0, 0, -1))


class Words(unittest.TestCase):
    def test_clock(self):
        for t in ("Clock mode.", " Switch to the clock.", "alarm clock mode", "Show me the clock, please.", "Hey Nyx, clock mode",
                  "Pluck mode.", "Turn on the clock", "Can you go back to clock mode?", "Turn the clock on"):
            self.assertIs(words.clock_mode(t), True, t)
        for t in ("Come back.", "Nyx mode", "Show Nyx", "Turn off the clock.", "Exit clock mode", "Show yourself", "Chonix",
                  "Turn off alarm clock mode", "come back, Nyx"):
            self.assertIs(words.clock_mode(t), False, t)
        for t in ("What time is it?", "Turn off the alarm clock.", "Turn on the lights.", "Set an alarm for 7", "o'clock",
                  "come back in ten minutes", "Show me the weather", "Play Clocks by Coldplay", "stop", ""):
            self.assertIsNone(words.clock_mode(t), t)

    def test_good_night(self):
        for t in ("Good night.", "Goodnight, Nyx.", "Okay, good night", "Turn off the lights, good night."):
            self.assertTrue(words.good_night(t), t)
        for t in ("Run the good night scene", "Good night moon", "Was it a good night?", "Good morning"):
            self.assertFalse(words.good_night(t), t)

    def test_answers(self):
        for want, ts in (("snooze", ("Snooze.", "Snooze for twenty minutes", "Five more minutes", "snooze for half an hour",
                                     "It's news for twenty minutes", "Snews for 20 minutes.", "Not yet", "snooze for twenty-five minutes")),
                         ("stop", ("Stop.", "Turn off the alarm", "Stop the alarm, please", "Shut up", "It's up!", "Top.")),
                         ("up", ("I'm up.", "Okay, I'm awake", "I am up now")),
                         (None, ("Stop the music", "Turn off the lights", "I'm up for a movie", "What's snooze?"))):
            for t in ts:
                self.assertEqual(words.alarm_word(t), want, t)

    def test_minutes(self):
        for t, n in (("snooze for twenty minutes", 20), ("Snooze for 5 minutes.", 5), ("snooze for twenty-five minutes", 25),
                     ("snooze for half an hour", 30), ("snooze for an hour", 60), ("five more minutes", 5), ("snooze", None),
                     ("snooze for thirty five minutes", 35), ("a few more minutes", None), ("snooze for 900 minutes", None)):
            self.assertEqual(words.minutes(t), n, t)


class Days(unittest.TestCase):
    def test_round_trip(self):
        for days in range(1, 128):
            self.assertEqual(cron.parse(cron.schedule(6, 30, days)), (6, 30, days))

    def test_others_write_them_too(self):
        self.assertEqual(cron.parse("30 6 * * 1,2,3,4,5"), (6, 30, cron.WEEKDAYS))
        self.assertEqual(cron.parse("0 9 * * 0,6"), (9, 0, cron.WEEKENDS))
        self.assertEqual(cron.parse("0 9 * * 6-7"), (9, 0, cron.WEEKENDS))
        self.assertEqual(cron.parse("0 9 * * sat,SUN"), (9, 0, cron.WEEKENDS))
        self.assertEqual(cron.parse("5 7 * * MON-FRI"), (7, 5, cron.WEEKDAYS))
        for odd in ("*/15 * * * *", "0 9 1 * *", "0 25 * * *", "0 7 * * 1#2", "", "6:30am"):
            self.assertIsNone(cron.parse(odd), odd)

    def test_once(self):
        self.assertEqual([cron.schedule(*x, 0) for x in ((0, 5), (12, 0), (18, 45))], ["12:05am", "12:00pm", "6:45pm"])


class Automatic(unittest.TestCase):
    def setUp(self):
        self.s = Schedule()
        self.s.on, self.s.handled = True, at(12)

    def test_moments(self):
        s = self.s
        self.assertIsNone(s.due(at(21, 59)))
        self.assertIs(s.due(at(22)), True)
        s.changed(at(22))
        self.assertIsNone(s.due(at(23)))                       # her choice in between stands
        self.assertIs(s.due(at(7, 0, 24)), False)
        self.assertEqual(s.next(at(23)), (at(7, 0, 24), False))

    def test_off_never_and_missed(self):
        s = self.s
        s.to = NEVER
        self.assertIs(s.due(at(9, 0, 24)), True)               # was off at ten: it catches up
        s.changed(at(9, 0, 24))
        self.assertIsNone(s.due(at(21, 0, 24)))
        s.on = False
        self.assertIsNone(s.due(at(23, 0, 24)))

    def test_mode(self):
        with tempfile.TemporaryDirectory() as d:
            path = os.path.join(d, "clock.json")
            f = ClockMode(path=path, log=quiet)
            f.auto(("on",), at(12))
            f.tick(at(22), busy=True)
            self.assertFalse(f.on)                             # it waits for her to finish, or the finger to leave
            f.tick(at(22, 1))
            self.assertTrue(f.on)
            self.assertTrue(ClockMode(path=path, log=quiet).on)      # a restart comes back as the clock
            f.set(False, at(23), "tapped")
            f.tick(at(23, 30))
            self.assertFalse(f.on)
            f.tick(at(7, 1, 24))
            f.tick(at(22, 1, 24))
            self.assertTrue(f.on)
            with open(path, "w") as h:
                h.write("{broken")
            self.assertFalse(ClockMode(path=path, log=quiet).on)

    def test_good_night_waits_for_her_answer(self):
        with tempfile.TemporaryDirectory() as d:
            f = ClockMode(path=os.path.join(d, "c.json"), log=quiet)
            f.night_run = True
            for t, state in ((0, "processing"), (3, "responding"), (8, "responding"), (8.5, "wake")):
                f.tick(at(22) + t, True, state)
                self.assertFalse(f.on, t)
            f.tick(at(22) + 10, True, "wake")
            self.assertTrue(f.on)


class Screen(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.surf = pygame.display.set_mode((480, 640))

    def test_split(self):
        f = ClockMode(path="/nonexistent/x", log=quiet)
        f.on, now = True, at(12)
        f.tick(now)
        f.draw(self.surf, now)
        self.assertIsNone(f.tap((240, 500), now))
        self.assertTrue(f.split)
        f.draw(self.surf, now)
        seen = {f.tap(r.center, now) for r, a in f.hits if a != "face"}
        self.assertEqual(seen, {"alarms", "timers", "music", "stopwatch", "chat", "nyx", "auto"})
        for i, (a, _) in enumerate(f.hits):                    # nothing overlaps, and a finger can hit it
            self.assertTrue(self.surf.get_rect().contains(a) and a.h >= 44, a)
            self.assertFalse(any(a.colliderect(b) for b, _ in f.hits[i + 1:]))
        f.tap((240, 60), now)
        self.assertFalse(f.split)
        f.open_split(now)
        f.tick(now + 31)
        self.assertFalse(f.split)

    def test_time_fits(self):
        f = ClockMode(path="/nonexistent/x", log=quiet)
        for clock24 in (False, True):
            f.clock24 = clock24
            for h in (0, 9, 10, 20, 23):
                f.pic = None
                f.draw(self.surf, at(h, 0))
                ink = pygame.mask.from_threshold(self.surf, (255, 198, 222), (60, 60, 60)).get_bounding_rects()
                self.assertTrue(all(8 < r.left and r.right < 472 for r in ink), (h, ink))

    def test_dims_at_night(self):
        f = ClockMode(path="/nonexistent/x", log=quiet)
        f.tick(at(23), night=True)
        self.assertEqual(f.level, 2)
        f.open_split(at(23))
        f.tick(at(23) + 1, night=True)
        self.assertEqual(f.level, 1)
        f.tick(at(12), night=False)
        self.assertEqual(f.level, 0)

    def test_colours_swap_in_place(self):
        before = tuple(alarms.INK)
        skin.use(True)
        self.assertEqual(tuple(alarms.INK)[:3], skin.CLOCK["INK"])
        skin.use(False)
        self.assertEqual(tuple(alarms.INK), before)

    def test_lines(self):
        alarm = {"at": at(6, 30, 24), "snooze": False}
        self.assertEqual(clock_lines(at(22), alarm, []), ["Wed, Dec 23", "Alarm 6:30 AM"])
        self.assertEqual(clock_lines(at(5), alarm, [])[1], "Alarm 6:30 AM tomorrow")
        self.assertEqual(clock_lines(at(6, 25, 24), dict(alarm, snooze=True), [])[1], "Snoozing until 6:30 AM")

    def test_auto_page_buttons(self):
        f = ClockMode(path="/nonexistent/x", log=quiet)
        f.on = True
        m = Menu(None, None, clock24=False, log=quiet, emotes=lambda: [], face=f)
        now = at(12)
        m.show("auto", now)

        def press(action):
            m.draw(self.surf, now)
            m.tap(next(r for r, a in m.hits if a == ("auto", action)).center, press.t)
            press.t += 1
        press.t = now
        press(("on",))
        press(("start", 15))
        press(("to", -15))
        self.assertEqual((f.schedule.on, f.schedule.start, f.schedule.to), (True, 22 * 60 + 15, 6 * 60 + 45))
        press(("never",))
        self.assertEqual(f.schedule.to, NEVER)
        m.draw(self.surf, now)
        m.tap(next(r for r, a in m.hits if a == ("back",)).center, press.t)
        self.assertTrue(f.split and not m.open)


class House(BaseHTTPRequestHandler):
    """hermes-timers and the hub's alarm block, as much of them as the avatar uses."""
    jobs, playing, calls, n = {}, False, [], 100

    def log_message(self, *a):
        pass

    def _go(self):
        C, body = House, None
        n = int(self.headers.get("Content-Length") or 0)
        if n:
            body = json.loads(self.rfile.read(n))
        C.calls.append((self.command, self.path, body))
        parts = self.path.strip("/").split("/")
        out = {}
        if self.path == "/api/dsp/sounds":
            out = {"playing": {"alarm1": {}} if C.playing else {}}
        elif self.path == "/api/dsp/controls/set":
            C.playing = False
        elif self.command == "GET":
            out = {"jobs": list(C.jobs.values())}
        elif self.command == "POST" and len(parts) == 2:
            C.n += 1
            C.jobs[C.n] = job(C.n, body["schedule"], name=body["name"])
        elif self.command == "DELETE":
            C.jobs.pop(int(parts[2]), None)
        raw = json.dumps(out).encode()
        self.send_response(200)
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)
    do_GET = do_POST = do_PUT = do_DELETE = _go


def job(i, schedule, name="Alarm", on=1, ran=None, result=None, ahead=3600):
    iso = lambda t: time.strftime("%Y-%m-%dT%H:%M:%S", time.localtime(t)) + time.strftime("%z")
    return {"id": i, "name": name, "kind": "cron" if schedule.count(" ") == 4 else "once", "schedule": schedule,
            "action_type": "alarm", "enabled": on, "next_run": iso(time.time() + ahead) if on or ahead > 0 and not ran else None,
            "last_run": iso(ran) if ran else None, "last_result": result}


class Ringing(unittest.TestCase):
    def setUp(self):
        House.jobs, House.playing, House.calls = {}, False, []
        self.server = HTTPServer(("127.0.0.1", 0), House)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()
        where = f"127.0.0.1:{self.server.server_port}"
        self.book = alarms.AlarmBook("http://" + where, where, log=quiet)
        self.ui = ClockScreen(self.book, None)
        self.book.start()

    def tearDown(self):
        self.book.stop()
        self.server.shutdown()
        self.server.server_close()

    def until(self, what, secs=6):
        end = time.time() + secs
        while time.time() < end:
            if what():
                return
            time.sleep(0.05)
        self.fail("it never happened")

    def ring(self, **kw):
        House.jobs[1] = job(1, "6:30am", on=0, ran=time.time(), result="ok: alarm ringing (waiting for button press)", **kw)
        House.playing = True
        self.until(lambda: self.book.ring_job)

    def snoozes(self):
        return [j for j in list(House.jobs.values()) if j["name"].startswith("Snooze") and j["enabled"]]

    def test_tap_snoozes_and_stop_ends(self):
        surf = pygame.Surface((480, 640))
        self.ring()
        self.ui.tick(time.time())
        self.assertTrue(self.ui.snoozable())
        self.ui.draw(surf, time.time())
        self.ui.tap((20, 20), time.time())                     # a stray touch
        self.until(lambda: self.snoozes() and not House.playing)
        self.assertEqual(self.snoozes()[0]["schedule"], "9m")
        self.until(lambda: self.book.next() and self.book.next()["snooze"])
        self.book.snooze(20)                                   # "snooze for twenty minutes"
        self.until(lambda: [j["schedule"] for j in self.snoozes()] == ["20m"])
        time.sleep(3.2)                                        # (just told to stop: a moment of quiet)
        self.ring()
        self.ui.draw(surf, time.time())
        self.ui.tap(next(r for r, a in self.ui.hits if a == "end").center, time.time())
        self.until(lambda: not self.snoozes() and not House.playing)

    def test_unanswered(self):
        self.ring()
        for n in (1, 2, 3):
            now = dict(House.jobs[max(House.jobs)] if n > 1 else House.jobs[1])
            now.update(enabled=0, next_run=None, last_result="FAILED: alarm gave up after 10 min")
            House.jobs[now["id"]] = now
            House.playing = False
            self.until(lambda: [j["name"] for j in self.snoozes()] == [f"Snooze {n}"])
            j = self.snoozes()[0]
            j.update(enabled=0, next_run=None, last_result="ok: alarm ringing", last_run=job(0, "9m", ran=time.time())["last_run"])
            time.sleep(3.2)
            House.playing = True
            self.until(lambda: self.book.ring_job and self.book.ring_job["id"] == j["id"])
        j["last_result"], House.playing = "FAILED: alarm gave up after 10 min", False
        time.sleep(2.5)
        self.assertEqual(self.snoozes(), [])                   # three times is enough

    def test_a_voice_timer_is_not_snoozed(self):
        House.playing = True
        self.until(self.book.snapshot.__self__.ringing_alarm)
        self.ui.timer = "pasta"
        self.ui.tick(time.time())
        self.ui.timer = None                                   # silenced: the engine forgets it first
        self.assertFalse(self.ui.snoozable())

    def test_list(self):
        House.jobs = {1: job(1, "30 6 * * 1-5"), 2: job(2, "9:15am", on=0), 3: job(3, "0 9 * * 6,0", on=0),
                      4: job(4, "8:35am", on=0, ran=1), 5: job(5, "*/15 * * * *")}
        self.until(lambda: len(self.book.snapshot()[0]) == 4)
        a = {x["id"]: x for x in self.book.snapshot()[0]}
        self.assertEqual((a[1]["hour"], a[1]["minute"], a[1]["days"]), (6, 30, cron.WEEKDAYS))
        self.assertTrue(a[5]["odd"])
        self.assertEqual([a[i]["on"] for i in (1, 2, 3, 5)], [True, False, False, True])


if __name__ == "__main__":
    unittest.main()
