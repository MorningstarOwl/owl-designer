#!/usr/bin/env python3
"""Synthesize TEXT with a Wyoming Piper server into a 16 kHz mono WAV: wy_tts.py VOICE [SPEAKER] TEXT OUT.wav"""
import json, socket, subprocess, sys

def send(s, typ, data):
    d = json.dumps(data).encode()
    s.sendall(json.dumps({"type": typ, "data_length": len(d)}).encode() + b"\n" + d)

def read_event(f):
    hdr = json.loads(f.readline())
    data = hdr.get("data") or {}
    if hdr.get("data_length"):
        data.update(json.loads(f.read(hdr["data_length"])))
    payload = f.read(hdr["payload_length"]) if hdr.get("payload_length") else b""
    return hdr["type"], data, payload

def main():
    voice, rest = sys.argv[1], sys.argv[2:]
    speaker = None
    if len(rest) == 3:
        speaker, rest = rest[0], rest[1:]
    text, out = rest
    v = {"name": voice}
    if speaker is not None:
        v["speaker"] = speaker
    s = socket.create_connection(("127.0.0.1", 10200), timeout=60)
    f = s.makefile("rb")
    send(s, "synthesize", {"text": text, "voice": v})
    pcm, rate, width, ch = bytearray(), 22050, 2, 1
    while True:
        typ, data, payload = read_event(f)
        if typ == "audio-start":
            rate, width, ch = data["rate"], data["width"], data["channels"]
        elif typ == "audio-chunk":
            pcm += payload
        elif typ in ("audio-stop", "error"):
            if typ == "error":
                sys.exit(f"error: {data}")
            break
    # 0.4 s of silence before and 1 s after, as a person pausing; then 16 kHz mono s16 for the phone
    pad = lambda secs: bytes(int(rate * secs) * width * ch)
    raw = pad(0.4) + bytes(pcm) + pad(1.0)
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-f", "s16le", "-ar", str(rate), "-ac", str(ch), "-i", "-",
                    "-ar", "16000", "-ac", "1", "-sample_fmt", "s16", out], input=raw, check=True)

main()
