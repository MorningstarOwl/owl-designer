# Personal Nyx

An assistant for a phone you carry every day, separate from the bedroom app in [nyx-phone](../nyx-phone). It holds
Android's default assistant role on a Galaxy S25 Edge (One UI 9, Android 17). All five phases are built, and she is the phone's daily assistant.

## The app itself (0.21.0)

Her icon opens **Today** (`HomeActivity`): Nyx, up to five cards for what matters now, and a box and a microphone. The side button, "Hey Nyx" and
the widgets still bring up the small panel; "Open in app" under an answer goes on in the app.

- **Cards** (`Today.java`): a problem, timers, the next alarm, the next event, the morning rundown, casting, texts of the last day. Hold one to put it
  away, move it up or never see its kind; Settings > Cards on Today brings it back. Nothing is read or shown while the phone is locked. The Samsung
  clock tells nobody about its timers, so only those she set are there, and one stopped in the clock stays until its time is up.
- **Talking** is the same `Panel` as over other apps, filling the screen: she is large while you talk, what was said stays above (in memory only),
  and nothing goes away by itself. Typed questions are answered in writing.
- **Settings** (`SettingsActivity`) have a row for each page and a box that finds a setting by its name or by another word for it. The pages are in
  `OptionsActivity`: look, text and display, voice, "Hey Nyx", rundown, cards, car, and the two lists for you to read. "Open voice settings" works
  too (`SettingWords`, `tests/settings.tsv`); Wi-Fi, display and sound settings stay the phone's, unless you say "your". *Setup and connections* (`ConnectActivity`) is the old numbered page: each item says Working, Not set up or
  Needs attention (`Health.java`). *What she can do* has examples that go in the box.
- **Weather** in the header is what the last rundown said, for three hours; opening the app sends nothing.
- **How it looks to you** (`Comfort.java`): light or dark (or as the phone), text size on top of the phone's, larger answers, more contrast, less
  movement, a tick when she starts and stops listening. It goes for every window of hers, the small panel too, by overriding the configuration.
- **Voice**: out loud, out loud unless the phone is silent (headphones count as out loud), or in writing only. The car always speaks. How fast she
  speaks can't be set: that number is inside `Tts`, which is the bedroom app's.
- **Stop** is there while she thinks or talks: under her words in the panel, on the round button in the app.
- **Screen readers**: every button has a name, choices say whether they are on, and the reader stays on the row you changed. It says "Thinking", but
  not "Listening": she would hear it.
- `Skin` has the colours: her two looks, light and dark. The manifest keeps the name `.SetupActivity` for the way in, so icons already on a home
  screen stay.

Tried on an Android 14 emulator with made-up people, 2026-12-26: both looks, light and dark, large text, typing, listening, locked and unlocked,
a refused connection, no microphone permission. Her voice doesn't run on the emulator. On the S25 the same day, by its owner: talking in the app,
the side button, "Hey Nyx", the locked phone, the casting card and a timer all work.

0.13.0, same emulator and day: every settings page, light and dark, the largest text on top of the phone's own large text, more contrast, the
search, Stop with a slow made-up Hermes, writing only, the email page, and TalkBack with real touches. On the S25 the same day, by its owner:
the search, light and dark, "unless silent", the vibration, Stop and "open voice settings" all work. **Not tried yet:** a drive that starts in
private mode.

## Kiosk mode: the bedside clock (0.19.0)

Step 2 of making one app out of this one and the bedroom's. `KioskActivity` is a full screen that anyone can leave: big pink digits on black, the
date, the next alarm and the owl, upright or on either side. The owner picked this quiet look over Nyx's scenes and over cards.

- **It comes only when asked:** a card on Today while the phone has power, *Settings > Kiosk mode*, or "kiosk mode" (`brain/KioskWords`; also "bedside
  clock", "night clock", "clock mode"). "Open the clock" is still the phone's clock app. The first time it asks whether you carry the phone or it stays;
  "it stays here" is the whole kiosk, further down.
- **Alarms stay with the phone's clock app.** This shows the next one, "Alarm now" for its first minute, and "No alarm set" when there is none.
- **How dim it is** (`face/NightLight`): the phone's own brightness by day, 10% in the night hours (10 PM to 7 AM until you change them), 2% in a dark room at any
  hour, and the phone's own again for ten minutes from an alarm's time. The room is judged by the bedroom app's `Ambient`.
- **Locked or not:** it shows over the lock screen, with nothing of yours but the alarm's time. It keeps the screen on, which also keeps an unlocked
  phone unlocked: the side button twice locks it, with the clock still there. *Alarms* on a locked phone asks for the PIN first.
- **Power:** it goes away 20 seconds after the phone is taken off its charger (a cable that slips doesn't count), or after ten minutes if it never had power.
- The picture moves a little every minute, for the screen's sake; "Less movement" stops the owl's blinking and the fades.

Tests: `tests/kiosk-exam.sh` (the words 25 of 25, the dimming and what comes before the words 45 of 45). `--es kiosk state` to `ShellReceiver` says what it
shows. On an Android 14 emulator, 2026-12-28: the question, both sides, buttons, large text, PIN lock, a real alarm over it locked and unlocked, power
taken and back, voice on and off. On the S25 the same day, unlocked, on its side: the clock, the light sensor in a lit room, and one of Samsung's own alarms, which
rings in a box over the clock with Dismiss and Snooze. **Not tried yet:** the S25 in the dark or locked, and a whole night.

### Music and lights on it (0.20.0)

Step 3. With Home Assistant connected and a light or a speaker chosen for her, a tap on the clock also opens one panel (`RoomPanel`): what plays on one
speaker, with its cover, previous, play or pause, next and the volume, and under it one room's lights with one brightness for all that are on. The
owner picked this over separate buttons and over a bar that stays.

- **No second sign-in.** It goes through the Home Assistant connection she has, where Music Assistant's speakers are too. Music Assistant's own
  sign-in, favorites and browsing are not in it.
- **What it may touch** is what you chose under *Home Assistant*, through the same `HouseGate`, which now knows next and previous song. It never groups
  speakers and never turns one on or off. Playing is asked of the speaker you picked; Music Assistant should pass that on to the one leading its group.
  That is how it is meant to work, and is not tried on a real group yet.
- **Which speaker and room** (`brain/RoomPick`): the bedroom and its only speaker by itself, if it is clear which; else it asks. Tap the speaker's
  name to change them.
- **Live:** Home Assistant tells each change (`House.Watch`, `subscribe_entities`) while the panel is open, and only then. What you tap shows at once
  and goes back when it didn't happen. Without a connection the last known state stays, dimmed, with one sentence, and it tries again by itself.
- **Loudness at night:** a slider moves by how far you drag, not to where you touch, and a tap is 8% at most (`Slide`).
- **Locked,** it shows nothing of what plays, only "Unlock for music and lights".
- Covers come only from Home Assistant itself (`HouseWire.picture`), never from an address on the internet.

Tests: `tests/house-exam.sh` (357 of 357, and 65 of 65 for the network part); `tests/house-server.py` now plays three made-up songs and tells live
what changes. On an Android 14 emulator against it, 2026-12-28: every control, both sides, large text, the PIN lock, errors, a slow house, a cut line, no
house. On the S25 with the real
Home Assistant it shows the right speaker, song, cover, volume and lights. **Not tried yet:** pressing the
buttons on real speakers and lights, and a group.

## The whole kiosk, for a phone that stays in one place (0.21.0)

Step 4 of making one app out of this one and the bedroom's. *Settings > Kiosk mode > It stays here* makes the whole phone hers, as the bedroom
S23+ was with its own app: her scenes, alarms of her own, always listening, nothing else to open. The S23+ changed over on 2026-12-28 (step 5,
0.21.2): one second, no reset. The bedroom app is still on it, hidden, with its data; `tools/stay to-kiosk` goes back.

- **The same classes.** The kiosk is `nyx-phone`'s own code, compiled in here by `app/build.sh`. What differs between the two apps goes through one
  class of the same name in both, `house.owl.nyx.Site`: there it holds the bedroom's addresses and keys, here it asks `personal/Stay`. Nothing of
  the house is built into this app (`tests/kiosk-off.sh` looks).
- **Off until then.** All eleven kiosk parts are off in the manifest and switched on together by `Stay.begin`, which needs the app to be the phone's
  device owner. The other way round, 24 parts that are about whoever carries a phone go off: assistant, texts, email, calls, history, front door,
  casting, widget. Contacts, texts, calls, calendar and location are also refused by policy. If the phone still has keys or conversations of yours,
  it says so and deletes them first, on your yes.
- **Home screen** (`KioskFront`, picked 2026-12-28): Nyx's scene with three tiles, the next alarm (or a running timer), the music and the lights. Music
  and lights open the room panel of 0.20.0. The owl has the rest. On its side she stands at the left, with the time and the tiles at the right. At
  night the dim clock of the bedroom app comes, upright too.
- **Ways out:** hold the owl for two seconds, the clock's menu, "leave kiosk mode", or seven taps in the corner. All open one page: stay, a
  break of an hour (her alarms still ring, then she is back by herself), or stop. With alarms set, stopping asks first: move them to the phone's
  clock (hers go off only once Android has the next one from there, and its list opens to look them over), or turn them off. *Give the phone back altogether* ends her say over the phone.
- **What she may ask of the house** (`brain/StayGate`): looking, lights and fans, the weather, and sentences that name no lock, gate, garage or
  alarm system. In a kiosk "the home Wi-Fi" is whatever it is on, since it never leaves.
- **Her agent at home:** address and key of a Hermes agent for that room, typed in on the phone or given over the cable, kept encrypted.
- **Tools over Wi-Fi:** the same as the bedroom app's (`nyx-phone/tools/nyx`), commands and files included, but with a key the phone makes itself and
  hands out over the cable only. It never goes over the network: each request is signed with it (`brain/Signed`: method, address, time, a word used
  once, the body), good for two minutes and once. The other key, which can only make her say something, is sent along as before; a phone that takes
  over from the bedroom app is given the one Home Assistant has already (`give`, "announce"). A switch on the kiosk's page turns the tools off.

From the computer, over the cable: `tools/stay` (`setup`, `from-kiosk`, `to-kiosk`, `state`, `begin`, `end`, `key`, `give`), and `tools/stay nyx CMD` for the
signed tools. Her models go in the app's folder on shared storage (`adb push ... /sdcard/Android/data/house.owl.nyx.personal/files/models/...`, before the
phone changes over), her moving scenes in `files/clips` with the latter's `clips push`; without them she stands in stills and can't talk.

Seen on the S23+ (Android 17): the hand-over, her alarm (8 ms late), scenes, the panel with the real house, an update over Wi-Fi, a restart (back in
36 s). While two apps overlap the old one still has the NPU, so her brain starts on the CPU and moves over once the other is hidden (`Brain.alone`);
after going back to 0.8.57, which can't do that, run `nyx-phone/tools/nyx voice restart`. That phone's clock is 15 s ahead after a restart until the
network corrects it, and signed requests are refused (401) for that long. "Caller not permitted to grant sensor permissions" in the log is about
granting the microphone again; it was granted at the hand-over and stays.

Tests: `tests/signed-exam.sh` (signatures and the gate, 51 checks) and `tests/kiosk-off.sh` need no phone. On a virtual phone: `tests/stay-exam.sh`, the
bedroom app's `tests/bell.sh` with `APP=house.owl.nyx.personal`, and `nyx-phone/tests/merged.sh`, which hands the phone from the bedroom app to this
one and back.

## Her personality (0.15.0)

Two styles, picked by the owner from samples: **Flirty** (light, the default) and **Sweet**. `brain/Style.java` has the words of them, `Manner.java`
keeps the choices on the phone, *Settings > Personality* shows them: the style with an example to read or hear, your name, which pet names (none is
fine), words she never uses, how much she says, and up to 500 characters of your own.

- **Where it goes:** with every question, to Hermes as `instructions` (it lands after Hermes's own character, so nothing changes there) and to the
  small model in place of `{style}` in `prompt.txt`. A line of description hardly changed Qwen4's tone; example lines, placed last, do.
- **When something is wrong** (`Style.grave`: a hospital, a death, fear, bad news) no style goes along at all, nor pet names or your own words, for as
  long as that talk goes on. It is a rule, because a model told not to flirt then still said "darling". It knows a list of words, so it can miss some;
  the styles also tell the model to drop the tone by itself.
- **By voice** (`StyleWords`, `tests/style.tsv`): "be sweet today" lasts until midnight, "always be sweet" is the setting, "be yourself again" goes
  back; "call me Captain", "don't call me gorgeous". Not while the phone is locked, and not in the car.
- **Her ready lines** (the time, the rundown's first words, her looks) follow the style too. Emails have their own instructions and never do.
- **Her size:** *Look* has large, medium, small and hidden; hidden leaves her words and a microphone button.

Tests: `tests/style-exam.sh` (63 of 63), `./test.sh tests/style.tsv` (26 of 26). Qwen4 answered 31 made-up questions in the two styles and with bad news,
five more through Hermes. She still now and then guesses something about your day ("a whole weekend of work"), though she is told not to. On the
emulator: the pages, light and dark, large text, the voice commands, what is sent, the four sizes.

0.15.0 on the S25 (2026-12-26): the small model stayed calm with bad news, but it sorts what you say before anybody answers, and "my grandma passed
away this morning" came out as something she can't do yet: "I can't do that one yet." Since 0.15.1 bad news skips the sorting, and with Hermes there a
plain statement goes to it. The small model also made up something about the morning; it is now told not to. `--es judge '...' --es style sweet` asks it
silently in either style.

0.15.1 on the S25, silently: bad news and plain statements go to Hermes. The small model by itself (phone locked, or no Hermes) said "She is gone now."
to the same sentence, so since 0.15.2 its first answer to bad news is a fixed line (`Style.kind`; the emergency numbers in it are those of the US). It
also took "I just made myself a cup of tea" for "play music", which now needs a word about sound. In both styles it is simpler than Qwen4, often repeats
its example line, and can still make something up. 0.15.2 on the S25, silently: all of this is right now. Its owner
tried it the same evening and found it good.

### 0.28.0: it counts in kiosk mode, the executive officer, your own words

Until 0.27.1 the kiosk never read this setting: its lines, its small model and its questions to Hermes had one flirty tone written into them. Now they
ask `Site` (`tone`, `persona`, `manner`), which reads `Manner`: a system message to Hermes with each question, the "Personality" part of
`nyx-phone/app/brain/prompt.txt`, and `pool.sweet` / `pool.executive` in `lines.json`. No line has a pet name in it any more. Each phone keeps its own choice;
in the kiosk it is in the owl's menu, or by voice ("always be sweet", "be professional today").
- **Executive officer:** precise and brief. In the kiosk she asks first (`Confirm.java`) before cancelling several alarms, switching off one that repeats, or
  switching off a floor or the house, never for one light or room, and listens for the yes by herself. Anything else said means no.
- **Your own**, only on a phone you carry and the default there: her whole personality as text you can edit, up to 2,000 characters. Two rules stay: never
  sexual, and no style at all when somebody is hurt or grieving.
- **A last check:** in a style without pet names the kiosk takes them out of what a model wrote (`Style.tidy`), for models slip. As the executive officer she
  doesn't wink and has no hearts.
- **News in the kiosk:** it waited 20 seconds for the first word and said two sentences. Now 45 seconds and six, with a word every fifteen seconds.

`hermes/SOUL.md` has no tone of its own any more: install it together with this version, not before. Tests: `app/tests/style-exam.sh` (148) and `style.tsv` (36);
on a virtual phone, 2026-12-29, with a pretend Hermes: what is sent in each style, asking first, bad news, slow news, a restart. **Not tried:** her voice, and
listening for the yes, which need a real phone.

### Her voices (0.29.0)

Settings, *Voice* (in kiosk mode: hold the owl, then *Voice*): the phone's own, or one of those a computer at home makes with
[Breeze-TTS-2.cpp](https://github.com/HoppouAI/Breeze-TTS-2.cpp) (`Voices`, `brain/VoiceWire`, `Tts.Far`). Each phone has its own choice.

- **The list** is the server's: every saved voice with a `title` in its metadata; `order` sorts, `gain_db` makes it as loud as the phone's own
  (about -16 LUFS), its description is the second line. Breeze's weights are for non-commercial use and no voice is in this repository.
- **What she says is private**, and Breeze has no encryption or key. So put a TLS end in front of it (`socat OPENSSL-LISTEN:10203,cert=...`):
  the first time you connect, the phone remembers that certificate, and never says a word to anything that shows another. Only addresses
  inside a house, only over Wi-Fi.
- **Never silent because of it:** no connection within 0.7 s, nothing for 3 s or a cut line, and the phone's own voice says that sentence again
  and the rest; after 30 s she tries the other one again. Her alarms never needed a voice.
- **Speed**, Breeze on a Radeon RX 580: first sound 0.85 s after asking on the computer, about 1.2 s in the virtual phone (its own: 0.7 s). Her "Mm."
  and "Yes." are made once per voice and kept on the phone, so an answer still opens at once. Short sentences go together (130 letters).
- From the computer: `am broadcast -n house.owl.nyx.personal/.ShellReceiver --es voices ADDRESS:PORT --es who ID` (`own`: the phone's).

`tests/voice-exam.sh` has the wire against a made-up server (28). In a virtual phone with x86 libraries, 2026-12-29: all three voices and her
own checked by a speech recognizer, a spoken conversation, a tap that stops her in under 0.1 s, a refused, silent, cut and stalled line, a timer
with the server gone, both kinds of phone. Her question before big actions was answered by voice there for the first time ("no" and "yes"). On both
real phones since the same day (list and short words checked, nothing said aloud). Not tried: "Hey Nyx" with these voices.

### 0.30.0: six personalities, six voices, in any pair

**Witty, Cozy and Mysterious** join Flirty, Sweet and the Executive officer (`Style.SIX`); *Your own* stays an extra on a phone you carry. Each has all
that the others have: the words for Hermes and for a cloud brain, those for the small model, her ready lines (time, timer, alarm, rundown, looks; `pool.witty`
and so on in `lines.json`), a line to hear, and a way to ask for it. None of the three uses pet names. Bad news still turns every style off. Witty makes no jokes
about locks, alarms, smoke or who is at the door, and Mysterious never hints that something is wrong.

- **Voice and personality don't touch each other.** Each page starts with a row that leads to the other. Next to every voice and every style is a round
  button that lets you hear it without choosing it (`Voices.trial`): a style in the voice she has now, a voice with one short line.
- **By voice:** "always be witty", "be cozy today"; "use your dark voice", "go back to your own voice". "Your sweet voice" still means the style. While you
  drive, both wait until you are parked; what you chose is what she uses.
- **New voices come by themselves:** the Voice page asks for the list when you open it, and so does asking for a voice she doesn't know yet.
- **Even loudness** (`VoiceWire.Even`): the engine's level wanders by up to 9 dB from sentence to sentence, in every voice. The app now judges the first
  0.45 s before you hear it and then slides slowly; two fifths of the difference stay. Over four sentences each voice now averages -16.7 to -17.8 LUFS.

Tests: `style-exam.sh` (367), `style.tsv` (63), `lines-exam.py` (every styled line: length, pet names, exclamation marks, what may be filled in), `voice-exam.sh`
(34). On a virtual phone, 2026-12-31: all previews; six pairs by voice in the kiosk and what went to a pretend Hermes with each; timers; no network; a restart;
driving mode; dark with large text; the owl's menu both ways. Real Qwen4 stayed in tone in the three new styles and was kind when a dog had died.
On both real phones since the same day: the kiosk changed both by voice and kept them over a restart; the carried phone only silently (its small model in
the three new styles, each voice reached). Not tried: the pages on a real screen, "Hey Nyx" with the new voices, a ringing alarm, a real drive.

### 0.31.0: numbers the way people say them

Her own text rules misread much that isn't a plain amount: 435-555-0106 was "four hundred thirty five to five hundred...", $1.5 million "one million dollars fifty
cents", 988 "nine hundred eighty eight". And every "Dr." or "St." ended a sentence, so with a limit of two she stopped in the middle of an answer.

- **`TextNorm`:** phone numbers, short numbers after "call" or "text", codes, ZIPs and order numbers digit by digit; dates with slashes or dashes as dates;
  amounts with "million", per month, and ranges; 24/7, ratings, versions, IP, email and web addresses. 10-15 minutes, 2-3 pm and 500-1000 people stay ranges;
  555-1234 is a phone number only after words like "call" or "number is". 3/4 is a date after "on", "due" or a weekday, else an amount.
- **`SpeechStream`:** no cut after Dr., St., 2 p.m., U.S. or No. 5 (`TextNorm.ends`), and none inside a number, an amount or a date. When a dot could be either, she
  waits for the next word.
- **Shared** with the bedroom app and with the living room's voice (owlhouse `nas/nyx-voice`, which needs its `deploy.sh` run again).

Tests: `../nyx-phone/tests/spoken.sh` (`spoken.tsv`: what is written and how it must sound; `cuts.tsv`: where she takes a breath). A new rule adds its lines there, with
lookalikes that must not change. Old and new were also compared over 17,000 lines of these documents and the app's own sentences.
On both real phones and in the living room since 2027-01-01, checked without a sound on the phones. Not tried: a listen on each, and `stay-exam.sh`.

### 0.32.0: streets, units, symbols and times

- **Places** (`TextNorm.places`): "12 Oak Dr." is Oak drive and "Main St." Main street, while Dr. Smith and St. George stay doctor and saint; Ave, Blvd, Rd, N., "400 W 200 N",
  "Paris, TX" and ZIPs. House, room, suite, flight and highway numbers in pairs: Room 1204 is "twelve oh four".
- **Units:** GB, Mbps, GB/s, tsp, W, kWh, Hz, mg, sq ft and more, with "a 2 TB disk" in the singular. Capitals count. "in" is inches only where it can't be the word.
- **Inches and feet:** 65" and 6'2"; a mark that closes a quotation stays one.
- **Symbols:** > < ≥ ≤ ± ~ ½ × and the minus sign; "Settings > Voice" is a pause.
- **Times:** 14:30 is "two thirty p m", except a time left, a score or a verse. 10am-2pm, Mon-Fri and Nov 3rd – Nov 5th are ranges.

Known limits: a street with a name that isn't common, without a dot and with a capital after it ("Juniper St Cafe") is read as saint. A digit right before a closing quotation mark that was
opened in an earlier piece of the reply is read as inches. On both real phones and in the living room since 2027-01-01; heard through Whisper only. Not tried: a listen on each, and `stay-exam.sh`.

### 0.33.0: words with accents

Her own voice spelled "café" out without its é, because the dictionary has only "cafe". `TextNorm.guard` now looks a word up without its accents, and about twenty common ones it lacks either way
(jalapeño, résumé, fiancé, piñata, Beyoncé, über...) have syllables of their own. The other voices get the word as it is written. An accent typed as a loose mark is joined to its letter first.
On both phones and in the living room since 2027-01-01; heard through Whisper only.

### 0.34.0: the right "read", "lead" and "live" in her own voice

In a listening check by ear (2027-01-01) the Witty voice had 19 of 20 sentences right and her own voice 5. Her own voice knows one sound for each spelling. `Sounds.java` now gives it a small third
dictionary with exact sounds (names, accented words, DMV, ID, US, IT) and picks the right "read", "lead", "live", "lives", "wind", "tear", "record" and "close" from the words around it. The
dictionary is written from the app itself when the voice loads. "NAS" is written "nass" for every voice. Not solved: questions and feeling. That voice lets its pitch fall at the end of a question
whatever the punctuation or the mix of voices. Tests: `nyx-phone/tests/sounds.tsv`.
On both phones and in the living room since 2027-01-01; a second check by ear the same day found all of them right.

## History and memory (0.16.0)

**The history** (`History`, `HistoryActivity`) is one encrypted file a day in `files/history`, with a key that stays in the phone's secure hardware (`Vault`).
30 days unless you choose off, 7, 90 or until you delete it, under *Settings > Privacy and history*. `Noter` sits between her and the screen or
the car: it notes what was asked and what she said last about it. `brain/Keep` decides what of that may be written down:

- **Texts, emails, contacts, the rundown:** one line, like "Looked at texts from Sam". A name only when it is one of your contacts, because "text Sam the surprise is
  Friday" can reach her as one long name.
- **Codes, phone numbers, street and email addresses** are cut out of everything else: "[number]", "[address]". Patterns, so an odd one can slip through.
- **Louder, stop, the flashlight** and the like leave nothing. The front door leaves "Unlocked the front door" and the time.

*What went to Hermes or the cloud* and *What she got wrong* follow the same days and the same cuts, and the first is now encrypted too.

**Carry on** goes on in the same conversation at Hermes; when Hermes no longer has it, its last words go along instead. It counts as one that read from the web,
so it never speaks to the house.

**Private chat** (a button on Today, or "private chat" / "end private chat"): nothing is written on the phone, and Hermes is asked to delete its copy when it ends:
by you, when the app is closed, or ten minutes after the last question. Its number is written down first, so it is deleted even if the app is stopped in the middle.
In the car "private" still means your texts.

**What I remember** (`Memory`, `brain/MemoryWords`): notes ("remember that the spare key is with Dana", "forget about the spare key", "what do you remember about…"), who is who,
and which calendar and music app you picked. Notes are encrypted, never picked up by herself, and refused when they hold a code, a number or an address. Only the notes and people
a question is about go along to Hermes, five at most, and *What went to Hermes or the cloud* shows them.

**Hermes's copies** are deleted by the plugin `phone-history`: those you delete on the phone, and all of the phone's conversations after the same number of days. Hermes's own
clean-up (`sessions.auto_prune`) can't do it: it skips conversations from the API, because nothing ends them, and it doesn't know `response_store.db`, where every answer lies with all that was
said before it. The internet address lets the phone delete answers but not conversations, so it asks with a message, `[[history 30 id,id]]`, which the plugin answers before any model.
Nothing is deleted before the phone has said its number once. What can't be deleted yet waits on the phone, and the page says so. Deleting one question deletes its whole conversation at home, because every answer
there repeats what came before. Erased space in the database file can hold old words until it is used again; no table or search finds them.

Install it before the app, or the phone's message ends up as a question to the model: `python3 hermes/install.py`, add `phone-history` to `plugins.enabled` in the agent's config.yaml, then `reload.py`.

Tests: `app/tests/keep-exam.sh` (99, with made-up codes, numbers and addresses) and `hermes/phone-history/test_history.py` (24, on a made-up home with empty tables; run it with Hermes's own Python). On the emulator
with a made-up Hermes: planted details searched for in all of the app's files, search, carrying on, private chat ended, cut off and without the plugin, deleting while Hermes can't be reached, files 29 and
31 days old, a locked phone. Live since 2026-12-26: the plugin in the real Hermes deleted one test conversation over the internet address and left the others alone, and 0.16.0 on the S25 reached it by itself. The user looked at it on the S25 the same evening and approved it.
**Not seen on the S25 yet:** a question to Hermes in 0.16.0, carrying on, and a real conversation deleted from the phone.

**Marking texts as read (0.16.1).** "Mark my text messages as read" once turned on the flashlight on the S25: no rule knew it, so the phone's small model guessed. Now `Picked` lets it touch the
flashlight or the volume only when the words have something to do with them, as it already did for music (`tests/picked-exam.sh`, `tests/marks.tsv`). Android lets only the default messages app
change a text, so she stops counting those as new herself, with Undo and a button that opens the messages app. Not built: a notification listener could press "Mark as read" on
texts whose notification still shows, at the price of seeing every app's notifications.

### How far she can get into RCS (looked up 2026-12-26, S25 Edge on Android 17)

- **Reading:** everything. Android 17 marks nearly all of the newer messages in the shared copy `restricted`, and an app with only READ_SMS no longer sees them. Nyx has the app op
  `READ_RESTRICTED_MESSAGES`, most likely through the assistant role, and of the newest 300 received she counts the same unread ones as adb does. If she stops being the assistant, expect this to go.
- **Writing (read marks, deleting):** closed. `WRITE_SMS` belongs to the default messages app, and another default app has no RCS, because Android has no public API for it.
- **Google Messages' own API:** `ExternalMessagingApiService` has sendMessage, markConversationAsRead, deleteMessage, scheduleMessage and searchMessage. Its permission is one a user could grant, but the service
  also compares the caller's signature with a built-in list that Google can extend from its servers. Not for us.
- **AppFunctions:** Google Messages offers one, `draftMessage`, for the conversation that is open, switched off by default. Calling needs `EXECUTE_APP_FUNCTIONS`: for
  privileged preinstalled apps, or the two signers in Android's own `config_executeAppFunctionsKnownSigners`. The assistant role doesn't bring it; on the S25 only the Google app has it.
- **Sending:** `SmsManager`, one person at a time; Google Messages turned it into RCS when tried.
- **Not built, possible:** notification access, to press the buttons on a text's notification (reply, also in a group, and mark as read), only while it shows. The buttons themselves aren't checked yet.
- **Advised against:** Google Messages for Web through the unofficial libgm (it can mark read, react and send to groups, but needs the Google account's sign-in cookies on the home computer and breaks when Google changes something).

## Choice of brain (0.17.0)

Settings > **Model**, or "use Haiku", "use my Claude key", "which model are you using". Hermes stays the usual way; a key of your own is for people
without Hermes, or for when it is off. It is never used unless you pick it or tap its button.

**What Hermes offers** is no longer a copy in the app. She asks once a day, and when you open the page (at most once a minute): first
`ADDRESS/api/model/options`, then, where only questions get through (our tunnel answers 404 there), the plugin `hermes/phone-models` with the message
`[[models]]`. It gives names only, no keys or prices, and leaves out Nous and OpenRouter (not approved for this agent). Install it before the app:
`python3 hermes/install.py`, add `phone-models` to `plugins.enabled` in the agent's config.yaml, then `reload.py`. Without it `[[models]]` ends up as a question
to the model, at most once a day by itself. A model is "at home" when its server has a private address and its name doesn't end in `cloud`. `brain/ModelList`
picks the short list: the home default, then the newest quick and the newest smarter one of each company.

**Claude, ChatGPT and Gemini with your key** (Settings > Setup and connections). `personal/Cloud` speaks to each over plain HTTPS, because the app has no libraries.
The key is tried with the free list of models first, and only one that works is kept: encrypted, never shown, spoken or logged, gone with one button.
Gemini also asks whether billing is on, since Google may use and review what comes in on its free tier.
- They get your words, the last few turns, the date and time, how you like her to talk, and a note you asked her to remember when it fits. Never texts, contacts, email,
  calendar or place. The house, the front door and email stay with Hermes, whatever is picked.
- They search the web. The pages stand under the answer with their numbers, to open; they aren't spoken or kept in the history. Google's own search
  suggestions are shown as they come, without scripts. In the car Gemini doesn't search, because those couldn't be shown.
- ChatGPT is asked not to store the answers (`store: false`). A refusal is said as it is: no other Claude model is asked by itself, as that would cost more
  than what you picked.
- When one fails she says why (key, no credit, busy, offline, too slow) and offers another as a button. She never goes from home to the cloud by herself.

**The limit** is $15 a month, or $5, $30, $50 or none (Settings > Model > Spending limit; "how much have you cost me this month"). It counts cloud questions from this phone, through
Hermes and with your key. She mentions it once at 80% and once when it is reached; then Qwen4 at home answers, or without Hermes the phone's own model. Home models are
free and never count. The amounts are estimates from the price lists in `brain/Prices` (look them up again now and then: `AS_OF`). An unknown model counts as an expensive one,
an answer that broke off is estimated from its length, and "Hermes's own choice" can't be counted. The question that reaches the limit is still answered, so set a hard stop
with the company too.

**Tests:** `app/tests/brains-exam.sh` (111) and `hermes/phone-models/test_models.py` (15). In the emulator (2026-12-26) with made-up versions of the three
companies and of Hermes: answers, sources, handing a task to the phone, a wrong key, no credit, too busy, an answer that breaks off, a refusal, one that never comes,
Stop, the limit at 80% and 100%, a first-time phone without Hermes, removing the key, an update from 0.16.1, and exactly what is sent. On the S25 and with the plugin in the real Hermes the same
day: the list came through the web address in 1.1 s, and a locked phone still gets nothing about the house. The user tried the app there and
approved it; Hermes's records show two home models answering. **Not tried:** any real key. A cloud model through Hermes wasn't seen in the records since this version. `ShellReceiver --es cloud URL` points the three at a made-up server, in the emulator only. A force-stop over the cable makes
Android give the assistant role back to Google.

## Guided setup (0.18.0)

A phone that never had her opens on eight steps instead of Today (`StartActivity`): meet her and pick a look, her voice and small model, the assistant
role, permissions in groups, her brain (Hermes, a key of your own, or neither), Home Assistant, her style and your name, and three things to try. Every
step can be skipped. **Finish later** goes to Today, where a card goes on at the same step. What you left out on purpose isn't nagged about afterwards. A
phone she already worked on (updated, and she has the role, the microphone or Hermes) never sees it; Settings > Setup and connections has **Go through
setup step by step**. Email, the house and questions without a brain offer a button to connect it when you first ask.

**Her files** (`Fetch`) come from Hugging Face, each at a fixed version, with its size and SHA-256 in the code: Kokoro 1.0 (360 MB, `csukuangfj/kokoro-multi-lang-v1_0`)
and Qwen3.5 2B Q4_0 (1.2 GB, `unsloth/Qwen3.5-2B-GGUF`), both Apache 2.0. Android's own `DownloadManager` carries them, so it goes on with the app closed
and resumes after a break: only on Wi-Fi without a data limit, unless you allow more. A file that isn't exactly right is thrown away. Her own voice is
speaker 5, half `af_heart` and half `zf_xiaoyi`: the phone mixes it and checks the result too. `lexicon-nyx.txt` travels in the app. The site sees an
ordinary download and the phone's internet address.

**If her voice can't run on a phone** the native engine takes the app down. After three loads in a row that never finished she stops trying and answers in
writing (`Voice.broken`), with **Try again** on the page of her voice.

Tested 2026-12-27 on a blank Android 14 emulator: all steps, leaving and coming back, refused permissions, dark with large text; a made-up site with a wrong
file, a cut in the middle, the app killed halfway, no internet and a Wi-Fi with a data limit; her voice for real from Hugging Face; an update from 0.17.0,
which skips it all. On the S25 the same day: the update skipped it too, her voice loads, every connection says Working, and the user approved it. `ShellReceiver --es files URL` points it at a made-up site (emulator only). **Not tried:** a real new phone. Her voice and the small
model only ever ran on the S25; the small model's fast half is for that phone's chip, and others should fall back to the processor. The small model was
downloaded from the made-up site only, as the same file.

`d8` once turned a plain `!a && b` inside a lambda into code Android refuses (`VerifyError`, and the app dies at the start). After a build, in the emulator:
`cmd package compile -m speed -f house.owl.nyx.personal`, then look for "Verifier rejected" in logcat.

**0.18.1: the front door by asking.** From 0.17.0 on, "lock the front door" took the app down, and so did every button that opens a page without her saying
something: the history's note of it had no words, and `CloudWords.spoken` didn't expect that. The user met it on the S25 on 2026-12-27. Fixed, with a line in the
brains exam. Repeated in the emulator with a made-up lock and fingerprint and Wi-Fi off: lock, unlock, cancel, and a home computer out of reach. On the S25 with the real lock the same day: the user
locked and unlocked it by asking, 7 to 9 seconds each until the lock confirmed.

## Phase 1: the assistant

`app/` is Nyx herself (`house.owl.nyx.personal`): the side button opens a small Nyx over the current app or the lock
screen. Requests are heard and sorted on the phone. She uses the internet for Google's place search (`Places.java`),
Hermes (`Hermes.java`) and Gmail (`Gmail.java`), each described below.

| Part | How |
| --- | --- |
| Hearing | Android's on-device recognizer, told to expect your contacts' and apps' names |
| Deciding | Rules first (`PhoneRules`), then Qwen3.5-2B on the NPU (`Mind`), which must pick one of the same actions |
| Talking | The bedroom Nyx's Kokoro voice, following the headset or car; Qwen writes the small talk |
| Doing | `Hands`: Samsung clock, light, volume, media, apps, calls, Google Maps, plus Phase 0's texts |

Voice and model load when she is called, and leave memory after 10 and 5 quiet minutes. The model listens on a file
socket in the app's own folder, not a network port.

**Safety rules.** A call to a contact and directions show for three seconds with Cancel. A call the model suggested, an
unsaved number and every text need a tap. Emergency numbers only open a dialer. While locked: timers, alarms, media,
calls to favourites, the time, battery, light and volume; anything else asks you to unlock. `files/journal.jsonl` notes
what she did and how long it took, never what was said, a name, a number or a place.

**Known limits.** The Samsung clock takes new timers and alarms but has no request for changing, cancelling or reading
them, so she opens it instead. It takes no date either, so a one-time alarm is always the next such time.
YouTube Music and Spotify show the results of "play some jazz" and wait for a tap: both ignore a request to start it from
an assistant they don't know, through the intent, their media service or their player. A direct
`music.youtube.com/watch?v=...` link does start at once, so she can start a song herself once she can search the web
(Phase 3). Free YouTube Music stops when it leaves the screen; pause, resume and skip work while it is on it.

**Tried on the phone, unlocked, 2026-12-24.** Spoken by Grace: timer, alarm, a call, a text (went as RCS). Sent as
words: a place in Maps, directions, opening an app, the newest message, music.

### Exams

`app/test.sh` scores the rules on the computer. `app/tests/on-phone.py` scores rules and model together on the phone and
does nothing it is told. Only a first score is a fair one; after it the rules were tuned on that list.

| Exam | First score | After tuning |
| --- | --- | --- |
| `phase1.tsv`, written before the rules but visible while writing them | 102 of 102 | 102 of 102 |
| `phase1-second.tsv`, rules only | 67 of 105 | 105 of 105 |
| `phase1-third.tsv`, loose wording, with the model | 27 of 50 | 46 of 50 |
| `phase1-fourth.tsv`, everyday wording, with the model | **47 of 56** | 55 of 56 |
| `phase1-spoken.tsv`, 100 requests heard by the phone, in airplane mode | **77 of 100** | 81 of 100 |

Phase 1 is done at 95 of 100, spoken, on the phone. **Not reached yet.**

**One recognizer at a time.** Android's has room for one, and a finished one still reports "disconnected" (error 11) when it is let go.
Until 0.8.2 she took that for the next one failing and restarted it, so after a question of hers ("What should it say?") she lost the first
words or gave up. Now each has its own listener (`Panel.Ear`) and goes as soon as it has the words. `app/tests/follow-up.sh` checks it on
the phone: none of 8 visits reached the review card before, 6 of 6 after. Grace confirmed it by voice.

The spoken exam: `app/tests/spoken-make.py` has 28 made-up voices say the list (half in quiet, a quarter over road noise,
a quarter over other people talking), and `app/tests/spoken.py` streams that into the phone's own speech recognition and
asks what she would do. Nothing is done, and it leaves the microphone out, so your own voice is still the last word. The
first run was marked 73; four answers were right but marked too strictly. Its misses: 13 never heard and 1 misheard, all
over people talking; 4 misheard in quiet, one of them a recording that really does say "fifty"; 5 misunderstood, all about texts and messages. Road noise
cost nothing.

After the run she learned "tell Jessica…", "let Emma know…", texts without "saying", and "any new messages?"; "let Emma
know I'm running late" had become a 5:00 alarm, and an alarm the model suggests now needs a time in your own words. The
19 still wrong in the second run are all words the phone misheard or never heard, 14 of them over people talking: 45 of
50 in quiet, 25 of 25 over a road, 11 of 25 over people. Whether a real voice at a real microphone does better over
other people is the open question.

### Phase 2: calendar, people, texts (0.2.0)

Built 2026-12-24, all by rule first (`brain/CalWords.java`, `brain/PeopleWords.java`); the small model only fills in
loose wording, and its days and times go back through the same rules.

- **Calendar** (`Cal.java`, `Day.java`): read a day, find an event, "am I free", what's next. Adding, moving and
  removing show a card and wait for a tap. She leaves repeating events and events with other guests alone and opens the
  calendar app instead. New events get a 30-minute reminder. Android asks for calendar access the first time.
- **Texts** (`Messages.java`, `Folks.java`): by person, the last few, what's new, what you last wrote. "Reply" goes to
  the message she last read aloud, for ten minutes; otherwise she asks. No replies to groups or short codes.
- **People**: numbers, addresses, emails, birthdays; "Jessica is my sister" is remembered; "take me to Jessica's house"
  uses the address on the card.

| Exam (typed, no action taken) | First score | Now |
| --- | --- | --- |
| `phase2-messages.tsv`: 50 messages, right person and exact words | **47 of 50** | 49 of 50, the last one finished by the contact list |
| `phase2-second.tsv`: calendar, reading, people | **66 of 75** | 72 of 74 on the phone, before two more rules |

One wrong expectation was taken out of the second list. Reading, adding, moving, removing, replying and sending were
tried on an Android 14 emulator with made-up people and events. On the S25, by voice, on
2026-12-24: reading the calendar, "am I free", reading and answering texts, contact numbers and "Jessica is my sister"
work. The first added event did save, but Google Calendar shows an event only once it has been to Google and back, so it
looked lost. She now checks the event is really there, asks Android to send it at once, says it can take a minute, and
offers "Wrong calendar"; "use a different calendar" changes it later. **Not tried yet:** group chats, and moving or
removing on the real calendar.

### Phase 2: places out loud (0.3.0)

"Find tacos near me" reads out three picks with rating, distance and hours, then listens: "the second one", "take me to
the first one", "call it", "text my sister the address", "is it open tomorrow", "what else". "What time does Costco
close" answers for one place. The words are in `brain/PlaceWords.java`, the search in `Places.java`, the talking in
`Around.java`.

- **Key.** Each phone needs its own Google key with Places API (New). A free
  [Maps Demo Key](https://developers.google.com/maps/demo-key) (no billing, 100 requests a day, meant for testing) or an
  ordinary key both fit. It is pasted into the Nyx app, encrypted with the Android Keystore, and never logged. The app
  sends its package name and signature, so a key can be limited to it.
- **Cost.** Ratings, hours and phone numbers put a search in the "Text Search Enterprise" price: 1,000 free a month, then
  $35 per 1,000 (checked 2026-12-24). She stops at 32 a day, which stays under it, and opens Google Maps after that.
  Follow-up questions don't search again.
- **What leaves the phone.** The search words and your location rounded to about 100 metres. Results stay in memory for
  ten minutes and are never saved, and never go through the language model.
- **Google's terms.** Its name is on the card. Its driving times may not be turned into speech, so distances are her own
  straight-line miles.
- **When it fails** (no key, no signal, limit reached) she says why and opens Google Maps with the same search.

`places.tsv`: 87 of 87 rules on the computer (first run 79 of 82; two of those three misses were wrong expectations), and
its 18 first requests on the S25. The talk was tried on the emulator against a made-up Google, and a wrong key against
the real one.

**Real searches on the S25, 2026-12-24**, sent as words: 19 searches and 2 follow-ups, 18 of the 21 good the first time.
The other three were put right and asked again: the nearest hospital gave clinics and wards, the best pizza place lost
out for opening at eleven, and the closest ATM was a Bitcoin machine. Opening hours are Google's word; nobody called to
check. First sound about 1.5 seconds after the words, 3 when her voice still has to load.

Grace heard nothing while her mouth moved: "2 PM." lost its full stop, so the whole list was made as one 16-second piece
before a sound. `TextNorm` now keeps that stop (shared with the bedroom app, which gets it with its next build), lists
are written in short sentences, and her mouth waits for the sound. Names her dictionary lacks are respelled in syllables
(`Names.java`) instead of letter by letter. Grace confirmed the same day that she can be heard reading a list.

## The widget

Two by two on the home screen: `Widget.java`, `res/layout/widget.xml`, picture from `app/tools/widget-art.py`. A tap opens `TalkActivity`, which
shows nothing and brings her up listening, like the side button. It holds nothing of Grace's. Settings > Setup and connections adds it.

### Her bar on the home screen

`Bar` is a four by one widget in place of Google's search bar: tap it to type, or use its map pin (she asks what to look
for), sun (the rundown) or microphone. Samsung's home screen only puts Google's widget in the spot above the dock (the
override is read on Samsung's test phones only), so hers takes a row of icons, on the one page it is on. Google's goes away under Home
screen settings > Show search on Home screen > Search. Samsung gives a low row about 64 dp, hence the two sizes.

When you type, she answers in writing, without voice or microphone, and the box stays for an answer or the next request;
tapping her or the microphone goes back to talking. For tests: `ShellReceiver --es how type` or `find`, and `--es aloud`
together with `--es how find` for a spoken place.

## Phase 3: Hermes (started 2026-12-24)

What the phone can't answer goes to its own Hermes agent, `nyx-phone` on WiseOwl. Grace approved the house on 2026-12-24,
**without the front door lock**, and the lock later that day, with their fingerprint every time (below).

- **The house** (`hermes/phone-guard`, a Hermes plugin; `test_guard.py`): the app writes "unlocked" into the first line of a
  request only while the phone is; without it no house tool runs, whatever the model wants. Never a lock, never `ha_assist` (Home
  Assistant's own assistant can work the lock and ignores the device list), no command in a conversation that read the web (the
  app starts a new one for house words), only everyday services. 125 devices: the bedroom Nyx's list minus the lock. The house
  tools refuse to exist unless the guard's hooks are live (`install.py` patches this agent's copies of two plugins).
  After a change: `python3 hermes/install.py`, then `~/.hermes/hermes-agent/venv/bin/python hermes/reload.py`; no restart needed.
  **After a Hermes or plugin update run install.py again** and check a request marked locked is refused.
- **The front door** (`hermes/phone-door`, `Door.java`, `DoorActivity.java`): no model is involved. A message starting `[[door` is answered by
  the plugin before Hermes would call one. It gives out a number that works once for 90 s; the phone signs action and number with a
  key in its secure chip that signs once per fingerprint; the plugin checks that and calls Home Assistant for that one lock. Looking
  needs the phone unlocked, locking and unlocking the finger. `test_door.py` uses a pretend lock.
  **A new phone key** (new phone, or a fingerprint was added, which voids the old one): Nyx app, Settings > Setup and connections > Front door, then over USB
  `adb shell "am broadcast --user 0 -n house.owl.nyx.personal/.ShellReceiver --es door 1"` and put the key alone in
  `~/.config/nyx-phone/door-s25.pub`. There is no way to register one over the network. Deleting that file shuts the door path off.
- **House or phone** is a rule, `HermesWords.house`, `tests/house.tsv`. Since 0.14.0 what you chose under *Home Assistant* goes there directly, see below. Locked, she asks for the PIN and then carries on (30 s).
- **The agent** has web search, reading a page, weather, the clock, its own memory and the house. Its character is
  `hermes/SOUL.md` (copy it to `~/.hermes/profiles/nyx-phone/SOUL.md`; Hermes reads it on every message). Settings, notes and
  character from before: `~/.hermes/backups/nyx-phone-phase3-20261224`.
- **The way there** (`Hermes.java`) is always the tunnel over HTTPS, at home too, so the key never crosses Wi-Fi in the clear.
  **No address is part of the app** (since 0.12.2): you type it under Setup and connections > Hermes, as `nyx.example.com`, with the agent's name
  (it becomes `/p/name`; without it Hermes answers 404) and key and, for a Hermes behind Cloudflare Access, that client's ID and secret. Or she reads them from a file, `{"address", "key", "pass_id", "pass"}`, and
  deletes it. All of it is kept encrypted. A new address on another computer needs its own key. The key opens no other agent.
  A phone connected before 0.12.2 has the key but not the address: she asks for it. Done on the S25 on 2026-12-26, and Hermes answers there with Qwen4.
- **What leaves the phone:** the words said, the date and the time. Not messages, contacts, calendar or location. "What went to
  Hermes" in the app lists every one. Locked, nothing is sent. Numbers next to "code", "pin" or "password" are taken out.
- **Phone or Hermes** (`HermesWords.java`): rules first, then plain questions straight to Hermes, then the small model on the
  phone decides. For 5 minutes after an answer, talk that no rule knows continues that conversation.
- **Hermes can hand something to the phone** with one line, `[[do: text Sam saying …]]`. The phone's rules read it, only calls,
  texts, directions, places, timers, alarms, the calendar, music and apps are allowed, and it waits for a tap or a "yes".
- **Models:** see "Choice of brain" above.

Measured 2026-12-24 from WiseOwl, simple question / one that needs the web: Haiku 5.5 2.9 s / 4.8 s, Sonnet 5.5 2.8 s / 4.9 s,
Gemini 3.8 Flash 2.7 s / 6.3 s, Inkling 2 Mini 5.7 s / 17.8 s, about 20 s when it has to load first (12 GB, all in graphics memory). One run each.
**Since 2026-12-26 the model at home is Qwen4** (`qwen4-128k`), first in her list and the one every Nyx uses: WiseOwl now gives 48 GB to graphics, and it
fits whole. `phone-mail` uses it too, because only one model stays loaded. It needs thinking on: with "low" it returned an empty email in 7 of 8 tries, with
thinking off it skipped mails; with it on, 7 of 7 three times, seven made-up mails in 7 s. What you see in the app says "your home computer", never its name.

`tests/hermes.py` asks the phone where 100 requests would go: 93 the first time, 99 after fixes; fifty new ones 47, then 50.
`tests/HermesExam.java` checks what comes back. Conversations, the handed-over text, Hermes being down and a locked phone
were tried on the emulator. The S25 connected on 2026-12-24
and switched the Christmas tree by itself (8 s, Inkling). **Not tried yet:** by voice, on mobile data, the S25's own lock screen.

## Home Assistant, straight from the phone (0.14.0)

Lights, switches, fans, heating, blinds and TVs that you choose work without Hermes, so also when the home computer is off, and temperatures
and doors can be asked about. No model is involved. Everything else about the house (scenes, scripts, locks, "at ten") goes through Hermes as before.

- **Connecting** (`HouseActivity`, Settings > Setup and connections > Home Assistant): she looks for it on the Wi-Fi (`_home-assistant._tcp`) or you type its
  address. Then its own sign-in page opens in the browser, and `SignIn` catches the answer on the phone itself (`http://127.0.0.1:PORT/`,
  which Home Assistant accepts as an app's name), so no public web page is needed. A long-lived token works too; Disconnect can't end that
  one, Home Assistant's profile page can. Best is a user of her own that isn't an administrator. The pass is kept encrypted.
- **Not encrypted, so only at home.** Most homes have Home Assistant on plain http. The app as a whole still allows no unencrypted traffic; `HouseWire` has its own
  small client that goes only to private addresses, over the Wi-Fi, and only on a Wi-Fi with a name you connected her on (needs
  Location). Away it takes a second address, https only. Without one Hermes does it.
- **What she may touch** is decided in one place, `HouseGate`: only the kinds above. Never locks, alarms, sirens, valves, garage doors, gates, anything with
  such a name, hidden entities, or a switch, fan or blind on a device that has a lock. It is checked when you choose and again for each command, by what the
  thing is called and which device it belongs to at that moment. If that can't be found out, nothing is sent.
- **What you meant** is `HouseWords`, rules only. If more than one room fits, she asks. What isn't clearly something you chose goes to Hermes.
  A command that may have arrived is never sent twice or handed to Hermes; she says she isn't sure it happened.
- Only with the phone unlocked and only on a phone with a PIN. Not in the car.
- **Today** has a card for lights left on: when you are out (with an address for away) or from 22 to 5.

Limits: a plug that works a lock, has a harmless name and isn't tied to the lock's device can't be told from a lamp, so don't choose one. The names it watches for are English.
What an automation does when a light goes on, she can't know.

Tests: `tests/house-exam.sh` (357 of 357 for the words and the gate, 65 of 65 for the network part). `tests/house-server.py` is a made-up Home Assistant with traps
that logs BREACH when one is reached. On the Android 14 emulator against it, 2026-12-26: signing in through the browser, tokens, choosing, asking, a locked
phone, no PIN, no Wi-Fi, no Location, an expired and a cancelled pass, errors, a slow answer, renamed things, the car. One trap was reached
once: with the list on the phone changed by hand, a plug on a lock's device was switched, because its device was checked only when choosing. Now it is
checked each time, and the same try is refused. On the S25 with a real Home Assistant the same day, by its owner: signing in and switching a light work, three
commands of about 0.25 s each. **Not tried yet:** an https address from outside, and anything but lights in a real house.

## Phase 4: email and the morning rundown (0.6.0)

| Say | What she does |
| --- | --- |
| "Any new emails?" | Reads out the ones that need you, then who else wrote |
| "Read the email from Dana", "find the email about the lease" | A short one word for word, a long one summed up |
| "Reply saying I'll sign it tomorrow", "email Priya and tell her..." | Writes a draft and opens it on the screen |
| "Make it shorter" (with a draft open) | Rewrites it. "Send it" only points at the button |
| "Good morning", "give me my rundown" | Weather, today's calendar, new texts, email that matters |
| "Set my rundown for 7:30" | A quiet notification each day that says nothing about your day; tap it to hear it |

- **Sending** happens in one place, `DraftActivity`, from a real tap on Send. If the line breaks while sending, she says she can't tell and doesn't try again.
- **Mail is only ever text.** `phone-mail` answers inside Hermes before any agent runs: it gives the text to WiseOwl's own model with no tools, and gets back sentences. Hermes itself has no email tool.
- **On the way** mail is sealed (AES-GCM) with a key only the phone and WiseOwl hold, so the tunnel and Hermes' own records see scrambled text. Login codes are blanked on the phone when a mail is read out and in what the model wrote.
- **Rights at Google:** `gmail.readonly` and `gmail.send`. She can't delete, move or forward.
- **An answer that goes to another address** than the mail came from gets a warning on the draft.

Connecting: each Google account makes its own client in "Personal mode" (console.cloud.google.com/auth/overview/personal, type Desktop app) and turns on the Gmail API in that project; such a client works only for the account that made it. Then `hermes/gmail-connect.py --name <name> <file> <file>`, sign in once per account, `ANDROID_SERIAL=<phone> hermes/gmail-connect.py --push`, and pick the file in the app (button 7). A later file adds its account to the ones already on the phone.

Tests: `app/test-mail.sh`, `app/tests/mail.tsv` and `mail-second.tsv` (44 of 50 at first sight, before fixes), `hermes/phone-mail/test_mail.py`. On the emulator with a made-up mailbox: reading, drafting, changing, sending by tap, a broken line, a signed-out account, WiseOwl's model down, a planted "forward this" mail, and a locked phone. Both real accounts connected and were read on the S25 on 24 December. She sums up the newest 12 and says when there are older ones, or when the model skipped one. **Not tried yet:** sending from a real account, and the notification at its own time.

### Install

```bash
export ANDROID_SERIAL=<serial>
nyx-personal/app/build.sh --install
nyx-personal/app/build.sh --models    # her voice and the small model, 1.6 GB, once; or let the phone download them (Guided setup)
```

Then open **Nyx** on the phone and do its steps. The signing key is in `~/.config/nyx-personal/`; back it up.

## Phase 0: the test app

Taken off the phone on 2026-12-26, with `cast-test`; `build.sh --install` puts either one back.

`phase0/` asks the phone nine questions before anything else gets built. It has no internet permission. Results stay
on the phone as counts, timings and yes or no: never a message, a number, what you said, or where you are.

| # | Question | Where in the app |
| --- | --- | --- |
| 1 | Does the side button open her over other apps and on the lock screen? | Hold the side button |
| 2 | Can she read RCS chats, received and sent? | Read recent messages |
| 3 | Does a text she sends go out as RCS? | Say "text myself saying hello" and tap Send, or use Send one test text |
| 4 | Does the Samsung clock set and dismiss without opening? | The three clock buttons |
| 5 | Which on-device model is best? | Not in this app yet |
| 6 | How fast does she listen and answer? | Hold the side button and speak |
| 7 | What does "Hey Nyx" cost in battery? | Run both battery tests, unplugged, for equal times |
| 8 | Does she survive a normal day? | Leave her as the assistant for a day |
| 9 | Location, Maps search and navigation from the panel? | Find tacos and Navigate, also when locked and in the car |

She understands a few spoken requests: a timer, an alarm with AM or PM, your latest message, texting someone, finding a
place, and navigating. A text shows a card with the name, number and words, and only a tap on Send sends it. Anything else gets repeated back. She only reads messages while the phone is unlocked. The wording is
checked by `phase0/test.sh`, and the same requests can be sent from the connected computer, without the voice:

```bash
adb shell "am broadcast -n house.owl.nyxprobe/.ShellReceiver --es say 'set a timer for 5 minutes'"
```

**To revisit** (Grace moved on to Phase 1 on 2026-12-24 with these open):

- Question 3: a text to another person. One to the phone's own number went out as RCS.
- Question 4: whether dismissing an alarm needs a tap in the Samsung clock.
- Question 5: the on-device model comparison. Qwen3.5-2B until then.
- Question 7: the battery test without listening. With it: 2.68 h, about 1.8% an hour for the whole phone, roughly half
  of it hers by Android's estimate.
- Questions 8 and 9: a normal day, and Maps with the car.

Question 6 uses the phone's own speech recognition and voice, so it is a first estimate, not Nyx's final speed.

### Install

1. On the phone: turn off Auto Blocker (Settings > Security and privacy), turn on Developer options and USB debugging.
2. Connect it to the computer, accept the prompt on the phone, and find its serial with `adb devices`.
3. `ANDROID_SERIAL=<serial> nyx-personal/phase0/build.sh --install`
4. Open **Nyx Phase 0**: allow the permissions, then choose it as the assistant.
5. If long-pressing the side button still opens something else, set it to the digital assistant in
   Settings > Advanced features > Side button.

To go back, choose Google as the digital assistant again, or uninstall the app. Turn Auto Blocker back on afterwards.

### Results

```bash
adb -s <serial> exec-out run-as house.owl.nyxprobe cat files/results.jsonl
```

## Phase 5: "Hey Nyx" and her mistakes (app 0.7.0)

**"Hey Nyx"** (`WakeService`, `voice/HeyNyx`, `brain/WakeWords`) is off until switched on in the app (button 9) or by voice while unlocked
("listen for hey nyx while charging / in the car", "stop listening for hey nyx"). Modes: while charging; or while charging and with a car, headset
or Bluetooth speaker connected. Off the charger it stops at 20% battery and in power saving. "All day" is not offered until its cost is known.
`Assistant` holds the receivers, so the rule is checked whenever the charger, screen, battery or audio devices change, and after a restart.

- The model is the house's `hey_nyx` at 0.95. It misses about a quarter of synthetic voices (see `wake-words/README.md`) and more with noise.
- On a call the last 1.3 s of sound and what follows go through a pipe to the phone's recognizer, so name and request can be one breath. The
  recognizer ends early after the name alone; `WakeService.again()` then goes on with the same sound. A pause of 1.1 s ends the request; 6 s of
  nothing closes the panel without a word and counts as "idle", which is mostly false wakes.
- Phones write her name as Nicks, next, Mix, Phoenix, Paynex...; `WakeWords.strip` takes that off (`WakeExam`, in `test-mail.sh`).
- Android's green microphone dot is lit all the while, and there is a quiet notification with Turn off.

**"That was wrong"** (`Mistakes`, button 10) keeps the previous request's words on the phone, to read or delete there. The two-week test that
counted requests and misses was closed on its third day, 2026-12-26, and left the app in 0.11.1: 34 requests, 1 she didn't catch, none marked
wrong, 11 calls with "Hey Nyx" and none of them false.

**Battery** (`Drain`): stretches of 30+ minutes with the screen off and
no charger, with and without listening; shown under button 9 once there are three hours of either. This replaces the separate comparison night,
but "without" fills up first: "with" needs a car or headset, away from the charger. On 2026-12-26: 0.9% an hour without listening (over 12 hours),
against 1.8% in the one night with (Phase 0), so listening costs about 1% an hour.

**Tested** on the emulator with recordings: name and request in one breath, with pauses of 0.3 and 0.6 s, name alone, speech without the name, a
locked phone with the screen off, plugging in and out, a restart, switching assistants, both dialogs. **Not tested:** the S25's real microphone, a real
car or headset, the battery measuring over real hours, the false wake rate in daily life. The S25's recognizer gives only one guess, so
choosing among alternatives can't help the spoken score.

`am broadcast ... --es wake file.pcm` plays a recording from files/hear in place of the microphone (she does what it says); `--es wrong 1` lists
the marked mistakes.

## In the car (app 0.9.0)

"Hey Nyx" with Android Auto connected and the phone dark, locked and out of reach. Android Auto has no place for another
assistant: the button on the wheel and the car's own microphone stay Google's. So she listens through the phone's microphone and
answers through the car's speakers, with nothing on any screen but the route in Google Maps.

- **`Car.java`**: Android Auto itself says when it is connected (`content://androidx.car.app.connection`). The drive also has to be
  yours: the phone unlocked no more than 30 minutes before the car connected, or during the drive, and no more than four hours ago.
  Otherwise she does only what a locked phone allows. A restart forgets it.
- **`Driver.java`**: the same `Hands` as on the screen, but every card becomes a question. Two soft notes mean it is your turn. She waits
  for Maps to finish talking. "Hey Nyx" while she talks cuts her off.
- **The driving list** (`Hands.driving`): directions, places, calls to contacts, texts, timers, alarms, play and pause, the time,
  questions for Hermes. The house, the door, email, the calendar, contact cards, new numbers and apps wait until you're parked, even with
  the phone unlocked. Hermes is never told the phone is unlocked, so its house tools stay shut.
- **Texts**: she reads it back and sends it only on "send it" (`brain/CarWords.java`). "Yes" alone isn't enough. After silence or
  two unclear answers it becomes a quiet notification that opens it in your messages app. She says who a message is from before she
  reads it, and hides login codes. "Private mode" keeps texts quiet for the drive.

Tests: `tests/car-exam.sh` (76 answers: what counts as a yes); `tests/drive.py` (26 talks, typed, on the emulator with a pretend car, phone locked
and dark); `tests/drive-make.py` makes whole talks as recordings, played with `--es wake`. `--es rehearse on` goes with every
test on a real phone: for ten minutes nothing is sent and nobody is called.

**On the real phone (Android 17, Google's Desktop Head Unit, 2026-12-24):** Android Auto's connection is noticed, her voice goes to the car's
guidance channel, and with the phone locked Maps opens on the car's screen, counts down and starts guiding. A loose name ("the
airport") gets a list to tap there, so in the car she looks the place up herself, says which one and how far, and hands Maps that one
(`Around.to`). Without the search (no key, or the day's 32 are used up) the list is what you get.

**Not tried yet:** that lookup on the real phone (the day's searches were used up; the link it sends does start by itself), a real car, a
real purse. In made-up recordings she hears her name through heavy muffling, or over road noise, but misses it in two of four that have
both. The purse recording is one of the misses.

## Casting to a room (app 0.11.0, volume 0.22.0)

What other apps play on the phone goes to a room's speakers, through that room's own design: the *Phone cast* block of owl-node (`cast`) is wired
where the music joins, so its volume, ducking and limiter apply. "Cast this phone to a room" is in the app, and *Nyx cast* is a tile for the
quick settings.

A room whose machine also has a TV (owl-node's *Screen* block) offers **screen and sound** too: `CastPicture` sends the screen as HEVC beside the
sound, the TV switches to it, and goes back to what it showed when the cast ends. The phone stays awake for it, and locking it ends the cast.
Notifications show on the TV as on the phone; Netflix and the like stay black.

Android asks at every start, and its question speaks of the whole screen. With **sound only**, only the sound is taken: `CastService` never makes a virtual display,
which is also why it goes on when the phone locks (`cast-test/README.md`). Spotify stays silent and Netflix refuses.

- **The phone goes quiet, the room doesn't.** The sound is taken before the media volume, so that is muted for the cast and put back after it,
  unless you turned it up yourself. While she is open she gets it back, because she speaks at that volume too.
- **The volume buttons turn the room** (0.22.0), and Android's own bar shows its level. That is the level of the cast only: what else plays in the
  room, and the room's own volume, stay as they are, so 100% is as loud as the design lets it be. It is remembered for each room. The slider on the
  Cast screen, *Quieter* and *Louder* on the notification, and "turn it down", "set the volume to 40" or "mute" change the same level.
  How: `CastKeys` is a media session with a remote volume. Android 14 gives such a session the buttons only while its app also plays on a media
  route of its own, so `CastRoute` makes one for as long as the cast lasts; no sound goes that way. A video app in front can still claim the
  buttons for itself. The press then lands on the phone's muted volume, which is kept a little above zero so that both ways show; `Cast.pressed`
  passes it on and has Android show the room's bar.
- **The way back.** A broken line is tried again for 30 seconds. If another phone takes the room over, this one stops and says so.
- **The key.** Phone and node prove to each other that they have the same key. It comes over the cable and is never typed or shown; the app encrypts
  it and deletes the file the next time it opens:

      ssh NODE cat /etc/owl-node/cast.key | adb shell 'cat > /sdcard/Android/data/house.owl.nyx.personal/files/cast.key'

`CastWire` is the line itself, without Android. Tests: `app/tests/cast-exam.py` runs it against owl-node's own receiver. On the emulator, whose
network can't see the house, `am broadcast ... --es cast "Name,PORT[,SCREEN PORT]"` makes up a room on the computer; `--es cast state` and `--es cast stop` work on
the phone too. Tried there: a tone with the phone muted and its screen off, a node that restarts, Nyx opened in the middle, another phone taking over. On the S25 with Loud-Owl, 2026-12-26: YouTube played in the
living room, and a tone too quiet to hear arrived for 42 seconds without one break, the last 24 of them with the phone locked. Sleepy-Owl got its block the same day;
the tone came through from the computer. The volume on an Android 14 emulator, 2026-12-28, with a made-up room
that measured what arrived: the buttons over Nyx's own screens, the home screen and a page playing in Chrome, quick presses, a second cast, the pause key still going to the player,
asking her, and the phone's own volume afterwards. **Not tried yet:** the volume buttons on the S25 and with its screen off; an
hour or more with the phone locked, and Jellyfin and Symfonium through the cast itself (both can be captured, see `cast-test/README.md`).

## Her looks and her thinking (app 0.8.0)

Two sets of head-and-shoulders pictures, `app/faces/nyx` (colorful) and `app/faces/goth` (from Grace's style sheet, number 04). Changed under
button 11 or by voice ("switch to your gothic look", "change your look": `brain/LookWords`); the widget follows. `Face` thinks in poses: finger
on her chin first, then hum, "ooh", puffed cheeks and daydream in turn, with doodles (dots, notes, steam, hearts) drawn in code, and "got it!"
when a model's answer comes after more than 1.2 s, not when it is an error. Tapping her in the app plays it all. With Android's animations off
she holds still.

**Since 0.25.0 she is animated**, in both looks: she tilts her head to listen, thinks with a hand at her chin (another way when it takes long), shows that
she has the answer as soon as it is there, while her voice still works out how to say it, talks with small moves in two ways by turns, and looks about
her now and then while she waits. Her mouth is still a patch, laid where her own (shut) mouth is in each frame and turned with it, and opens by how loud she is (`face/Lips`, shared
with the bedroom Nyx, as is `face/Moves`, which finds the way from one move to the next). `Film` reads the frames a third of a second ahead. Colorful Nyx keeps
her dots and sparkles; gothic Nyx does without: her look says it. With less movement asked for, or built without the frames, she is the still pictures above.

`art/moves.py` makes them: `pictures`, `make goth- nyx-` (videos with Gemini, about $0.07 a second; the limit is the one in `owl-avatar/art/gemini_motion.py`), then
`frames`. They are 640 px, 24 a second, about 78 MB for both, outside git in ~/Desktop/Avatar-images/animation/devices/small; `app/build.sh` puts them in
the app and says so if it finds none. Test: `app/tests/film-exam.sh goth`, and `nyx`. Not seen on a phone yet.

`art/faces.py make SET NAME...` draws candidates with Gemini (key from GEMINI_API_KEY) into ~/Desktop/Avatar-images/nyx-phone-faces,
`art/picks.json` says which are used, and `art/build.py` cuts them out. Eyes and mouths are patches on the resting picture, so nothing else moves
when she blinks or talks. The bedroom Nyx's pictures are no longer in this app.

**Her earring** is not in the pictures: Gemini draws a new one each time. `art/build.py` puts the bare earlobe back (JEWEL) and `Face` hangs one
sprite there that swings with her, with her hand in front of it in the daydream pose. Colorful Nyx wears the bedroom Nyx's hoop. Gothic Nyx wears what Grace picked on
2026-12-24: the garnet brooch (set B) and the ear cuff with its chain (set D). Brooch, cuff and stud are one drawing laid into every picture, behind
her fingers where they cover it; the chain is a sprite hung at both ends (`Face.chain`), so only its middle sways. The six sets are goth/jewel-*.
`places.json` next to the pictures remembers how each one lines up; delete it to measure again.
