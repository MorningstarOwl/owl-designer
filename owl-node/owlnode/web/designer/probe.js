// Owl Designer: listening to a point of the graph on this computer, and playing a test signal into an input.
import { h, useEffect, useRef, useState } from "./lib.js";
import { api } from "./api.js";

// ------------------------------------------------------------------ the listening probe
// The dsp role streams raw s16le stereo PCM of one point of the graph over a WebSocket (/api/dsp/probe, probe.py). The
// page is plain http on the LAN, where AudioWorklet is not available (secure contexts only), so the PCM is played as
// short AudioBuffers scheduled back to back with a small jitter buffer: ~120 ms behind the room, re-synced when the
// network or the two clocks drift.
export class ProbePlayer {
  constructor(onState) { this.onState = onState; this.ctx = null; this.ws = null; this.gain = null; this.next = 0; this.vol = 0.8; this.level = 0; this.stats = { underruns: 0, resyncs: 0 }; }
  warm() {                                  // on pointerdown: create/resume the AudioContext inside the gesture
    if (!this.ctx) {
      const AC = window.AudioContext || window.webkitAudioContext;
      try { this.ctx = new AC({ sampleRate: 48000, latencyHint: "interactive" }); } catch (e) { this.ctx = new AC(); }
      this.gain = this.ctx.createGain(); this.gain.gain.value = this.vol; this.gain.connect(this.ctx.destination);
    }
    try { this.ctx.resume(); } catch (e) {}
  }
  start(block, port) {
    this.stop(true);
    if (!this.ctx) {
      const AC = window.AudioContext || window.webkitAudioContext;
      try { this.ctx = new AC({ sampleRate: 48000, latencyHint: "interactive" }); } catch (e) { this.ctx = new AC(); }
      this.gain = this.ctx.createGain(); this.gain.gain.value = this.vol; this.gain.connect(this.ctx.destination);
    }
    this.ctx.resume();                      // we are inside the drop / click (a user gesture), so this is allowed
    this.next = 0; this.level = 0;
    const url = (location.protocol === "https:" ? "wss://" : "ws://") + location.host + location.pathname.replace(/[^/]*$/, "") +
      `api/dsp/probe?block=${encodeURIComponent(block)}&port=${encodeURIComponent(port)}`;
    const ws = this.ws = new WebSocket(url);
    ws.binaryType = "arraybuffer";
    this.onState({ block, port, state: "connecting", label: `${block} · ${port}` });
    ws.onmessage = (ev) => {
      if (ws !== this.ws) return;
      if (typeof ev.data === "string") {
        let m; try { m = JSON.parse(ev.data); } catch (e) { return; }
        if (m.type === "probe") this.onState({ block, port, state: "playing", label: m.label, note: m.note, node: m.node, monitor: m.monitor });
        else if (m.type === "error") this.onState({ block, port, state: "error", error: m.error });
        return;
      }
      this.play(ev.data);
    };
    ws.onclose = () => { if (ws === this.ws) { this.ws = null; this.onState((s) => (s && s.state !== "error" ? { ...s, state: "stopped" } : s)); } };
    ws.onerror = () => { if (ws === this.ws) this.onState((s) => ({ ...(s || {}), block, port, state: "error", error: (s && s.error) || "the probe connection failed" })); };
  }
  play(buf) {
    const ctx = this.ctx; if (!ctx) return;
    const pcm = new Int16Array(buf), n = pcm.length >> 1;
    if (!n) return;
    const ab = ctx.createBuffer(2, n, 48000), l = ab.getChannelData(0), r = ab.getChannelData(1);
    let pk = 0;
    for (let i = 0, j = 0; i < n; i++, j += 2) { const a = pcm[j] / 32768, b = pcm[j + 1] / 32768; l[i] = a; r[i] = b; const m = Math.max(Math.abs(a), Math.abs(b)); if (m > pk) pk = m; }
    this.level = Math.max(pk, this.level * 0.85);
    const now = ctx.currentTime, LAT = 0.12;
    if (this.next < now + 0.01) { if (this.next) this.stats.underruns++; this.next = now + LAT; }   // underrun: re-buffer
    else if (this.next > now + 0.6) { this.stats.resyncs++; this.next = now + LAT; }               // drifted behind: catch up
    const src = ctx.createBufferSource(); src.buffer = ab; src.connect(this.gain); src.start(this.next);
    this.next += ab.duration;
  }
  setVolume(v) { this.vol = v; if (this.gain) this.gain.gain.setTargetAtTime(v, this.ctx.currentTime, 0.02); }
  latency() { return this.ctx && this.next ? Math.max(0, this.next - this.ctx.currentTime) : null; }
  stop(quiet) {
    const ws = this.ws; this.ws = null;
    if (ws) { try { ws.send(JSON.stringify({ type: "stop" })); } catch (e) {} try { ws.close(); } catch (e) {} }
    this.next = 0; this.level = 0;
    if (!quiet) this.onState(null);
  }
}

export function ProbePanel({ probe, player, onStop }) {
  const [, tick] = useState(0);
  useEffect(() => { const t = setInterval(() => tick((x) => x + 1), 100); return () => clearInterval(t); }, []);
  const [vol, setVol] = useState(player.vol);
  const lvl = player.level > 0 ? Math.max(0, Math.min(100, (20 * Math.log10(player.level) + 60) / 60 * 100)) : 0;
  const lat = player.latency();
  return h("div", { className: "probe-panel" },
    h("div", { className: "ph" }, h("span", null, "🎧"), h("b", { title: probe.label }, probe.state === "error" ? "Probe" : probe.label || "Probe"),
      h("button", { className: "btn", onClick: onStop }, probe.state === "playing" || probe.state === "connecting" ? "Stop" : "Close")),
    probe.state === "connecting" ? h("div", { className: "pn" }, "connecting…") : null,
    probe.state === "playing" ? h("div", { className: "pn" }, probe.note || (probe.monitor ? `${probe.node} (monitor)` : probe.node)) : null,
    probe.state === "stopped" ? h("div", { className: "pn" }, "stopped (the stream ended)") : null,
    probe.state === "error" ? h("div", { className: "err" }, probe.error) : null,
    probe.state === "playing" ? [
      h("div", { key: "l", className: "pr" }, h("span", null, "level"), h("div", { className: "lv" }, h("i", { style: { width: lvl + "%" } })),
        h("span", { style: { width: 54, textAlign: "right", fontVariantNumeric: "tabular-nums", color: "var(--muted)" } }, player.level > 0 ? `${(20 * Math.log10(player.level)).toFixed(0)} dBFS` : "silent")),
      h("div", { key: "v", className: "pr" }, h("span", null, "volume"), h("input", { type: "range", min: 0, max: 1.5, step: 0.01, value: vol, onChange: (e) => { const v = Number(e.target.value); setVol(v); player.setVolume(v); } }),
        h("span", { style: { width: 54, textAlign: "right", color: "var(--muted)" } }, lat != null ? `${Math.round(lat * 1000)} ms` : "")),
      h("div", { key: "h", className: "pn", style: { marginTop: 6, marginBottom: 0 } }, "Drag 🎧 onto another port to move it. Plays on this computer only; keep it quiet near the living-room mic.")] : null);
}

// ------------------------------------------------------------------ the injector
// A test signal played INTO an input (inject.py on the dsp role): white/pink noise or a sine at an RMS level, for a
// limited time. Nothing plays until Start; it keeps playing if this page closes and stops by itself at the end.
export function InjectPanel({ inject: inj, setInject, raised, say }) {
  const set = (k, v) => setInject((s) => ({ ...s, [k]: v }));
  const lvlTimer = useRef(null);
  useEffect(() => {                      // follow it while it plays (time left; ended by its timer or elsewhere)
    if (inj.state !== "playing") return;
    const t = setInterval(() => api("GET", "api/dsp/inject").then((r) => {
      const me = (r.injections || []).find((x) => x.id === inj.id);
      setInject((s) => s && s.id === inj.id ? (me ? { ...s, remaining_s: me.remaining_s } : { ...s, state: "ended" }) : s);
    }, () => {}), 1000);
    return () => clearInterval(t);
  }, [inj.state, inj.id]);
  const start = () => api("POST", "api/dsp/inject", { block: inj.block, port: inj.port, kind: inj.kind, level_db: Number(inj.level_db), freq_hz: Number(inj.freq_hz), duration_s: Number(inj.duration_s) })
    .then((r) => setInject((s) => ({ ...s, state: "playing", id: r.id, remaining_s: r.remaining_s, host: r.host, error: null })),
          (e) => setInject((s) => ({ ...s, state: "error", error: e.message })));
  const stop = () => (inj.id ? api("DELETE", `api/dsp/inject/${encodeURIComponent(inj.id)}`).catch(() => {}) : Promise.resolve()).then(() => set("state", "ended"));
  const level = (v) => {
    set("level_db", v);
    if (inj.state !== "playing") return;
    clearTimeout(lvlTimer.current);
    lvlTimer.current = setTimeout(() => api("POST", `api/dsp/inject/${encodeURIComponent(inj.id)}`, { level_db: Number(v) }).catch((e) => say(e.message, true)), 120);
  };
  const playing = inj.state === "playing";
  return h("div", { className: "probe-panel", style: raised ? { bottom: 210 } : null },
    h("div", { className: "ph" }, h("span", null, "🔊"), h("b", { title: inj.label }, inj.label || "Inject"),
      playing ? h("button", { className: "btn danger", onClick: stop }, "Stop") : h("button", { className: "btn", onClick: () => setInject(null) }, "Close")),
    h("div", { className: "pr" }, h("span", null, "signal"),
      h("select", { value: inj.kind, disabled: playing, onChange: (e) => set("kind", e.target.value) },
        h("option", { value: "pink" }, "pink noise"), h("option", { value: "white" }, "white noise"), h("option", { value: "sine" }, "sine")),
      inj.kind === "sine" ? h("input", { type: "number", min: 20, max: 20000, step: 1, value: inj.freq_hz, disabled: playing, style: { width: 70 }, onChange: (e) => set("freq_hz", e.target.value) }) : null,
      inj.kind === "sine" ? h("span", null, "Hz") : null),
    h("div", { className: "pr" }, h("span", null, "level"),
      h("input", { type: "range", min: -60, max: -3, step: 1, value: inj.level_db, onChange: (e) => level(e.target.value) }),
      h("span", { style: { width: 64, textAlign: "right", fontVariantNumeric: "tabular-nums" } }, `${inj.level_db} dBFS`)),
    h("div", { className: "pr" }, h("span", null, "for"),
      h("select", { value: inj.duration_s, disabled: playing, onChange: (e) => set("duration_s", Number(e.target.value)) },
        [10, 30, 60, 120, 300, 600].map((d) => h("option", { key: d, value: d }, d < 60 ? `${d} s` : `${d / 60} min`))),
      playing ? h("span", { className: "pn", style: { margin: 0 } }, `${inj.remaining_s ?? ""} s left${inj.host ? ` · on ${inj.host}` : ""}`) : null),
    !playing && inj.state !== "error" ? h("button", { className: "btn primary", style: { marginTop: 8, width: "100%" }, onClick: start },
      inj.state === "ended" ? "Play again" : "Start") : null,
    inj.state === "error" ? [h("div", { key: "e", className: "err" }, inj.error),
      h("button", { key: "b", className: "btn", style: { marginTop: 6 }, onClick: () => set("state", "setup") }, "Back")] : null,
    inj.state === "ended" ? h("div", { className: "pn" }, "ended") : null,
    h("div", { className: "warnline" }, "Added to whatever plays into this input, and heard wherever it goes from there: start low."));
}

export function ListenRow({ b, ports, probe, startProbe }) {
  const all = [...ports.outputs.map((p) => ({ ...p, dir: "out" })), ...ports.inputs.map((p) => ({ ...p, dir: "in" }))].filter((p) => (p.media || "audio") === "audio");
  if (!all.length) return null;
  return h("div", { className: "insp", style: { marginBottom: 4 } },
    h("h3", null, "🎧 Listen on this computer"),
    h("div", { style: { display: "flex", flexWrap: "wrap", gap: 4 } }, all.map((p) => {
      const on = probe && probe.block === b.id && probe.port === p.id && probe.state === "playing";
      return h("button", { key: p.dir + p.id, className: `btn ${on ? "primary" : ""}`, style: { padding: "3px 8px", fontSize: 12 }, title: p.dir === "in" ? "what arrives at this input" : "what leaves this output",
        onClick: () => startProbe(b.id, p.id) }, `${p.dir === "in" ? "→ " : ""}${p.label}${p.dir === "out" ? " →" : ""}`);
    })));
}
