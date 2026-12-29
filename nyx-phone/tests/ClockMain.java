import house.owl.nyx.face.ClockMode;
import house.owl.nyx.face.ClockMode.Show;

/** Desk tests for alarm clock mode's state (no Android runtime needed). */
public final class ClockMain {
    private static int checks, failed;

    private static void ok(boolean v, String what) {
        checks++;
        if (!v) {
            failed++;
            System.out.println("FAILED " + what);
        }
    }

    public static void main(String[] args) {
        looks();
        ClockMode c = new ClockMode();
        c.rotate(true);
        ok(c.show() == Show.OFF, "off to begin with");
        c.tap(0);
        ok(c.show() == Show.OFF, "a tap does nothing while it's off");
        c.turn(true);
        ok(c.show() == Show.FULL, "on: the full clock");

        c.tap(1000);
        ok(c.show() == Show.SPLIT, "a tap splits it");
        c.tap(2000);
        ok(c.show() == Show.FULL, "a tap on the clock closes the menu");

        c.tap(10_000);
        ok(!c.tick(39_999, "menu", false) && c.show() == Show.SPLIT, "the menu waits 30 s");
        ok(c.tick(40_000, "menu", false) && c.show() == Show.FULL, "then goes");
        ok(!c.tick(41_000, "menu", false), "and says so once");

        c.tap(100_000);
        c.touch(120_000);
        ok(!c.tick(149_000, "menu", false), "a touch keeps it");
        ok(!c.tick(150_000, "clock", false), "alarm pages wait longer");
        ok(c.tick(165_000, "clock", false), "but not for ever");

        c.tap(200_000);
        ok(!c.tick(499_000, "music", false), "music stays five minutes");
        ok(c.tick(500_000, "music", false), "then goes");

        c.tap(600_000);
        ok(!c.tick(900_000, "clock", true), "held open by a picker");
        ok(!c.tick(944_000, "clock", false), "the wait starts when it's let go");
        ok(c.tick(945_000, "clock", false), "then it goes");

        c.tap(1_000_000);
        c.rotate(false);
        ok(c.show() == Show.OFF && c.on(), "upright: not shown, still chosen");
        c.tap(1_000_100);
        c.rotate(true);
        ok(c.show() == Show.FULL, "turned back: the full clock");
        c.tap(1_100_000);
        c.turn(false);
        ok(c.show() == Show.OFF && !c.on(), "Nyx is back");
        c.turn(true);
        ok(c.show() == Show.FULL, "and it never starts split");

        float maxStep = 0, maxX = 0, maxY = 0;
        java.util.Set<String> places = new java.util.HashSet<>();
        for (long m = 29_000_000; m < 29_000_000 + 480; m++) {             // eight hours
            float[] a = ClockMode.shift(m), b = ClockMode.shift(m + 1);
            maxStep = Math.max(maxStep, (float) Math.hypot(a[0] - b[0], a[1] - b[1]));
            maxX = Math.max(maxX, Math.abs(a[0]));
            maxY = Math.max(maxY, Math.abs(a[1]));
            places.add(Math.round(a[0]) + "," + Math.round(a[1]));
        }
        ok(maxX <= 20 && maxY <= 12 && maxX > 18 && maxY > 11, "the shift uses its room and no more");
        ok(maxStep < 3, "a step nobody notices: " + maxStep);
        ok(places.size() > 250, "many places in a night: " + places.size());
        schedule();
        alarms();
        spoken();
        System.out.println("clock: " + (checks - failed) + " of " + checks + " checks passed");
        if (failed > 0) System.exit(1);
    }

    private static final java.time.ZoneId DENVER = java.time.ZoneId.of("America/Denver");

    private static long at(String local) {
        return java.time.LocalDateTime.parse(local).atZone(DENVER).toInstant().toEpochMilli();
    }

    private static void schedule() {
        house.owl.nyx.face.ClockSchedule s = new house.owl.nyx.face.ClockSchedule();
        ok(s.due(at("2026-12-23T23:00"), DENVER) == null, "off to begin with");
        s.on = true;                                                       // 22:00 to 07:00
        s.changed(at("2026-12-23T21:00"));
        ok(s.due(at("2026-12-23T21:59"), DENVER) == null, "not before its time");
        ok(Boolean.TRUE.equals(s.due(at("2026-12-23T22:00"), DENVER)), "the clock at ten");
        ok(Boolean.TRUE.equals(s.due(at("2026-12-24T01:00"), DENVER)), "still due if nobody could see to it");
        s.changed(at("2026-12-23T22:00"));
        ok(s.due(at("2026-12-23T22:01"), DENVER) == null, "once: bringing Nyx back at 22:01 stands");
        ok(Boolean.FALSE.equals(s.due(at("2026-12-24T07:00"), DENVER)), "Nyx at seven");
        ok(Boolean.TRUE.equals(s.due(at("2026-12-26T23:00"), DENVER)), "after days away only the latest counts");
        s.changed(at("2026-12-23T22:30"));
        ok(s.due(at("2026-12-23T23:00"), DENVER) == null, "set up after its time: not until tomorrow");
        ok(s.next(true, at("2026-12-23T23:00"), DENVER) == at("2026-12-24T22:00"), "tomorrow it is");
        s.to = house.owl.nyx.face.ClockSchedule.NEVER;
        ok(s.due(at("2026-12-24T12:00"), DENVER) == null, "never: the clock stays");
        ok(Boolean.TRUE.equals(s.due(at("2026-12-24T22:00"), DENVER)), "and comes on again the next night");
        s.from = 13 * 60;
        s.to = 15 * 60;                                                    // a nap: the same day
        s.changed(at("2026-12-24T12:00"));
        ok(Boolean.TRUE.equals(s.due(at("2026-12-24T13:30"), DENVER)), "hours within one day");
        ok(Boolean.FALSE.equals(s.due(at("2026-12-24T15:00"), DENVER)), "and back");
        s.to = 13 * 60;
        ok(s.due(at("2026-12-24T14:00"), DENVER) == null, "the same time twice does nothing");
        s.from = 2 * 60 + 30;                                              // 02:30 doesn't exist on 2027-03-14
        s.to = 7 * 60;
        s.changed(at("2027-03-13T12:00"));
        ok(Boolean.TRUE.equals(s.due(at("2027-03-14T04:00"), DENVER)), "a night the clocks change");
    }

    private static void alarms() {
        // Wed 2026-12-23
        next("2026-12-23T06:00", 6 * 60 + 30, 0, "2026-12-23T06:30", "once, later today");
        next("2026-12-23T06:30", 6 * 60 + 30, 0, "2026-12-24T06:30", "once, exactly now is tomorrow");
        next("2026-12-24T07:00", 6 * 60 + 30, 31, "2026-12-25T06:30", "weekdays, Thursday to Friday");
        next("2026-12-25T07:00", 6 * 60 + 30, 31, "2026-12-28T06:30", "weekdays skip the weekend");
        next("2026-12-23T07:00", 9 * 60, 96, "2026-12-26T09:00", "weekends");
        next("2026-12-23T07:00", 6 * 60, 4, "2026-12-30T06:00", "one day a week, just missed");
        next("2026-12-31T23:59", 0, 127, "2027-01-01T00:00", "midnight, across the year");
        next("2027-03-13T07:00", 6 * 60 + 30, 127, "2027-03-14T06:30", "same wall time when the clocks go forward");
        next("2027-11-06T07:00", 6 * 60 + 30, 127, "2027-11-07T06:30", "and back");
        next("2027-03-13T07:00", 2 * 60 + 30, 127, "2027-03-14T03:30", "a time that night skips rings an hour on");
        ok(house.owl.nyx.brain.AlarmTimes.minute(at("2026-12-24T06:30"), DENVER) == 390, "an old alarm's time of day");
        ok(house.owl.nyx.brain.AlarmTimes.name(31).equals("Weekdays"), "name");
        ok(house.owl.nyx.brain.AlarmTimes.name(5).equals("Mon, Wed"), "names");
        word("Stop.", "STOP"); word("Hey Nyx, turn it off", "STOP"); word("okay stop the alarm please", "STOP");
        word("turn off the alarm", "STOP"); word("I'm up!", "UP"); word("Okay, okay, I'm awake now", "UP");
        word("snooze", "SNOOZE"); word("Snooze the alarm", "SNOOZE"); word("five more minutes", "SNOOZE");
        word("just ten more minutes please", "SNOOZE"); word("not yet", "SNOOZE");
        overRing("Stop.", "STOP"); overRing("Hey Nyx, stop.", "STOP"); overRing("Hey, Nix. Stop!", "STOP"); overRing("Top.", "STOP");
        overRing("Nyx stop the timer", "STOP"); overRing("X, turn it off.", "STOP"); overRing("Hey Nicks, I'm up.", "UP");
        overRing("Hey Nyx, snooze for twenty minutes.", "SNOOZE"); overRing("Hey Nyx.", null); overRing("", null);
        overRing("Hey Nyx, turn off the lights", null); overRing("We should stop at the store", null);
        for (String g : new String[]{"Duff thee alone.", "Sears.", "Be alarmed.", "Lawn,"}) ok(house.owl.nyx.brain.AlarmTimes.garbled(g), "garbled: " + g);
        for (String g : new String[]{"Stop.", "What time is it?", "Hey Nyx, play music", "Turn off the lights", "So the 30 second timer", "Clock mode", "I'm up"})
            ok(!house.owl.nyx.brain.AlarmTimes.garbled(g), "not garbled: " + g);
        overRing("Mix stop.", "STOP"); overRing("Mix the batter", null);
        overRing("What time is it?", null); overRing("Next stop.", "STOP");
        word("turn off the lights", null); word("stop the music", null); word("I'm up for pizza", null);
        word("what's the weather", null); word("turn off all my alarms", null); word("wake me at seven", null);
    }

    /** What's said about alarms, on Wed 2026-12-23 at 21:00, and clock mode by voice. */
    private static void spoken() {
        said("wake me every weekday at 6:30", "set 06:30 days=31 repeat");
        said("Wake me up at six thirty every weekday.", "set 06:30 days=31 repeat");
        said("Wake me every week-day at six-thirty.", "set 06:30 days=31 repeat");
        said("Wake me at six-forty-five on week-ends.", "set 06:45 days=96 repeat");
        said("Wake me at six-oh-five tomorrow", "set 06:05 days=8 once");
        said("Wake me at six oh five tomorrow", "set 06:05 days=8 once");
        said("It's cancelled to-morrow's alarm.", "cancel days=8 once");
        said("set an alarm for 6:30 on weekdays", "set 06:30 days=31 repeat");
        said("set an alarm for 6:30 a.m. Monday through Friday", "set 06:30 days=31 repeat");
        said("set an alarm Monday to Friday at quarter past seven", "set 07:15 days=31 repeat");
        said("wake me at 7 on Mondays and Wednesdays", "set 07:00 days=5 repeat");
        said("wake me Monday, Wednesday and Friday at 7", "set 07:00 days=21 repeat");
        said("wake me at nine on weekends", "set 09:00 days=96 repeat");
        said("set a daily alarm for 8", "set 08:00 days=127 repeat");
        said("wake me every day at noon", "set 12:00 days=127 repeat");
        said("set an alarm for ten every night", "set 22:00 days=127 repeat");
        said("set an alarm for 10 pm every Sunday", "set 22:00 days=64 repeat");
        said("wake me every day except Sunday at 7", "set 07:00 days=63 repeat");
        said("wake me at 7 every weekday but Friday", "set 07:00 days=15 repeat");
        said("wake me Friday through Monday at 8", "set 08:00 days=113 repeat");
        said("schedule an alarm for 6:30 every weekday", "set 06:30 days=31 repeat");
        said("wake me on Friday at 7", "set 07:00 days=16");
        said("set an alarm for 7 on Saturday", "set 07:00 days=32");
        said("set an alarm for 2 on Saturday", "set 14:00 days=32");
        said("wake me tomorrow at 7", "set 07:00 days=8 once");
        said("set an alarm for 7 pm tomorrow", "set 19:00 days=8 once");
        said("wake me the day after tomorrow at 7", "set 07:00 days=16 once");
        said("wake me this weekend at 9", "set 09:00 days=96 once");
        said("wake me at seven thirty", "set 07:30");
        said("wake me at 11 tonight", "set 23:00");
        said("wake me in twenty minutes", "set seconds=1200");
        said("set an alarm for half an hour", "set seconds=1800");
        said("wake me every weekday", "need_time");
        said("set an alarm", "need_time");
        said("wake me every other day at 7", "cant");
        said("wake me on January 5th at 7", "cant");
        said("what alarms do I have", "list");
        said("when is my alarm set for", "list");
        said("do I have an alarm tomorrow", "list days=8 once");
        said("did I set an alarm for Friday", "list days=16");
        said("cancel my alarm", "cancel");
        said("turn my alarm off", "cancel");
        said("cancel all my alarms", "cancel");
        said("cancel the 6:30 alarm", "cancel 06:30");
        said("cancel tomorrow's alarm", "cancel days=8 once");
        said("It's cancel to-morrow's alarm.", "cancel days=8 once");
        said("don't wake me tomorrow", "cancel days=8 once");
        said("skip my alarm on Friday", "cancel days=16");
        said("turn off my weekday alarm", "cancel days=31 repeat");
        said("cancel my 7 am alarm on Friday", "cancel 07:00 days=16");
        said("turn my 6:30 alarm back on", "on 06:30");
        said("turn my weekday alarm back on", "on days=31 repeat");
        said("change my alarm to 7", "change 07:00 either");
        said("move my 6:30 alarm to 7:15", "change 07:15 from=06:30 either");
        said("change my weekday alarm to 7 am", "change 07:00 from_days=31");
        said("change my 6:30 alarm to weekends", "change from=06:30 days=96 repeat");
        said("make an alarm for 7", "set 07:00", "2026-12-23T03:00");
        said("wake me tomorrow at 7", "set 07:00", "2026-12-24T00:30");          // past midnight: this morning
        said("cancel tomorrow's alarm", "cancel days=8 once", "2026-12-24T00:30");
        rule("Wake me at 7 on weekdays and 9 on weekends.", 2);
        rule("Set an alarm for 7 and one for 8", 2);
        rule("Turn off the kitchen lights and wake me every weekday at 6:30", 2);
        for (String s : new String[]{"Clock mode", "Hey Nyx, clock mode.", "Go to clock mode", "Switch to alarm clock mode", "Show the clock",
                "Turn on clock mode", "Turn the clock on", "Alarm clock mode please", "Can you show me the clock?", "Turn into a clock",
                "Go back to clock mode", "Be my alarm clock", "Pluck mode.", "Pluck mood", "Fluke mode", "Pluck mowed.", "Switch to Pluck Mode.", "S clock mode.", "It's clock mode", "Okay, clock"}) screen(s, "true");
        for (String s : new String[]{"Show Nyx", "Hey Nyx, show Nyx", "Show nicks.", "Chonix", "Show nakes", "Show necks", "Show next.", "Show Nick's.", "It's shownicks.", "Turn off clock mode", "Exit clock mode", "Turn off the clock",
                "Turn the clock off", "Turn off alarm clock mode", "Come back", "Show yourself", "Show me your face", "Back to Nyx",
                "Bring back Nyx", "Bring Nyx back", "Let me see you", "Nyx mode"}) screen(s, "false");
        for (String s : new String[]{"Turn off the alarm clock", "What time is it?", "Set the clock for seven", "Clock out at five",
                "Come back later", "Show next week's weather", "Pluck the chicken", "Show news", "Show me the weather", "What o'clock is it", "Wake me at 7 o'clock", "Show me your outfit"}) screen(s, null);
        for (String s : new String[]{"Good night", "Good night, Nyx.", "Goodnight Nyx!", "Hey Nyx, good night", "Okay, good night", "S good night.", "Good night, Nick's.", "Good night, next.",
                "Good night, I love you", "Thanks, good night", "I'm going to bed, good night", "Night night", "Good night and turn off the lights"})
            ok(house.owl.nyx.brain.Rules.goodNight(s), "\"" + s + "\" is good night");
        for (String s : new String[]{"I had a good night", "I want a good night's sleep", "Good night's sleep tips", "Good night moon",
                "Say good night in French", "Was it a good night?", "Good morning"})
            ok(!house.owl.nyx.brain.Rules.goodNight(s), "\"" + s + "\" isn't good night");
        word("snooze for twenty minutes", "SNOOZE"); word("snooze it for another ten minutes please", "SNOOZE");
        word("snooze half an hour", "SNOOZE"); word("what does snooze mean", null); word("It's news for twenty minutes.", "SNOOZE"); word("is there any news", null);
        java.util.List<String> skip = java.util.Arrays.asList("2026-12-24", "2026-12-25");
        ok(house.owl.nyx.brain.AlarmTimes.next(390, 31, at("2026-12-23T21:00"), DENVER, skip) == at("2026-12-28T06:30"), "skips two days, and the weekend");
        ok(house.owl.nyx.brain.AlarmTimes.spoken(21).equals("every Monday, Wednesday and Friday"), "days as said");
        ok(house.owl.nyx.brain.AlarmTimes.spoken(16).equals("every Friday"), "a day as said");
        ok(house.owl.nyx.brain.AlarmTimes.spoken(63).equals("every day except Sunday"), "six days as said");
    }

    private static void said(String s, String want) {
        said(s, want, "2026-12-23T21:00");
    }

    private static void said(String s, String want, String now) {
        String t = house.owl.nyx.brain.Rules.clean(s).replaceFirst("^schedule", "set");
        house.owl.nyx.brain.Move m = house.owl.nyx.brain.AlarmWords.move(t, java.time.LocalDateTime.parse(now));
        StringBuilder b = new StringBuilder(m.str("action"));
        for (java.util.Map.Entry<String, Object> e : m.args.entrySet()) {
            String k = e.getKey();
            Object v = e.getValue();
            if (k.equals("action") || v == null || Boolean.FALSE.equals(v)) continue;
            if (k.equals("time")) b.insert(m.str("action").length(), " " + v);
            else b.append(' ').append(k).append(Boolean.TRUE.equals(v) ? "" : "=" + v);
        }
        ok(b.toString().equals(want), "\"" + s + "\" is " + want + ", got " + b);
    }

    private static void rule(String s, int alarms) {
        java.util.List<house.owl.nyx.brain.Move> ms = house.owl.nyx.brain.Rules.parse(s);
        ok(ms.size() == alarms, "\"" + s + "\" is " + alarms + " moves, got " + ms);
    }

    private static void screen(String s, String want) {
        java.util.List<house.owl.nyx.brain.Move> ms = house.owl.nyx.brain.Rules.parse(s);
        String got = ms.size() == 1 && ms.get(0).tool.equals("clock_mode") ? String.valueOf(ms.get(0).args.get("on")) : null;
        ok(java.util.Objects.equals(got, want), "\"" + s + "\" clock mode " + want + ", got " + ms);
    }

    /** Which look is asked for, or null: nothing about her looks. */
    private static void wear(String s, String want) {
        java.util.List<house.owl.nyx.brain.Move> ms = house.owl.nyx.brain.Rules.parse(s);
        String got = ms.size() == 1 && ms.get(0).tool.equals("wear") ? ms.get(0).str("look") : null;
        ok(java.util.Objects.equals(got, want), "\"" + s + "\" look " + want + ", got " + ms);
    }

    private static void looks() {
        for (String s : new String[]{"Switch to your gothic look", "Go goth.", "Show me goth Nyx", "Wear your black outfit", "Can you change to your goth look?"})
            wear(s, "goth");
        wear("Switch to goth mode", "goth");
        wear("Switch back to your colorful look", "nyx");
        wear("Go back to your normal look please", "nyx");
        wear("Change your look", "other");
        wear("Wear something else", "other");
        for (String s : new String[]{"Look at this", "How do I look?", "Turn the lights pink", "Show me the black dress", "Turn on dark mode", "Go to normal mode", "What's gothic architecture?", "Turn it to black"}) wear(s, null);
    }

    private static void next(String now, int minute, int days, String want, String what) {
        ok(house.owl.nyx.brain.AlarmTimes.next(minute, days, at(now), DENVER) == at(want), what);
    }

    /** Said over the music when her name was only half heard: a word for the alarm or timer, or nothing at all. */
    private static void overRing(String said, String want) {
        house.owl.nyx.brain.AlarmTimes.Word w = house.owl.nyx.brain.AlarmTimes.overRing(said);
        ok(want == null ? w == null : w != null && w.name().equals(want), "over the ringing \"" + said + "\" is " + want + ", got " + w);
    }

    private static void word(String said, String want) {
        house.owl.nyx.brain.AlarmTimes.Word w = house.owl.nyx.brain.AlarmTimes.word(house.owl.nyx.brain.Rules.clean(said));
        ok(want == null ? w == null : w != null && w.name().equals(want), "\"" + said + "\" is " + want + ", got " + w);
    }
}
