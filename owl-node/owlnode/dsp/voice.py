"""Voice through the AEC, as a Wyoming satellite Home Assistant's Assist connects to: push-to-talk, and an optional wake
word.

Push-to-talk (the default) keeps the microphone closed except while someone talks. The microphone (the AEC block's clean
source) is opened only inside a PTT window (`pw-record`, 16 kHz mono) and closed the moment the utterance ends (HA's VAD says
`voice-stopped`), the hold control is released, or `max_listen_s` passes; nothing else ever reads the mic through this
module, and the state is visible (voice.mic_live: HA binary sensor, Panel, designer). The reply (Piper TTS audio HA
streams back) is played into the ducker's sidechain sink (`pw-play`), so it ducks the music like an announcement.

Wyoming (https://github.com/OHF-Voice/wyoming): one JSON header line {type, data_length?, payload_length?}, then
data_length bytes of JSON, then payload_length raw bytes. HA (2026.9, components/wyoming/assist_satellite.py) connects
to us, sends run-satellite, then describe in a loop; we answer info (a `satellite` section). On PTT we send
run-pipeline {start_stage: asr, end_stage: tts} + audio-start + audio-chunk ... + audio-stop; HA sends transcribe,
voice-started/voice-stopped (its VAD), transcript {text}, synthesize {text}, then audio-start/chunk/stop with the TTS
WAV (22.05 kHz, 16-bit mono) and expects `played` when we are done; ping/pong keep the link alive; error ends a run.
HA picks the Assist pipeline per satellite device (the device's "Assistant" select).

In wake-word mode with the on-device engine, voice.ptt starts the command run a detection would (a tap on the living
room avatar's screen); it is refused while a run is in flight.

Named controls (controls.py, kind "voice"): voice.ptt (trigger), voice.cancel (trigger: end the run now and drop
its answer, a tap on Nyx's screen), voice.ptt_hold (bool: held while on), read-only voice.state (idle | listening |
processing | responding), voice.mic_live, voice.last_text, voice.last_reply, voice.ha.

Wake-word mode (voice.wake_word, off unless switched on): a wake word chosen in Home Assistant. While on, the clean
mic streams to HA continuously with run-pipeline {start_stage: wake} and HA's
own wake word stage (the pipeline's openWakeWord entity; the word is the pipeline's "Wake word" setting in HA) detects;
the rest of the run is as PTT. The switch is PERSISTED (/var/lib/owl-node/dsp-voice.json): a satellite that was
listening comes up listening after a restart or a reboot and after HA reconnects. The time limit is optional:
OWL_VOICE_WAKE_MAX_MIN (default 0 = unbounded). MIC LIVE is shown the whole time, PTT
stays available when the mode is off, on/off is logged.

On-device wake word (the processing stays on the speaker itself; installing on the HA
machine stays an option, not the lab's use case). With OWL_VOICE_WAKE_ENGINE=local (the default) the wake word is
detected HERE: the clean mic feeds pyopen-wakeword (openWakeWord's models on the TFLite C library, the engine of HA's
openWakeWord add-on) and nothing leaves the box until it fires. Then the satellite sends HA `detection` + run-pipeline
{start_stage: asr} and streams only the command; HA does STT, the conversation and TTS as for PTT. HA runs no wake stage
for us at all, so the stacked-wake-run failure (fe0403b) cannot happen. The word is the voice.wake_model control (a
select in HA via MQTT): the built-in models plus any custom model in /var/lib/owl-node/wake-models, either an
openWakeWord <name>.tflite or a microWakeWord <name>.json manifest next to its .tflite (run with pymicro-wakeword, the
engine of linux-voice-assistant; the same files the Voice PE's firmware takes, so one trained word serves both);
persisted with the switch. voice.wake_model_2 (default "no_wake_word") listens for a second word at the same time, like the
Voice PE's "Wake word 2": a new word can be tried next to the old one before it replaces it. If the engine cannot load, the satellite falls back to HA's wake stage (OWL_VOICE_WAKE_ENGINE=ha
forces that), where the word is the pipeline's "Wake word" setting in HA.

Audible cue. A wake-word detection plays two short ascending blips (90 ms + 110 ms, ~660 Hz then a raised fifth) into
the ducker's sidechain, i.e. the same sink as a reply, so it ducks the music and comes out of the speakers the reply
comes out of; it is 0.2 s and fires the moment HA sends `detection`, before the user has to speak. OWL_VOICE_CUE=0
silences it, OWL_VOICE_CUE_VOLUME (0.45) and OWL_VOICE_CUE_HZ (660) tune it. PTT is deliberately silent.

Thinking cue. A slow conversation agent (an LLM loading cold took 13-15 s) left the room in silence after the wake cue,
so people said the wake word again, and that new run cancelled the answer still on its way. Now, when the command has
ended and HA has sent no reply (synthesize / audio) or error THINK_DELAY_S (3 s) after the end of speech, the satellite
plays two soft equal-pitch pulses ("still working") into the same sink as a reply, and repeats them every
THINK_REPEAT_S (4 s) up to THINK_MAX times, until the reply starts or the run ends. It plays for PTT and wake-word runs
alike. OWL_VOICE_THINK=0 turns it off; OWL_VOICE_THINK_DELAY_S / _REPEAT_S / _VOLUME (0.30) / _HZ (523) tune it.

Timers. "Set a timer for 5 minutes" makes HA keep the timer and tell the satellite: timer-started {id, name,
total_seconds}, timer-updated {id, is_active, total_seconds = what is left} on a pause, a resume or added time,
timer-cancelled {id}, and timer-finished {id} when it runs out. HA plays nothing itself when a timer finishes: the
satellite must. Up to 0.14.1 we ignored all four, so a timer ran out in silence (2026-12-08, living room). Now the
satellite keeps the list (status `timers`: id, name, total_s, remaining_s, ends_at, active, ringing; the avatar draws
the countdown from it) and on timer-finished rings an alarm, one cycle of the satellite's timer sound looped, into the
reply sink, so it ducks the music like a reply, for at most OWL_VOICE_TIMER_RING_S (300 s). The wake word, a tap or PTT
silences it (that PTT starts no run). The sound is voice.timer_sound (a select in HA via MQTT; persisted with the wake
switch): chimes.py's built-ins, music-box-lullaby by default (OWL_VOICE_TIMER_SOUND); choosing one plays it once as a
preview. OWL_VOICE_TIMER_VOLUME (0.70) sets the level. Timers live in memory: one
finished after a restart still rings (HA still sends timer-finished), but its countdown is not shown before that.
The alarm-clock way (2026-12-14, the living room: "say Time's up, then the alarm music"): with a timer_alarm block set
(a Sound player block, e.g. alarm1, the one the household's alarms ring on), a finished timer says timer_say ("Time's
up!", from the Wyoming TTS at `tts` host:port in `tts_voice`, rendered ahead of time and kept on disk for when the TTS
is down) into the reply sink, then plays that block (timer_alarm_sound first, if set; the block's loop keeps it going)
until anything stops the block (the Voice PE button, the screen's Stop card, Panels, HA) or the wake word / a tap does,
or OWL_VOICE_TIMER_RING_S. If the block will not play, the chime rings instead. POST /api/dsp/voice/timer-alarm {alarm,
sound, say, tts, tts_voice, block?} sets them (persisted with the wake switch); OWL_VOICE_TIMER_ALARM, _ALARM_SOUND,
_SAY, OWL_VOICE_TTS and _TTS_VOICE are the defaults (no alarm block: the chime, as before).

When no answer comes (2027-01-02: her brain's computer was off, or too slow, and she just went quiet) she says so, once per run:
lost_say after an error, when the link to Home Assistant breaks off in the middle of a run, and when it is away at a wake word
or a tap (while it is away, _away_listen keeps listening for her word, only for this); late_say when no reply came within
RUN_TIMEOUT_S (which may also be a command that was done and answered with nothing, so it does not ask to repeat it); mute_say when
the answer came but not its speech. All are rendered ahead of time by the same TTS and kept on disk like the timer's line, so they
need neither the brain nor the TTS at that moment. They play like a reply (the microphone does not listen meanwhile, a tap
or a cancel stops them, a late answer waits for the end). Nothing is said when nothing was asked (a false wake), when the run was
cancelled, or without a TTS. OWL_VOICE_LOST_SAY, OWL_VOICE_LATE_SAY and OWL_VOICE_MUTE_SAY change them ("-" = silence).

Reply playback never holds up the link. HA sends the reply audio faster than it plays, and the thread that reads HA's
events used to write it into pw-play itself: once the pipe held ~1.5 s, every write waited for the speaker, and then
the end of the reply was waited out too. HA heard no pong for 5 s, dropped the link and reconnected, and the
reconnect killed the reply (2026-12-04/05, bedroom: every reply over ~8 s cut 7-8 s in). Now each reply is a _Reply
with its own thread and queue: the reader only queues audio, so pings are answered throughout. A reconnect or a lost
link lets what has arrived play out (only an explicit wake-off or stop silences it), and the run timeout leaves a
reply alone while its audio is arriving or playing.
"""
import collections, hashlib, json, os, queue, re, socket, struct, subprocess, threading, time, wave

from .. import config
from ..config import atomic_write, read_json
from . import chimes

MIC_RATE, MIC_CH, MIC_WIDTH = 16000, 1, 2
CHUNK = 1024 * MIC_CH * MIC_WIDTH          # 64 ms of 16 kHz mono
# pw-record handles its audio on its main thread, which PipeWire does not make real-time (it does that for data loops
# only). As an ordinary process it was pushed aside by the audio blocks and missed about nine 2.7 ms cycles a minute on
# the hub. Below the blocks' 83, so it never holds them up.
MIC_RT_PRIO = 70
MAX_LISTEN_S = 12.0
RUN_TIMEOUT_S = 45.0
REPLY_STALL_S = 20.0           # a reply whose audio stops arriving (no audio-stop) for this long no longer holds off
                               # the run timeout
REPLY_GIVE_UP_S = 60.0         # ... and after this long its thread stops waiting and plays out what it has
# Sending to HA (an incident: HA busy with add-on installs stopped reading for >10 s; the old synchronous
# sendall under SO_SNDTIMEO raised BlockingIOError (= EAGAIN, the send timeout expiring), and the link was "killed"
# without really closing it, so HA kept a half-dead link it was happy with and never reconnected). Now every
# connection has its own writer thread (_Link): nobody else ever waits on HA, audio chunks are dropped while HA is not
# reading, control frames queue, and only a peer that reads NOTHING for SEND_STALL_S loses the link -- by a real
# shutdown(), which HA sees and answers with a reconnect 3 s later.
SEND_TICK_S = 1                 # SO_SNDTIMEO: how often a blocked writer wakes up to check the stall clock
SEND_STALL_S = float(os.environ.get("OWL_VOICE_SEND_STALL_S") or 30)   # no progress at all for this long = dead peer
AUDIO_BACKLOG = 8               # audio-chunk frames (64 ms each) queued behind a slow HA before new ones are dropped
CTRL_BACKLOG = 256              # control frames queued behind a stalled HA before the link is given up
ORPHAN_WARN_S = 60.0            # wake wanted, HA alive (probes), but no control link for this long: say so loudly
WAKE_MAX_MIN = 0.0            # minutes; 0 = no limit; OWL_VOICE_WAKE_MAX_MIN overrides
# Last-resort re-arm interval, NOT a heartbeat. HA runs the wake stage with restart_on_end=True and
# re-arms itself; if we ALSO send run-pipeline we end up with two concurrent wake stages and HA logs
# 'Pipeline finished' + two 'Receiving audio from satellite'. openWakeWord then has its audio split
# between them and detects nothing at all, while the satellite still reports state=wake/mic_live.
# Measured: a 60 s re-arm produced exactly this, and later the hourly re-arm did it
# too -- HA 2026.11.1 does not end the previous wake run, every run's audio stream reads the same queue, and
# after a few hours of an idle room 3 runs split the mic three ways and nothing was detected for 7 h. So the
# periodic re-arm is OFF (0); re-arms happen only where HA has no run of its own (pipeline error, after an
# announcement). OWL_VOICE_REARM_IDLE_S=<s> turns it back on (not recommended).
REARM_IDLE_S = float(os.environ.get("OWL_VOICE_REARM_IDLE_S") or 0)
# After a NORMAL reply HA restarts the wake stage itself (restart_on_end=True). Sending run-pipeline as well
# leaves TWO concurrent wake stages that split the 16 kHz frames: openWakeWord then stops firing entirely
# (measured: first detection OK, every later one silent). Announcements/cancellations are the only
# case where HA has no run of its own. Set OWL_VOICE_REARM_AFTER_REPLY=1 to force the old behaviour.
REARM_AFTER_REPLY = (os.environ.get("OWL_VOICE_REARM_AFTER_REPLY") or "").lower() in ("1", "true", "yes")
# A cancelled run: Wyoming has no abort, so HA still finishes the run on its side. After we close its stream we drop
# what it sends for it (the transcript, the reply text, its audio, an error) for this long. A new run clears the flag.
CANCEL_DROP_S = 10
CANCELLED_EVENTS = ("transcript", "partial-transcript", "synthesize", "audio-start", "audio-chunk",
                    "audio-stop", "voice-started", "voice-stopped", "error")
# A cancelled run is still Home Assistant's run: sending a new run-pipeline while HA is finishing it is what leaves
# the NEXT run with no audio at all ("run 1 died mid-STT, run 2 never got audio", 2026-12-04; again 2026-12-22 with a
# cancel: HA's satellite then sat in `listening` and ignored every later run until the link was dropped). So no new
# run may start until HA says that one is over (its reply's audio-stop, or an error), and at most this long.
CANCEL_SETTLE_S = 6


def settling(voice, now=None):
    """A cancelled run that Home Assistant may still be finishing: a new run now is what hangs its pipeline."""
    return (getattr(voice, "cancelled", False)
            and (now or time.time()) - getattr(voice, "cancelled_at", 0.0) < CANCEL_SETTLE_S)
# Audible cue on wake-word detection (otherwise the satellite is silent from the
# wake word until the reply). Two short ascending blips played into the ducker's sidechain, exactly like a reply, so
# they duck the music and come out of the same speakers. OWL_VOICE_CUE=0 turns it off, OWL_VOICE_CUE_VOLUME / _HZ tune
# it. PTT is left silent: only the wake word chimes.
CUE_ON = (os.environ.get("OWL_VOICE_CUE") or "1").lower() not in ("0", "false", "no", "off")
CUE_VOLUME = float(os.environ.get("OWL_VOICE_CUE_VOLUME") or 0.45)
CUE_HZ = float(os.environ.get("OWL_VOICE_CUE_HZ") or 660.0)
CUE_RATE = 48000
# Thinking cue (see the module docstring): soft pulses while HA works on a reply that has not started yet.
THINK_ON = (os.environ.get("OWL_VOICE_THINK") or "1").lower() not in ("0", "false", "no", "off")
THINK_DELAY_S = float(os.environ.get("OWL_VOICE_THINK_DELAY_S") or 3.0)    # after the end of speech
THINK_REPEAT_S = float(os.environ.get("OWL_VOICE_THINK_REPEAT_S") or 4.0)
THINK_MAX = 8                 # 3 + 7 x 4 = 31 s of cues at most, well inside RUN_TIMEOUT_S
THINK_VOLUME = float(os.environ.get("OWL_VOICE_THINK_VOLUME") or 0.30)
THINK_HZ = float(os.environ.get("OWL_VOICE_THINK_HZ") or 523.0)
# Timers (see the module docstring): HA keeps the timer, the satellite rings when HA says it finished.
TIMER_RING_S = float(os.environ.get("OWL_VOICE_TIMER_RING_S") or 300.0)       # rings at most this long
TIMER_VOLUME = float(os.environ.get("OWL_VOICE_TIMER_VOLUME") or 0.70)
TIMER_SOUND = os.environ.get("OWL_VOICE_TIMER_SOUND") or chimes.DEFAULT                # chimes.NAMES
# ... or it says a line and then plays the hub's alarm music (a Sound player block), like an alarm clock. These are the
# defaults; POST /api/dsp/voice/timer-alarm changes them and the satellite keeps them with its wake switch.
TIMER_ALARM = os.environ.get("OWL_VOICE_TIMER_ALARM") or ""                 # a Sound player block, e.g. alarm1; "" = chime
TIMER_ALARM_SOUND = os.environ.get("OWL_VOICE_TIMER_ALARM_SOUND") or ""     # a library sound for it ("" = its own)
TIMER_SAY = os.environ.get("OWL_VOICE_TIMER_SAY") or "Time's up!"
LOST_SAY = os.environ.get("OWL_VOICE_LOST_SAY") or "I can't reach my brain right now. Give me a minute and ask me again."
LATE_SAY = os.environ.get("OWL_VOICE_LATE_SAY") or "Sorry, I didn't get an answer in time."
MUTE_SAY = os.environ.get("OWL_VOICE_MUTE_SAY") or "I have an answer, but my voice isn't working right now."
# error codes of Home Assistant's pipeline that mean nothing was asked: a false wake, silence, another device took it
NOTHING_ASKED = ("stt-no-text-recognized", "duplicate_wake_up_detected", "wake-word-timeout", "wake-word-trigger-timeout")
AWAY_AFTER_S = 5.0             # Home Assistant gone this long: listen for the wake word just to say so
PAUSED_BACK_S = 4.0            # paused, then hung up: an unmute is back within this, a restart is not
AWAY_AGAIN_S = 8.0             # and not again within this
TTS = os.environ.get("OWL_VOICE_TTS") or ""                                 # host:port of a Wyoming TTS ("" = say nothing)
TTS_VOICE = os.environ.get("OWL_VOICE_TTS_VOICE") or ""
ENGINE_URL = f"http://127.0.0.1:{os.environ.get('OWL_DSP_PORT') or 8362}"  # this engine (the Sound player's controls)
WAKE_ENGINE = (os.environ.get("OWL_VOICE_WAKE_ENGINE") or "local").lower()   # local (on this box) | ha (HA's wake stage)
# The detector fires a moment after the wake word ends, and somebody who runs straight on ("Hey Nyx, stop") has begun the
# command by then: "stop" reached speech to text as "top", "snooze for" as "news for" (2026-12-23). So the last moment
# of the mic before the detection goes to HA first. Not more than that: 0.6 s brings the end of her name along, and
# "Hey Nyx, stop" comes back as "Next, stop".
PREROLL_S = max(0.0, min(2.0, float(os.environ.get("OWL_VOICE_PREROLL") or 0.3)))
# While an alarm rings the wake word needs only this score (microWakeWord): the music's echo costs recall. Measured with
# 5 Piper voices over alarm-africa.mp3's residue: 57-60 % heard at 0.95, 81-86 % at 0.7, 97-99 % at 0.6. The alarm sounds
# themselves score 0.14 at most; non-stop speech wakes her about twice in ten minutes at 0.6, and that only snoozes.
RING_CUTOFF = float(os.environ.get("OWL_VOICE_RING_CUTOFF") or 0.6)
PREROLL_BYTES = int(PREROLL_S * MIC_RATE) * MIC_CH * MIC_WIDTH
WAKE_THRESHOLD = float(os.environ.get("OWL_VOICE_WAKE_THRESHOLD") or 0.5)      # openWakeWord's default, as HA's add-on
WAKE_REFRACTORY_S = 2.0
DEFAULT_WAKE_MODEL = os.environ.get("OWL_VOICE_WAKE_MODEL") or "hey_mycroft"
BUILTIN_WAKE_MODELS = ("okay_nabu", "hey_jarvis", "hey_mycroft", "alexa", "hey_rhasspy")
NO_WAKE_MODEL = "no_wake_word"  # voice.wake_model_2's off value (as the Voice PE; HA's MQTT select reads "none" as no value)
STATE_FILE = None             # /var/lib/owl-node/dsp-voice.json (set at import from config)
PRIMARY_PORT = int(os.environ.get("OWL_VOICE_PORT") or 10700)   # the hub's original satellite (voice.* controls)
SYNC_S = 5.0                  # VoiceSet: how often the satellites are matched to the deployed design


def safe_id(block):
    """A block id as it may appear in a file name, an mDNS name and a thread name."""
    return re.sub(r"[^A-Za-z0-9_-]", "_", str(block))[:40] or "voice"
VERSION = "1"


def log(*a):
    print(time.strftime("%H:%M:%S"), "voice:", *a, flush=True)


def cue_pcm(rate=CUE_RATE, hz=CUE_HZ):
    """The wake cue as raw s16 mono PCM: two blips (hz, then a raised fifth), each faded in/out so nothing clicks."""
    import math
    out = bytearray()
    for f, ms in ((hz, 90.0), (hz * 1.5, 110.0)):
        n, fade = int(rate * ms / 1000.0), max(1, int(rate * 0.006))
        for i in range(n):
            env = min(1.0, i / fade, (n - 1 - i) / fade)
            # a little second harmonic: small speakers reproduce 660 Hz weakly on their own
            s = 0.75 * math.sin(2 * math.pi * f * i / rate) + 0.25 * math.sin(4 * math.pi * f * i / rate)
            out += struct.pack("<h", int(32767 * 0.6 * env * s))
        out += b"\x00\x00" * int(rate * 0.02)      # 20 ms between the blips
    return bytes(out)


def think_pcm(rate=CUE_RATE, hz=THINK_HZ):
    """The thinking cue as raw s16 mono PCM: two soft pulses at the SAME pitch (the wake cue rises, so they are told
    apart), with slow fades so it reads as a gentle "still working" rather than an alert."""
    import math
    out = bytearray()
    for _ in range(2):
        n, fade = int(rate * 0.075), max(1, int(rate * 0.02))
        for i in range(n):
            env = min(1.0, i / fade, (n - 1 - i) / fade)
            s = 0.8 * math.sin(2 * math.pi * hz * i / rate) + 0.2 * math.sin(4 * math.pi * hz * i / rate)
            out += struct.pack("<h", int(32767 * 0.6 * env * s))
        out += b"\x00\x00" * int(rate * 0.09)      # 90 ms between the pulses
    return bytes(out)


def open_recorder(mic, description, log):
    """pw-record on `mic`, raw MIC_RATE mono on its stdout, with real-time priority. The dsp container's rtprio limit
    allows that without root; where it does not (a run outside the container), she listens at normal priority."""
    rec = subprocess.Popen(["pw-record", "--raw", "--rate", str(MIC_RATE), "--channels", str(MIC_CH), "--format", "s16",
                            "--target", mic, "--latency", "512",
                            "-P", '{ node.name = "owl-voice-mic" node.description = "%s" }' % description, "-"],
                           stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, start_new_session=True)
    try:
        os.sched_setscheduler(rec.pid, os.SCHED_FIFO | os.SCHED_RESET_ON_FORK, os.sched_param(MIC_RT_PRIO))
    except OSError as e:
        log(f"mic recorder runs without real-time priority: {e}")
    return rec


class _Alarm:
    """A ringing timer: one cycle of its sound (`pcm`: bytes, or a function rendering them in this thread) looped
    into one pw-play from its own thread until stop() or `limit` seconds."""

    def __init__(self, cmd, limit, pcm, done=None, spawn=None):
        self.cmd, self.limit, self.pcm = cmd, float(limit), pcm
        self.started, self.cycles, self.why = time.time(), 0, None
        self.p, self.error = None, None
        self._stop = threading.Event()
        self._lock = threading.Lock()
        self._done, self._spawn = done, spawn or subprocess.Popen
        self.thread = threading.Thread(target=self._run, daemon=True, name="voice-alarm")
        self.thread.start()

    def ringing(self):
        return not self._stop.is_set() and self.thread.is_alive()

    def stop(self, why):
        with self._lock:
            if self._stop.is_set():
                return False
            self.why = why
            self._stop.set()
            p = self.p
        if p is not None:
            try:
                p.kill()
            except Exception:
                pass
        return True

    def _run(self):
        p = None
        try:
            if callable(self.pcm):
                self.pcm = self.pcm()
            p = self._spawn(self.cmd, stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                            start_new_session=True)
            with self._lock:
                self.p = p
            if self._stop.is_set():
                p.kill()
            while not self._stop.is_set() and time.time() - self.started < self.limit:
                try:
                    p.stdin.write(self.pcm)        # waits for the speaker once the pipe is full
                    p.stdin.flush()
                except (OSError, ValueError) as e:
                    if not self._stop.is_set():
                        self.error = f"the player stopped taking audio ({type(e).__name__})"
                    break
                self.cycles += 1
            with self._lock:
                if not self._stop.is_set():
                    self.why = self.why or (self.error or f"rang for {self.limit:.0f} s")
                    self._stop.set()
            try:
                p.stdin.close()
            except (OSError, ValueError):
                pass
            try:
                p.wait(3)
            except subprocess.TimeoutExpired:
                p.kill()
        except Exception as e:
            self.error = self.why = f"{type(e).__name__}: {e}"
            self._stop.set()
            if p is not None:
                try:
                    p.kill()
                except Exception:
                    pass
        finally:
            if self._done:
                try:
                    self._done(self)
                except Exception as e:
                    log(f"alarm done: {type(e).__name__}: {e}")


def tts(addr, text, voice="", timeout=30.0):
    """Speech from a Wyoming TTS at host:port: (pcm, rate, width, channels)."""
    host, _, port = str(addr).rpartition(":")
    data = {"text": text}
    if voice:
        data["voice"] = {"name": voice}
    with socket.create_connection((host or "127.0.0.1", int(port)), timeout=timeout) as s:
        f = s.makefile("rwb")
        write_event(f, "synthesize", data)
        fmt, pcm = {}, bytearray()
        while True:
            ev = read_event(f)
            if ev is None:
                raise OSError("the TTS closed the connection before audio-stop")
            typ, d, payload = ev
            if typ in ("audio-start", "audio-chunk"):
                for k in ("rate", "width", "channels"):
                    fmt.setdefault(k, d.get(k))
                pcm += payload
            elif typ == "audio-stop":
                break
            elif typ == "error":
                raise OSError(f"the TTS said: {d.get('text') or d}")
    if not pcm:
        raise OSError("the TTS sent no audio")
    return bytes(pcm), int(fmt.get("rate") or 22050), int(fmt.get("width") or 2), int(fmt.get("channels") or 1)


def engine_call(path, body=None, timeout=5.0):
    """This engine's own HTTP API (a GET, or a POST of body as JSON) -> the JSON answer."""
    import urllib.request
    req = urllib.request.Request(ENGINE_URL + path, method="GET" if body is None else "POST",
                                 data=None if body is None else json.dumps(body).encode(),
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        raw = r.read()
    return json.loads(raw) if raw else {}


class _MusicAlarm:
    """A finished timer the alarm-clock way: say `speech` (a pw-play command and its PCM, or None) into the reply
    sink, then play the hub's Sound player block `block` (its loop keeps it going) until anything stops that block
    (the Voice PE button, the screen's Stop card, Panels, Home Assistant, alarm1.stop), stop() (the wake word, a tap)
    or `limit` seconds. If the block will not play, it rings `fallback()` (the chime alarm) instead. Same face as
    _Alarm: ringing(), stop(why), started, why, and done(self) when it is over."""

    POLL_S = 1.0

    def __init__(self, block, sound, speech, limit, done=None, spawn=None, call=None, fallback=None):
        self.block, self.sound, self.speech, self.limit = block, sound, speech, float(limit)
        self.started, self.why, self.error, self.played = time.time(), None, None, False
        self.p = None
        self._stop = threading.Event()
        self._lock = threading.Lock()
        self._done, self._spawn = done, spawn or subprocess.Popen
        self._call, self._fallback = call or engine_call, fallback
        self.thread = threading.Thread(target=self._run, daemon=True, name="voice-music-alarm")
        self.thread.start()

    def ringing(self):
        return not self._stop.is_set() and self.thread.is_alive()

    def stop(self, why):
        with self._lock:
            if self._stop.is_set():
                return False
            self.why = why
            self._stop.set()
            p, played = self.p, self.played
        if p is not None:
            try:
                p.kill()
            except Exception:
                pass
        if played:
            self._ctl("stop")
        return True

    def _ctl(self, action, value=None):
        body = {"key": f"{self.block}.{action}", "source": "voice timer"}
        if value is not None:
            body["value"] = value
        try:
            self._call("/api/dsp/controls/set", body)
            return None
        except Exception as e:
            return f"{self.block}.{action}: {type(e).__name__}: {e}"

    def _playing(self):
        return self.block in (self._call("/api/dsp/sounds").get("playing") or {})

    def _say(self):
        speech = self.speech() if callable(self.speech) else self.speech    # may render it (the TTS) now
        if not speech:
            return
        cmd, pcm, secs = speech
        p = self._spawn(cmd, stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                        start_new_session=True)
        with self._lock:
            self.p = p
        if self._stop.is_set():
            p.kill()
            return
        try:
            p.communicate(pcm, timeout=secs + 5)
        except Exception:
            p.kill()
        with self._lock:
            self.p = None

    def _run(self):
        try:
            if self.speech:
                self._say()
            if self._stop.is_set():
                return
            if self.sound:
                err = self._ctl("sound", self.sound)
                if err:
                    log(f"timer alarm: {err} (playing the block's own sound)")
            with self._lock:
                if self._stop.is_set():
                    return
                err = self._ctl("play")
                self.played = err is None
            if err:
                raise OSError(err)
            misses = 0                    # the engine took the play: from now on, not playing = something stopped it
            while not self._stop.wait(self.POLL_S):
                if time.time() - self.started >= self.limit:
                    with self._lock:
                        self.why = self.why or f"rang for {self.limit:.0f} s"
                        self._stop.set()
                    self._ctl("stop")
                    break
                try:
                    misses = 0 if self._playing() else misses + 1
                except Exception:
                    continue                                  # the engine is busy: look again
                if misses >= 2:                               # twice in a row, not a hiccup
                    with self._lock:
                        if not self._stop.is_set():
                            self.why = f"{self.block} stopped (its button, the screen, Panels or Home Assistant)"
                            self._stop.set()
                    break
        except Exception as e:
            self.error = f"{type(e).__name__}: {e}"
            if self.played:
                self._ctl("stop")
            if self._fallback is not None and not self._stop.is_set():
                log(f"timer alarm: {self.block} would not play ({self.error}); ringing the chime instead")
                self._fallback()
                self._fallback = None
                return                                        # the chime alarm takes over (no done: it is the alarm now)
            self.why = self.why or self.error
            self._stop.set()
        finally:
            if self._stop.is_set() and self._done:
                try:
                    self._done(self)
                except Exception as e:
                    log(f"alarm done: {type(e).__name__}: {e}")


def encode_event(typ, data=None, payload=b""):
    """One Wyoming frame as bytes, so it can go out through sendall() under a send timeout."""
    hdr = {"type": typ, "version": VERSION}
    db = json.dumps(data).encode() if data else b""
    if db:
        hdr["data_length"] = len(db)
    if payload:
        hdr["payload_length"] = len(payload)
    return json.dumps(hdr).encode() + b"\n" + db + payload


def write_event(f, typ, data=None, payload=b""):
    f.write(encode_event(typ, data, payload))
    f.flush()


def read_event(f):
    """-> (type, data, payload) or None at EOF."""
    line = f.readline()
    if not line:
        return None
    try:
        hdr = json.loads(line)
    except ValueError:
        return None
    data = dict(hdr.get("data") or {})
    n = int(hdr.get("data_length") or 0)
    if n:
        b = f.read(n)
        if len(b) < n:
            return None
        data.update(json.loads(b))
    m = int(hdr.get("payload_length") or 0)
    payload = f.read(m) if m else b""
    if m and len(payload) < m:
        return None
    return hdr.get("type"), data, payload


def wake_models_dir():
    return os.path.join(config.STATE_DIR, "wake-models")


def _micro_manifest(model_id):
    """The microWakeWord manifest wake-models/<model_id>.json (type "micro"), or None."""
    path = os.path.join(wake_models_dir(), f"{model_id}.json")
    m = read_json(path, None) if os.path.isfile(path) else None
    return path if isinstance(m, dict) and m.get("type") == "micro" else None


def available_wake_models():
    """Built-in openWakeWord models, then custom models in /var/lib/owl-node/wake-models: microWakeWord <name>.json
    manifests (type "micro") and openWakeWord <name>.tflite files. A .tflite a manifest names is that manifest's."""
    out = list(BUILTIN_WAKE_MODELS)
    try:
        files = sorted(os.listdir(wake_models_dir()))
    except OSError:
        return out
    owned = set()
    for f in files:
        if f.endswith(".json") and _micro_manifest(f[:-5]):
            m = read_json(os.path.join(wake_models_dir(), f), {}) or {}
            owned.add(os.path.basename(str(m.get("model") or f[:-5] + ".tflite")))
            if f[:-5] not in out:
                out.append(f[:-5])
    for f in files:
        if f.endswith(".tflite") and f not in owned and f[:-7] not in out:
            out.append(f[:-7])
    return out


def wake_label(model_id):
    """hey_nyx -> Hey Nyx (a microWakeWord manifest's own wake_word when it has one)."""
    path = _micro_manifest(model_id)
    if path:
        word = (read_json(path, {}) or {}).get("wake_word")
        if word:
            return str(word)
    return model_id.replace("_", " ").title()


def ha_identity(cfg):
    """(name, label) Home Assistant knows the hub by: node.yaml ha_name / ha_label (install.sh --ha-name, --ha-label)
    when the hub moved to a machine with another hostname, else the node's own."""
    return (getattr(cfg, "ha_name", None) or cfg.name), (getattr(cfg, "ha_label", None) or cfg.label)


class LocalWake:
    """On-device wake word for one model: 16 kHz s16 mono in, True when the word is heard. openWakeWord models score
    as HA's openWakeWord add-on (wyoming-openwakeword 2.x): a probability over WAKE_THRESHOLD fires once, then
    WAKE_REFRACTORY_S of silence. microWakeWord models (a <name>.json manifest) score as the Voice PE and
    linux-voice-assistant do: the mean of the last sliding_window_size probabilities over the manifest's
    probability_cutoff. Used from the mic pump thread only."""

    def __init__(self, model_id, threshold=WAKE_THRESHOLD):
        manifest = _micro_manifest(model_id)
        custom = os.path.join(wake_models_dir(), f"{model_id}.tflite")
        if manifest:
            from pymicro_wakeword import MicroWakeWord, MicroWakeWordFeatures
            self.kind = "micro"
            self.model = MicroWakeWord.from_config(manifest)
            self.features = MicroWakeWordFeatures()
            threshold = self.model.probability_cutoff
        else:
            from pyopen_wakeword import Model, OpenWakeWord, OpenWakeWordFeatures
            self.kind = "oww"
            if os.path.isfile(custom):
                self.model = OpenWakeWord.from_model(custom)
            elif model_id in BUILTIN_WAKE_MODELS:
                self.model = OpenWakeWord.from_builtin(Model(model_id))
            else:
                raise ValueError(f"no wake word model {model_id!r} (built in: {', '.join(BUILTIN_WAKE_MODELS)}; custom: "
                                 f"{wake_models_dir()}/<name>.tflite or <name>.json + .tflite)")
            self.features = OpenWakeWordFeatures.from_builtin()
        self.id, self.threshold = model_id, threshold
        self.last, self.peak, self.score = 0.0, 0.0, 0.0

    def reset(self):
        self.features.reset()
        self.model.reset()

    def _probs(self, pcm):
        for feats in self.features.process_streaming(pcm):
            if self.kind == "micro":
                p = self.model.process_streaming_prob(feats)
                if p is not None:
                    yield p
            else:
                yield from self.model.process_streaming(feats)

    def process(self, pcm, cutoff=None):
        """cutoff: a lower bar for this chunk than the model's own (an alarm is ringing)."""
        bar = self.threshold if cutoff is None else min(self.threshold, cutoff)
        hit = False
        for p in self._probs(pcm):
            self.peak = max(self.peak, p)
            if p > bar and time.monotonic() - self.last >= WAKE_REFRACTORY_S:
                self.last, self.score, hit = time.monotonic(), p, True
        return hit

    def close(self):
        for x in (self.model, self.features):
            try:
                x.close()
            except Exception:
                pass


class WakeSet:
    """The satellite's detectors: voice.wake_model and, when set, voice.wake_model_2, fed the same audio. id is the
    tuple of model ids; after process() returns True, hit is the LocalWake that heard its word."""

    def __init__(self, ids):
        self.dets = []
        try:
            for i in ids:
                self.dets.append(LocalWake(i))
        except Exception:
            self.close()
            raise
        self.id, self.hit = tuple(ids), None

    def reset(self):
        for d in self.dets:
            d.reset()

    def process(self, pcm, cutoff=None):
        self.hit = None
        for d in self.dets:
            if d.process(pcm, cutoff) and self.hit is None:
                self.hit = d
        return self.hit is not None

    def close(self):
        for d in self.dets:
            d.close()


class _Link:
    """The write side of one HA connection: a writer thread drains a queue, so a reader that stalls costs a dropped audio
    chunk (or a wait in this thread only), never a blocked caller, a frozen status() or another connection's reply.

    A frame is either written whole or the link is shut down: a half-written frame would desynchronise HA's reader.
    close() uses shutdown(SHUT_RDWR), not close(): the reader thread's makefile() holds its own reference to the fd, so
    socket.close() alone left the TCP connection up (seen: a "killed" link kept answering HA's pings for 10 min and
    HA, seeing a healthy link, never re-sent run-satellite)."""

    def __init__(self, conn, peer, on_dead=None):
        self.conn, self.peer, self.on_dead = conn, peer, on_dead
        self.is_ctrl = False               # carried run-satellite: HA's satellite link, not a describe probe
        self.opened = time.time()
        self.cv = threading.Condition()
        self.q = collections.deque()       # (frame, is_audio)
        self.audio_queued, self.dropped, self.sent = 0, 0, 0
        self._drops_logged, self._drop_log_at = 0, 0.0
        self.dead = None                   # the reason, once the link is down
        try:
            # bounds each send() only; recv stays blocking, so an idle-but-healthy HA link is never timed out
            conn.setsockopt(socket.SOL_SOCKET, socket.SO_SNDTIMEO, struct.pack("ll", SEND_TICK_S, 0))
        except OSError:
            pass
        threading.Thread(target=self._writer, daemon=True, name=f"voice-tx {peer}").start()

    def send(self, frame, droppable=False):
        """Queue one frame. -> False if it was an audio chunk dropped because HA is behind; raises if the link is down."""
        with self.cv:
            if self.dead:
                raise ConnectionError(f"HA link {self.peer} is down ({self.dead})")
            if droppable and self.audio_queued >= AUDIO_BACKLOG:
                self.dropped += 1
                if time.time() - self._drop_log_at > 30:
                    self._drop_log_at = time.time()
                    log(f"HA {self.peer} is not reading: dropping mic audio ({self.dropped} chunk(s) so far), link kept")
                return False
            if len(self.q) >= CTRL_BACKLOG + AUDIO_BACKLOG:
                full = True
            else:
                full = False
                self.q.append((frame, droppable))
                self.audio_queued += 1 if droppable else 0
                self.cv.notify()
        if full:
            self.close(f"send queue full ({len(self.q)} frames behind)")
            raise ConnectionError(f"HA link {self.peer} is down (send queue full)")
        return True

    def _writer(self):
        while True:
            with self.cv:
                while not self.q and not self.dead:
                    self.cv.wait()
                if self.dead:
                    return
                frame, audio = self.q.popleft()
                self.audio_queued -= 1 if audio else 0
            try:
                self._sendall(frame)
                self.sent += 1
                if self.dropped != self._drops_logged and not self.audio_queued:
                    log(f"HA {self.peer} is reading again ({self.dropped - self._drops_logged} mic chunk(s) dropped meanwhile)")
                    self._drops_logged, self._drop_log_at = self.dropped, 0.0
            except (OSError, ValueError) as e:
                self.close(f"send failed ({type(e).__name__}: {e})")
                return

    def _sendall(self, frame):
        view, blocked_since = memoryview(frame), None
        while view:
            if self.dead:
                raise ConnectionError(self.dead)
            try:
                n = self.conn.send(view)
            except (BlockingIOError, socket.timeout):      # SO_SNDTIMEO tick with nothing written: HA is not reading
                now = time.time()
                if blocked_since is None:
                    blocked_since = now - SEND_TICK_S
                elif now - blocked_since >= SEND_STALL_S:
                    raise TimeoutError(f"HA read nothing for {now - blocked_since:.0f} s")
                continue
            view, blocked_since = view[n:], None

    def close(self, why):
        """Take the connection down for real (both directions; the reader sees EOF, HA sees the close). Idempotent."""
        with self.cv:
            if self.dead:
                return False
            self.dead = why
            self.q.clear()
            self.audio_queued = 0
            self.cv.notify_all()
        try:
            self.conn.shutdown(socket.SHUT_RDWR)
        except OSError:
            pass
        if self.on_dead:
            try:
                self.on_dead(self, why)
            except Exception as e:
                log(f"link {self.peer} on_dead: {type(e).__name__}: {e}")
        return True


class _Reply:
    """One reply or announcement from HA, played by its own pw-play from its own thread.

    The Wyoming reader only calls feed() (queue a chunk), end() (audio-stop, or the link it came on is gone: what has
    arrived is all there is) and kill(); none of them ever waits on the speaker. The thread starts pw-play (once
    `after`, a reply still playing out, is done: two never talk over each other), writes the queue into it, closes
    it at the end of the stream, waits for the playout (bounded by the audio's length + 5 s) and calls done(self)."""

    def __init__(self, cmd, bytes_per_s, link=None, announce=False, after=None, done=None, spawn=None):
        self.cmd, self.rate, self.link, self.announce = cmd, float(bytes_per_s or 44100), link, announce
        self.bytes, self.written = 0, 0
        self.ended = self.killed = False
        self.error = None
        self.started = self.last_in = time.time()
        self.p = None
        self._q = queue.Queue()
        self._lock = threading.Lock()
        self._after, self._done, self._spawn = after, done, spawn or subprocess.Popen
        self.thread = threading.Thread(target=self._run, daemon=True, name="voice-reply")
        self.thread.start()

    def secs(self):
        """Seconds of audio received so far."""
        return self.bytes / self.rate

    def feed(self, payload):
        with self._lock:
            if not payload or self.ended:
                return False
            self.bytes += len(payload)
            self.last_in = time.time()
        self._q.put(payload)
        return True

    def end(self):
        with self._lock:
            if self.ended:
                return False
            self.ended = True
        self._q.put(None)
        return True

    def kill(self):
        with self._lock:
            if self.killed:
                return False
            self.killed = self.ended = True
            p = self.p
        self._q.put(None)
        if p is not None:
            try:
                p.kill()
            except Exception:
                pass
        return True

    def playing(self):
        return not self.killed and self.thread.is_alive()

    def _run(self):
        p = None
        try:
            prev, self._after = self._after, None
            if prev is not None:
                prev.thread.join(prev.secs() + 10)
            if self.killed:
                return
            p = self._spawn(self.cmd, stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                            start_new_session=True)
            with self._lock:
                self.p, killed = p, self.killed
            if killed:
                p.kill()
            while True:
                try:
                    chunk = self._q.get(timeout=REPLY_GIVE_UP_S)
                except queue.Empty:
                    self.end()
                    self.error = f"no audio and no audio-stop for {REPLY_GIVE_UP_S:.0f} s"
                    break
                if chunk is None or self.killed:
                    break
                try:
                    p.stdin.write(chunk)           # waits for the speaker when the pipe is full: only this thread does
                    p.stdin.flush()
                except (OSError, ValueError) as e:  # BrokenPipeError: the player is gone (killed, or it failed)
                    if not self.killed:
                        self.error = f"the player stopped taking audio ({type(e).__name__})"
                    break
                self.written += len(chunk)
            try:
                p.stdin.close()
            except (OSError, ValueError):
                pass
            try:
                p.wait(2 if self.killed else self.secs() + 5)
            except subprocess.TimeoutExpired:
                p.kill()
                if not self.killed:
                    self.error = "the player did not finish in time"
        except Exception as e:
            self.error = f"{type(e).__name__}: {e}"
            if p is not None:
                try:
                    p.kill()
                except Exception:
                    pass
        finally:
            if self._done:
                try:
                    self._done(self)
                except Exception as e:
                    log(f"reply done: {type(e).__name__}: {e}")


def _off_for_good(source):
    """Somebody switched the wake word off, as against a disconnect, a pause or a missing microphone."""
    return not source.startswith("time limit") and source not in ("HA disconnected", "paused by HA", "mic ended", "no mic in the design")


class Voice(threading.Thread):
    """One Wyoming satellite. block=None: the hub's original one (PRIMARY_PORT, controls voice.*, dsp-voice.json, mDNS
    owl-dsp-<hub>), bound to the design's Voice assistant block on its port, or guessing its wires in a design without
    any. block=<id>: another room's assistant (0.14), bound to that block: controls voice.<id>.*, dsp-voice-<id>.json,
    mDNS owl-dsp-<hub>-<id>, named after the block in Home Assistant."""

    def __init__(self, cfg, dep, bus, port=None, block=None, label=None, area=None, aliases=None, scope=None):
        self.block_id = block
        super().__init__(daemon=True, name="voice" if block is None else f"voice-{safe_id(block)}")
        self.cfg, self.dep, self.bus = cfg, dep, bus
        self.port = int(port or PRIMARY_PORT)
        self.prefix = "voice" if block is None else f"voice.{block}"
        ha, hl = ha_identity(cfg)        # Home Assistant's name for the hub (install.sh --ha-name), not the hostname
        self.mdns = f"owl-dsp-{ha}" if block is None else f"owl-dsp-{ha}-{safe_id(block)}"
        self.label, self.area = label, area
        # what owl_router needs beyond the area: the other words that mean this room, and whether "all the lights" says
        # here may reach the house. Published in status(), which is what /api/dsp/rooms and the MQTT rooms topic read.
        self.aliases = list(aliases or [])
        self.scope = scope or "room"
        self.name = f"Owl DSP {hl}" if block is None else f"Owl DSP {hl} {label or block}"
        # the env overrides predate the blocks: they steer the original satellite only
        self.mic_override = (os.environ.get("OWL_VOICE_MIC") or None) if block is None else None
        self.reply_override = (os.environ.get("OWL_VOICE_REPLY") or None) if block is None else None
        self.max_listen_s = float(os.environ.get("OWL_VOICE_MAX_LISTEN_S") or MAX_LISTEN_S)
        self.state, self.mic_live = "idle", False
        self.last_text, self.last_reply, self.last_error = "", "", ""
        self.ha_connected, self.ha_enabled, self.ha_peer = False, False, None
        self.runs, self.run_started, self.timings = 0, None, {}
        self.cancelled, self.cancelled_at = False, 0.0     # the current run was cancelled: drop its answer
        self.dropped_types = set()                         # what was dropped for it (one log line per kind)
        self.hold = False
        self.wake, self.wake_until, self.wake_detections = False, 0, 0
        self.wake_max_min = float(os.environ.get("OWL_VOICE_WAKE_MAX_MIN") or WAKE_MAX_MIN)
        self.state_file = os.path.join(config.STATE_DIR, "dsp-voice.json" if block is None else f"dsp-voice-{safe_id(block)}.json")
        saved = read_json(self.state_file, {}) or {}
        self.wake_wanted = bool(saved.get("wake"))   # persisted switch
        self.wake_model = saved.get("wake_model") or DEFAULT_WAKE_MODEL
        self.wake_model_2 = saved.get("wake_model_2") or NO_WAKE_MODEL
        if self.wake_model_2 == "none":        # the first trial build's off value
            self.wake_model_2 = NO_WAKE_MODEL
        # 0.14: the address Home Assistant first ran the satellite from; only it (and OWL_VOICE_ALLOW) may hold the
        # control link. Forget it (forget_ha, while HA is offline) when HA moves.
        self.ha_ip = saved.get("ha_ip") or None
        self.timer_sound = saved.get("timer_sound") if saved.get("timer_sound") in chimes.SOUNDS else (
            TIMER_SOUND if TIMER_SOUND in chimes.SOUNDS else chimes.DEFAULT)
        # the alarm-clock way (see the module docstring): a saved "" is an explicit off, so get() with the default
        self.timer_alarm = str(saved.get("timer_alarm", TIMER_ALARM) or "")
        self.timer_alarm_sound = str(saved.get("timer_alarm_sound", TIMER_ALARM_SOUND) or "")
        self.timer_say = str(saved.get("timer_say", TIMER_SAY) or "")
        self.tts = str(saved.get("tts", TTS) or "")
        self.tts_voice = str(saved.get("tts_voice", TTS_VOICE) or "")
        self._say_cache = {}
        self.ha_allow = {a.strip() for a in (os.environ.get("OWL_VOICE_ALLOW") or "").split(",") if a.strip()}
        self.wake_engine = WAKE_ENGINE if WAKE_ENGINE in ("local", "ha") else "local"
        self._detector, self._phase, self._cmd_until = None, None, 0.0   # local engine: phase wake | command
        self._wake_engine_note = ""
        self.wake_word = os.environ.get("OWL_VOICE_WAKE_WORD") or "Hey Mycroft"
        self._off_reason, self._off_at, self._wd_resume_at = None, 0.0, 0.0   # why wake went off (watchdog resume)
        # a resume HA asked for before the design wired a mic (the hub's boot: the satellite is up and HA runs it
        # before the deployer restores the design): mic_wired() applies it once the design gives us one
        self._wake_waits_for_mic = False
        self.lock = threading.RLock()
        self._link = None                  # HA's control link (a _Link that carried run-satellite), or None
        self._links = set()                # every open connection (control link, probes, stale links being reaped)
        self._link_lost_at = time.time()   # when the last control link went away (orphan warning)
        self._last_probe_at, self._orphan_warned_at = 0.0, 0.0
        self._rec, self._play = None, None
        self.timers, self._alarm = {}, None   # HA's timers on this satellite (id -> dict), the ringing alarm
        self._halt = threading.Event()
        self._listen_until = 0
        self._zc = None
        self.srv = None

    def _log(self, *a):
        """The module log; a room's satellite tags its lines (the original one's stay as they always were)."""
        log(*a) if self.block_id is None else log(f"[{self.label or self.block_id}]", *a)

    # ------------------------------------------------------------------ status / controls
    def _block(self):
        """This satellite's Voice assistant block (its listen/reply wires), or None (no such block deployed)."""
        d = self.dep.desired
        if not d:
            return None
        vs = getattr(d, "voices", None)
        if vs is None:                             # a Desired from before 0.14 (one block at most)
            return getattr(d, "voice", None) if self.block_id is None else None
        if self.block_id is not None:
            return vs.get(self.block_id)
        return next((v for v in vs.values() if v.get("port") == self.port), None)

    def _guessing(self):
        """The original satellite in a design without any Voice assistant block guesses its wires (pre-block designs)."""
        d = self.dep.desired
        return self.block_id is None and bool(d) and not (getattr(d, "voices", None) or getattr(d, "voice", None))

    def mic_node(self):
        if self.mic_override:
            return self.mic_override
        v = self._block()
        if v is not None:
            return v.get("mic")                    # what is wired into its 'listen' input (None: nothing)
        d = self.dep.desired
        if d and self._guessing():                 # legacy designs without the block: the first AEC clean mic
            for bid, nodes in d.block_nodes.items():
                for n in nodes:
                    if n.endswith("-clean"):
                        return n
        return None

    def reply_node(self):
        if self.reply_override:
            return self.reply_override
        v = self._block()
        if v is not None:
            return v.get("reply")
        d = self.dep.desired
        if d and self._guessing():
            for bid, nodes in d.block_nodes.items():
                for n in nodes:
                    if n.endswith("-sc"):
                        return n
        return None

    def status(self):
        with self.lock:
            return {"state": self.state, "mic_live": self.mic_live, "last_text": self.last_text, "last_reply": self.last_reply,
                    "last_error": self.last_error, "ha": "connected" if self.ha_connected else "disconnected",
                    "ha_enabled": self.ha_enabled, "ha_peer": self.ha_peer, "port": self.port, "runs": self.runs,
                    "ha_ip": self.ha_ip, "ha_allow": sorted(self.ha_allow),
                    "timers": self._timer_list(), "timer_sound": self.timer_sound,
                    "timer_alarm": self._timer_alarm_status(),
                    "satellite": self.block_id, "prefix": self.prefix, "name": self.name, "mdns": self.mdns,
                    "area": self.area, "label": self.label,
                    "aliases": self.aliases, "scope": self.scope,
                    "mic_node": self.mic_node(), "reply_node": self.reply_node(), "hold": self.hold,
                    "wired_by": ("override" if self.mic_override else "block" if self._block() is not None else "guess"),
                    "block": (self._block() or {}).get("block"),
                    "timings": dict(self.timings), "run_started": self.run_started, "max_listen_s": self.max_listen_s,
                    "wake": self.wake, "wake_wanted": self.wake_wanted, "wake_word": (f"{' / '.join(wake_label(m) for m in self.wake_ids())} (on this device)" if self.wake_engine == "local"
                                  and not self._wake_engine_note else self.wake_word), "wake_max_min": self.wake_max_min,
                    "wake_ends_in_s": (round(self.wake_until - time.time()) if self.wake_until != float("inf") else None) if self.wake else None,
                    "wake_detections": self.wake_detections,
                    "wake_engine": self.wake_engine, "wake_engine_note": self._wake_engine_note,
                    "wake_model": self.wake_model, "wake_model_2": self.wake_model_2, "wake_models": available_wake_models(),
                    "streaming_to_ha": bool(self._rec is not None and (self._phase == "command" or (self.wake and self._phase is None))),
                    "link": ({"peer": self._link.peer, "queued": len(self._link.q), "sent": self._link.sent,
                              "dropped_audio": self._link.dropped} if self._link is not None else None)}

    def _set(self, **kw):
        with self.lock:
            for k, v in kw.items():
                setattr(self, k, v)
        self.bus.publish(dict({"type": "voice"}, **self.status()))

    def ptt(self, source="api"):
        """Start a PTT window (a trigger: ends at the end of the utterance, or after max_listen_s). In wake-word mode with
        the on-device engine it starts a command run as if the wake word had been heard (a tap on the avatar's screen)."""
        if self._silence_alarm(f"push-to-talk ({source})"):
            return {"ok": True, "state": self.state, "note": "silenced the timer alarm"}
        tap = None
        with self.lock:
            hushed = self._hush_lost("a tap")
            if hushed and not (self.ha_connected and self.ha_enabled):
                return {"ok": True, "state": self.state, "note": "stopped the line about no answer"}
            if not self.ha_connected:
                if self._play is None:
                    self.timings, self.cancelled = {"ptt": time.time()}, False
                    self._say_lost("not-connected")
                raise RuntimeError("Home Assistant is not connected to the voice satellite (Wyoming on :%d)" % self.port)
            if not self.ha_enabled:
                raise RuntimeError("the satellite is paused in Home Assistant (muted or disabled)")
            if self.wake:
                tap = self._tap_ok()
        if tap is not None:
            return self._tap(source) if tap is True else tap
        with self.lock:
            if self.state == "listening":
                return {"ok": True, "state": self.state, "note": "already listening"}
            if settling(self):
                raise RuntimeError("she is still finishing the run you cancelled: try again in a moment")
            mic = self.mic_node()
            if not mic:
                raise RuntimeError("no microphone: wire a source (the AEC's clean mic) into the Voice assistant block's \"listen\" input")
            self.runs += 1
            self.run_started = time.time()
            self.cancelled, self.dropped_types = False, set()   # a new run: nothing more to drop
            self.timings = {"ptt": self.run_started}
            self.last_text, self.last_reply, self.last_error = "", "", ""
            self._send("run-pipeline", {"start_stage": "asr", "end_stage": "tts", "restart_on_end": False,
                                        "snd_format": {"rate": 22050, "width": 2, "channels": 1}})
            self._send("audio-start", {"rate": MIC_RATE, "width": MIC_WIDTH, "channels": MIC_CH, "timestamp": 0})
            self._rec = open_recorder(mic, "owl voice PTT mic", self._log)
            self._listen_until = time.time() + self.max_listen_s
            threading.Thread(target=self._pump, args=(self._rec,), daemon=True).start()
        self._set(state="listening", mic_live=True)
        self._log(f"PTT ({source}): listening on {mic} (run {self.runs})")
        return {"ok": True, "state": "listening", "mic": mic, "run": self.runs}

    def ptt_hold(self, on, source="api"):
        on = bool(on)
        with self.lock:
            self.hold = on
        if on:
            if self.state != "listening":
                return self.ptt(source=source)
            return {"ok": True, "state": self.state}
        self._stop_listening("released")
        return {"ok": True, "state": self.state}

    def cancel(self, source="api"):
        """End the run now and drop its answer (a tap on Nyx's screen while she listens or answers).

        The command stream is closed at once (in wake-word mode the local detector keeps listening) and whatever HA
        still sends for that run is dropped (CANCELLED_EVENTS), so a half-heard sentence is never answered. In
        wake-word mode she is back to listening for her word; otherwise she is idle.
        """
        with self.lock:
            st, phase, playing = self.state, self._phase, self._play is not None
            playing_answer = playing and self._play is not getattr(self, "_lost", None)     # also one waiting behind the line
            idle = "wake" if self.wake else "idle"
            open_run = st != idle or phase not in (None, "wake")       # e.g. a late answer whose sound has not begun
            if self._hush_lost(f"cancelled by {source}") and not playing_answer and not open_run:
                return {"ok": True, "state": st, "cancelled": True}
            if st == idle and phase in (None, "wake") and not playing:
                return {"ok": True, "state": st, "cancelled": False, "note": "nothing to cancel"}
            self.cancelled, self.cancelled_at = True, time.time()
        if phase == "command":                             # wake-word mode: end the command, keep the detector's mic
            self._end_command("cancelled")
        elif phase is None and st == "listening":
            self._stop_listening("cancelled")              # a push-to-talk window: close its mic
        if playing or self._play is not None:
            self._abort_play("cancelled")
        self._set(state=idle, last_text="", last_reply="")
        self._log(f"run cancelled by {source}; its answer will be dropped")
        return {"ok": True, "state": self.state, "cancelled": True}

    # ------------------------------------------------------------------ wake word test mode
    def set_wake(self, on, source="api"):
        on = bool(on)
        with self.lock:
            if not on:
                if not self.wake:
                    if _off_for_good(source):         # off already, but wanted back (Home Assistant is away or has paused her)
                        self._remember(False)
                        self._wake_waits_for_mic = False
                    return {"ok": True, "wake": False}
                self.wake = False
                self._phase = None
                self._off_reason, self._off_at = source, time.time()
                self._stop_listening("wake word mode off")
                if source == "HA disconnected":
                    self._release_play(source)         # what has arrived plays out (a reconnect is no reason to cut it)
                else:
                    self._abort_play(f"wake word mode off: {source}")
                self._set(state="idle")
                if _off_for_good(source):
                    self._remember(False)              # an explicit off; a disconnect or pause keeps the wish
                    self._wake_waits_for_mic = False
                self._log(f"wake word mode OFF ({source}) after {self.wake_detections} detection(s)")
                return {"ok": True, "wake": False}
            if self.wake:
                return {"ok": True, "wake": True, "note": "already on"}
            if not self.ha_connected:
                # switched on before Home Assistant has connected (a room's new assistant): remember the wish, so it
                # listens the moment HA runs the satellite (the persisted switch resumes it), like an existing room
                self._remember(True)
                if getattr(self, "_was_linked", False):
                    threading.Thread(target=self._away_listen, daemon=True, name="voice-away").start()
                self._log(f"wake word wanted ({source}): it listens once Home Assistant connects to :{self.port}")
                return {"ok": True, "wake": False, "wake_wanted": True,
                        "note": f"listens for {self.wake_model!r} once Home Assistant connects (Wyoming on :{self.port})"}
            if not self.ha_enabled:
                self._remember(True)                   # so it listens again after the unmute
                raise RuntimeError("the satellite is paused in Home Assistant (muted or disabled)")
            mic = self.mic_node()
            if not mic:
                raise RuntimeError("no microphone: wire a source (the AEC's clean mic) into the Voice assistant block's \"listen\" input")
            if self._rec is not None:
                self._stop_listening("wake word test mode replaces the PTT window")
            self.wake, self.wake_detections = True, 0
            self.wake_until = time.time() + self.wake_max_min * 60 if self.wake_max_min > 0 else float("inf")
            self.runs += 1
            self.run_started = time.time()
            self.timings = {"wake_on": self.run_started}
            self.last_text, self.last_reply, self.last_error = "", "", ""
            self._start_wake_stream(mic)
        self._set(state="wake", mic_live=True)
        self._remember(True)
        self._log(f"wake word mode ON ({source}): " + (f"listening on {mic} for {self.wake_model!r} on this device (nothing goes to HA until it is heard)"
                                                  if self._phase is not None else f"streaming {mic} to HA for the pipeline's wake word")
            + (f" for at most {self.wake_max_min:g} min" if self.wake_max_min > 0 else " (no time limit)"))
        return {"ok": True, "wake": True, "ends_in_s": self.wake_max_min * 60 if self.wake_max_min > 0 else None}

    def _persist(self):
        atomic_write(self.state_file, {"wake": self.wake_wanted, "wake_model": self.wake_model,
                                       "wake_model_2": self.wake_model_2, "changed": time.time(), "ha_ip": self.ha_ip,
                                       "timer_sound": self.timer_sound, "timer_alarm": self.timer_alarm,
                                       "timer_alarm_sound": self.timer_alarm_sound, "timer_say": self.timer_say,
                                       "tts": self.tts, "tts_voice": self.tts_voice})

    def _remember(self, on):
        """The switch survives restarts and reboots: a listening satellite comes back listening."""
        try:
            self.wake_wanted = bool(on)
            self._persist()
        except Exception as e:
            self._log(f"could not persist the wake switch: {e}")

    def ha_may_run(self, ip):
        """May a connection from `ip` become the control link? The first one ever pins Home Assistant's address."""
        with self.lock:
            if ip in self.ha_allow or ip == self.ha_ip:
                return True
            if self.ha_ip is not None:
                return False
            self.ha_ip = ip
        try:
            self._persist()
        except Exception as e:
            self._log(f"could not persist Home Assistant's address: {e}")
        self._log(f"Home Assistant's address {ip} pinned: only it runs this satellite from now on (OWL_VOICE_ALLOW adds others)")
        return True

    def forget_ha(self):
        """Unpin Home Assistant's address (HA moved): the next run-satellite pins its new one. Only while HA is not
        connected, so this cannot be used to take an active link away from it."""
        with self.lock:
            if self.ha_connected:
                raise ValueError(f"Home Assistant is connected from {self.ha_peer}: forget its address while it is offline")
            old, self.ha_ip = self.ha_ip, None
        self._persist()
        self.bus.publish(dict({"type": "voice"}, **self.status()))
        self._log(f"Home Assistant's address {old} forgotten: the next Home Assistant to connect is pinned")
        return {"ok": True, "forgot": old}

    def set_wake_model(self, name, source="api"):
        """Choose the on-device wake word (voice.wake_model). Takes effect at once while listening; persisted."""
        name = str(name or "").strip()
        if name not in available_wake_models():
            raise RuntimeError(f"no wake word model {name!r}; choose one of {', '.join(available_wake_models())}")
        if self.wake_engine == "local":
            LocalWake(name).close()                 # load it once now, so a broken custom model fails here, not silently
        with self.lock:
            self.wake_model = name
        self._remember(self.wake_wanted)
        self._set()
        self._log(f"wake word model -> {name!r} ({source})" + ("" if self.wake_engine == "local" else
                                                         " (only used by the on-device engine; HA's wake stage is active)"))
        return {"ok": True, "wake_model": name}

    def set_wake_model_2(self, name, source="api"):
        """Choose a second on-device wake word (voice.wake_model_2), heard alongside wake_model; "no_wake_word" turns it off."""
        name = str(name or "").strip() or NO_WAKE_MODEL
        if name == "none":
            name = NO_WAKE_MODEL
        if name != NO_WAKE_MODEL and name not in available_wake_models():
            raise RuntimeError(f"no wake word model {name!r}; choose none or one of {', '.join(available_wake_models())}")
        if name != NO_WAKE_MODEL and self.wake_engine == "local":
            LocalWake(name).close()
        with self.lock:
            self.wake_model_2 = name
        self._remember(self.wake_wanted)
        self._set()
        self._log(f"second wake word model -> {name!r} ({source})")
        return {"ok": True, "wake_model_2": name}

    def wake_ids(self):
        """The model ids the on-device engine listens for: wake_model, then wake_model_2 when it is set and differs."""
        second = getattr(self, "wake_model_2", NO_WAKE_MODEL)
        return (self.wake_model,) + ((second,) if second not in (NO_WAKE_MODEL, "", None, self.wake_model) else ())

    def _resume_if_wanted(self, why):
        """After HA connects and enables us: back to listening if the switch was on. A skipped resume is logged (it
        used to be silent, which hid the reconnect race), and the watchdog retries while the link is up."""
        if not self.wake_wanted or self.wake:
            return
        if not (self.ha_connected and self.ha_enabled):
            self._log(f"wake word mode not resumed ({why}): HA connected={self.ha_connected} enabled={self.ha_enabled}")
            return
        if not self.mic_node():
            # no mic yet (the design is not restored, or nothing is wired into 'listen'): not a failure to give up on;
            # the wish is kept and mic_wired() resumes as soon as the design wires one
            with self.lock:
                self._wake_waits_for_mic = True
            self._log(f"wake word mode waits for a microphone ({why}): it resumes once the design wires one into the "
                      f"Voice assistant block's \"listen\" input")
            return
        try:
            self.set_wake(True, source=f"resume ({why})")
        except Exception as e:
            self._log(f"resume of the wake mode failed ({why}): {e}")

    def mic_wired(self, why="the design wired a microphone"):
        """A deploy or restore (VoiceSet.sync) or the watchdog: if a resume is waiting for a mic and the design now
        has one, resume. Once per wait: a resume that then fails for another reason is logged, not retried."""
        with self.lock:
            if not self._wake_waits_for_mic or not self.mic_node():
                return False
            self._wake_waits_for_mic = False
        self._resume_if_wanted(why)
        return True

    def _rearm_wake(self, why):
        """HA stops its pipeline after an announcement, a started conversation or an error and then waits for the
        satellite's next run-pipeline (restart_on_end only covers a normal run end): send the wake stage again."""
        if not self.wake or self._link is None or self._phase is not None:
            return                                  # the on-device engine never asks HA for a wake stage
        try:
            self._send("run-pipeline", {"start_stage": "wake", "end_stage": "tts", "restart_on_end": True,
                                        "snd_format": {"rate": 22050, "width": 2, "channels": 1}})
            self._last_arm = time.time()
            self._log(f"wake stage re-armed ({why})")
        except Exception as e:
            self._log(f"re-arm failed: {type(e).__name__}: {e}")

    def _start_wake_stream(self, mic):
        """On-device engine: the mic feeds the local detector, nothing goes to HA until it fires. HA engine (fallback):
        run-pipeline from the wake stage (HA detects with the pipeline's wake word entity; restart_on_end keeps it
        listening after every run) and the continuous mic stream."""
        self._phase = None
        if self.wake_engine == "local":
            try:
                if self._detector is None or self._detector.id != self.wake_ids():
                    if self._detector is not None:
                        self._detector.close()
                    self._detector = WakeSet(self.wake_ids())
                self._detector.reset()
                self._phase, self._wake_engine_note = "wake", ""
            except Exception as e:
                self._detector = None
                self._wake_engine_note = f"on-device engine unavailable ({type(e).__name__}: {e}); using HA's wake stage"
                self._log(f"wake word: {self._wake_engine_note}")
        if self._phase is None:
            self._send("run-pipeline", {"start_stage": "wake", "end_stage": "tts", "restart_on_end": True,
                                        "snd_format": {"rate": 22050, "width": 2, "channels": 1}})
            self._send("audio-start", {"rate": MIC_RATE, "width": MIC_WIDTH, "channels": MIC_CH, "timestamp": 0})
        self._rec = self._record(mic)
        self._listen_until = self.wake_until
        self._last_arm = time.time()
        self._announce = False
        threading.Thread(target=self._pump, args=(self._rec,), daemon=True).start()

    def _record(self, mic):
        self._rec_target = mic
        return open_recorder(mic, "owl voice wake-word mic", self._log)

    def _retarget(self, mic):
        """The design now wires another source into the assistant's listen input: swap the recorder under the running
        wake stream (HA keeps its pipeline; the old pump sees it is no longer current and exits quietly)."""
        new = self._record(mic)
        with self.lock:
            old, self._rec = self._rec, new
        threading.Thread(target=self._pump, args=(new,), daemon=True).start()
        if old is not None:
            try:
                old.terminate()
                old.wait(2)
            except Exception:
                try:
                    old.kill()
                except Exception:
                    pass
        self._log(f"mic now {mic} (the design re-wired the voice assistant's listen input)")

    # ------------------------------------------------------------------ mic pump
    def _pump(self, rec):
        try:
            while rec.poll() is None:
                buf = rec.stdout.read(CHUNK)
                if not buf:
                    break
                # Level instrumentation: proves the satellite is streaming real audio to HA (remote debugging aid).
                _s = struct.unpack("<%dh" % (len(buf) // 2), buf[: len(buf) // 2 * 2])
                _pk = max((abs(x) for x in _s), default=0) / 32768.0
                self._lvl_pk = max(getattr(self, "_lvl_pk", 0.0), _pk)
                self._lvl_n = getattr(self, "_lvl_n", 0) + 1
                if time.time() - getattr(self, "_lvl_t", 0.0) > 2.0:
                    _db = 20 * __import__("math").log10(self._lvl_pk) if self._lvl_pk > 0 else -99.0
                    self._log(f"mic level peak {_db:.1f} dBFS over {self._lvl_n} chunks")
                    self._lvl_pk, self._lvl_n, self._lvl_t = 0.0, 0, time.time()
                with self.lock:
                    if self._rec is not rec:
                        break
                    if time.time() > self._listen_until:
                        break
                # Never send while holding self.lock: a stalled socket would freeze status()
                # and the Web GUI along with it.
                if self._phase is not None and self.wake:
                    self._local_step(buf)              # on-device wake word: HA only gets the command after it
                    continue
                # A slow HA costs dropped chunks here (the link's writer keeps the queue short), never a wait.
                self._send("audio-chunk", {"rate": MIC_RATE, "width": MIC_WIDTH, "channels": MIC_CH, "timestamp": 0}, buf,
                           droppable=True)
        except Exception as e:
            self._log(f"mic pump: {type(e).__name__}: {e}")
            link_lost = isinstance(e, ConnectionError)
        else:
            link_lost = False
        if self._rec is rec:
            if self.wake:
                self.set_wake(False, source="time limit" if time.time() > self._listen_until
                              else "HA disconnected" if link_lost else "mic ended")
                if time.time() <= self._listen_until:
                    threading.Timer(3.0, self._resume_if_wanted, ("mic ended",)).start()
            else:
                self._stop_listening("max listen time" if time.time() > self._listen_until else "mic ended")

    # ------------------------------------------------------------------ on-device wake word
    def _local_step(self, buf):
        """One mic chunk while the on-device engine is listening (pump thread). Phase 'wake': detect locally (not while
        a reply or announcement plays from our own speakers). Phase 'command': stream to HA until its VAD, a transcript,
        an error or max_listen_s ends the utterance."""
        if self._phase == "command":
            if time.time() > self._cmd_until:
                self._end_command("max listen time")
                return
            self._send("audio-chunk", {"rate": MIC_RATE, "width": MIC_WIDTH, "channels": MIC_CH, "timestamp": 0}, buf,
                       droppable=True)
            return
        det = self._detector
        if det is None or det.id != self.wake_ids():
            try:
                if det is not None:
                    det.close()
                det = self._detector = WakeSet(self.wake_ids())
            except Exception as e:
                self._log(f"wake word models {self.wake_ids()!r}: {type(e).__name__}: {e}")
                self._detector = None
                if det is not None and det.id:
                    self.wake_model = det.id[0]
                    self.wake_model_2 = det.id[1] if len(det.id) > 1 else NO_WAKE_MODEL
                else:
                    self.wake_model, self.wake_model_2 = DEFAULT_WAKE_MODEL, NO_WAKE_MODEL
                return
        if self._play is not None:
            self._pre = b""                 # her own voice is no part of the next command
            return
        if self.state in ("processing", "responding"):
            # A run is in flight (command sent, reply not back yet). A wake word now would start a new run, and HA
            # cancels the old one: the answer is lost and the new run can hang in HA (2026-12-04, bedroom: the user
            # repeated the wake word 2 s after the command; run 1 died mid-STT, run 2 never got audio). The watchdog
            # ends a run with no reply after RUN_TIMEOUT_S, so this cannot lock the wake word out for longer.
            self._wake_stale = True
            self._pre = b""
            return
        if getattr(self, "_wake_stale", False):
            self._wake_stale = False
            det.reset()                    # don't score across the gap
        self._pre = (getattr(self, "_pre", b"") + buf)[-PREROLL_BYTES:] if PREROLL_BYTES else b""
        if det.process(buf, RING_CUTOFF) if self._ringing() else det.process(buf):
            pre, self._pre = self._pre, b""
            self._local_detected(det, pre)

    def _ringing(self):
        """An alarm sounds in this room now: the hub's Sound player (alarm_ringing, set by the server) or a timer."""
        alarm, hub = getattr(self, "_alarm", None), getattr(self, "alarm_ringing", None)
        try:
            return bool((alarm is not None and alarm.ringing()) or (hub is not None and hub()))
        except Exception:
            return False

    def _tap_ok(self):
        """In wake-word mode (lock held): True when a tap may start a command run now, a result dict when there is
        nothing to do (the command is already streaming); raises when it cannot."""
        if self._phase == "command" or self.state == "listening":
            return {"ok": True, "state": "listening", "note": "already listening"}
        if self._phase != "wake":
            raise RuntimeError("wake word mode streams the mic to Home Assistant's own wake word stage; push-to-talk "
                               "works with the on-device engine (OWL_VOICE_WAKE_ENGINE=local) or with voice.wake_word off")
        if self.state in ("processing", "responding") or self._play is not None:
            # the same rule as a wake word heard now: a second run would make HA cancel this one's answer
            raise RuntimeError("a run is in flight (waiting for or playing the reply): try again when it is done")
        if settling(self):
            raise RuntimeError("she is still finishing the run you cancelled: try again in a moment")
        return True

    def _tap(self, source):
        """Push-to-talk in wake-word mode: the command run a detection starts, without the detection."""
        with self.lock:
            self.runs += 1
        self._log(f"PTT ({source}) in wake word mode: starting a command run")
        self._start_command(self.wake_model)
        if self.state != "listening":
            raise RuntimeError(self.last_error or "could not start the run")
        return {"ok": True, "state": "listening", "run": self.runs, "via": "wake"}

    def _local_detected(self, det, pre=b""):
        det = getattr(det, "hit", None) or det      # a WakeSet: the model that heard its word
        if settling(self):
            self._log("wake word heard while the cancelled run is still finishing: ignored (say it again)")
            return
        with self.lock:
            self.wake_detections += 1
        self._log(f"wake word {det.id!r} heard on this device (score {det.score:.2f}); streaming the command to HA")
        self._start_command(det.id, pre)

    def _start_command(self, name, pre=b""):
        """Wake-word mode: switch the pump to the command phase and start HA's pipeline at speech to text, with the
        moment of mic before the detection first (`pre`; a tap has none)."""
        now = time.time()
        with self.lock:
            self.run_started = now
            self.cancelled, self.dropped_types = False, set()   # a new run: nothing more to drop
            self.timings = {"wake_on": self.timings.get("wake_on"), "detection": now}
            self._phase, self._cmd_until = "command", now + self.max_listen_s
        try:
            self._send("detection", {"name": name, "timestamp": 0})
            self._send("run-pipeline", {"start_stage": "asr", "end_stage": "tts", "restart_on_end": False,
                                        "snd_format": {"rate": 22050, "width": 2, "channels": 1}})
            self._send("audio-start", {"rate": MIC_RATE, "width": MIC_WIDTH, "channels": MIC_CH, "timestamp": 0})
            for k in range(0, len(pre), CHUNK):
                self._send("audio-chunk", {"rate": MIC_RATE, "width": MIC_WIDTH, "channels": MIC_CH, "timestamp": 0},
                           pre[k:k + CHUNK])     # a burst longer than AUDIO_BACKLOG: never droppable
        except ConnectionError as e:
            self._phase = "wake"
            self._set(last_error=f"wake word heard but HA is not connected ({e})")
            self._log(f"wake word heard but HA is not connected: {e}")
            self._silence_alarm("wake word")
            self._say_lost("not-connected")
            return
        self._set(state="listening", last_text="", last_reply="", last_error="")
        self._silence_alarm("wake word")
        self._chime()

    def _end_command(self, why):
        """The utterance is over: stop streaming to HA and go back to listening locally (state shows the run)."""
        if self._phase != "command":
            return
        self._phase = "wake"
        if self._detector is not None:
            self._detector.reset()
        self.timings["mic_closed"] = time.time()
        try:
            self._send("audio-stop", {"timestamp": 0})
        except Exception:
            pass
        if self.state == "listening":
            self._set(state="processing")
        self._log(f"command sent ({why}) after {self.timings['mic_closed'] - (self.timings.get('detection') or self.timings['mic_closed']):.1f} s")

    def _stop_listening(self, why):
        with self.lock:
            rec, self._rec = self._rec, None
        if rec is None:
            return
        # Teardown happens outside self.lock: rec.wait(2) would otherwise stall status()
        # (and the Web GUI polling it) for up to two seconds after every utterance.
        try:
            rec.terminate()
            rec.wait(2)
        except Exception:
            try:
                rec.kill()
            except Exception:
                pass
        self.timings["mic_closed"] = time.time()
        try:
            self._send("audio-stop", {"timestamp": 0})
        except Exception:
            pass
        self._set(mic_live=False, state="processing" if self.state == "listening" else self.state)
        self._log(f"mic closed ({why}) after {self.timings['mic_closed'] - self.timings.get('ptt', self.timings['mic_closed']):.1f} s")

    # ------------------------------------------------------------------ HA link
    def _send(self, typ, data=None, payload=b"", link=None, droppable=False):
        """Queue one frame on `link` (a _Link: a discovery probe that asked `describe` must get its own `info` back) or,
        without it, on the control link. Never blocks on HA; raises if there is no live link. `droppable` (audio chunks
        only) lets a link that HA is not reading drop the frame instead of queueing it."""
        if link is None:
            with self.lock:
                link = self._link
        if link is None:
            raise ConnectionError("Home Assistant is not connected")
        return link.send(encode_event(typ, data, payload), droppable=droppable)

    def _link_dead(self, link, why):
        """A _Link went down (its writer gave up, or it was replaced/reaped). The reader thread sees EOF right after and
        does the state cleanup in _serve; this only records why."""
        if link.is_ctrl and why != "closed":
            self._log(f"link killed ({link.peer}): {why}")
            with self.lock:
                mine = self._link is link
            if mine:
                self._set(last_error=why)

    def run(self):
        self.srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            self.srv.bind(("0.0.0.0", self.port))
        except OSError as e:
            self.last_error = f"cannot listen on :{self.port}: {e.strerror or e}"
            self._log(f"Wyoming satellite {self.name!r}: {self.last_error} (another assistant or program has that port?)")
            self.srv.close()
            return
        self.srv.listen(32)
        self.srv.settimeout(1.0)
        self._log(f"Wyoming satellite {self.name!r} on :{self.port} (PTT only; mic {self.mic_node() or 'none yet'}, reply -> {self.reply_node() or 'none yet'})")
        self._advertise()
        threading.Thread(target=self._watchdog, daemon=True).start()
        threading.Thread(target=self._thinker, daemon=True, name="voice-think").start()
        # the timer sound renders in pure Python (about 1.5 s on a Pi 5): do it now, not when a timer finishes
        threading.Thread(target=chimes.pcm, args=(self.timer_sound,), daemon=True, name="voice-chimes").start()
        threading.Thread(target=self._render_lines, daemon=True, name="voice-timer-say").start()   # the TTS, ahead of time
        while not self._halt.is_set():
            try:
                conn, addr = self.srv.accept()
            except socket.timeout:
                continue
            except OSError:
                break
            # One thread per connection: an idle or half-dead HA link must not stop us accepting
            # the next one (the old inline _serve() left CLOSE-WAIT sockets jammed in the backlog).
            threading.Thread(target=self._serve, args=(conn, addr), daemon=True).start()
        self._unadvertise()

    def _advertise(self):
        """mDNS _wyoming._tcp so HA's Wyoming integration discovers us (python3-zeroconf is in the image)."""
        try:
            from zeroconf import ServiceInfo, Zeroconf
            ip = self.cfg.ip
            self._zc = Zeroconf()
            self._zi = ServiceInfo("_wyoming._tcp.local.", f"{self.mdns}._wyoming._tcp.local.", addresses=[socket.inet_aton(ip)],
                                   port=self.port, properties={}, server=f"{self.mdns}.local.")
            self._zc.register_service(self._zi)
            self._log(f"advertised _wyoming._tcp as {self.mdns} at {ip}:{self.port}")
        except Exception as e:
            self._log(f"zeroconf: {type(e).__name__}: {e} (add the satellite in HA by host and port)")

    def _unadvertise(self):
        try:
            if self._zc:
                self._zc.unregister_service(self._zi)
                self._zc.close()
        except Exception:
            pass

    def _info(self):
        return {"asr": [], "tts": [], "handle": [], "intent": [], "wake": [],
                "satellite": {"name": self.name, "attribution": {"name": "owl-node", "url": "https://github.com/MorningstarOwl"},
                              "installed": True, "description": "owl-node dsp push-to-talk satellite (AEC clean mic, reply ducks the music)",
                              "version": "0.7.0", "area": self.area or self.cfg.area or None, "has_vad": False,
                              "snd_format": {"rate": 22050, "width": 2, "channels": 1}}}

    def _serve(self, conn, addr):
        peer = f"{addr[0]}:{addr[1]}"
        conn.settimeout(None)
        rf = conn.makefile("rb")
        link = _Link(conn, peer, on_dead=self._link_dead)
        with self.lock:
            self._links.add(link)
        # HA opens TWO kinds of connection: its satellite (control) link, which starts with run-satellite, and the
        # ~30 s describe-only probe that connects, asks describe and hangs up. A probe must never take over the control
        # link, nor its close be mistaken for HA going away -- that used to disarm the wake word every 30 s.
        # A control link that is no longer THE control link (replaced, or killed by its writer) is shut down and never
        # answered again: HA only reconnects when its link dies or goes 5 s without an event (assist_satellite.py,
        # _PING_TIMEOUT), so answering its pings on a link we have written off keeps HA connected to nothing.
        # 0.14: only Home Assistant's pinned address may make a connection the control link (ha_may_run), and a
        # connection that is not the control link may only describe and ping: audio, synthesize, detection and the
        # rest used to be acted on from any connection, so anything on the LAN could speak through the house.
        try:
            while not self._halt.is_set():
                ev = read_event(rf)
                if ev is None or link.dead:
                    break
                if ev[0] == "run-satellite" and not link.is_ctrl:
                    if not self.ha_may_run(addr[0]):
                        self._log(f"refused run-satellite from {peer}: this satellite runs for Home Assistant at {self.ha_ip} "
                            "(forget that address in the designer while HA is offline, or add this one to OWL_VOICE_ALLOW)")
                        link.close("not Home Assistant's address")
                        break
                    link.is_ctrl = True
                    self._take_over(link)
                elif link.is_ctrl and self._link is not link:
                    link.close("stale control link (replaced or written off); HA must reconnect")
                    break
                elif not link.is_ctrl and ev[0] not in ("describe", "ping", "pong"):
                    self._log(f"ignored {ev[0]} from {peer}: not the control link")
                    continue
                elif ev[0] == "describe" and not link.is_ctrl:
                    self._last_probe_at = time.time()
                self._handle(*ev, link=link)
        except (OSError, ValueError) as e:
            if not link.dead:
                self._log(f"link {peer}: {type(e).__name__}: {e}")
        finally:
            link.close("closed")
            self._release_play(f"its link {peer} closed", link=link)
            with self.lock:
                self._links.discard(link)
                mine = self._link is link
                if mine:
                    self._link = None
                    self._link_lost_at = time.time()
            if mine:
                # HA can open its next control link while this one is still being torn down: the
                # old link's reset and the new link's run-satellite landed in the same second, and this cleanup
                # (set_wake -> _stop_listening waits up to 2 s for pw-record) then marked the NEW link
                # disconnected, so the 1 s resume saw ha_connected=False and voice stayed silently dead. Clean up
                # and drop the flags only while no newer link has taken over; _take_over stops a wake stream the
                # old link left running.
                with self.lock:
                    replaced = self._link is not None
                if not replaced:
                    self._was_linked = True
                    if time.time() - getattr(self, "_paused_asked_at", 0.0) < 10:
                        threading.Thread(target=self._lost_after_pause, args=(self.timings,), daemon=True, name="voice-lost").start()
                    else:
                        self._say_lost("disconnected")
                    # she was listening until now (a stop of Home Assistant pauses her first); muted or off stays off
                    listening = self.wake or time.time() - getattr(self, "_paused_on_at", 0.0) < 10
                    if self.wake:
                        self.set_wake(False, source="HA disconnected")
                    self._stop_listening("HA disconnected")
                    self._release_play("HA disconnected")
                with self.lock:
                    replaced = self._link is not None
                    if not replaced:
                        self._set(ha_connected=False, ha_enabled=False, ha_peer=None, state="idle", mic_live=False)
                if not replaced and listening:
                    threading.Thread(target=self._away_listen, daemon=True, name="voice-away").start()
                self._log(f"Home Assistant disconnected ({peer}" + (f": {link.dead}" if link.dead != "closed" else "") + ")"
                    + (" — a newer link had already taken over" if replaced else ""))
            elif link.is_ctrl:
                self._log(f"previous HA link {peer} closed ({link.dead})")
            else:
                self._log(f"probe {peer} closed (describe only, link untouched)")
            try:
                rf.close()
                conn.close()
            except OSError:
                pass

    def _take_over(self, link):
        """Promote a connection to the control link, replacing any previous one.

        A wake stream still running for the previous link is stopped first (the wish is kept), so the run-satellite
        resume starts a fresh wake stage on THIS link instead of finding wake 'already on' and never arming it. The
        swap and the connected flag change together under the lock, so the previous link's cleanup cannot mark this
        link disconnected afterwards. The previous link is shut down for real, so HA cannot keep using it."""
        with self.lock:
            carried = self._link is not None and self.wake
            broken = self._link is not None
        if broken:
            self._say_lost("disconnected")
        if carried:
            self.set_wake(False, source="HA disconnected")
        with self.lock:
            old, self._link = self._link, link
            self._set(ha_connected=True, ha_peer=link.peer, last_error="")
        if old is not None:
            old.close(f"replaced by {link.peer}")
        self._log(f"Home Assistant link established ({link.peer})" + (f" (replaced {old.peer})" if old is not None else ""))

    def _handle(self, typ, data, payload, link=None):
        if typ not in ("ping", "pong", "audio-chunk"):
            self._log(f"ha -> {typ}{f' ({len(payload)} B payload)' if payload else ''}")
        if getattr(self, "cancelled", False) and typ in CANCELLED_EVENTS:
            if time.time() - getattr(self, "cancelled_at", 0.0) < CANCEL_DROP_S:
                seen = getattr(self, "dropped_types", set())
                if typ not in seen:                        # one line per kind: a reply is dozens of audio-chunks
                    seen.add(typ)
                    self.dropped_types = seen
                    self._log(f"dropped {typ}: the run it belongs to was cancelled")
                if typ in ("audio-stop", "error"):
                    self.cancelled = False                 # HA has finished that run: a new one may start
                return
            self.cancelled = False                            # long after: it is somebody else's
        if typ == "describe":
            self._send("info", self._info(), link=link)
        elif typ == "run-satellite":
            self._set(ha_enabled=True)
            threading.Timer(1.0, self._resume_if_wanted, ("HA enabled the satellite",)).start()
        elif typ == "pause-satellite":
            asked = self._in_flight()              # Home Assistant also sends this when it stops or restarts
            self._paused_on_at = time.time() if self.wake else 0.0
            self._paused_asked_at = time.time() if asked else 0.0       # a mute looks the same: _serve speaks when the link closes too
            if self.wake:
                self.set_wake(False, source="paused by HA")
            self._abort_play("paused by HA")
            self._set(ha_enabled=False, state="idle")
        elif typ == "ping":
            self._send("pong", data or None, link=link)
        elif typ == "pong":
            pass
        elif typ == "transcribe":
            self.timings["transcribe"] = time.time()
        elif typ == "voice-started":
            self.timings["voice_started"] = time.time()
        elif typ == "voice-stopped":
            self.timings["voice_stopped"] = time.time()
            if self.wake and self._phase is not None:
                self._end_command("end of utterance")
            elif self.wake:
                self._set(state="processing")           # the stream stays open: HA restarts at the wake stage after the run
            else:
                self._stop_listening("end of utterance")
        elif typ == "detection" and self._phase is None:
            self.timings = {"wake_on": self.timings.get("wake_on"), "detection": time.time()}     # one run's timings
            self.wake_detections += 1
            self.run_started = time.time()
            self._set(state="listening", last_text="", last_reply="", last_error="")
            self._silence_alarm("wake word")
            self._log(f"wake word detected ({data.get('name')!r}), listening for the command")
            self._chime()                     # the audible cue: a blip, then talk
        elif typ == "transcript":
            self.timings["transcript"] = time.time()
            self._set(last_text=data.get("text") or "", state="processing")
            if self.wake and self._phase is not None:
                self._end_command("transcript")
            elif not self.wake:
                self._stop_listening("transcript")
            self._log(f"heard: {data.get('text')!r}")
        elif typ == "synthesize":
            self.timings["synthesize"] = time.time()
            self._announce = False
            self._set(last_reply=data.get("text") or "", state="responding")
            self._log(f"reply: {data.get('text')!r}")
        elif typ == "audio-start":
            # audio with no synthesize before it in this run = an announcement / started conversation from HA's side
            self._announce = not self.timings.get("synthesize") or (self.timings.get("played") or 0) > self.timings["synthesize"]
            self._start_play(data, link)
        elif typ == "audio-chunk":
            self._play_chunk(payload)
        elif typ == "audio-stop":
            self._finish_play()
        elif typ == "error":
            self.timings["error"] = time.time()
            self._say_lost(data.get("code") or "error")
            if self.wake and self._phase is not None:
                self._end_command("pipeline error")    # back to listening on this device; nothing to re-arm in HA
                self._set(last_error=f"{data.get('code') or 'error'}: {data.get('text') or ''}", state="wake")
            elif self.wake:
                # HA does not restart the pipeline after an error (restart_on_end is ignored then): start the wake stage again
                self._set(last_error=f"{data.get('code') or 'error'}: {data.get('text') or ''}", state="wake")
                self._rearm_wake("pipeline error")
            else:
                self._stop_listening("pipeline error")
                self._set(last_error=f"{data.get('code') or 'error'}: {data.get('text') or ''}", state="idle")
            self._log(f"pipeline error: {data}")
        elif typ in ("timer-started", "timer-updated", "timer-cancelled", "timer-finished"):
            self._timer_event(typ, data)
        elif typ in ("detection", "detect", "streaming-started", "streaming-stopped") or (typ or "").startswith("timer-"):
            pass
        else:
            self._log(f"unhandled event {typ} {data}")

    # ------------------------------------------------------------------ timers (HA keeps them, we show and ring)
    def _timer_list(self, now=None):
        """The timers for the status (and the avatar's countdown): soonest first, remaining_s as of now."""
        now = time.time() if now is None else now
        with self.lock:
            out = []
            for t in self.timers.values():
                t = dict(t)
                if t.get("active") and t.get("ends_at"):
                    t["remaining_s"] = max(0, round(t["ends_at"] - now))
                out.append(t)
        return sorted(out, key=lambda t: (not t.get("ringing"), t.get("remaining_s") or 0, t.get("started_at") or 0))

    def _timer_event(self, typ, data):
        """timer-started {id, total_seconds, name, start_hours/minutes/seconds}, timer-updated {id, is_active,
        total_seconds}, timer-cancelled {id}, timer-finished {id}. HA's total_seconds is what is LEFT when it sends
        the event (a pause or added time sends timer-updated with the new remainder)."""
        now, tid = time.time(), str(data.get("id") or "")
        with self.lock:
            timers = {k: dict(v) for k, v in self.timers.items()}
            t = timers.get(tid)
            secs = max(0, int(data.get("total_seconds") or 0))
            if typ == "timer-started":
                t = {"id": tid, "name": data.get("name") or "", "total_s": secs, "remaining_s": secs,
                     "ends_at": now + secs, "active": True, "ringing": False, "started_at": now}
            elif typ == "timer-updated":
                active = bool(data.get("is_active", True))
                t = t or {"id": tid, "name": "", "total_s": secs, "ringing": False, "started_at": now}
                t.update(remaining_s=secs, active=active, ends_at=now + secs if active else None,
                         total_s=max(int(t.get("total_s") or 0), secs))
            elif typ == "timer-cancelled":
                timers.pop(tid, None)
                t = None
            else:                                  # timer-finished (also for a timer set before we restarted)
                t = t or {"id": tid, "name": "", "total_s": 0, "started_at": now}
                t.update(remaining_s=0, ends_at=now, active=False, ringing=True, finished_at=now)
            if t is not None:
                timers[tid] = t
            self.timers = timers
            ringing = any(x.get("ringing") for x in timers.values())
        what = (t or {}).get("name") or "timer"
        if typ == "timer-started":
            self._log(f"{what} started: {secs} s")
            if self.timer_alarm and not self._timer_alarm_status()["say_ready"]:
                threading.Thread(target=self._say_pcm, daemon=True, name="voice-timer-say").start()
        elif typ == "timer-updated":
            self._log(f"{what} updated: {secs} s left" + ("" if t.get("active") else " (paused)"))
        elif typ == "timer-cancelled":
            self._log(f"timer {tid} cancelled")
        else:
            self._log(f"{what} finished: ringing")
        if typ == "timer-finished":
            self._ring()
        elif not ringing:
            self._silence_alarm(f"timer {typ[6:]}", drop=False)
        self._set()

    def _ring(self, chime=False):
        """A finished timer: with a timer_alarm block, say timer_say and then play that block (_MusicAlarm); else, or
        if the block will not play (chime=True), ring the timer sound into the reply sink (a reply's way out: it ducks
        the music). Nothing new while one rings already (chime=True replaces the music alarm that gave up)."""
        with self.lock:
            if not chime and self._alarm is not None and self._alarm.ringing():
                return
            if self.timer_alarm and not chime:
                block, sound = self.timer_alarm, self.timer_alarm_sound
                self._alarm = _MusicAlarm(block, sound, self._speech, TIMER_RING_S, done=self._alarm_done,
                                          spawn=getattr(self, "_spawn", None),
                                          call=getattr(self, "_engine_call", None),
                                          fallback=lambda: self._ring(chime=True))
                self._log(f"timer alarm: saying {self.timer_say!r}, then playing {block}"
                          + (f" ({sound})" if sound else "") + f" (at most {TIMER_RING_S:.0f} s)")
                return
            target = self.reply_node()
            cmd = ["pw-play", "--raw", "--rate", str(CUE_RATE), "--channels", "1", "--format", "s16",
                   "--volume", f"{TIMER_VOLUME:.2f}",
                   "-P", '{ node.name = "owl-voice-alarm" node.description = "owl voice timer alarm" '
                         'media.role = Notification }']
            if target:
                cmd += ["--target", target]
            cmd.append("-")
            sound = self.timer_sound
            self._alarm = _Alarm(cmd, TIMER_RING_S, lambda: chimes.pcm(sound), done=self._alarm_done,
                                 spawn=getattr(self, "_spawn", None))
        self._log(f"timer alarm ringing ({sound}) into {target or 'the default sink'} (at most {TIMER_RING_S:.0f} s)")

    def _render_lines(self):
        """Every line she may need when the TTS is not there to ask; a failed one is tried again for a while."""
        for wait in (0, 60, 300, 1800):
            if self._halt.wait(wait):
                return
            if all([self._say_pcm(text=t) for t in (self.timer_say, LOST_SAY, LATE_SAY, MUTE_SAY) if t not in ("", "-")]) or not self.tts:
                return

    def _say_pcm(self, render=True, text=None):
        """A spoken line (the timer's, unless given) as (pcm, rate, width, channels): from memory, from the TTS (kept on
        disk too), or the copy on disk when the TTS is down. None without a line, a TTS, or any copy."""
        text, addr, voice = self.timer_say if text is None else text, self.tts, self.tts_voice
        if not (text and addr):
            return None
        key = (text, addr, voice)
        got = self._say_cache.get(key)
        if got:
            return got
        path = os.path.join(config.STATE_DIR, "dsp-voice-say-" + hashlib.sha1(repr(key).encode()).hexdigest()[:12] + ".wav")
        if render:
            try:
                t0 = time.time()
                got = tts(addr, text, voice)
                self._log(f"line {text!r} rendered by the TTS at {addr} in {time.time() - t0:.1f} s "
                          f"({len(got[0]) / (got[1] * got[2] * got[3]):.1f} s of speech)")
                try:
                    tmp = path + ".tmp"
                    with wave.open(tmp, "wb") as w:
                        w.setnchannels(got[3])
                        w.setsampwidth(got[2])
                        w.setframerate(got[1])
                        w.writeframes(got[0])
                    os.replace(tmp, path)
                except OSError:
                    pass
            except Exception as e:
                self._log(f"line {text!r}: the TTS at {addr} failed ({type(e).__name__}: {e})")
        if not got:
            try:
                with wave.open(path, "rb") as w:
                    got = (w.readframes(w.getnframes()), w.getframerate(), w.getsampwidth(), w.getnchannels())
            except (OSError, EOFError, wave.Error):
                return None
        self._say_cache[key] = got
        return got

    def _speech(self, text=None, render=True):
        """A spoken line (the timer's, unless given) as (pw-play command into the reply sink, pcm, seconds), or None."""
        got = self._say_pcm(render, text)
        if not got:
            return None
        pcm, rate, width, ch = got
        cmd = ["pw-play", "--raw", "--rate", str(rate), "--channels", str(ch),
               "--format", {1: "s8", 2: "s16", 4: "s32"}.get(width, "s16"), "--volume", "1.0",
               "-P", '{ node.name = "owl-voice-timer-say" node.description = "owl voice timer line" '
                     'media.role = Notification }']
        target = self.reply_node()
        if target:
            cmd += ["--target", target]
        cmd.append("-")
        return cmd, pcm, len(pcm) / float(rate * width * ch)

    def _in_flight(self):
        """Something was asked in the run that is going on, and no reply has started."""
        tm = self.timings
        heard = bool(self.last_text.strip()) or "voice_started" in tm
        return (self.state in ("listening", "processing", "responding") and ("detection" in tm or "ptt" in tm) and heard
                and not tm.get("reply_audio"))

    def _say_lost(self, code):
        """No answer came for something she was asked: say so, once per run (see the top). Call it before the state is reset."""
        with self.lock:
            tm, run = self.timings, "detection" in self.timings or "ptt" in self.timings
            # Home Assistant checks the whole pipeline before it listens: with the brain or the TTS missing it sends the error
            # before any words, so every other code counts as asked once she was called
            asked = (True if code == "paused" else self._in_flight() if code == "disconnected" else      # paused: the caller looked
                     bool(self.last_text.strip()) or "voice_started" in tm if code == "timeout" else code not in NOTHING_ASKED)
            if not (run and asked) or tm.get("said_lost") or tm.get("reply_audio") or getattr(self, "cancelled", False):
                return
            tm["said_lost"] = time.time()
            line = MUTE_SAY if tm.get("synthesize") else LATE_SAY if code == "timeout" else LOST_SAY
        self._speak_lost(line, code)

    def _lost_after_pause(self, tm):
        """Home Assistant paused her in the middle of a question and then hung up: a restart, unless it is back at once (an
        unmute does the same)."""
        self._halt.wait(PAUSED_BACK_S)
        if not self.ha_connected and self.timings is tm and not self._halt.is_set():
            self._say_lost("paused")

    def _speak_lost(self, line, code):
        speech = self._speech(line, render=False) if line != "-" else None     # no asking the TTS now: it may be what is down
        if not speech:
            if line != "-":
                self._log(f"no answer ({code}), and no spoken line for it yet")
            return False
        cmd, pcm, secs = speech
        if self._ringing():
            return False
        with self.lock:
            if self._play is not None:
                return False                       # never over a reply or an announcement
            r = self._play = self._lost = _Reply(cmd, len(pcm) / max(0.1, secs), done=self._lost_done, spawn=getattr(self, "_spawn", None))
        r.feed(pcm)
        r.end()
        self._log(f"no answer ({code}): saying {line!r}")
        return True

    def _lost_done(self, r):
        with self.lock:
            if self._play is r:
                self._play = None
            self._lost = None if getattr(self, "_lost", None) is r else getattr(self, "_lost", None)
        if r.error:
            self._log(f"could not say it: {r.error}")

    def _hush_lost(self, why):
        """Stop her "no answer" line, when that is what is playing. -> True if it was."""
        with self.lock:
            r, self._lost = getattr(self, "_lost", None), None
            if r is None:
                return False
            if self._play is r:                    # else a late answer already waits behind it
                self._play = None
        if r.kill():
            self._log(f"the line about no answer stopped ({why})")
        return True

    def _away_listen(self):
        """Home Assistant is away, so the wake word mode is off. Keep hearing her word on this device, only to say that nothing can
        answer (or to stop a ringing alarm), until Home Assistant is back. It has its own recorder and detector and
        changes nothing of the run state."""
        def away():
            return not self._halt.is_set() and not self.ha_connected and self.wake_wanted and self.wake_engine == "local"
        with self.lock:
            if getattr(self, "_away", False):
                return
            self._away = True
        rec = det = None
        try:
            end = time.time() + AWAY_AFTER_S
            while time.time() < end:
                if self._halt.wait(0.2) or not away():
                    return
            mic = self.mic_node()
            if not mic or not self.tts or LOST_SAY == "-":
                return
            det = WakeSet(self.wake_ids())
            rec = open_recorder(mic, "owl voice wake-word mic", self._log)
            threading.Thread(target=self._away_guard, args=(rec, away), daemon=True, name="voice-away-guard").start()
            self._set(mic_live=True)
            self._log("Home Assistant is away: listening for the wake word only to say so")
            said = 0.0
            while away():
                buf = rec.stdout.read(CHUNK)
                if not buf:
                    return
                if self._play is not None:
                    continue
                ringing = self._ringing()
                if (det.process(buf, RING_CUTOFF) if ringing else det.process(buf)) and time.time() - said > AWAY_AGAIN_S:
                    said = time.time()
                    det.reset()
                    if not self._silence_alarm("wake word"):
                        self._speak_lost(LOST_SAY, "not-connected")
        except Exception as e:
            self._log(f"listening while Home Assistant is away: {type(e).__name__}: {e}")
        finally:
            for stop in ((rec.kill, rec.wait) if rec is not None else ()) + ((det.close,) if det is not None else ()):
                try:
                    stop()
                except Exception:
                    pass
            with self.lock:
                self._away = False
                if rec is not None and self._rec is None:
                    self._set(mic_live=False)

    def _away_guard(self, rec, away):
        """Ends the recorder the moment Home Assistant is back (a read on a silent microphone would wait on)."""
        while rec.poll() is None and away():
            time.sleep(0.2)
        try:
            rec.kill()
        except Exception:
            pass

    def _timer_alarm_status(self):
        return {"alarm": self.timer_alarm, "sound": self.timer_alarm_sound, "say": self.timer_say, "tts": self.tts,
                "tts_voice": self.tts_voice,
                "say_ready": bool(self._say_cache.get((self.timer_say, self.tts, self.tts_voice)))}

    def set_timer_alarm(self, source="api", **kw):
        """Change how a finished timer rings (POST /api/dsp/voice/timer-alarm): alarm (a Sound player block, "" = the
        chime), sound (a library sound for it, "" = its own), say (the line), tts (host:port), tts_voice. Persisted;
        the line is rendered again in the background."""
        names = {"alarm": "timer_alarm", "sound": "timer_alarm_sound", "say": "timer_say", "tts": "tts",
                 "tts_voice": "tts_voice"}
        bad = sorted(set(kw) - set(names))
        if bad:
            raise ValueError(f"unknown setting(s) {', '.join(bad)}; use {', '.join(names)}")
        if kw.get("tts") and not re.fullmatch(r"[A-Za-z0-9._-]+:\d{1,5}", str(kw["tts"])):
            raise ValueError(f"tts must be host:port, not {kw['tts']!r}")
        with self.lock:
            for k, v in kw.items():
                setattr(self, names[k], str(v or "").strip())
        self._remember(self.wake_wanted)
        self._set()
        self._log(f"timer alarm -> {self._timer_alarm_status()} ({source})")
        threading.Thread(target=self._render_lines, daemon=True, name="voice-timer-say").start()
        return dict({"ok": True}, **self._timer_alarm_status())

    def set_timer_sound(self, name, source="api"):
        """Choose the timer alarm's sound (voice.timer_sound): one of chimes.NAMES. Persisted; plays it once as a
        preview (not while a run is in flight or the alarm rings)."""
        name = str(name or "").strip()
        if name not in chimes.SOUNDS:
            raise RuntimeError(f"no timer sound {name!r}; choose one of {', '.join(chimes.NAMES)}")
        with self.lock:
            self.timer_sound = name
            quiet = self.state in ("listening", "processing", "responding") or (
                self._alarm is not None and self._alarm.ringing())
        self._remember(self.wake_wanted)
        self._set()
        self._log(f"timer sound -> {name!r} ({source})")
        if not quiet:
            threading.Thread(target=lambda: self._play_cue(chimes.pcm(name), TIMER_VOLUME, f"timer sound {name!r}"),
                             daemon=True, name="voice-timer-preview").start()
        return {"ok": True, "timer_sound": name}

    def _silence_alarm(self, why, drop=True):
        """Stop a ringing alarm (the wake word, a tap / PTT, a cancel, stopping). True when one was ringing. drop: the
        finished timers leave the list too."""
        with self.lock:
            a = self._alarm
        if a is None or not a.stop(why):
            return False
        if drop:
            self._drop_finished()
        return True

    def _alarm_done(self, a):
        with self.lock:
            if self._alarm is a:
                self._alarm = None
        self._log(f"timer alarm stopped ({a.why}) after {time.time() - a.started:.1f} s")
        self._drop_finished()

    def _drop_finished(self):
        with self.lock:
            if not any(t.get("ringing") for t in self.timers.values()):
                return
            self.timers = {k: v for k, v in self.timers.items() if not v.get("ringing")}
        self._set()

    # ------------------------------------------------------------------ reply playback (into the ducker's sidechain)
    def _chime(self):
        """Audible cue on wake-word detection, in its own thread so the Wyoming reader never blocks on it."""
        if CUE_ON:
            self._play_cue(cue_pcm(), CUE_VOLUME, "wake")

    def _thinker(self):
        """The thinking cue: while a run waits for HA's reply (state processing, the command over, no synthesize /
        reply audio / error yet), play think_pcm() THINK_DELAY_S after the end of speech and every THINK_REPEAT_S
        after that, at most THINK_MAX times. A new run (new timings) starts the count again."""
        if not THINK_ON:
            return
        pcm, run_key, count = think_pcm(), None, 0
        while not self._halt.is_set():
            time.sleep(0.25)
            with self.lock:
                st, tm, t0 = self.state, dict(self.timings), self.run_started or 0
            ends = [tm[k] for k in ("mic_closed", "voice_stopped", "transcript") if tm.get(k) and tm[k] >= t0]
            if st != "processing" or not ends:
                continue
            t_end = min(ends)
            if any((tm.get(k) or 0) >= t_end for k in ("synthesize", "reply_audio", "error")):
                continue
            key = (t0, tm.get("detection"), tm.get("ptt"))
            if key != run_key:
                run_key, count = key, 0
            if count >= THINK_MAX or time.time() < t_end + THINK_DELAY_S + count * THINK_REPEAT_S:
                continue
            count += 1
            if count == 1:
                with self.lock:
                    if self.timings.get("mic_closed") == tm.get("mic_closed"):
                        self.timings["thinking"] = time.time()
            self._play_cue(pcm, THINK_VOLUME, f"thinking ({count}, {time.time() - t_end:.1f} s after speech)")

    def _play_cue(self, pcm, volume, what):
        """Play a short cue into the reply sink, in its own thread."""
        target = self.reply_node()

        def run():
            cmd = ["pw-play", "--raw", "--rate", str(CUE_RATE), "--channels", "1", "--format", "s16",
                   "--volume", f"{volume:.2f}",
                   "-P", '{ node.name = "owl-voice-cue" node.description = "owl voice cue" '
                         'media.role = Notification }']
            if target:
                cmd += ["--target", target]
            cmd.append("-")
            p = None
            try:
                p = subprocess.Popen(cmd, stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                                     start_new_session=True)
                p.communicate(pcm, timeout=len(pcm) / (CUE_RATE * 2) + 5)
                self._log(f"{what} cue played ({len(pcm) / (CUE_RATE * 2):.2f} s at {volume:.2f} into "
                    f"{target or 'the default sink'})")
            except Exception as e:
                try:
                    if p:
                        p.kill()
                except Exception:
                    pass
                self._log(f"{what} cue failed: {e}")

        threading.Thread(target=run, daemon=True, name="voice-cue").start()

    def _start_play(self, fmt, link=None):
        """audio-start: a new _Reply (after her "no answer" line, should that still be playing). One still arriving is abandoned (HA gave up on that stream, as before); one that
        is complete and still playing out finishes first."""
        prev = self._play
        if prev is not None and not prev.ended:
            self._abort_play("a new reply started")
            prev = None
        target = self.reply_node()
        rate, width, ch = int(fmt.get("rate") or 22050), int(fmt.get("width") or 2), int(fmt.get("channels") or 1)
        f = {1: "s8", 2: "s16", 4: "s32"}.get(width, "s16")
        # --volume 1.0: WirePlumber restores a stored per-application volume onto pw-play streams (once 0.006: every
        # reply inaudible); an explicit volume is applied after the restore
        cmd = ["pw-play", "--raw", "--rate", str(rate), "--channels", str(ch), "--format", f, "--volume", "1.0",
               "-P", '{ node.name = "owl-voice-reply" node.description = "owl voice reply" media.role = Notification }']
        if target:
            cmd += ["--target", target]
        cmd.append("-")
        self.timings["reply_audio"] = time.time()
        self._play = _Reply(cmd, rate * width * ch, link=link, announce=bool(getattr(self, "_announce", False)),
                            after=prev if prev is not None and prev.playing() else None, done=self._reply_done,
                            spawn=getattr(self, "_spawn", None))
        self._set(state="responding")

    def _play_chunk(self, payload):
        r = self._play
        if r is not None:
            r.feed(payload)                        # queued: the reader never waits on the speaker

    def _finish_play(self):
        """audio-stop: that is the whole reply. Its thread plays it out, then _reply_done reports `played`."""
        r = self._play
        if r is not None:
            r.end()

    def _reply_done(self, r):
        """A reply's thread has finished: played out (send `played` on the link it came on, if HA still holds it),
        failed, or killed (_abort_play already logged why)."""
        with self.lock:
            current = self._play is r
            if current:
                self._play = None
            same_link = r.link is None or self._link is r.link
        if r.killed:
            return
        self.timings["played"] = time.time()
        if same_link:
            try:
                self._send("played", link=r.link)
            except Exception:
                pass
        if current and self.state == "responding":
            self._set(state="wake" if self.wake else "idle")
        self._log(f"{'announcement' if r.announce else 'reply'} played ({r.secs():.1f} s of audio into "
                  f"{self.reply_node() or 'the default sink'})" + (f"; {r.error}" if r.error else "")
                  + ("" if same_link else "; HA reconnected meanwhile, so no 'played' on the new link"))
        if same_link and self.wake and (r.announce or REARM_AFTER_REPLY):
            # only announcements/cancellations: HA restores its own wake stage after a normal reply
            self._rearm_wake("after playback")

    def _abort_play(self, why="stopped"):
        """Silence the reply now (an explicit wake-off, a pause, the run timeout, a newer stream, stopping)."""
        with self.lock:
            r, self._play = self._play, None
        if r is not None and r.kill():
            self._log(f"{'announcement' if r.announce else 'reply'} stopped ({why}) {time.time() - r.started:.1f} s "
                      f"after it started ({r.secs():.1f} s of audio received)")

    def _release_play(self, why, link=None):
        """No more of the reply will arrive (the link it came on is gone, or HA reconnected): play what has arrived
        instead of cutting it off. With `link`, only a reply that came on that link."""
        r = self._play
        if r is None or (link is not None and r.link is not link):
            return
        if r.end():
            self._log(f"{'announcement' if r.announce else 'reply'} cut off by HA ({why}): playing the "
                      f"{r.secs():.1f} s that arrived")

    def _reply_busy(self, now=None):
        """A reply is arriving (audio within REPLY_STALL_S) or playing out: the run timeout must leave it alone."""
        r = self._play
        if r is None or r.killed:
            return False
        return r.ended or (now or time.time()) - r.last_in < REPLY_STALL_S

    def _watchdog(self):
        """A run that gets no reply ends after RUN_TIMEOUT_S; a listening window never outlives max_listen_s."""
        while not self._halt.is_set():
            time.sleep(1.0)
            with self.lock:
                st, t0, rec = self.state, self.run_started, self._rec
            if self.wake and time.time() > self.wake_until:
                self.set_wake(False, source="time limit")
            elif REARM_IDLE_S > 0 and self.wake and st == "wake" and time.time() - max(getattr(self, "_last_arm", 0), self.timings.get("detection") or 0) > REARM_IDLE_S:
                self._rearm_wake("periodic")           # safety net (idle re-arm): a wake stage HA dropped without telling us; a
                                                       # re-arm restarts HA's wake stage and drops audio in flight, so rarely
            elif rec is not None and not self.wake and time.time() > self._listen_until:
                self._stop_listening("max listen time")
            elif (st in ("processing", "responding") and not self.wake and t0 and time.time() - t0 > RUN_TIMEOUT_S
                  and not self._reply_busy()):
                self._abort_play("run timed out")
                self._set(state="idle", last_error=self.last_error or "no reply from the pipeline in time")
                self._log("run timed out")
                self._say_lost("timeout")
            elif (st in ("listening", "processing", "responding") and self.wake and self.timings.get("detection")
                  and time.time() - self.timings["detection"] > RUN_TIMEOUT_S and not self._reply_busy()):
                self._abort_play("wake-word run timed out")
                self._set(state="wake", last_error=self.last_error or "no reply from the pipeline in time")
                self._log("wake-word run timed out, back to listening for the wake word")
                self._say_lost("timeout")
            # Safety net for the HA reconnect race: the switch is on and a control link is up and enabled, but wake
            # went off because of a disconnect and no resume armed it. Never after an explicit off, a time limit, a
            # pause or during PTT; at most every 10 s, so a resume that keeps failing cannot flood the log.
            # D3.1: the listen wire is the design's: follow a re-wire (or a removed wire) while streaming
            if self.wake and rec is not None and st == "wake":
                want = self.mic_node()
                if want is None:
                    self.set_wake(False, source="no mic in the design")
                elif want != getattr(self, "_rec_target", want):
                    try:
                        self._retarget(want)
                    except Exception as e:
                        self._log(f"retarget to {want}: {type(e).__name__}: {e}")
            now = time.time()
            if self._wake_waits_for_mic and not self.wake:
                self.mic_wired("watchdog: the design wired a microphone")   # backstop for a mic set outside a sync
            if (not self.wake and self.wake_wanted and self._off_reason == "no mic in the design" and rec is None
                    and st == "idle" and self.mic_node() and self._link is not None and self.ha_connected and self.ha_enabled
                    and now - self._wd_resume_at > 10):
                self._wd_resume_at = now
                self._resume_if_wanted("watchdog: a mic is wired again")
            if (not self.wake and self.wake_wanted and self._off_reason in ("HA disconnected", "mic ended") and rec is None
                    and st == "idle" and self._link is not None and self.ha_connected and self.ha_enabled
                    and now - self._off_at > 5 and now - self._wd_resume_at > 10):
                self._wd_resume_at = now
                self._resume_if_wanted("watchdog: link up, wake wanted")
            self._reap_and_nudge(now)

    def _reap_and_nudge(self, now):
        """Never leave HA holding a link we have written off. Any connection that carried run-satellite but is not the
        control link is shut down (its reader also does this on its next event; this catches a silent one). HA's
        satellite task reconnects 3 s after its link dies and retries every 10 s (assist_satellite.py on_restart /
        on_reconnect), so this is all it takes to get run-satellite again; zeroconf re-discovery would NOT help (the
        config flow aborts as already_configured), and describe probes cannot be turned into a satellite link.
        If HA is clearly alive (probes keep coming) yet no control link has arrived for ORPHAN_WARN_S while the wake
        word is wanted, every other connection from HA is closed too and it is logged loudly: then HA's satellite task
        itself is stuck, which only an entry reload in HA fixes."""
        with self.lock:
            cur, links = self._link, list(self._links)
        for l in links:
            if l.is_ctrl and l is not cur and not l.dead:
                l.close("stale control link (reaper); HA must reconnect")
        if (cur is None and self.wake_wanted and now - self._link_lost_at > ORPHAN_WARN_S
                and now - self._last_probe_at < 45 and now - self._orphan_warned_at > 300):
            self._orphan_warned_at = now
            for l in links:
                if not l.dead and now - l.opened > 10:
                    l.close("orphan sweep")
            self._log(f"WARNING: wake word wanted and HA is reachable (describe probes), but HA has not opened the satellite "
                f"link for {now - self._link_lost_at:.0f} s; its satellite task looks stuck (reload the Wyoming entry)")

    def stop(self):
        self._halt.set()
        self._stop_listening("stopping")
        self._abort_play("satellite stopping")
        self._silence_alarm("satellite stopping")
        for link in list(self._links):
            try:
                link.close("satellite stopping")
            except Exception:
                pass
        try:
            if self.srv:
                self.srv.close()
        except Exception:
            pass


class VoiceSet:
    """The hub's Wyoming satellites (0.14: one voice assistant per room). The original one (PRIMARY_PORT, voice.*) runs
    whenever the dsp role does, as before; every other Voice assistant block of the deployed design gets a satellite of
    its own on the block's port, started when a deploy (or the restore after a reboot) brings the block and stopped
    when it goes or moves to another port. sync() is called by Controls on every deploy/rollback/restore and every
    SYNC_S by a thread of ours, so a block that failed to bind its port is retried."""

    def __init__(self, cfg, dep, bus, make=None):
        self.cfg, self.dep, self.bus = cfg, dep, bus
        self._make = make or Voice
        self.primary = self._make(cfg, dep, bus)
        self.extra = {}                          # block id -> Voice
        self._retry_at = {}                      # block id -> when to try again after its satellite died (a port taken)
        self.lock = threading.RLock()
        self.on_change = None                    # () after satellites came or went (Controls rebuilds its controls)
        self._halt = threading.Event()
        self._thread = None

    def all(self):
        with self.lock:
            return [self.primary] + [self.extra[k] for k in sorted(self.extra)]

    def get(self, block=None):
        """The satellite behind controls of `block` (None: the original one)."""
        with self.lock:
            return self.primary if block is None else self.extra.get(block)

    def by_block(self, block):
        """The satellite bound to the design's Voice assistant block `block` (the original one included)."""
        for v in self.all():
            if v.block_id == block or (v.block_id is None and (v._block() or {}).get("block") == block):
                return v
        return None

    def wanted(self):
        """block id -> its compiled entry, for every Voice assistant block that is not the original satellite's."""
        d = self.dep.desired
        vs = (getattr(d, "voices", None) or {}) if d else {}
        return {bid: v for bid, v in vs.items() if int(v.get("port") or PRIMARY_PORT) != self.primary.port}

    def sync(self, notify=True):
        """Match the running satellites to the design; True when the set changed."""
        changed = False
        with self.lock:
            want = self.wanted()
            for bid, v in list(self.extra.items()):
                w = want.get(bid)
                if w is None or int(w["port"]) != v.port or not v.is_alive():
                    why = "gone from the design" if w is None else "moved to another port" if int(w["port"]) != v.port else "stopped"
                    log(f"voice assistant {v.label or bid!r} on :{v.port}: {why}, stopping its satellite")
                    try:
                        v.stop()
                    except Exception as e:
                        log(f"stopping {bid}: {type(e).__name__}: {e}")
                    del self.extra[bid]
                    if w is not None and int(w["port"]) == v.port:
                        self._retry_at[bid] = time.time() + 60
                    changed = True
            for bid, w in want.items():
                v = self.extra.get(bid)
                if v is None and time.time() < self._retry_at.get(bid, 0):
                    continue
                if v is None:
                    v = self._make(self.cfg, self.dep, self.bus, port=w["port"], block=bid, label=w.get("label"), area=w.get("area"),
                                   aliases=w.get("aliases"), scope=w.get("scope"))
                    try:
                        v.start()
                    except Exception as e:
                        log(f"voice assistant {w.get('label') or bid!r}: could not start: {type(e).__name__}: {e}")
                        continue
                    self.extra[bid] = v
                    changed = True
                    log(f"voice assistant {w.get('label') or bid!r}: satellite {v.name!r} on :{v.port} (mDNS {v.mdns})")
                elif (w.get("label"), w.get("area"), tuple(w.get("aliases") or []), w.get("scope") or "room") != \
                        (v.label, v.area, tuple(v.aliases), v.scope):
                    v.label, v.area = w.get("label"), w.get("area")
                    v.aliases, v.scope = list(w.get("aliases") or []), w.get("scope") or "room"
                    v.name = f"Owl DSP {ha_identity(self.cfg)[1]} {v.label or bid}"
                    changed = True
            # the original satellite's block may name its area too (a hub moved to a machine in another room, or with
            # no area of its own, still tells Home Assistant where its assistant is); none: the node's own area
            d = self.dep.desired
            vs = (getattr(d, "voices", None) or {}) if d else {}
            prim = next((w for w in vs.values() if int(w.get("port") or PRIMARY_PORT) == self.primary.port), None)
            area = (prim or {}).get("area") or None
            if getattr(self.primary, "area", None) != area:
                self.primary.area = area
                changed = True
            # ... and its room's other names and reach, which owl_router reads from /api/dsp/rooms and the MQTT topic
            aliases = list((prim or {}).get("aliases") or [])
            scope = (prim or {}).get("scope") or "room"
            if (list(getattr(self.primary, "aliases", [])), getattr(self.primary, "scope", "room")) != (aliases, scope):
                self.primary.aliases, self.primary.scope = aliases, scope
                changed = True
            sats = [self.primary] + list(self.extra.values())
        # a satellite HA enabled before the design gave it a mic (the original one at boot) listens now; outside our
        # lock, since a resume takes the satellite's own and publishes
        for v in sats:
            if hasattr(v, "mic_wired"):
                try:
                    v.mic_wired()
                except Exception as e:
                    log(f"voice {getattr(v, 'name', v)!r}: resume after the mic was wired: {type(e).__name__}: {e}")
        if changed and notify and self.on_change:
            try:
                self.on_change()
            except Exception as e:
                log(f"voice set on_change: {type(e).__name__}: {e}")
        return changed

    def start(self):
        self.primary.start()
        self._thread = threading.Thread(target=self._loop, daemon=True, name="voice-set")
        self._thread.start()

    def _loop(self):
        while not self._halt.wait(SYNC_S):
            try:
                self.sync()
            except Exception as e:
                log(f"voice set: {type(e).__name__}: {e}")

    def stop(self):
        self._halt.set()
        for v in self.all():
            try:
                v.stop()
            except Exception:
                pass
