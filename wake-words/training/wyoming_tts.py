#!/usr/bin/env python3
"""Synthesize phrases with a Wyoming TTS server into 16 kHz mono WAVs (held-out test clips for a wake word).

    wyoming_tts.py --server 192.168.1.240:10200 --voice house --out clips/house "Hey Nyx" "Hey, Nyx!" ...
    wyoming_tts.py --server 127.0.0.1:10200 --describe      # list the server's voices

Standard library only (resampling uses numpy when present, else a linear fallback). The Wyoming protocol is JSON lines
with an optional data and payload block after each header line."""
import argparse, json, os, re, socket, wave

try:
    import numpy as np
except ImportError:  # pragma: no cover
    np = None


def _send(sock, typ, data=None, payload=b""):
    hdr = {"type": typ, "version": "1.5.3"}
    body = json.dumps(data or {}).encode()
    hdr["data_length"] = len(body)
    if payload:
        hdr["payload_length"] = len(payload)
    sock.sendall(json.dumps(hdr).encode() + b"\n" + body + payload)


def _recv(f):
    line = f.readline()
    if not line:
        return None, None, b""
    hdr = json.loads(line)
    data = hdr.get("data") or {}
    if hdr.get("data_length"):
        data.update(json.loads(f.read(hdr["data_length"])))
    payload = f.read(hdr["payload_length"]) if hdr.get("payload_length") else b""
    return hdr["type"], data, payload


def describe(server):
    host, port = server.rsplit(":", 1)
    with socket.create_connection((host, int(port)), timeout=30) as s:
        _send(s, "describe")
        f = s.makefile("rb")
        while True:
            typ, data, _ = _recv(f)
            if typ == "info" or typ is None:
                return data


def synth(server, text, voice=None, speaker=None, timeout=120):
    host, port = server.rsplit(":", 1)
    with socket.create_connection((host, int(port)), timeout=timeout) as s:
        d = {"text": text}
        if voice or speaker:
            d["voice"] = {k: v for k, v in (("name", voice), ("speaker", speaker)) if v}
        _send(s, "synthesize", d)
        f = s.makefile("rb")
        rate, width, ch, pcm = 22050, 2, 1, bytearray()
        while True:
            typ, data, payload = _recv(f)
            if typ is None or typ == "audio-stop":
                break
            if typ == "audio-start":
                rate, width, ch = data.get("rate", rate), data.get("width", width), data.get("channels", ch)
            elif typ == "audio-chunk":
                pcm += payload
            elif typ == "error":
                raise RuntimeError(data.get("text") or data)
    return bytes(pcm), rate, width, ch


def to_16k_mono(pcm, rate, width, ch):
    assert width == 2, f"only 16-bit audio is handled, got width {width}"
    if np is None:
        raise SystemExit("numpy is needed to resample")
    x = np.frombuffer(pcm, dtype="<i2").astype(np.float32)
    if ch > 1:
        x = x.reshape(-1, ch).mean(axis=1)
    if rate != 16000:
        n = int(round(len(x) * 16000 / rate))
        x = np.interp(np.linspace(0, len(x) - 1, n), np.arange(len(x)), x)
    return np.clip(x, -32768, 32767).astype("<i2").tobytes()


def write_wav(path, pcm16k):
    with wave.open(path, "wb") as w:
        w.setnchannels(1), w.setsampwidth(2), w.setframerate(16000)
        w.writeframes(pcm16k)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--server", required=True, help="host:port of the Wyoming TTS server")
    ap.add_argument("--voice", action="append", help="voice name (repeatable; default: the server's default)")
    ap.add_argument("--speaker", help="speaker within a multi-speaker voice")
    ap.add_argument("--out", help="output directory")
    ap.add_argument("--repeat", type=int, default=1, help="clips per phrase and voice (sampling TTS varies per run)")
    ap.add_argument("--describe", action="store_true", help="print the server's voices and exit")
    ap.add_argument("phrases", nargs="*")
    a = ap.parse_args()
    if a.describe:
        for prog in describe(a.server).get("tts", []):
            for v in prog.get("voices", []):
                print(prog.get("name"), v.get("name"), ",".join(l for l in v.get("languages", [])))
        return
    os.makedirs(a.out, exist_ok=True)
    for voice in a.voice or [None]:
        for i, text in enumerate(a.phrases):
            for r in range(a.repeat):
                pcm, rate, width, ch = synth(a.server, text, voice, a.speaker)
                slug = re.sub(r"[^a-z0-9]+", "_", text.lower()).strip("_")
                path = os.path.join(a.out, f"{voice or 'default'}__{i:02d}_{slug}__{r}.wav")
                write_wav(path, to_16k_mono(pcm, rate, width, ch))
                print(path)


if __name__ == "__main__":
    main()
