# owl-node changelog

The engine (the `owl-node` image, `install.sh`, the designer pages). The Home Assistant add-on has its own:
[owl_designer/CHANGELOG.md](../owl_designer/CHANGELOG.md). Versions are shared: one `X.Y.Z` for both.

## Unreleased

## 0.15.0
The first release since 0.12.1, and it holds everything below it down to 0.13.0 as well. **If you run 0.12.1 or older, update: those versions let
any machine on your network, and any web page open in a browser there, change the house's audio** (fixed in 0.14.0). Update the hub first, then
the other machines.

What is new, in short:
- **Installing is one download.** The image is ready-made for a PC and a Raspberry Pi; nothing is compiled on your machine.
- **A new machine joins with one pasted line**, and sets up the TV on its HDMI too.
- **Pictures as well as sound:** computers, cameras and phones on any TV, wired on the canvas like audio.
- **Nyx**, a voice assistant with a room of her own, who says so when she can't answer.
- **Steadier sound** when the network is busy, and a designer that shows the house machine by machine.
- **Every machine shows its build**, and the designer says when one runs other code than the hub.

**When you update:**
- **The hub gives every older node a key of its own** within a minute. Nothing to do. (Going back below 0.15 afterwards means putting the
  old version on every machine and adding the nodes again.)
- **A hub's copy on its nodes no longer holds the house key and the cameras' links.** To replace a dead hub you add the nodes again (one pasted
  line each) and paste the camera links again, unless you keep a copy of its `/var/lib/owl-node`.
- **Restoring a backup through the API needs the hub's pairing code** (`install.sh` sends it by itself).
- **The Nyx phone block's key and token files** must be in `/etc/owl-node` and end in `.key` and `.token`, as they are by default.

In detail:
- **Closed: ways for a machine on your network to get secrets out of the hub.** A design could name any file as the Nyx phone's token and have it
  sent to an address of its choice (Home Assistant's token among them; only in versions between 0.12.1 and this one). A machine that only said it
  was a node could be given the house key and the camera links. A made-up entry in the NMOS registry could make the hub read pages only it can reach.
  The house key is now never handed out, and used only towards a machine that has just proved it holds it. The nodes' new keys are made from another
  secret, so a former node cannot work them out (`tests/test_secrets_stay.py`). Once a node has proved its key, nothing goes to another machine at its
  address: no key, no share, no backup; it has to be added again with its pairing code. Still open until there is a login: someone on your network can have
  the phone's announce token sent to them, which lets them make that phone speak, as the hub already does for anyone there.
- **A node takes changes only from its own hub's page, not from any web page** (port 8360; other NMOS controllers in a browser: `OWL_ALLOWED_ORIGINS`).
  The names of SRT streams are checked before they get near a video pipeline.
- **The pasted line also updates a machine** that runs another version than the hub, and keeps its name and streams.
- **`install.sh` says more and guesses less:** the download shows its progress; when it fails for want of internet, it stops instead of compiling for half
  an hour; the sound server is checked first; `--dry-run` hides the MQTT password; the last version's settings stay in `.env.old`; a "no" to starting at
  boot is kept, as are the network interface, a "no sound clock here" (`--ptp none`, which now also turns off the one that ran; give it once more with this update) and names with a `#` or quotes in them; and `--remove` takes the sound clock's
  service with it and keeps your settings in one folder.
- **The programs for a TV keep to two processors** away from the sound, showing a computer included, where the machine has four.
- **Updates and restarts are 10 seconds quicker per machine:** the engine ends when asked instead of waiting to be killed.
- **Licences of others** are listed in [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md): the wake word models are not for commercial use.
- **Each machine says which build it runs.** Two builds can carry one version number, such as a fix tried in one room. Every machine now reports a
  short code made from the program itself (`build` in its status, in the Network page and in the inspector); the designer's card and the strip
  under the toolbar say "another build" when a machine differs from the hub.
- **A release is installed before it is published.** CI runs a newcomer's `install.sh --hub`, an update and a removal on clean amd64 and arm64
  machines (`tests/fresh-install.sh`), and downloads the published image without a login.
- **She says when she can't answer.** When something went wrong after a question, a room's Nyx only showed it on her face. She now says "I can't reach my
  brain right now. Give me a minute and ask me again." after an error, when Home Assistant goes away in the middle of a question, and at her wake word or a
  tap while it is away; "Sorry, I didn't get an answer in time." after 45 s; and "I have an answer, but my voice isn't working right now." when only the
  speech is missing. The lines are recorded ahead of time by the Voice assistant's own TTS, so they need neither at that moment, and a tap stops them.
  `OWL_VOICE_LOST_SAY`, `OWL_VOICE_LATE_SAY` and `OWL_VOICE_MUTE_SAY` change them (`-` for silence).
- **The hub keeps camera links to itself.** An RTSP link holds the camera's password, and the API gave it to anyone on the network with the design, the
  draft, the history and the downloaded backup. All of these now have a stand-in (`rtsp://<camera>/#hidden:<code>`), which the hub turns back into the
  link when the design is saved, deployed or restored there. The designer shows the camera's address and takes a new link, but cannot show the saved one.
  An exported design or a downloaded backup opened on another hub asks for each link again. So do the copies that paired nodes keep. MediaMTX's and GStreamer's error messages are cleaned of the link too.
- **The sound clock no longer jumps when the network is busy.** A large copy or download anywhere on the network could hold up the clock messages, and a
  machine that follows the hub then jumped by up to seconds and ran at the wrong speed until it was quiet. It now rides through (at most 100 ppm of
  correction; a jump only above 5 s). Re-running `install.sh` brings the new settings to a machine that has the clock already and keeps the old file as
  `.cfg.old`. After the hub was away and its clock moved, `owl-node-ptpstat` puts the others right within a few minutes.
- **The clock light means something.** It used one reading against a limit of 1 µs, so healthy machines were yellow most of the time. It now uses the middle
  value of 10 seconds and turns yellow above 0.1 ms. A machine whose clock messages were held up for 10 s or more in the last day gets a note that says when.
- **A re-run of `install.sh` keeps the Home Assistant address and token.** It wrote `.env` without `OWL_HA_URL` and `OWL_HA_TOKEN`, and the Compose
  file did not hand them to the engine, so the list of rooms and switching TVs stopped working. A setting that is in `.env` twice is now read as
  Compose reads it (the last line counts), and `--dry-run` does not show the token.
- **One card for what the Nyx app casts.** *Phone cast* is now **Nyx cast** and has a picture beside its sound. Its picture goes into the new *Nyx cast*
  input of the Screen on the same machine, and that wire lets phones onto that TV (the switch *Phones may cast their screen here* still turns it off).
  Saved designs get the wire by themselves (design version 2), so casting goes on as before; nodes and the app need no update. An engine from before this
  refuses a design with such a wire. The Network page shows each card as a column of the Video grid, where a click allows or stops it, and in a list with
  where its picture and sound go and whether anything arrives.
- **A machine joins by itself.** **Devices → ＋ Add a machine…** shows one line to paste on the new machine: a one-time pass, good for half an
  hour. The line installs owl-node with the hub's own installer and code (on top of the published image, so nothing is compiled there), offers to
  install Docker when it is missing, and joins the machine; the designer shows how far it is. No address and no pairing code to type, and no
  two machines with one name. Adding by address and code is still there (**By its address…**).
- **The same line sets up a TV.** With a TV on the new machine's HDMI, it also installs what shows pictures there (`screen/install.sh --get`; Moonlight on a
  Raspberry Pi from its makers' signed source), and the designer asks **Which TV is this?**. The input comes from the cable: a node reads the TV's name
  and HDMI number from its EDID (`dsp/hdmi.py`) and the hub finds what Home Assistant calls it. Adding it makes the Screen block and its sound wire in the
  running design. An input that is renamed later in Home Assistant is still found by its number. `screen/install.sh` no longer needs a Jellyfin address.
- **Each node has a key of its own.** It is made from a secret of the hub and a random value, so a node no longer holds the key to the others, and the
  hub backup it keeps does not carry it. Nodes added earlier are given theirs by the hub.
  Restoring a hub from a node with its own key means adding the nodes again.
- **`install.sh` works again on a machine that never had owl-node.** Since 0.14.1 it ended there without a word (reading the last install's
  settings), and also on a network without a default route. When it does stop it now says at which line.
- **The Network page routes the TVs.** Its Video grid now has a row for every Screen block and a column for every computer, camera and TV that can be
  followed. A click puts a source on a TV at once (`POST /api/dsp/picture`), as what that TV rests on, so casts still take over; a missing wire is
  added to the running design. Only that Screen's process restarts, and an unfinished draft gets the same change instead of being set aside as
  out of date. A Screen's machine also says whether HDMI is plugged in and why a picture does not arrive (update the TV's machine for that). The
  old grid for SRT and JPEG XS streams shows only when a node has any.
- **Screens show cameras and each other, and look after their TV.** An RTSP block's picture can be wired into a Screen: the TV's machine plays the
  hub's relay of it (SRT), so the camera's link stays on the hub. One wired camera can be the Screen's pop-up, in a corner over what is on, when
  *Show the pop-up* is pressed (a button in Home Assistant). A Screen has a picture output for another Screen, which then shows the same: it opens the
  same computer or camera itself, and a phone's picture comes from the first machine (tcp/10740, the cast key). Each Screen says what is on
  (tcp/10741), which Home Assistant gets as a sensor. A Screen that names its TV in Home Assistant turns it on and to its input when something is
  cast or chosen; `OWL_HA_TOKEN` then needs to be allowed to control that TV. Nodes need `owl-node/screen/install.sh` run again.
- **Pictures have wires: the Computer block (`computer`) and the Screen block's inputs.** A computer that runs Sunshine is a block with a picture
  output; wired into a Screen it becomes one of that TV's choices, by its name, in the designer, Panels and Home Assistant. The TV's machine opens
  the picture itself while it shows it, as `owl-screen-computer@…` (`owl-node/screen`), a service whose address and settings are checked on both sides.
  The Screen also has a sound output, and two switches for whether phones and Jellyfin may cast there. A Screen without picture wires that says
  "Media Machine" keeps starting the house's own Moonlight launcher.
- **Screen block (`screen`).** Decides what the TV on a machine's HDMI shows: the Media Machine's stream, a Jellyfin player that phones cast films
  to, a phone's screen, or nothing. On Automatic, the latest thing cast takes over while it lasts and the Media Machine comes back afterwards.
  A phone's screen comes from Phone Nyx to `owl-node/screen/phone.py` (HEVC on tcp/10740, the cast key, announced as `_owl-screen._tcp`). The programs are services of the
  desktop's user, installed by `owl-node/screen/install.sh`; the block starts and stops them over the user's D-Bus socket, and only the ones named in
  `owlnode/dsp/screen.py`. One per machine. The setting is a select in Home Assistant.
- **DLNA player block (`dlna`).** The room shows up as a player in music apps such as Symfonium. The app sends the address of the music and this
  machine fetches and plays it (GStreamer), so the phone is free. Play, pause, seek, volume, mute and the next track without a gap. It runs on the
  hub or on any node: SSDP on udp/1900, control on tcp/10730. DLNA has no keys, so anything on the network may play there; it takes only http(s)
  addresses that are not this machine's own, sends events only to whoever asked for them, and logs no addresses (they can hold access tokens).
  Sound and silence reach PipeWire at one even pace: letting the tunnel run dry between songs made each start up to 0.8 % fast.
- **Phone cast block (`cast`).** A room that Phone Nyx can cast to: what other apps play on the phone arrives here as a source, to be wired like
  music. It runs on the hub or on any node, says which room it is over mDNS (`_owl-cast._tcp`) and listens on tcp/10720. Phone and node each prove
  that they hold the key in `/etc/owl-node/cast.key` without sending it (`umask 077; openssl rand -hex 32`, readable by the container's user; the
  same key on every node a phone may cast to). The sound itself is not encrypted on the network. The newest phone wins and the one before it is
  told so. The protocol is described in `owlnode/dsp/cast_audio.py`.
- **The recorder behind her listening runs with real-time priority.** `pw-record` (`owl-voice-mic`) ran as an ordinary
  process, so the audio blocks pushed it aside and it missed about nine 2.7 ms cycles a minute on the hub, each a gap in
  what she hears; at priority 70, below the blocks' 83, it missed none in 7 minutes. Without the right to it, it logs one line and listens as
  before.
- **"Hey Nyx, stop" in one breath.** The on-device wake word fires a moment after the word ends, and only the mic after
  that went to speech to text, so a command said straight on lost its start: "stop" came back as "top", "snooze for"
  as "news for". Now the last 0.3 s before the detection go first (`OWL_VOICE_PREROLL`, 0 turns it off; longer brings
  the end of her name into the sentence). A tap has none.
- **She listens harder while an alarm rings.** While a Sound player block plays (`alarm1`) or a timer rings, a
  microWakeWord model needs a score of 0.6 (`OWL_VOICE_RING_CUTOFF`) in place of its own cutoff (0.95 for Hey Nyx). The
  alarm sounds themselves score 0.14 at most; people talking all the time wake her about twice in ten minutes, which
  snoozes the alarm. A Sound player block counts for the hub's original satellite only, a timer for its own.
- `GET /api/dsp/sounds` also gives `quiet_since`: when each Sound player block last went quiet.
- **A tap cancels her listening (`voice.cancel`).** A trigger control on every voice block: it ends the run now —
  closing the command stream, keeping the on-device wake word's mic open — and then drops what Home Assistant still
  sends for that run (`transcript`, `synthesize`, `audio-start/chunk/stop`, an error) for ten seconds or until the
  next run, so a half-heard sentence is never answered. Wyoming has no abort, so HA does finish the run on its side;
  measured on the hub: HA sent a transcript, a reply and its audio, and the satellite played none of it, one log
  line per kind dropped. Nyx's screen taps it while she listens (`owl-avatar`), as the phone's face does.
  **A cancelled run is still HA's run:** a new run started while HA is finishing one is the failure this file has
  warned about since 2026-12-04 — HA's satellite then sits in `listening` and later runs get no audio at all
  (2026-12-22, the evening this control landed: a run 3 s after a cancel did exactly that). So `ptt`, a tap and a
  wake word are all refused while `CANCEL_SETTLE_S` (6 s) has not passed *and* HA has not finished the cancelled
  run (its reply's `audio-stop`, or an `error`), and they say so. If it ever does stick, dropping the Wyoming link
  clears it: `docker restart owl-node-dsp-1`.
- **A Nyx's room has other names, and a reach (`aliases`, `scope`).** `aliases` are the words that also mean her room
  ("bedroom, our room"); a request that names one is about this room, from anywhere in the house. `scope: house` lets
  "all the lights" spoken here reach the whole house instead of being refused. Both travel with the room: the voice
  satellite publishes them in its status, `GET /api/dsp/rooms` answers them, and the hub publishes them **retained** on
  `owl-dsp/<hub>/rooms` so `owl_router` inside Home Assistant learns the design without being told the hub's address.
  The compiler warns when aliases point at no room, when a reach is asked for without a room, and when one word means
  two rooms. The router merges the design's list with whatever was configured by hand (`room.context()`), so an old
  install keeps working.
- **The designer shows the room on the Nyx card, and Check flags a room Home Assistant does not have.** The card carries
  the room as a badge (and "may reach the house" when it does); Check compares every voice block's `area` with Home
  Assistant's rooms — asked, not guessed: with no answer it says nothing rather than something untrue.
- **A Nyx's room is picked from Home Assistant's list, not typed (`GET /api/dsp/ha/areas`, `options_from: ha_areas`).**
  The Room field of a Nyx block is now a picker of the areas Home Assistant actually holds — the one field whose typo
  silently breaks location (she would stand in a room nobody is in). Home Assistant has no REST endpoint for its area
  registry (`/api/areas` is a 404; registries are WebSocket-only), so the hub reads it through `/api/template`, which is
  REST, with a tab-separated template; the answer is cached a minute, `?fresh=1` is the designer's ⟳. The token is
  `OWL_HA_TOKEN` and never appears in an error. With no token, or no Home Assistant, the field falls back to free text
  and says why: a screen with no list is still a screen.
- **The designer can make her speak on the phone, and shows whether the screen is there.** A phone block's inspector gets
  "The phone now": whether the handset answers (its open `/health`: build, battery, uptime), and a one-line box with
  **Say it** that announces through the block — the phone's refusal is shown in the phone's own words (`503 her voice loop
  isn't running`), because that is the phone's state, not the hub's error. A face block's inspector gets "The screen now":
  which program is beating and how long ago, or that it is not asking.
- **The phone can be told to speak (`POST /api/dsp/announce {block, text}`).** The Nyx phone block carries the phone's
  own address and the file holding its **announce token** — the phone's least-privileged token, which can make her speak
  and nothing else. The engine collapses the whitespace, refuses more than the phone's 300 characters where the sentence
  was written, reads the token once, never logs it and never puts it in an error, and passes the phone's own refusal
  back verbatim (a 401 means the file is not the token this APK was built with). `GET /api/dsp/phone/<block>` asks the
  phone's open `/health`, so the designer can show whether it is there without a token. Verified to the phone's door: a
  real announcement reached the handset and came back `503 her voice loop isn't running` — the phone declining, in its
  own words, which is what its own announce-without-the-conductor change answers.
- **The face is a node (`face`, engine `client`).** A program that belongs to a block but runs on a desktop: no ports,
  no process on the hub. The block carries the parameters the screen should run with — the Nyx it follows, the alarm
  block that rings, the entity that carries her mood — and `POST /api/dsp/client {block}` answers with them plus that
  assistant's room and port, from the deployed design. The call is also the heartbeat (`GET /api/dsp/clients`, stale
  after 90 s), so the designer can show the screen as present. The compiler refuses a face that follows something which
  is not a Nyx, and warns when it follows nothing. owl-avatar asks at start when `OWL_AVATAR_BLOCK` is set, and keeps its
  env file when it cannot (a screen that cannot ask is still a screen).
- **The phone is a node (`nyx-phone`).** The phone is on Wi-Fi and asleep until its own wake word fires, so it cannot
  speak PipeWire; the hub terminates its audio instead. `owlnode/dsp/phone_audio.py` listens on the block's port and,
  for the length of one turn, carries the phone's microphone into `owl-<id>-mic` and everything wired into
  `owl-<id>-spk` back to the phone (`NYX1 <key> <rate> <channels>`, mono upmixed to 48 kHz stereo, a bounded reply
  queue that drops the oldest audio, and the sink drained whenever no phone is connected). The tunnels carry
  `PR_SET_PDEATHSIG` and SIGTERM is handled, so a stopped block leaves no orphan nodes. Verified against the live
  graph: 1.2 s of 440 Hz from a fake client arrived at the node at exactly the amplitude sent; 1 s of 660 Hz played
  into the sink reached the client as 193 KB.
- **Nyx is a block (`nyx`).** The house's assistant as a block of her own: a Voice assistant with a **room**. Same
  ports (`listen`, `reply`), same satellite machinery, same `voice.*` controls as `assist`, plus `area` — the Home
  Assistant area she stands in, which is what makes "turn off the lights" mean this room (the satellite's HA device
  gets the area, `owl_router` reads it off the satellite that heard the request, and `nyx/room.py` resolves the
  sentence inside it). Deploying a Nyx with no area warns ("a Nyx needs an area"), and so does a second Nyx in the
  same room. Converting an `assist` block to it is a type change in place: identical id, label, port and `area` keep
  the HA device, its pipeline assignment and every wire.
- **A stream stuck in the PipeWire graph is a health issue (`stalled`).** On 2026-12-05 the hub's unicast sender to
  Sleepy-Owl stopped sending while PipeWire still called it "running" with no error: bedroom voice replies went quiet
  and every check stayed green, because a unicast stream has no packet counter (a second socket on its port would take
  PipeWire's packets). The audio role now reads `pw-top` every 5 s: a sender or receiver whose ERR count (cycles the
  graph found it unfinished) rose at three samples in a row, by 20/s or more each time, is `stalled` in
  `/api/dsp/health`, the Home Assistant "Needs attention" sensor and `/metrics` (`owl_health_issues{kind="stalled"}`,
  `owl_tx_stalled`, `owl_tx_graph_errors_total`). An xrun burst or a slow trickle is not.
- **A unicast receiver that gets nothing is `silent`.** The receiving node reads its own PipeWire: the rtp-source's
  "error while finishing IGMP recovery for 0.0.0.0" (logged every 35 s while nothing arrives, about 40 s in) and its
  `rtp.receiving` property (false after 2-4 min). Also `owl_rx_pipewire_no_packets`, the designer's wire state (a wire to
  another node's receiver goes "quiet", with why: sender stalled, receiver stalled, no packets) and the Routing page.
- **Self-heal:** a stream stalled for 30 s has its process alone restarted (what a re-patch does; the other streams
  and the PTP driver keep running), at most every 10 minutes, logged as "self-heal" and counted in
  `owl_tx_stall_heals_total`. Not while the PTP driver itself is stalled. `OWL_STALL_HEAL=0` in `.env` keeps the report
  and turns the restart off (install.sh keeps the setting on a re-run).
- The hub reports its own senders' stalls with this alone; a Wi-Fi node needs this version too to report a
  unicast stream that gets nothing.
- **Timers can end like an alarm clock.** With a Sound player block set as the satellite's timer alarm, a finished
  timer says a line ("Time's up!", from a Wyoming TTS, rendered ahead of time and kept on disk) through the reply
  speakers and then plays that block's alarm music, until its button, the screen's Stop card, Panels, Home Assistant,
  the wake word or a tap stops it. `POST /api/dsp/voice/timer-alarm {alarm, sound, say, tts, tts_voice}` sets it
  (persisted); `OWL_VOICE_TIMER_ALARM` and friends are the defaults. Without one, the chime rings as before; if the
  block won't play, the chime rings instead.
- **Timers ring.** Home Assistant keeps a voice timer ("set a timer for 5 minutes") and tells the satellite when it
  starts, changes, is cancelled and finishes, but plays nothing itself when it runs out: the satellite has to. owl-node
  ignored those events, so a timer ran out in silence (living room, 2026-12-08). A finished timer now rings an alarm
  through the assistant's reply speakers (ducking the music, like a reply) for up to 5 minutes
  (`OWL_VOICE_TIMER_RING_S`); the wake word, a tap or push-to-talk silences it. The satellite's status carries the
  running timers (`timers`: name, time left, paused, ringing), and the living room avatar shows their countdown.
- **Pick the timer's sound.** Each voice assistant has a *Timer sound* select (`voice.timer_sound`, also in Home
  Assistant): a music-box lullaby (the default), a kalimba wake-up, starlight bells, a sparkle harp, or plain beeps,
  all synthesized on the hub (`dsp/chimes.py`). Choosing one plays it once; the choice survives restarts.
  `OWL_VOICE_TIMER_SOUND` sets the default.
- **Custom microWakeWord models and a second wake word.** The on-device wake word engine now also runs microWakeWord
  models: a `<name>.json` manifest (`"type": "micro"`) next to its `.tflite` in `/var/lib/owl-node/wake-models`, the
  format the Voice PE's firmware takes, scored as the Voice PE and linux-voice-assistant score it (pymicro-wakeword
  2.5.0 and pymicro-features 2.0.2, fetched by checksum like pyopen-wakeword). `voice.wake_model_2` (and
  `voice.<block>.wake_model_2`, a select in HA; default `no_wake_word`) listens for a second word at the same time, so a new
  word can be tried in a room next to the old one before it replaces it. The status says which word was heard.
  The house's "Hey Nyx" is trained with `wake-words/training/` (see `wake-words/README.md`).
- **The living room listens again after a hub reboot.** The original voice satellite starts before the deployer
  restores the design, and Home Assistant runs it within a second, so resuming the saved wake word switch found no
  microphone, failed and was never retried: the assistant stayed idle with its mic off until someone turned
  `voice.wake_word` back on (parliament, 2026-12-08). A resume that finds no mic now waits, and the satellite starts
  listening as soon as a deploy or restore wires one into its block's "listen" input, without HA reconnecting. Other
  resume errors are still logged once, not retried.
- **Push-to-talk works in wake-word mode.** `voice.ptt` used to be refused while the wake word was on ("switch
  voice.wake_word off to use push-to-talk"), and the living room's assistant always has it on. With the on-device wake
  word engine it now starts the same command run hearing the wake word does (the chime, then speech to text); it is
  still refused while a run is in flight (the reply not back or still playing) and with Home Assistant's own wake word
  stage. The living room avatar (`owl-avatar/`) uses it for tap to talk.
- **Live controls on a node no longer restart its blocks.** A live value set on a block that runs on another node
  (volume, mute, a router's input) updated the hub's copy of that node's share without the block's parameters, which
  the node renders its configs from. After any one re-push the node ran the old value, its share never matched the
  hub's again, and the hub re-pushed it every few seconds: each time the block restarted at the old value and then
  jumped to the new one (heard as Loud-Owl's volume cutting out and jumping while the TV remote changed it). The hub
  now keeps the parameters current, and takes the node's share digest from its answer to the set instead of waiting
  for the next status poll.
- **A hub keeps its Home Assistant name on a new machine.** `install.sh --ha-name NAME --ha-label LABEL` (node.yaml
  `ha_name` / `ha_label`, kept on a re-run) sets the name Home Assistant knows a hub by: the MQTT device, entity ids and
  topics (`owl_dsp_<name>_…`, `owl-dsp/<name>`) and the voice satellites' mDNS and HA names (`owl-dsp-<name>`,
  `Owl DSP <label> …`). It defaults to the machine's own name and label, so nothing changes unless it is set. A hub
  moved to another machine passes the old one's name, and Home Assistant keeps every entity and satellite. See
  *Moving the hub to another machine* in the guide.
- **A dropped role's containers stop.** Re-running `install.sh` with fewer roles (a hub turned into a node) left the
  old role's containers running (the designer, registry and camera relay), since compose does not count a service in
  a profile it was not asked for as an orphan. They are now stopped and removed.
- **A role change restarts the engine.** The containers read node.yaml only when they start, and compose recreates a
  container only when its own definition changes, so a hub turned into a node kept running the hub's engine (its MQTT
  bridge, voices and deployer) next to the new hub's, and a node turned into the hub stayed a satellite. `install.sh`
  now recreates the containers whenever node.yaml changes (comments aside), and `--restore-from` waits for the hub's
  engine, not just any engine, before it restores.
- **The clock and registry follow the hub role.** A machine that becomes the hub turns its own PTP backup or follower
  into grandmaster, and a hub that becomes a node turns its grandmaster into backup and drops its own registry, unless
  `--ptp` / `--registry` say otherwise. Before, `--ptp` kept the installed role, so a promoted node stayed a backup
  and the house had no grandmaster.
- **A Wi-Fi room gets an AES67 sender of its own.** The compiler packed cross-host sources onto senders already in use,
  so a stream for a node on Wi-Fi could share a sender with a wired room; such a sender stays multicast, and Wi-Fi
  delivered ~5% of it (parliament's bedroom replies, 2026-12-07: 55 packets/s). A source headed for a Wi-Fi node now
  takes a sender that feeds no other machine, and other sources keep off it, when the pool allows; with one sender
  they still share, as before, with the existing warning.
- **The original voice satellite takes its block's area.** Only the extra rooms' assistants used the `area` of their
  Voice assistant block; the one on port 10700 always announced the node's own area, so a hub with none (or in another
  room) told Home Assistant nothing. Its block's `area` now wins, and the node's area stays the fallback.
- **`install.sh --restore-from … --old-hub-stays`** (`POST /api/dsp/restore {backup, keep_names: true}`): when the
  old hub stays on as a node, its devices and the blocks placed on it keep their name. A restore renamed them to the
  new hub (right when the old hub is gone), which put the old hub's speaker chain on the new one.
- **Messages name today's buttons.** `install.sh`, a node that is not paired, a node found at a new address that
  cannot prove it is the one paired, and a Sound player with no sound still sent you to *Nodes → Add* and *the Design
  panel*; they now say **Devices → ＋ Add a device…** and **Design ▾ → Sounds**. A user guide is in
  [docs/guide](../docs/guide/README.md).
- **Two wires with one id are refused.** A plan, a deploy and the designer's draft refuse a design in which two wires
  share an id (`duplicate wire id wbv4`), as they already did for blocks. The house design had two `wbv4` (edited
  outside the canvas): the designer drew both on one route, deleting one deleted both, and the page added copies of
  their elements on every refresh (123 wire elements for 36 wires became 769 in six minutes). A design that is
  already deployed with a repeat still loads when the engine starts, on a rollback and from a restored backup: the
  later wire is renamed (`wbv4_2`) and an event says so. The designer renames a repeat when it opens a design and
  says so; Deploy saves the new id.
- **Wires no longer turn back at their ports.** Spreading parallel wires into lanes could move the run next to a
  port past it, and a group of runs with no common free channel was put at the average of their positions: wires left
  an output heading west back through their own block, or came into an input from the east underneath it, and since
  wires are drawn below blocks the port looked unconnected (9 of the house's 34 wires, 2026-12-06). The run next to a
  port now stays on its side, and such a group is split into parts that each have a channel. The router's tests check
  on every case, the house canvas as measured and random canvases that each wire leaves and enters heading east and
  crosses no block unless it is boxed in.
- **No more long detours from lane spreading.** A run is now moved at most 120 px to the middle of the free space
  around it. A short piece of a wire in open space (the channel between a machine's inputs and its blocks, open down
  to the next machine) was lined up with wires 600 px further down: the AEC's two reference wires made a U-turn below
  the Living Room's blocks.
- **Blocks no longer sit on top of each other.** When the designer opens a design, a block that overlaps one before it
  (Bedroom reference boost sat on Bedroom volume, placed by an edit outside the canvas) is moved below, clear of every
  block, and a message says so. Like an auto-placed block it is saved with the next edit; Organize tidies the rest.
  Messages at the bottom of the page now stack instead of replacing each other.
- **Absent devices keep their ports and their name.** A device of the design that is not there now (an app's stream
  exists only while it plays; a USB card unplugged; a node that is down) was drawn as a grey box without ports, under
  its system name, and its wires were not drawn at all. The designer now remembers each device on the canvas as it
  was last seen (its name, kind and ports, in the design's `devices`; not a change for Deploy, and saved with the next
  edit or deploy, never by itself), and draws an absent one with those ports, the name given in the designer, and
  dashed wires. Ports its wires use are drawn even for a device not seen since. An app stream says **idle: appears
  when it plays**, hardware **missing**.
- **Check design.** A **Check** button in the designer's toolbar (with a count when it finds something) and a section
  in **Deploy…** list what in the draft is broken or left over: an id two wires or two blocks share, a processing
  block with no wire, a panel item whose control the design does not have (its block was removed), layout entries of
  things no longer in the design or the house (a machine that is only down keeps its places), blocks on top of each
  other, and a device not seen for 30 days (an app stream: not played) whose wires wait for nothing. Each has a
  **Fix** button that edits the draft like any edit (Ctrl+Z undoes it, Deploy puts it in the room); in Deploy… the
  plan is made again after a fix.
- **Machine status strip.** A strip under the designer's toolbar names each machine that needs a look: not
  answering, not paired with this hub, without PTP lock (Sleepy-Owl's **PTP FAULTY**, a machine on its system clock)
  or on another owl-node version than the hub (a patch release apart is shown muted). It reads the same data as the
  Nodes panel and the Routing page, and is not drawn when every machine is fine.
- **Devices keep their identity when PipeWire renames them.** WirePlumber appends .2, .3, ... to a sound card's node
  name when the name is taken, also by a node it has not forgotten after a profile switch or a re-plug (WiseOwl's three
  devices had become `...hdmi-stereo.8`, `...analog-stereo.39` and `...analog-stereo.38`). A device's id is now its
  name without that suffix, and a design that names it with or without a suffix still finds it, so wires and names on
  it no longer turn into "not present" ghosts next to an unwired copy. Nodes send the hub the properties that identify
  a device (profile, card, USB serial, bus path) from this version on.
- **"This looks like X, which was here before."** When a device the design uses is missing and another one on the same
  machine looks like it (the same USB model on another port, the same card with another profile, the same app under a
  numbered name), the designer says so on both and offers to move the design's wires, place and name to it.
- **The designer lists the house by machine.** The left panel is now a Devices tree: each machine with its status
  (answering, paired, PTP lock, owl-node version) merged from its NMOS node, the Nodes list and the satellite, then its
  inputs and outputs (a camera's video sender is an input, a display's video receiver an output) and how many blocks
  run there. Devices are renamed and hidden in place. A machine's ⋯ menu adds it with its pairing code, shows its
  network transport or removes it; "＋ Add a device…" opens a dialog in place of the permanent pairing form.
- **Network transport stays off the canvas.** NMOS node blocks and AES67 senders and receivers are what the hub
  allocates for wires between machines; they are no longer drawn unless a design wires one by hand or View ▾ "Show
  network transport" is on (for all machines, or one from its ⋯ menu). An NMOS block that carries a video wire shows
  only its video ports.
- **Machine cards.** The designer's canvas is a column of cards, one per machine: a device sits in its machine's card,
  a processing block in the card of the machine it runs on (the hub's when it has none). Dragging a block into another
  card makes it run there (Deploy… shows the change; Ctrl+Z puts it back). A block that only runs on the hub (voice
  assistant, RTSP camera, Stream out) and a device stay in their card: the card turns red and says why. Inside a card
  inputs are on the left, processing in the middle, outputs on the right; the cards are stacked with the hub's first
  and the machines it has the most wires with next to it, each moved sideways so wires between cards stay short. A
  card's ▾ folds it to its inputs and outputs; wires to what is folded away go dashed to its edge. An input that two
  or more wires feed is marked Σ (the signals are added together), also in the inspector. The first time a design
  laid out before cards opens, it is laid out by card once (only places change, saved with the next edit); Organize
  lays out each card again. An echo canceller's reference is laid out as the way back of its voice loop, so the voice
  path reads left to right from the mic and a card is as wide as its longest chain, no wider.
- **One-row toolbar.** ＋ Block opens a searchable list (drag a block from it onto the canvas); View ▾ and Design ▾ hold
  the view switches and the design's name, latency, export, history and sounds; events open from 🔔 with a count of
  new ones. The toolbar fits in one row from 1,024 px wide. Ids, control keys and PipeWire node names moved to the
  inspector's *Advanced* section.
- **The designer's code is in modules.** `designer.js` was one 2,450-line file; the page's code is now native ES
  modules in `web/designer/` (the canvas, the inspector, the Devices list, the menus, the Panels tab, the probe, Check
  design, the API), which the browser loads as they are: still no build step. The page looks and works as before.
  A proxy in front of the designer must pass `/designer/*.js` too (Home Assistant's ingress does).
- **The design history keeps the newest deploy.** Two deploys in one millisecond (a failed deploy and its
  automatic rollback), or a deploy after the clock stepped back, could be named before the kept entries, and
  pruning to the last 20 then deleted the new one at once: History showed the previous deploy as the newest. A new
  entry is now always named after every kept one.
- **The Routing page is the Network page** (designer tab *Network*, still served at `/routing`). Patches the running
  design owns are labelled with their wires in the canvas's words ("wbv1 Bedroom mic → Bedroom AEC") and locked:
  clicking one explains what unpatching it would cut (the engine puts it back within 15 s) and offers to open the wire
  in the designer instead of unpatching it: the designer switches to Design, selects the wire and frames its two ends
  (the page and the designer talk by `postMessage`, same origin only). Receivers the design does not use stay hand-patchable. A machine whose
  PTP is not locked (FAULTY, unlocked, stale, no data) is a red banner naming the streams it affects, and is marked in
  the matrix's headers. A machine on its own clock (no PTP hardware) is a warning, "no PTP (system clock)", as in the
  designer's machine strip; it used to read "system clock (test node)". Packet loss is per minute, not since the receiver started. The registry's own NMOS node is no
  longer listed as a machine.
- `/api/dsp/status` `patches` covers every receiver the deployed design patches (also those patched with the design's
  own SDP: a camera's video, an announced AES67 stream, as `sdp: true`), each with `wires`: the wire ids it carries
  and their two ends by label (`text`, `detail` with the port where a block has several, `from`/`to`).
- **Folded cards draw right.** View ▾ → *Fold all machines* left the hub's *Voice* box (around the echo canceller and
  the assistant) drawn at full size outside its folded card: a box or a note in a card now folds with it, hidden until
  the card is unfolded (one outside every card stays). A folded card cut its header off ("2 blo…" in 300 px): a card is
  now at least as wide as its header. Wires go around a box's title bar as they go around a block; the speaker's way
  back to the AEC's reference ran right through the *Voice* title.

## 0.14.1
Only the hub changes (its voice satellite); nodes can stay on 0.14.0.
- **Voice: long answers are no longer cut off.** Home Assistant sends a reply's audio faster than it plays, and the
  satellite fed it to the speaker on the same thread that answers Home Assistant's pings. Once a reply ran past
  about 8 s, HA heard nothing for 5 s, dropped the link and reconnected, and the reconnect killed the reply mid-sentence
  (the bedroom, 2026-12-04/05: every LLM answer longer than that was cut 7-8 s in). Each reply now plays from its own
  thread, so pings are answered throughout. If the link does drop, what has arrived still plays out; only switching
  the wake word off, pausing the satellite in HA or a newer reply silences it. The 45 s run timeout no longer cuts
  a reply that is arriving or playing.

## 0.14.0
The security foundation (roadmap phase 1a, [docs/improvement-plan.md](../docs/improvement-plan.md)). **Update the hub
first, then the nodes**: a node of 0.14 cannot be paired by an older hub.
- **Nodes take no code or config from the network.** A share carries block types, labels and parameters; the node
  renders each block's process from its own block files and ignores the configs and `#!owl-cmd` command lines hubs
  sent (any device on the LAN could run a command on a node through `PUT :8362/api/dsp/share`). A block type the node
  does not know is refused ("update it to the hub's version"); block ids, and control names that reach pw-cli's
  command line, are checked.
- **Nodes are paired with a pairing code**, printed at the end of `install.sh` (`install.sh --pairing-code` shows it
  again), and from then on take their share, live controls, the injector and the hub backup only with the hub's house
  key. A node paired before 0.14 trusts only its hub's address until the upgraded hub hands it the key (by itself,
  within 30 s). Only nodes added in the designer get the key, shares and backups; a node merely found in the NMOS
  registry, where anything can register, is shown but not used.
- **A request guard on every HTTP server** (designer, engine, nodes, Stream out): a Host allow-list stops DNS rebinding
  (addresses, single-label and local names pass; another name needs `install.sh --allowed-host NAME`); writes and
  WebSocket upgrades from a browser must be same-origin, so a web page someone in the house opens can no longer deploy,
  clear, inject noise or listen through the probe; request bodies are capped (8 MB, sounds 25 MB), WebSocket frames
  too (1 MB). curl, Home Assistant's `rest_command` and other clients that are not browsers work as before.
- **Senders aimed unicast (at a Wi-Fi receiver) are no longer marked DSCP AF41**; multicast keeps AF41
  (`OWL_TX_DSCP_UNICAST` overrides). The house access point dropped every AF41 packet on the way to a Wi-Fi client, so
  Sleepy-Owl received nothing from the hub and the bedroom never heard a voice reply.
- **A repeated wake word no longer cancels the answer in flight**: the on-device detector is ignored while a run waits
  for Home Assistant (until the reply, an error or the 45 s run timeout) and reset afterwards. Before, saying the wake
  word again right after the command started a second run; HA cancelled the first mid-transcription and the second
  could hang.
- **Templates escape the design's strings**: a block label or an App Input name can no longer write PipeWire config,
  and `${...}` in them is not expanded. App Input names are checked (letters, digits, `.`, `_`, `-`).
- **The voice satellite answers only Home Assistant**: the first address that runs it is pinned (`install.sh
  --voice-allow IP` adds others; the voice block's inspector forgets it while HA is offline), and other connections may
  only describe and ping (audio sent on any connection used to be played through the house).
- **Secrets at rest**: state files are written owner-only (older ones are tightened at start) and `.env` is the
  user's, 0600. A node hands the hub backup it keeps only to its hub or to its own pairing code
  (`install.sh --hub --restore-from <node>` asks for it, or `--restore-code`); `GET /api/dsp/backup` carries no key.
- `install.sh`: a re-run keeps the MQTT URL (without `--mqtt` it used to turn the Home Assistant entities off).
- Not yet: a login for the designer on the LAN (phase 1b). Until then a device on the LAN can still change the design
  through the hub's API.
- **One voice assistant per room.** A design may hold several Voice assistant blocks, each its own Wyoming
  satellite in Home Assistant on its own port (the block's new *Wyoming port*; 10700 stays the hub's original
  assistant, whose controls, HA entities and wake-word switch do not change). Another room's assistant gets
  `voice.<block id>.*` controls and entities, its own wake-word switch (kept in the hub backup), its own mDNS name
  (`owl-dsp-<hub>-<block id>`) and an *Area* for its HA device. A room whose mic is on a node: put that room's AEC
  on the hub and wire the node's mic and speaker feed into it.
- **`install.sh --wifi`** accepts a Wi-Fi media interface when no cable is up (refused otherwise). There is no PTP
  over the air: the node runs on the system clock and its AES67 streams can drift and drop out, which suits a
  room's microphone and voice assistant, not music in step with other rooms (roadmap phase 5).
- **AES67 to a Wi-Fi node goes unicast.** Wi-Fi sends multicast at its lowest rate with no retries: the hub's 1 ms
  packets reached sleepy-owl with ~95% of them gone, so the bedroom assistant's replies were a crackle. When a
  design's only receiver of an owl sender is on a Wi-Fi node, the hub now aims that sender at the node (IS-05
  `destination_ip`, one port per receiver from 5004) and re-patches the receiver; it goes back to multicast when that
  stops being so. A sender that also feeds other receivers stays multicast, with a warning. Nodes report their link
  (`wifi`/`wired`) and each sender's own group in `/x-owl/v1/status`; a unicast receiver listens on 0.0.0.0 (PipeWire
  1.6 connects a unicast `source.ip` as the peer) and is not watched by the packet monitor (it would take the
  packets). Give the wire into a Wi-Fi node a latency of 100-200 ms.
- **Stale transport files are re-patched.** A receiver patched to the right sender but holding an old SDP (the
  sender's node changed address, as sleepy-owl did moving from its cable to Wi-Fi, or the sender was re-aimed) is
  re-patched on deploy and within 15 s by reconcile, so its packet counters stop reading 0.
- `install.sh --wifi` turns Wi-Fi power saving off (NetworkManager `wifi.powersave = 2`, and `iw` right away): a
  sleeping station gets its frames only at the next beacon.
- **A node brings its network back by itself.** sleepy-owl was rebooted while being moved and came up off the Wi-Fi;
  nothing on it noticed, and the bedroom's wake word and audio were gone until a cable went in. `install.sh` now runs
  `owl-node-netwatch` on every node (not the hub): when neither the paired hub nor the default gateway answers, it
  reconnects the media interface after 2 minutes (Wi-Fi: radio off and on), restarts NetworkManager after 5, and
  reboots after 15, at most twice in a row without the network coming back in between (then it keeps reconnecting).
  A hub that is down while the gateway answers changes nothing. What it saw and did: `/run/owl-node/netwatch.json`
  and `journalctl -u owl-node-netwatch`.
- **The journal survives a reboot** (`/etc/systemd/journald.conf.d/60-owl-node.conf`: `Storage=persistent`, 64 MB at
  most): Raspberry Pi OS keeps it in RAM only, so a node that came back broken could not say why.
- **The hub follows a node to its new address.** A node added by address was polled at that address for good: one
  that came back from a move with another DHCP lease kept its wires down until it was added again by hand. When a node
  of the book is silent for 30 s and the registry shows it at another address, the hub asks the machine there to prove
  it holds the house key (`GET /api/dsp/status?challenge=<nonce>`: HMAC over the nonce and the address the request
  reached, so the key itself never goes to an address the registry merely claims, and a relay cannot borrow the real
  node's answer), and moves the book entry when it does. Needs this version on the node.
- **Health names a missing sound card.** A wire waiting for a hardware device (`alsa_*`) on a machine that is up, for
  over a minute, is a `device` issue (the designer, Home Assistant's problem sensor, `owl_health_issues{kind="device"}`):
  sleepy-owl's TV receiver came back from the move unplugged while health said all was well. Apps such as squeezelite
  come and go by design and are not counted.
- `/metrics`: `owl_health_issues` carries its `kind` label again; the kind went into the metric's `# TYPE` line
  (`# TYPE owl_health_issues ptp`), which Prometheus refuses.

## 0.13.0
- **Stream out block** (new group *Outputs*, hub only): whatever is wired into it is served from the hub as an endless
  WAV stream over HTTP, `http://<hub>:<port>/<name>.wav` (48 kHz, 16-bit, stereo; port 8370 by default). It is for
  players that are not owl-nodes and pull a URL: an ESPHome speaker such as the Home Assistant Connect AUX-2 or a
  Voice PE, a Home Assistant media player, VLC. Silence fills the stream when nothing plays, so a player told to play
  the URL keeps it open instead of going idle. `GET :<port>/status` reports listeners, buffer and underruns. The input
  is a PipeWire pipe-tunnel sink (`owl-<id>`) in the block's own process (`owlnode.dsp.stream_out`), drained all the
  time and paced by the wall clock, so a slow listener never holds up the graph. Players buffer what they pull (an
  ESPHome speaker about a second): for a room of its own, not for lip-sync or rooms that must play in step.
- Each Stream out block is also a Home Assistant sensor, `<label> listeners` (buffer and underruns in its
  attributes): an automation can re-play the stream on a player that still reports "playing" but stopped pulling it
  (a Wi-Fi drop).
- **Voice: a thinking cue.** A slow conversation agent (an LLM loading cold took 13-15 s) left the room silent after
  the wake beep, so people said the wake word again, and that new run cancelled the answer still on its way. When the
  command is over and Home Assistant has sent no reply or error 3 s after the end of speech, the satellite now plays
  two soft equal-pitch pulses into the reply sink and repeats them every 4 s (at most 8 times) until the reply starts.
  `OWL_VOICE_THINK=0` turns it off; `OWL_VOICE_THINK_DELAY_S`, `_REPEAT_S`, `_VOLUME` and `_HZ` tune it.

## 0.12.1
- **The first live control after a start is no longer lost.** The long-lived `pw-cli` behind live controls starts on
  the first one, and PipeWire tells it about the graph's nodes only after it has started reading commands: a preset
  recalled right after a hub boot failed with "unknown global" while the design (and Home Assistant) showed it as
  applied, so the audio kept the old routing. Each node is now confirmed with `info` before its first `set-param` (once
  per node), and a node that never shows up goes to a one-shot `pw-cli`.
- The one-shot `pw-cli set-param` exits 0 even when it fails: its output decides now, and a failure counts as an error.
- A live control that does not fully reach PipeWire is logged as a hub event ("only N of M control(s) reached PipeWire").

## 0.12.0
The designer canvas, reworked. Nothing here changes what a design does in the room: boxes, notes, signal names and
where things sit are saved with the design (draft, deploy, history, export) under `canvas` and `layout`.
- **Wires are routed.** Every wire runs at right angles AROUND the blocks instead of in a curve through them; wires
  that share a channel get their own lanes, ordered so they cross as little as possible; the wires of one output share
  a trunk; a wire hops over one it crosses. Routes follow a block while it is dragged.
- **Organize** (top bar) tidies the canvas: signal flows left to right (sources left, outputs right), blocks are
  ordered and lined up so most wires run straight. The blocks of a box stay together and the box fits around them.
- **Boxes and notes.** A coloured, titled box behind a group of blocks (drag its title: everything in it moves along;
  "Box" with several blocks selected draws it around them), and sticky notes for what a design does not say by itself.
- **Signal names.** A wire can be shown as a name tag on both ports instead of a line (select the wire): for long runs
  and loops. Another input picks a named signal up from its block's panel, without a wire across the canvas. The wire
  itself is unchanged and deploys the same.
- **Device drawer.** Only what is wired sits on the canvas; every other device waits in the left panel's Devices list
  and is added with a click or by dragging it onto the canvas (block types can be dragged in too).
- **Undo / redo** (Ctrl+Z, Ctrl+Shift+Z, top bar) for every edit of the draft, up to 100 steps.
- **Signal trace.** Selecting a block or a wire lights up its whole path, upstream to the sources and downstream to
  every output, and dims the rest (it can be turned off).
- **Several blocks at once.** Shift+drag or Ctrl+click selects; drag one to move all; line up, spread out, box, or
  duplicate them from the bar that appears; Ctrl+C / Ctrl+V / Ctrl+D copy processing blocks with the wires between them.
- **Wire colours** by source or by machine (or plain); in Run mode the wire's state keeps the say.
- A dragged block snaps where a wire to its neighbour runs dead straight, or in line with another block (guide lines
  show it). Ctrl+F finds a block by name, type or machine. A minimap. A new block lands in a free spot in view.
- Fixed: moving blocks without changing the design (so also Organize) was forgotten on reload until the next deploy;
  and a draft started on the running design could come back as "an older draft" (it carried the previous deploy's stamp).
- Fixed: the page handed blocks back to the canvas without their measured size, so every refresh hid and re-measured
  all of them for a moment (clicks could fall through to the background).

## 0.11.3
- `install.sh` finds the PTP hardware clock on Debian 13 / Raspberry Pi OS trixie: newer ethtool reports it as
  "Hardware timestamp provider index", so a Raspberry Pi 5 node fell back to the system clock and its audio drifted.
- Troubleshooting for DAC HATs on a node: the overlay, more ALSA headroom, and a receiver latency above the card's
  delay.

## 0.11.2
- Home Assistant: a voice reply (or what was heard) longer than 255 characters no longer turns the Reply / Heard
  sensor "unknown": the state is shortened with an ellipsis and the whole text is the sensor's `text` attribute.

## 0.11.1
- Voice satellite fixes (engine only; the add-on itself is unchanged): a Home Assistant that stops reading costs
  dropped audio instead of a deaf satellite (per-link writer, real shutdown of dead links); no periodic wake re-arm
  (it stacked Home Assistant wake runs); the wake word is detected on the speaker itself (openWakeWord in the image),
  only the command goes to Home Assistant.

## 0.11.0
- CI for the engine: lint, unit + live PipeWire tests, AMWA NMOS conformance (IS-04-01, IS-05-01, IS-05-02), and
  multi-arch images published to `ghcr.io/morningstarowl/owl-node`; `install.sh` pulls the released image instead of
  building it (`--build` to build anyway).
- The Home Assistant add-on is built from the controller's source (no duplicated folder, no committed archive); the
  designer page is split into `designer.html`, `designer.css` and `designer.js`.
- Thread subclasses no longer shadow `threading.Thread._stop` (they crashed on Python <= 3.12 when joined).
- Test signal injector: pink/white noise or a sine into any input, on any machine, at a set level and for a set time.
- Sound library on the hub (WAV/FLAC/Ogg/MP3) and a Sound player block with Play/Stop controls (Panels, HA buttons).
- `pw-dump` output with a trailing change document is read correctly.

## 0.10.0
- Live controls through one long-lived `pw-cli`, without the deployer lock: ~16 ms -> ~0.03 ms per change; 10 ms fades.
- Meter banks: all meter taps in one `pw-record` of up to 64 channels.
- Health issues (`/api/dsp/health`, an HA "Needs attention" sensor) and Prometheus metrics (`/metrics`).
- Deploy history (the last 20) and design export/import in the designer.

## 0.9.0
- Receiver playout latency from the designer (design-wide and per wire), applied on the nodes.
- The hub's backup kept on every node; `install.sh --hub --restore-from <node|file>` restores it on a new hub.

## 0.8.0
- Multichannel AES67 senders: several sources side by side on separate channels (a hub sender has 8 channels).
- SAP discovery of Dante (AES67 mode) and other AES67 streams as designer sources; `install.sh --ptp-udp`.

## 0.7.3
- Fixed: IS-05 activation deadlock; sources mixed into one sender; add-on previews; state files without fsync.
- `--ptp backup`: nodes take over as PTP grandmaster while the hub is down.

## 0.7.2 and earlier
See the git history and the add-on changelog.
