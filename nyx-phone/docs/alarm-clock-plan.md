# Alarm clock mode: plan (2026-12-23)

Status: all three phases and the automatic clock are built and on the phone as app 0.8.53 (records at the end).

Clock mode replaces Nyx and her buttons with a full-screen clock: black background, light pink digits. A tap splits
the screen: clock on the left, menu on the right (alarms, timers, Music Assistant). She still hears "Hey Nyx".

![Mockup](alarm-clock-mockup-2.png)

The menu's existing icons go in the coloured circles. The first mockup (`alarm-clock-mockup.png`) still shows the
layout of the ringing screen; its font is out of date.

## Look

- **Digits:** Fredoka, a rounded font (open licence, OFL), on the clock, its small text and the clock-mode menu. The
  runner-up is DynaPuff; all eight that were tried are in `alarm-clock-fonts.png`.
- **Weight:** medium by day, regular at night, so fewer pixels are lit. Each digit gets a fixed-width slot, so the time
  doesn't jump sideways when a narrow 1 comes or goes.
- **Owl:** a line-art owl with a heart on its tummy, on a branch growing in from the bottom right edge
  (`alarm-clock-owl.svg`). Awake by day with an occasional blink; asleep with a small "zz" whenever the clock is dimmed.
  In the split it sits in the corner of the clock half.
- The owl is drawn in the quieter pink, so the time stays the brightest thing. It moves with the pixel shift; the branch
  runs past the screen edge so no gap shows.
- The owl is decoration only: a tap on it is a tap on the clock.

## How it behaves

| | |
|---|---|
| **Getting in** | A Clock bubble on the landscape home page, next to Menu and Chat. Later by voice: "clock mode", "good night". |
| **Full clock** | Time, small AM/PM, and one quiet line: date and next alarm. A running timer or stopwatch joins that line. |
| **Tap anywhere** | Split. It opens straight on the menu: Alarms, Timers, Music, Stopwatch, Chat, Nyx. No Emotes, since she isn't on screen. |
| **Tap the clock half** | Back to the full clock. |
| **Left alone** | Back to the full clock after 30 s; alarm and timer pages 45 s and Music Assistant 5 min, as today. Closing Music Assistant's page doesn't stop the music. |
| **Getting out** | The Nyx bubble, or turn the phone upright. Turned sideways again, the clock returns. |
| **"Hey Nyx"** | The neon edge goes round the whole screen and her words appear under the time. The clock stays. |
| **Restart or crash** | It comes back in the mode it was in, so a restart at 3 AM doesn't light up the room. |

Tap-to-talk is not available in clock mode, because the tap opens the menu. Portrait is unchanged.

## Gaps the idea didn't cover

1. **The menu is nearly white.** Opening today's panel at night would light the bedroom. Clock mode needs a dark
   version of the menu, the alarm, timer and stopwatch pages, and the "New alarm" time picker. Music Assistant's page
   already sits on a dark frame.
2. **Brightness.** Lit room: the phone's normal brightness. Night hours (22:00-07:00) or a dark room: about 2% with
   darker pink digits, and about 12% while the menu is open. Final numbers get picked on the phone in the dark.
3. **Dusk.** The new light-sensor dimming ignores a slow sunset on purpose. At 17:15 today it read 0 lux and still
   called the room "lit". The clock needs its own rule: about 0 lux for a minute means dim.
4. **Burn-in.** Fixed digits are the worst case for this screen. The whole clock moves a few pixels every minute, on a
   path that takes hours to repeat. Black pixels are off.
5. **Heat and power.** Her animation stops drawing in clock mode. Alarms, dimming and listening keep running.

## Alarms need work too

Today an alarm rings once and is deleted, and there is no snooze. For a bedside clock:

- **Repeat:** once, weekdays, weekends, every day, or chosen days, with an on/off switch per alarm.
- **Snooze:** 9 minutes, on a large button, with a smaller Stop beside it.
- **A stray touch snoozes.** Today a tap anywhere stops the alarm for good. For alarms, only the Stop button, "stop"
  or "I'm up" will end it. Timers keep tap-anywhere-to-stop.
- **"Hey Nyx" can't kill an alarm by accident.** Today the wake word alone stops it, so a false wake could cost a
  morning. It will quiet the alarm, and unless you say stop it counts as a snooze.
- **Nobody answers:** it rings for 10 minutes as today, then snoozes itself, up to 3 times.
- **Missed while the app was down:** more than 10 minutes late is dropped today. A repeating alarm must move to its
  next day instead.
- **Voice:** "wake me every weekday at 6:30" currently sets a single alarm without saying so. "Alarm clock mode"
  lists your alarms, and "snooze" goes to the big brain. All three get proper rules.

Snooze and Stop apply wherever an alarm rings, including portrait.

## Build order

Each phase is one app version, installed and checked on the phone before the next.

**Phase 1: the clock (0.8.50).** Full clock, Fredoka digits, the owl, split, dark menu, dimming, pixel shift, remembered mode, ringing card
over the clock.
**Phase 2: real alarms (0.8.51).** Repeat, on/off, snooze, the ringing screen in the mockup.
**Phase 3: voice (0.8.53).** "Clock mode", "show Nyx", "snooze", repeating alarms. "Good night" switches to the clock
and still gets her normal reply.

Until Phase 2 is in, alarms set from the clock are one-time and a tap stops them.

## Code

| File | Change |
|---|---|
| `face/ClockMode.java` (new) | Off / full / split and the timeouts. No Android imports, so it has desk tests like `Posture` and `Ambient`. |
| `face/ClockFace.java` (new) | Draws the clock, pixel shift, caption and neon edge, at full or half width. |
| `face/Owl.java` (new) | The owl as drawn paths: awake, blinking, asleep. No picture files. |
| `app/fonts/` (new) | The Fredoka font and its licence text, packed by `build.sh`. |
| `face/Skin.java` (new) | Light and dark colours. `LandscapePanel` and `AlarmUi` have theirs hard-coded today. |
| `HomeActivity` | Chooses face or clock for the left side, shows or hides the panel, saves the mode, `face clock on\|off\|split\|status` test hook. |
| `FaceView` | A clock flag: keep the tick, skip the drawing. Its status line, night dimming and ringing overlay only report while she is on screen in landscape; clock mode needs them too. |
| `LandscapePanel` | Clock bubble, the clock-mode menu, dark skin. |
| `Ambient` | The 0-lux rule. |
| `brain/Timers` | Repeat days, on/off, snooze, saved in `timers.json`; existing files still load. |
| `AlarmUi`, `RingingOverlay` | Repeat picker, on/off, Snooze and Stop. |
| `Rules`, `Hands`, `lines.json`, `tools.json` | Phase 3 phrases, checked before the general "alarm" rule. |

Two traps: the time picker is a separate window, so the 30 s timeout must pause while it is open; and the 7-tap
corner escape must keep working in both clock layouts.

Kill switch: `files/face.json` `{"clock": false}`. The work starts from `nyx-phone/ambient-dim`, which has the
light-sensor code and is not in main yet.

## Done means

- Desk tests pass: mode changes and timeouts, repeat dates (including a clock change), snooze, old `timers.json`.
- On the phone: screenshots of the full clock, split, every dark page and ringing; rotation both ways in each state.
- An alarm rings on time from the full clock, the split and Music Assistant; snooze rings again 9 minutes later; both
  survive an app restart.
- "Hey Nyx" works from the clock, tested in parrot mode so nothing in the house changes.
- One night on the nightstand: no bright flashes, digits readable from bed, cooler than with the avatar showing.

## Left out for now

Sunrise-style brightening, choosing an alarm sound, a portrait clock and other colours. (Switching to the clock at a set
hour was on this list; it was asked for on 2026-12-23 and is in 0.8.51.)

## Phase 1 record (0.8.50, 2026-12-23)

Built as planned. What differs, or was found on the way:

- With the night hours on and a light in the room the clock uses 10%, not 2%. Both numbers are in `files/face.json`.
- The new-timer picker was broken in landscape since 0.8.42: Back and Start covered its numbers and lower arrows. It has
  a landscape layout now, with - and + beside each number. Portrait is unchanged.
- An alarm page left alone in landscape closed itself but left an empty panel; the panel goes home now.
- `face ambient LUX` takes effect at once instead of at the sensor's next change.

Checked on the phone: the full clock and split in day and dark colours, all the dark pages, listening and captions,
taps, the 30 s timeout, the time picker holding the menu open for 47 s, a timer ringing over Music Assistant and its
Stop, forced rotation both ways, an app update and a killed app both coming back as the clock, and the 7-tap escape.
Touches were sent through the app's own window, not by a finger. Desk tests: `tests/clock.sh`, `tests/ambient.sh`.

Not checked: a spoken "Hey Nyx" with the clock up, the time picker's dark look, turning the phone by hand, brightness
judged by eye in a dark room, and a whole night. Heat and CPU are not measured: the app can't read its own counters
from `nyx exec`, so compare `temp_c` in `nyx health` after an hour of each.

## Automatic clock and Phase 2 record (0.8.51 and 0.8.52, 2026-12-23)

- **Glittery edge.** It was drawn on the clock's one-second tick and only over the clock's half. It is a view of its own
  over the whole window now and starts with the state change.
- **Automatic clock.** `face/ClockSchedule`: two times, acted on once each. Off by default.
- **How a ringing alarm is kept.** The set alarm moves to its next day when it goes off, and a second item (`snooze` in
  `timers.json`) does the ringing and snoozing until it is stopped. A timer or another alarm on top snoozes it.
- **Found on the way:** after a crash, alarms were only re-armed once the home screen and her ears were up, and after a
  second crash Android didn't bring the home screen back at all: no alarm, screen off. The service re-arms them itself
  now and opens the home screen after 8 s, and a ringing alarm keeps an Android alarm 75 s ahead of itself.
- "Cancel my 7 AM alarm" with several set and none at 7 used to delete them all; it reads them out now.

Checked on the phone: a recorded "Hey Nyx" lighting the edge in clock mode; the clock coming on and going at set times;
editing, switching and deleting by touch; an alarm on time from the clock, from Nyx and over Music Assistant; snooze by
a stray touch and by a recorded "Hey Nyx", the real 9 minutes across two restarts, a spoken "Hey Nyx, stop the alarm",
"I'm up" (typed), Stop; ringing out unanswered (shortened); a timer on top of an
alarm; the app killed while ringing (ringing again after 6 s, screen up) and while snoozing. Desk tests: `tests/clock.sh`
(next dates, both clock changes, the words).

## Phase 3 record (0.8.53, 2026-12-23)

What she understands now, decided by rule on the phone (`Rules.clockMode`, `Rules.goodNight`, `brain/AlarmWords`):

- **Screen:** "clock mode", "switch to the clock", "show the clock"; "come back", "show Nyx", "turn off clock mode".
  "Turn off the alarm clock" still means the alarm. Upright, she says to turn the phone.
- **"Good night":** answered as before; when she has finished she becomes the clock. Nothing brings her back in the
  morning except "come back", the Nyx bubble or the automatic clock.
- **Set:** weekdays, weekends, every day, named days, "Monday to Friday", "every day except Sunday", two alarms in one
  sentence, "in twenty minutes". "Every Friday", "Fridays" or two named days repeat; "Friday" and "tomorrow" are that
  date only. After midnight "tomorrow" is the coming morning. With no am or pm, a named day means the morning from 5 on.
- **Change, cancel, list:** "change my weekday alarm to 7", "turn my 6:30 alarm back on", "do I have an alarm
  tomorrow?". "Cancel tomorrow's alarm" makes a repeating one skip that date (`skip` in `files/timers.json`).
- **Snooze:** "snooze for twenty minutes" (1 minute to 3 hours); plain "snooze" is still 9.
- **Can't:** every other day, dates in a month. She says so.

Found on the way: "six forty-five" was read as 51 and "six oh five" as 6:00; "week-day" and "six-thirty" weren't
understood with the hyphens the recognizer writes. All fixed.

The recognizer often mishears the two-word commands ("Pluck mode", "Chonix", "Show nakes"), so those are accepted too.
"Show Nyx" is the weakest, since her name in it is close to the wake word; "come back" was heard right every time.

Checked on the phone: a typed sentence of nearly every kind above (the rest at the desk), and synthetic
voices through the wake word for the screen commands, "good night", setting and skipping an alarm, a 20-minute snooze
and "I'm up". A skipped day survives a restart. "Good night" was tested with the big brain switched off, so the
house couldn't act on it. Desk tests: `tests/clock.sh`, 214 checks. Not checked: real voices.

## Answering over the ringing (0.8.54, 2026-12-23)

"Hey Nyx, stop" did nothing while a timer or alarm rang: the music plays beside the microphone, so her name rarely
reached the wake word's 0.95. Measured with five synthetic voices mixed into a recording of a real ring:

| Voice at the microphone | 0.95 (before) | 0.6 | 0.6 with the music dipped 20 dB |
|---|---|---|---|
| loud (-20 dB) | 60% | 90% | 100% |
| normal (-28 dB) | 36% | 76% | 100% |
| quiet (-36 dB) | 3% | 33% | 90% |

- **While something rings** 0.6 is a wake (also while she says "Time's up"). From 0.2 it may have been her name: the
  music dips for 4 s, and "stop", "snooze" or "I'm up" counts by itself; anything else does nothing. The music alone
  scored 0.016. Subtracting the known music was tried and gives 4 dB at best.
- **Listening starts 0.8 s before the wake** then, so a one-breath "stop" isn't cut; her name is taken off the front.
- **A pause after her name** is fine: a segment that ends with the wake is only her name, and she listens on.
- **Garbled** ("Duff thee alone"): read again without its start; if it still means nothing she says how the alarm
  stands instead of asking her brain. A garbled answer stops a timer but only snoozes an alarm.
- "Stop", "turn it off" and "stop the timer" within 30 s of a timer she was called over are about that timer.
- "Wakey" was spelled out letter by letter (not in Kokoro's dictionary); added in `tools/grow-lexicon.py`.

Checked on the phone with injected clips on quiet rings, and the owner's voice over real rings (0.645 and 0.720, both
under the old bar). Not checked: a ring at full volume from across the room, and an alarm ended with a clear "stop".

## Dead buttons after a ring (0.8.55, 2026-12-23)

In landscape, once an alarm or timer had rung, every tap on the clock pages did nothing until the app restarted, so a
snoozed alarm couldn't be stopped there. The ringing card is a view of its own (RingingOverlay): it's hidden when the
ringing ends, without a last drawing, and AlarmUi went on taking each tap as an answer to that card. Now it only does
while something really rings. Checked on the phone with touches: ring, snooze, then the tabs, Stop and Done.
