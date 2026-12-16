#!/usr/bin/env python3
"""Voice lab: type a line, pick a Kokoro voice, and hear the phone say it.

Synthesis runs on the phone (sherpa-onnx in /data/local/tmp/nyx, over adb), so what you hear and the time shown are
what Nyx would really sound like and how long she'd take. Results are cached on this machine.

    python3 nyx-phone/tools/voice-lab.py [port]      # then open http://127.0.0.1:8371
"""
import hashlib
import http.server
import json
import os
import re
import subprocess
import sys
import threading
import urllib.parse
from pathlib import Path

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8371
ADB = os.environ.get("ADB", str(Path.home() / "Android/Sdk/platform-tools/adb"))
PHONE = "/data/local/tmp/nyx"
LEXICONS = Path.home() / "models/nyx-phone/x-tts/kokoro-int8-multi-lang-v1_0"
CACHE = Path.home() / ".cache/nyx-voice-lab"
PICKED = "hx_xiaoyi50"  # the user's pick, 2026-12-10: Heart + Xiaoyi 50/50, 1.10x, +1.3 st

# Speaker IDs come from the models' own metadata (speaker_names). Only the English voices are listed.
V10 = ("af_alloy af_aoede af_bella af_heart af_jessica af_kore af_nicole af_nova af_river af_sarah af_sky "
       "am_adam am_echo am_eric am_fenrir am_liam am_michael am_onyx am_puck am_santa "
       "bf_alice bf_emma bf_isabella bf_lily bm_daniel bm_fable bm_george bm_lewis").split()
V11 = ["af_maple", "af_sol", "bf_vale"]
# Japanese and Chinese women reading English through the American dictionary: brighter, higher, accented.
V10_ASIA = {"jf_alpha": 37, "jf_gongitsune": 38, "jf_nezumi": 39, "jf_tebukuro": 40,
            "zf_xiaobei": 45, "zf_xiaoni": 46, "zf_xiaoxiao": 47, "zf_xiaoyi": 48}
VOICES = {n: ("kokoro-int8-multi-lang-v1_0", i) for i, n in enumerate(V10)}
VOICES.update({n: ("kokoro-int8-multi-lang-v1_1", i) for i, n in enumerate(V11)})
VOICES.update({n: ("kokoro-int8-multi-lang-v1_0", i) for n, i in V10_ASIA.items()})
# Heart mixed with the higher voices: phone pack speech/kokoro-lab, made by tools/voice-blends.py (same order).
BLENDS = [("tebukuro", 0.5), ("tebukuro", 0.3), ("alpha", 0.5), ("gongitsune", 0.5), ("nezumi", 0.5), ("xiaoyi", 0.5)]
LABELS = {}
for i, (other, w) in enumerate(BLENDS):
    vid = f"hx_{other}{int(w * 100)}"
    VOICES[vid] = ("kokoro-lab", i)
    LABELS[vid] = (f"Heart + {other.capitalize()}", f"{int((1 - w) * 100)} / {int(w * 100)} mix")

lock = threading.Lock()
_lex = {}


def lexicon(accent):
    if accent not in _lex:
        words = set()
        with open(LEXICONS / f"lexicon-{accent}-en.txt", encoding="utf-8") as f:
            for line in f:
                words.add(line.split(" ", 1)[0])
        _lex[accent] = words
    return _lex[accent]


def accent_of(voice):
    return "gb" if voice[0] == "b" else "us"


def missing_words(text, voice):
    lex = lexicon(accent_of(voice))
    seen, out = set(), []
    for w in re.findall(r"[a-z0-9']+", text.lower()):
        w = w.strip("'")
        if w and w not in lex and w not in seen:
            seen.add(w)
            out.append(w)
    return out


def clean(text):
    text = " ".join(text.split())[:300]
    return text.lstrip("-").strip()  # a leading "--" would be read as an option


def adb(*args, data=None, timeout=60):
    return subprocess.run([ADB, *args], input=data, capture_output=True, timeout=timeout)


def synth(voice, speed, text):
    pack, sid = VOICES[voice]
    length_scale = round(1.0 / speed, 3)
    key = hashlib.sha1(f"{voice}|{length_scale}|{text}".encode()).hexdigest()
    wav, meta = CACHE / f"{key}.wav", CACHE / f"{key}.json"
    if wav.exists() and meta.exists():
        return wav.read_bytes(), {**json.loads(meta.read_text()), "cached": True}
    with lock:
        CACHE.mkdir(parents=True, exist_ok=True)
        tmp = CACHE / "in.txt"
        tmp.write_text(text, encoding="utf-8")
        r = adb("push", str(tmp), f"{PHONE}/voicelab-in.txt")
        if r.returncode:
            raise RuntimeError("adb push failed: " + r.stderr.decode(errors="replace").strip())
        # Everything in this command is built from the whitelist above; the text itself is read from the pushed file.
        k = f"speech/{pack}"
        cmd = (f"cd {PHONE} && export LD_LIBRARY_PATH={PHONE}/sherpa; t0=$EPOCHREALTIME; "
               f"sherpa/sherpa-onnx-offline-tts --num-threads=4 --kokoro-model={k}/model.int8.onnx "
               f"--kokoro-voices={k}/voices.bin --kokoro-tokens={k}/tokens.txt "
               f"--kokoro-lexicon={k}/lexicon-{accent_of(voice)}-en.txt --kokoro-lang=en "
               f"--kokoro-length-scale={length_scale} --sid={sid} --output-filename={PHONE}/voicelab.wav "
               f"\"$(cat {PHONE}/voicelab-in.txt)\" >/dev/null 2>&1; echo $t0 $EPOCHREALTIME")
        r = adb("shell", cmd)
        try:
            t0, t1 = map(float, r.stdout.split())
        except ValueError:
            raise RuntimeError("synthesis failed on the phone: " + (r.stdout + r.stderr).decode(errors="replace"))
        out = adb("exec-out", f"cat {PHONE}/voicelab.wav").stdout
    if len(out) <= 44:
        raise RuntimeError("the phone made no audio (no known words?)")
    rate = int.from_bytes(out[24:28], "little") or 24000
    info = {"synth_ms": round((t1 - t0) * 1000), "audio_s": round((len(out) - 44) / 2 / rate, 2)}
    wav.write_bytes(out)
    meta.write_text(json.dumps(info))
    return out, {**info, "cached": False}


class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def send(self, code, body, ctype, headers=None):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        for k, v in (headers or {}).items():
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        u = urllib.parse.urlparse(self.path)
        q = {k: v[0] for k, v in urllib.parse.parse_qs(u.query).items()}
        try:
            if u.path == "/":
                self.send(200, PAGE.replace("__VOICES__", json.dumps(list(VOICES))).replace("__LABELS__", json.dumps(LABELS)).replace("__PICKED__", PICKED)
                          .encode(), "text/html; charset=utf-8")
            elif u.path == "/check":
                body = json.dumps({"us": missing_words(clean(q.get("text", "")), "af_x"),
                                   "gb": missing_words(clean(q.get("text", "")), "bf_x")})
                self.send(200, body.encode(), "application/json")
            elif u.path == "/say":
                voice, text = q.get("voice", ""), clean(q.get("text", ""))
                speed = min(1.5, max(0.6, float(q.get("speed", "1"))))
                if voice not in VOICES or not text:
                    return self.send(400, b"bad voice or empty text", "text/plain")
                audio, info = synth(voice, speed, text)
                self.send(200, audio, "audio/wav", {"X-Info": json.dumps(info)})
            else:
                self.send(404, b"not found", "text/plain")
        except Exception as e:  # shown on the page
            self.send(500, str(e).encode(), "text/plain")


PAGE = r"""<!DOCTYPE html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Nyx voice lab</title>
<style>
  :root { color-scheme: dark; --bg:#14121c; --card:#1f1c2b; --line:#33304a; --text:#ece8f6; --dim:#9c97b3;
          --accent:#c9a2ff; --warn:#ffc46b; }
  * { box-sizing: border-box; }
  body { margin:0; background:var(--bg); color:var(--text); font:15px/1.45 system-ui, sans-serif; }
  main { max-width: 980px; margin: 0 auto; padding: 28px 20px 60px; }
  h1 { font-size: 22px; margin: 0 0 4px; }
  .sub { color: var(--dim); margin: 0 0 20px; }
  textarea { width:100%; min-height:74px; resize:vertical; background:var(--card); color:var(--text);
             border:1px solid var(--line); border-radius:10px; padding:12px; font:inherit; }
  textarea:focus { outline: 2px solid var(--accent); outline-offset: 1px; }
  .chips { display:flex; flex-wrap:wrap; gap:6px; margin:10px 0 4px; }
  .chip { background:none; border:1px solid var(--line); color:var(--dim); border-radius:999px; padding:4px 10px;
          font:inherit; font-size:13px; cursor:pointer; }
  .chip:hover { color:var(--text); border-color:var(--accent); }
  .row { display:flex; align-items:center; gap:16px; flex-wrap:wrap; margin:14px 0 6px; }
  .row label { color:var(--dim); display:flex; align-items:center; gap:8px; }
  input[type=range] { accent-color: var(--accent); width: 160px; }
  .btn { background:var(--accent); color:#1a1426; border:0; border-radius:8px; padding:8px 14px; font:inherit;
         font-weight:600; cursor:pointer; }
  .btn.ghost { background:none; color:var(--text); border:1px solid var(--line); font-weight:500; }
  .btn:disabled { opacity:.5; cursor:default; }
  .warn { color:var(--warn); font-size:13px; min-height:20px; margin:6px 0 0; }
  h2 { font-size:13px; text-transform:uppercase; letter-spacing:.08em; color:var(--dim); margin:26px 0 10px; }
  .grid { display:grid; grid-template-columns:repeat(auto-fill, minmax(170px, 1fr)); gap:10px; }
  .card { background:var(--card); border:1px solid var(--line); border-radius:12px; padding:10px 12px;
          display:flex; align-items:center; gap:10px; cursor:pointer; text-align:left; color:inherit; font:inherit; }
  .card:hover { border-color: var(--accent); }
  .card.picked { border-color: var(--accent); box-shadow: 0 0 0 1px var(--accent) inset; }
  .card .play { width:30px; height:30px; flex:none; border-radius:50%; background:#2c2840; display:grid;
                place-items:center; color:var(--accent); font-size:12px; }
  .card.busy .play { animation: pulse 1s infinite; }
  .card.playing .play { background: var(--accent); color:#1a1426; }
  @keyframes pulse { 50% { opacity:.35; } }
  .card .name { font-weight:600; }
  .card .meta { color:var(--dim); font-size:12px; }
  .tag { color:var(--accent); font-size:11px; font-weight:600; margin-left:4px; }
  .err { color:#ff8a8a; }
  footer { color:var(--dim); font-size:13px; margin-top:28px; }
</style></head>
<body><main>
  <h1>Nyx voice lab</h1>
  <p class="sub">Every English Kokoro voice, spoken by the phone itself. The time under each voice is how long the
  phone took to make the line (it includes about 2 s of loading the model, which the app does only once).</p>

  <textarea id="text" aria-label="Line to speak">Kitchen lights are off. You're welcome, gorgeous.</textarea>
  <div class="chips" id="chips"></div>
  <p class="warn" id="warn"></p>

  <div class="row">
    <label>Speed <input type="range" id="speed" min="0.7" max="1.3" step="0.05" value="1.1"><span id="speedv">1.10×</span></label>
    <label title="Plays faster while she talks slower: same pace, higher and younger voice">Pitch <input type="range" id="pitch" min="1" max="1.3" step="0.02" value="1.08"><span id="pitchv">+1.3 st</span></label>
    <button class="btn" id="all">Play every voice</button>
    <button class="btn ghost" id="stop">Stop</button>
  </div>

  <div id="groups"></div>
  <footer>Click a voice to hear it; clicking again replays it from the cache. Nyx's current voice is marked
  <span class="tag">PICKED</span>. Voices from Kokoro v1.0, plus Maple, Sol and Vale from v1.1. The Japanese and
  Chinese voices read English with an accent; the blends mix Heart with them. Pitch raises the voice without changing
  the pace (the app can do the same when it plays her voice).</footer>
</main>
<script>
const VOICES = __VOICES__, LABELS = __LABELS__, PICKED = "__PICKED__";
const GROUPS = [["af","American women"],["hx","Heart blends (higher)"],["jf","Japanese women, speaking English"],
  ["zf","Chinese women, speaking English"],["am","American men"],["bf","British women"],["bm","British men"]];
const pitch = document.querySelector("#pitch");
const LINES = ["Kitchen lights are off. You're welcome, gorgeous.",
  "Your pasta timer is set for eight minutes, so don't wander off.",
  "It's seventy two degrees and sunny, perfect weather to steal a nap.",
  "I don't know that one yet, but my big brain does. Give me a second.",
  "Good morning, sleepyhead. Coffee first, then the world.",
  "Hoo! You startled me. What can I do for you?"];
const $ = s => document.querySelector(s);
const text = $("#text"), speed = $("#speed");
let audio = null, stopAll = false;

for (const l of LINES) {
  const b = document.createElement("button"); b.className = "chip"; b.textContent = l.length > 38 ? l.slice(0, 36) + "…" : l;
  b.title = l; b.onclick = () => { text.value = l; check(); }; $("#chips").append(b);
}
const label = v => LABELS[v] ? LABELS[v][0] : v.slice(3).replace(/^./, c => c.toUpperCase());
const sub = v => LABELS[v] ? LABELS[v][1] : v;
for (const [p, title] of GROUPS) {
  const h = document.createElement("h2"); h.textContent = title; $("#groups").append(h);
  const g = document.createElement("div"); g.className = "grid"; $("#groups").append(g);
  for (const v of VOICES.filter(v => v.startsWith(p))) {
    const c = document.createElement("button"); c.className = "card" + (v === PICKED ? " picked" : ""); c.dataset.voice = v;
    c.innerHTML = `<span class="play">▶</span><span><span class="name">${label(v)}</span>` +
      (v === PICKED ? '<span class="tag">PICKED</span>' : "") + `<br><span class="meta">${sub(v)}</span></span>`;
    c.onclick = () => { stopAll = true; play(c); };
    g.append(c);
  }
}

function stop() { if (audio) { audio.pause(); audio = null; } document.querySelectorAll(".playing").forEach(e => e.classList.remove("playing")); }

async function play(card) {
  stop();
  const v = card.dataset.voice, meta = card.querySelector(".meta");
  card.classList.add("busy"); meta.textContent = "making it on the phone…"; meta.classList.remove("err");
  try {
    const r = await fetch(`/say?voice=${v}&speed=${(speed.value / pitch.value).toFixed(3)}&text=${encodeURIComponent(text.value)}`);
    if (!r.ok) throw new Error(await r.text());
    const info = JSON.parse(r.headers.get("X-Info"));
    const url = URL.createObjectURL(await r.blob());
    meta.textContent = info.cached ? `${sub(v)} · made in ${(info.synth_ms/1000).toFixed(1)} s (cached)` :
      `${sub(v)} · made in ${(info.synth_ms/1000).toFixed(1)} s`;
    card.classList.remove("busy"); card.classList.add("playing");
    audio = new Audio(url); audio.preservesPitch = false; audio.playbackRate = Number(pitch.value);
    await new Promise(res => { audio.onended = audio.onpause = res; audio.play().catch(res); });
    card.classList.remove("playing");
  } catch (e) {
    card.classList.remove("busy"); meta.textContent = String(e.message || e).slice(0, 80); meta.classList.add("err");
  }
}

$("#all").onclick = async () => {
  stopAll = false; $("#all").disabled = true;
  for (const c of document.querySelectorAll(".card")) { if (stopAll) break; await play(c); }
  $("#all").disabled = false;
};
$("#stop").onclick = () => { stopAll = true; stop(); };
speed.oninput = () => $("#speedv").textContent = Number(speed.value).toFixed(2) + "×";
pitch.oninput = () => $("#pitchv").textContent = "+" + (12 * Math.log2(pitch.value)).toFixed(1) + " st";

let t;
async function check() {
  clearTimeout(t);
  t = setTimeout(async () => {
    const r = await fetch(`/check?text=${encodeURIComponent(text.value)}`).then(r => r.json());
    const parts = [];
    if (r.us.length) parts.push(`American voices skip: ${r.us.join(", ")}`);
    if (r.gb.length) parts.push(`British voices skip: ${r.gb.join(", ")}`);
    $("#warn").textContent = parts.length ? `Not in the dictionary, so silent (spell numbers out). ${parts.join(" · ")}` : "";
  }, 250);
}
text.oninput = check; check();
</script></body></html>
"""

if __name__ == "__main__":
    print(f"Nyx voice lab on http://127.0.0.1:{PORT}")
    http.server.ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
