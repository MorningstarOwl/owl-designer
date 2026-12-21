# The phone as an audio node (`AudioLink`)

The house's Nyx can hear and speak through this phone. When it does, this phone is a microphone and a speaker on the
hub's graph: the hub has the echo canceller, the room's assistant and the tools; the phone has the nearest microphone
and the only speaker in the bedroom.

This is the phone's half of the `nyx-phone` block on the Owl Designer canvas (`owl-node/dsp/blocks/nyx-phone.yaml`).

## A turn is one connection

```
phone -> hub    NYX1 <key-hex> <rate> <channels>\n      e.g.  NYX1 9f3a…  16000 1
hub   -> phone  OK\n                                   (or DENY\n, and the hub closes)
phone -> hub    S16LE PCM at that rate, that many channels        the microphone
hub   -> phone  S16LE PCM, 48 kHz stereo, ~20 ms at a time        her reply
```

- The key is 32 hex characters, the same value as the hub's `/etc/owl-node/phone.key`. A wrong key is `DENY` — the hub
  compares in constant time and does not say why.
- The hub accepts 8000–96000 Hz, 1 or 2 channels, and re-blocks whatever arrives into whole samples, so any chunking is
  fine on the way up.
- What comes down is fixed: 48 kHz stereo S16LE. Play it as it lands; never resample it here.
- There is no length field and no end message. The turn ends when either side closes.

**One turn at a time.** The hub holds a silence source and a drained sink while nothing is connected. A phone on Wi-Fi
streaming all day would be ~340 MB an hour and a flat battery, so a turn exists for a conversation, not for the day.

## The classes

| file | what it is |
|---|---|
| `app/src/house/owl/nyx/net/Link.java` | The wire: hello, the OK/DENY answer, read and write of raw PCM. **No Android imports**, so it runs on a desktop. |
| `app/src/house/owl/nyx/net/LinkKey.java` | The key at rest: an AES-256 key in the Android keystore encrypts the 32 hex characters; only ciphertext is in SharedPreferences. |
| `app/src/house/owl/nyx/net/AudioLink.java` | The Android half: `AudioRecord` (16 kHz mono, `VOICE_COMMUNICATION` — the source this app already uses) up, `AudioTrack` (48 kHz stereo) down, one turn, clean stop. |
| `tests/LinkProbe.java` | A desktop program that speaks the protocol to a real hub — the way this was checked before any phone was involved. |

## Measured, against the live hub block

```
$ java -cp /tmp/nyxprobe house.owl.nyx.test.LinkProbe 192.168.1.241 10710 ~/hub-phone.key 16000 1 6
hello accepted in 48 ms: 16000 Hz 1 ch
sent 192640 bytes (6.00 s of 16000 Hz 1 ch) in 6.02 s
down 193024 bytes in 363 chunks, peak 9000, the hub closed the turn
```

Peak 9000 is the 660 Hz tone played into `owl-phone1-spk` on the hub at amplitude 9000 — the download is byte-exact
(1 s of 48 kHz stereo = 192 000 bytes), and 16 kHz mono up is accepted as sent.

## Not wired yet

`AudioLink` is complete but nothing calls it: the phone's own brain still answers, and the local voice loop holds the
microphone. `AudioRecord` is exclusive on this phone, so a turn must not overlap it — a turn started while the local
engine is listening reports *"could not open the microphone (something else holds it)"*, and a wake word cannot be heard
while a turn holds it.

The three things a caller does:

```java
LinkKey.put(ctx, hexFromPhoneKey);                                  // once, ever
AudioLink link = AudioLink.with(ctx, "192.168.1.241", 10710, ui);     // the hub's address, this block's port
link.start();                                                        // a turn: mic up, her voice down
link.stop();                                                         // when the conversation is over
```

Until a key has been put, `start()` answers `no link key: this phone has never been given the hub's phone.key` and
opens nothing.
