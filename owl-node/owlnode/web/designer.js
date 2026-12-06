// Owl Designer: the designer page (React 18 + React Flow 11, vendored; no build step). designer.html loads this.
"use strict";
const { useState, useEffect, useMemo, useCallback, useRef } = React;
const h = React.createElement;
const RF = window.ReactFlow;
const Flow = RF.default || RF.ReactFlow;
const { Handle, Position, Background, Controls, ReactFlowProvider, useReactFlow, applyNodeChanges, MarkerType } = RF;

const api = async (method, path, body) => {
  const r = await fetch(path, { method, headers: { "Content-Type": "application/json" }, body: body == null ? undefined : JSON.stringify(body), cache: "no-store" });
  let j = null; try { j = await r.json(); } catch (e) { j = { error: `HTTP ${r.status}` }; }
  if (!r.ok) throw new Error(j.error || (j.errors && j.errors.join("; ")) || `HTTP ${r.status}`);
  return j;
};
const tapName = (node, monitor) => (node + (monitor ? "-mon" : "")).replace(/[.:]/g, "_").toLowerCase().slice(0, 40);
const fmtDb = (v) => v == null ? "–" : (v <= -99 ? "-∞" : v.toFixed(0));
// what a draft changes against the deployed design (layout, panels and presets are not "changes": they apply live)
const designDiff = (a, b) => {
  if (!a || !b) return [];
  const out = [];
  if ((a.name || "") !== (b.name || "")) out.push(`name "${b.name}" → "${a.name}"`);
  if ((a.latency_ms ?? null) !== (b.latency_ms ?? null)) out.push(`network latency ${b.latency_ms ?? "default"} → ${a.latency_ms ?? "default"} ms`);
  const ab = Object.fromEntries((a.blocks || []).map((x) => [x.id, x])), bb = Object.fromEntries((b.blocks || []).map((x) => [x.id, x]));
  for (const id in ab) if (!bb[id]) out.push(`+ block ${ab[id].label || id}`); else if (JSON.stringify([ab[id].type, ab[id].label, ab[id].host, ab[id].params || {}]) !== JSON.stringify([bb[id].type, bb[id].label, bb[id].host, bb[id].params || {}])) out.push(`~ block ${ab[id].label || id}`);
  for (const id in bb) if (!ab[id]) out.push(`− block ${bb[id].label || id}`);
  const wk = (w) => `${w.from}>${w.to}${w.move ? "!" : ""}${w.latency_ms != null ? "@" + w.latency_ms : ""}`;
  const aw = new Set((a.wires || []).map(wk)), bw = new Set((b.wires || []).map(wk));
  const n1 = [...aw].filter((x) => !bw.has(x)).length, n2 = [...bw].filter((x) => !aw.has(x)).length;
  if (n1) out.push(`+ ${n1} wire${n1 === 1 ? "" : "s"}`);
  if (n2) out.push(`− ${n2} wire${n2 === 1 ? "" : "s"}`);
  if (deviceNames(a.devices) !== deviceNames(b.devices)) out.push("device names / hidden devices");
  return out;
};
// design.devices: {<device id>: {label, hidden, seen}}. label and hidden are the user's; seen is what the device looked
// like the last time it was present (seenOf), which is no change of the design
function deviceNames(devs) {
  return JSON.stringify(Object.keys(devs || {}).sort().map((k) => [k, devs[k].label || null, !!devs[k].hidden]).filter(([, l, hd]) => l || hd));
}
const seenOf = (b) => ({ label: b.autoLabel || b.label, class: b.class || null, host: b.host || null, sub: b.sub || null,
  inputs: (b.inputs || []).map((p) => ({ id: p.id, label: p.label, media: p.media || "audio", channels: p.channels ?? null })),
  outputs: (b.outputs || []).map((p) => ({ id: p.id, label: p.label, media: p.media || "audio", channels: p.channels ?? null })) });
const sameSeen = (a, b) => !!a && !!b && JSON.stringify([a.label, a.class, a.host, a.sub, a.inputs, a.outputs]) === JSON.stringify([b.label, b.class, b.host, b.sub, b.inputs, b.outputs]);
const lsGet = (k) => { try { return localStorage.getItem(k); } catch (e) { return null; } };
const lsSet = (k, v) => { try { v == null ? localStorage.removeItem(k) : localStorage.setItem(k, v); } catch (e) {} };
const ago = (t) => { if (!t) return "some time ago"; const s_ = Math.max(0, Date.now() / 1000 - t); return s_ < 90 ? "just now" : s_ < 5400 ? `${Math.round(s_ / 60)} min ago` : s_ < 129600 ? `${Math.round(s_ / 3600)} h ago` : new Date(t * 1000).toLocaleString(); };
const newId = (prefix, taken) => { let n = 1; while (taken.has(`${prefix}${n}`)) n++; return `${prefix}${n}`; };
// Two wires with one id (a design edited outside the canvas; the live one had two `wbv4`): React keeps adding copies of
// their elements on every refresh, both are drawn on one route and deleting one deletes both. When a design is opened
// the later wire is renamed `<id>_2` (like the engine does with a deployed design that repeats one; a plan, a deploy
// and the draft refuse a repeat). -> [design, [[old id, new id, wire], ...]]
const uniqueWires = (d) => {
  const ws = (d && d.wires) || [], taken = new Set(ws.map((w) => w.id)), seen = new Set(), renames = [];
  const wires = ws.map((w) => {
    if (!w.id || !seen.has(w.id)) { seen.add(w.id); return w; }
    let n = 2; while (taken.has(`${w.id}_${n}`)) n++;
    const id = `${w.id}_${n}`; taken.add(id); renames.push([w.id, id, w]);
    return { ...w, id };
  });
  if (!renames.length) return [d, renames];
  const nd = { ...d, wires }, sg = (d.canvas || {}).signals;
  if (sg) { const s2 = { ...sg }; for (const [o, n] of renames) if (o in s2) s2[n] = s2[o]; nd.canvas = { ...d.canvas, signals: s2 }; }
  return [nd, renames];
};

// ------------------------------------------------------------------ Check design
// What in a design is broken or left over, each with a fix that edits the draft like any other edit (Ctrl+Z undoes it,
// Deploy puts it in the room). Shown by the Check button and in Deploy….
// The controls a design has (controls.py): every block parameter (not secret, not text), trigger and audio output meter
// (a Meter block's own .level), its presets, the voice fields of the hub's and each room's satellite, and the system values
const SYSTEM_KEYS = ["design.name", "design.state", "ptp.state", "ptp.offset_ns", "registry.nodes"];
const VOICE_FIELDS = new Set(["ptt", "ptt_hold", "wake_word", "wake_model", "state", "mic_live", "last_text", "last_reply", "ha"]);
const controlKeys = (d, types) => {
  const keys = new Set(SYSTEM_KEYS);
  for (const b of d.blocks || []) {
    const t = types[b.type]; if (!t) continue;
    if (t.engine !== "voice") for (const [pid, spec] of Object.entries(t.params || {})) if (!(spec.secret || spec.type === "text")) keys.add(`${b.id}.${pid}`);
    for (const tr of t.triggers || []) keys.add(`${b.id}.${tr.id}`);
    if (t.engine === "meter") keys.add(`${b.id}.level`);
    else if (t.engine !== "voice") for (const p of t.outputs || []) if ((p.media || "audio") === "audio") keys.add(`${b.id}.${p.id}.level`);
  }
  if ((d.presets || []).length) { keys.add("presets.recall"); for (const p of d.presets) keys.add(`preset.${slug(p.name)}.recall`); }
  return keys;
};
const hasControl = (k, keys, d) => {
  if (keys.has(k)) return true;
  const m = /^voice\.(?:([^.]+)\.)?([a-z_]+)$/.exec(k);               // voice.<field> (the hub), voice.<block>.<field> (a room)
  return !!m && VOICE_FIELDS.has(m[2]) && (!m[1] || (d.blocks || []).some((b) => b.id === m[1]));
};
// -> [{id, text, fix (the button), apply(design) -> design}]. ctx: types; inv (inventory); nodes (api/dsp/nodes, or
// null); geo ([{id, card, x, y, w, h}] of every block on the canvas, in its card, or null when not all are measured);
// name(id); remove
// (removeIds); now (s)
function checkDesign(d, { types, inv, nodes, geo, name, remove, now }) {
  const out = [], blocks = d.blocks || [], wires = d.wires || [], cv = d.canvas || {};
  const n_ = (n, one, many) => `${n} ${n === 1 ? one : many || one + "s"}`;
  const end = (ref) => ref.split("|")[0];
  const present = new Set(((inv && inv.blocks) || []).map((b) => b.id));       // the devices of the house now
  // an id used twice
  const [, rn] = uniqueWires(d);
  if (rn.length) out.push({ id: "dup-wires", text: `Two wires share the id ${rn.map(([o]) => o).join(", ")}: the canvas draws them as one and deleting one deletes both`,
    fix: "Rename the second", apply: (x) => uniqueWires(x)[0] });
  const bseen = new Set(), bdup = new Set();
  for (const b of blocks) { if (bseen.has(b.id)) bdup.add(b.id); bseen.add(b.id); }
  if (bdup.size) out.push({ id: "dup-blocks", text: `Two blocks share the id ${[...bdup].join(", ")}: its wires and controls go to the first`,
    fix: "Rename the second", apply: (x) => { const taken = new Set(x.blocks.map((b) => b.id)), s = new Set();
      return { ...x, blocks: x.blocks.map((b) => { if (!s.has(b.id)) { s.add(b.id); return b; } const id = newId(b.type, taken); taken.add(id); return { ...b, id }; }) }; } });
  // a processing block with no wire does nothing (an RTSP camera serves its video without one)
  const touched = new Set(); for (const w of wires) { touched.add(end(w.from)); touched.add(end(w.to)); }
  const itemsOf = (x, pred) => (x.panels || []).reduce((n, p) => n + (p.items || []).filter((it) => pred(it.key || "")).length, 0);
  const forget = (x, id) => { const lay = { ...(x.layout || {}) }; delete lay[id]; return { ...x, layout: lay }; };
  const dropItems = (x, pred) => ({ ...x, panels: (x.panels || []).map((p) => ({ ...p, items: (p.items || []).filter((it) => !pred(it.key || "")) })) });
  for (const b of blocks) {
    const t = types[b.type];
    if (!t || touched.has(b.id) || t.engine === "rtsp") continue;
    const mine = (k) => k.startsWith(b.id + "."), np = itemsOf(d, mine);
    out.push({ id: "unwired:" + b.id, text: `${name(b.id)} (${t.label}) has no wires: it does nothing`,
      fix: np ? `Remove it and its ${n_(np, "panel item")}` : "Remove it", apply: (x) => forget(dropItems(remove(x, [b.id]), mine), b.id) });
  }
  // a panel item whose control the design does not have (its block was removed): an empty widget on the phone
  const keys = controlKeys(d, types);
  for (const p of Object.keys(types).length ? d.panels || [] : []) {
    const dead = (p.items || []).filter((it) => !hasControl(it.key || "", keys, d));
    if (!dead.length) continue;
    const gone = new Set(dead.map((it) => it.id));
    out.push({ id: "panel:" + p.id, text: `Panel “${p.name || p.id}” shows ${dead.length === 1 ? "a control" : dead.length + " controls"} this design does not have: ${dead.map((it) => it.key).join(", ")}`,
      fix: dead.length === 1 ? "Remove it" : "Remove them", apply: (x) => ({ ...x, panels: (x.panels || []).map((q) => (q.id === p.id ? { ...q, items: (q.items || []).filter((it) => !gone.has(it.id)) } : q)) }) });
  }
  // where something that is gone sat: not a block, box or note of the design, not a device of the house, not wired or put
  // on the canvas. A machine of the house that is not answering is not gone: its devices keep their places.
  if (inv) {
    const keep = new Set([...blocks.map((b) => b.id), ...(cv.boxes || []).map((b) => b.id), ...(cv.notes || []).map((b) => b.id), ...touched, ...Object.keys(cv.shown || {})]);
    const up = new Set((inv.blocks || []).map((b) => b.host));
    // a machine's card (cards.js): the hub's, one per machine of the house, and one per machine a block runs on
    for (const host of [inv.hub, ...up, ...blocks.map((b) => b.host)]) if (host) keep.add(OwlCards.id(host));
    const known = new Set([inv.hub, ...((nodes && nodes.nodes) || []).filter((n) => n.added).map((n) => n.host)]);
    const down = (id) => { const host = id.includes(":") ? id.split(":")[1] : null; return !!host && !up.has(host) && (!nodes || known.has(host)); };
    const stale = Object.keys(d.layout || {}).filter((id) => !keep.has(id) && !present.has(id) && !down(id));
    const by = {}; for (const id of stale) { const k = id.includes(":") ? `on ${id.split(":")[1]}` : "blocks"; (by[k] = by[k] || []).push(id); }
    if (stale.length) out.push({ id: "layout", text: `${n_(stale.length, "layout entry", "layout entries")} for things no longer in the design or the house (${Object.entries(by).map(([k, ids]) => k === "blocks" ? `${n_(ids.length, "block")}: ${ids.join(", ")}` : `${ids.length} ${k}`).join("; ")})`,
      detail: stale.join("\n"), fix: "Forget them", apply: (x) => { const lay = { ...(x.layout || {}) }; for (const id of stale) delete lay[id]; return { ...x, layout: lay }; } });
  }
  // blocks on top of each other (wires.js separate: the later one moves below, clear of every block)
  if (geo) {
    const byCard = {}; for (const q of geo) if (!bdup.has(q.id)) (byCard[q.card] = byCard[q.card] || []).push(q);   // (a repeated id: renamed first)
    const moves = {}; for (const g of Object.values(byCard)) Object.assign(moves, OwlWires.separate(g));            // places are in the card
    const ids = Object.keys(moves);
    const over = (a, b) => a.card === b.card && a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;
    if (ids.length) out.push({ id: "overlap", text: ids.map((id) => { const me = geo.find((q) => q.id === id), o = geo.find((q) => q.id !== id && over(me, q)); return `${name(id)} sits on top of ${o ? name(o.id) : "another block"}`; }).join("; "),
      fix: ids.length === 1 ? "Move it free" : "Move them free", apply: (x) => ({ ...x, layout: { ...(x.layout || {}), ...moves } }) });
  }
  // a device not seen for 30 days (design.devices[id].seen, kept while it is on the canvas): its wires wait for nothing
  for (const [id, o] of Object.entries(d.devices || {})) {
    const at = o && o.seen && o.seen.at;
    if (!at || present.has(id) || now - at < 30 * 86400) continue;
    const nw = wires.filter((w) => end(w.from) === id || end(w.to) === id).length;
    const app = /^app-/.test(o.seen.class || "");                     // an app's stream exists only while it plays
    out.push({ id: "gone:" + id, text: `${o.label || o.seen.label || id} on ${o.seen.host || id.split(":")[1] || "?"} ${app ? "has not played" : "not seen"} since ${new Date(at * 1000).toLocaleDateString()}${nw ? `: ${n_(nw, "wire")} wait${nw === 1 ? "s" : ""} for it` : ""}`,
      fix: nw ? `Remove it and its ${nw === 1 ? "wire" : "wires"}` : "Forget it",
      apply: (x) => { const y = forget(remove(x, [id]), id), devs = { ...(y.devices || {}) }; delete devs[id]; return { ...y, devices: devs }; } });
  }
  return out;
}

// ------------------------------------------------------------------ machine status strip
// The machines of the house that need a look, named in a strip under the toolbar: not answering, not paired with this
// hub, without PTP lock, or on another owl-node version than the hub. The same data the Nodes panel (api/dsp/nodes) and
// the Routing page (each node's status in the registry: PTP state, clock, version) show.
// -> [{host, label, level, items: [{level: bad|warn|note, text, title}]}], worst first
const LEVELS = ["bad", "warn", "note"];
// 0.14: what a node says about its pairing (auth.py): only nodes added here, with their pairing code, run blocks
const nodeAuth = (n) => {
  if (!n.ok) return null;
  if (!n.added) return "found in the registry: add it with its pairing code to use it";
  if (n.auth == null) return "owl-node older than 0.14: update it (it accepts calls from anyone)";
  if (n.auth === "legacy") return "paired before 0.14: handing it this hub's key…";
  if (n.auth === "unpaired") return "not paired: add it again with its pairing code";
  return n.key_ok === false ? "holds another hub's key: add it again with its pairing code" : "paired · key ok";
};
function machineIssues(inv, nodes) {
  if (!inv) return [];
  const st = {}, label = {};
  for (const b of inv.blocks || []) if (b.source === "nmos") { st[b.host] = b.status || {}; label[b.host] = b.label; }
  const hubV = (st[inv.hub] || {}).version || null, sats = inv.satellites || {};
  const ns = Object.fromEntries(((nodes && nodes.nodes) || []).filter((n) => n.added).map((n) => [n.host, n]));
  const out = [];
  for (const host of [...new Set([inv.hub, ...Object.keys(st), ...Object.keys(ns), ...Object.keys(sats)])].filter(Boolean)) {
    const n = ns[host], sat = sats[host], s = st[host], items = [];
    const add = (level, text, title) => items.push({ level, text, title: title || "" });
    if ((n && n.ok === false) || (sat && sat.ok === false)) add("bad", "not answering", (n && n.error) || (sat && sat.error) || "");
    else {
      if (n) {
        const a = nodeAuth(n);
        if (n.auth === "legacy") add("warn", "pairing…", a);
        else if (a && a !== "paired · key ok") add("bad", "not paired", a);
      }
      if (!s && n) add("warn", "not registered", "Not in the registry: wires to it cannot carry audio");
      if (s) {
        const p = s.ptp || {};
        if (p.stale) add("bad", "PTP status stale");
        else if (p.state === "SLAVE") { const off = Math.abs(p.offset_ns ?? 1e9); if (off >= 1000) add("warn", `PTP offset ${off} ns`, "Locked, but more than 1 µs off the grandmaster"); }
        else if (p.state && p.state !== "MASTER") add("bad", `PTP ${p.state}`, "No PTP lock: its AES67 streams drift against the others");
        else if (!p.state) add(s.clock === "internal" ? "warn" : "bad", s.clock === "internal" ? "no PTP (system clock)" : "PTP: no data", "No PTP lock: its AES67 streams drift against the others");
      }
      const v = (s && s.version) || (n && n.version) || (sat && sat.version);
      const mm = (x) => String(x).split(".").slice(0, 2).join(".");
      if (host !== inv.hub && hubV && v && v !== hubV) add(mm(v) === mm(hubV) ? "note" : "warn", `owl-node ${v}`, `The hub runs owl-node ${hubV}`);
    }
    if (items.length) out.push({ host, label: (n && n.label) || label[host] || host, items, level: LEVELS.find((l) => items.some((i) => i.level === l)) });
  }
  return out.sort((a, b) => LEVELS.indexOf(a.level) - LEVELS.indexOf(b.level) || a.label.localeCompare(b.label));
}

function CheckList({ items, onFix, run }) {
  if (!items.length) return h("p", { className: "help" }, "Nothing to fix: no id is used twice, every processing block is wired, every panel item has its control, no layout is left over, no block sits on another and no device has been gone for 30 days.");
  return h("ul", { className: "checks" }, items.map((it) => h("li", { key: it.id }, h("span", { title: it.detail || undefined }, it.text),
    h("button", { className: "btn", disabled: run, title: run ? "Switch to Design to fix it" : "Changes the draft (Ctrl+Z undoes it); Deploy puts it in the room", onClick: () => onFix(it) }, it.fix))));
}

// ------------------------------------------------------------------ the listening probe
// The dsp role streams raw s16le stereo PCM of one point of the graph over a WebSocket (/api/dsp/probe, probe.py). The
// page is plain http on the LAN, where AudioWorklet is not available (secure contexts only), so the PCM is played as
// short AudioBuffers scheduled back to back with a small jitter buffer: ~120 ms behind the room, re-synced when the
// network or the two clocks drift.
class ProbePlayer {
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

function ProbePanel({ probe, player, onStop }) {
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
function InjectPanel({ inject: inj, setInject, raised, say }) {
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

// ------------------------------------------------------------------ nodes
function Meter({ stats, ch }) {
  if (!stats) return null;
  const v = stats.rms_dbfs && stats.rms_dbfs[ch] != null ? stats.rms_dbfs[ch] : (stats.rms_dbfs && stats.rms_dbfs[0]);
  const pk = stats.peak_dbfs && stats.peak_dbfs[ch] != null ? stats.peak_dbfs[ch] : null;
  const pct = v == null ? 0 : Math.max(0, Math.min(100, (v + 60) / 60 * 100));
  const cls = stats.clip > 0 ? "clip" : (pk != null && pk > -3) ? "hot" : "";
  return h("span", { className: "m", title: `rms ${fmtDb(v)} dBFS, peak ${fmtDb(pk)} dBFS${stats.clip ? ", CLIPPING" : ""}` },
    h("span", { className: "meter" }, h("i", { className: cls, style: { width: pct + "%" } })), " ", fmtDb(v));
}

function PortRow({ p, dir, run, stat, probed, sum }) {
  const isIn = dir === "in";
  const video = p.media === "video";
  let extra = null;
  if (run) {
    if (stat && stat.kind === "tap") extra = h(Meter, { stats: stat.stats, ch: 0 });
    else if (stat && stat.kind === "nmos") extra = h("span", { className: "m", title: JSON.stringify(stat.s) }, stat.text);
  }
  const lbl = h("span", { className: "lbl", title: `${p.label}${p.channels ? ` · ${p.channels} ch` : ""}${p.media_type ? " · " + p.media_type : ""}` }, p.label);
  // an input that takes two or more wires adds them up (PipeWire mixes what is linked to one port)
  const sig = isIn && sum > 1 ? h("span", { key: "sum", className: "sum", title: `${sum} wires come in here: their signals are added together` }, "Σ") : null;
  return h("div", { className: `port ${dir}${probed ? " probed" : ""}`, "data-port": p.id },
    h(Handle, { type: isIn ? "target" : "source", position: isIn ? Position.Left : Position.Right, id: p.id,
      className: video ? "video" : "", "data-media": p.media }),
    isIn ? [sig, lbl, extra] : [extra, lbl]);
}

function DeviceNode({ data, selected }) {
  const { block: b, run, meters, hub } = data;
  const st = b.status;
  let badge = null;
  if (run && b.source === "nmos") {
    if (!st) badge = h("span", { className: "badge b-none" }, "no status");
    else if (st.ptp && st.ptp.state === "MASTER") badge = h("span", { className: "badge b-ok" }, "PTP GM");
    else if (st.ptp && st.ptp.state === "SLAVE") badge = h("span", { className: `badge ${Math.abs(st.ptp.offset_ns || 1e9) < 1000 ? "b-ok" : "b-warn"}` }, `PTP ${st.ptp.offset_ns} ns`);
    else if (st.clock === "internal") badge = h("span", { className: "badge b-none" }, "sys clock");
    else badge = h("span", { className: "badge b-bad" }, "PTP ?");
  }
  if (b.absent) badge = h("span", { className: `badge ${b.absent === "missing" ? "b-bad" : "b-none"}`, title: b.seenAt ? `last seen ${new Date(b.seenAt * 1000).toLocaleString()}` : "not seen since this designer remembers devices" }, b.absent);
  // an NMOS node without "show network transport": its video ports and what a wire uses, not its audio transport
  const keep = (p) => !data.ports || p.media === "video" || data.ports.has(p.id);
  const ins = b.inputs.filter(keep).map((p) => h(PortRow, { key: p.id, p, dir: "in", run, stat: meters[p.id], probed: data.probed === p.id, sum: (data.sums || {})[p.id] }));
  const outs = b.outputs.filter(keep).map((p) => h(PortRow, { key: p.id, p, dir: "out", run, stat: meters[p.id], probed: data.probed === p.id }));
  const rows = [];
  const n = Math.max(ins.length, outs.length);
  for (let i = 0; i < n; i++) { rows.push(ins[i] || h("div", { key: "i" + i })); rows.push(outs[i] || h("div", { key: "o" + i })); }
  return h("div", { className: `node ${b.host === hub ? "hub" : "sat"} ${b.live === false ? "down" : ""} ${selected ? "selected" : ""}` },
    h("div", { className: "hd" }, h("b", { title: b.label }, data.ports ? `${b.label} video` : b.label), badge, h("span", { className: "host" }, b.host)),
    h("div", { className: "sub" }, b.sub || b.class),
    h("div", { className: "ports" }, rows));
}

function ProcNode({ data, selected }) {
  const { block: b, type: t, run, meters, proc } = data;
  const ports = portsOf(t, b.params);
  const ins = ports.inputs.map((p) => h(PortRow, { key: p.id, p, dir: "in", run, stat: meters[p.id], probed: data.probed === p.id, sum: (data.sums || {})[p.id] }));
  const outs = ports.outputs.map((p) => h(PortRow, { key: p.id, p, dir: "out", run, stat: meters[p.id], probed: data.probed === p.id }));
  const rows = [];
  const n = Math.max(ins.length, outs.length);
  for (let i = 0; i < n; i++) { rows.push(ins[i] || h("div", { key: "i" + i })); rows.push(outs[i] || h("div", { key: "o" + i })); }
  let badge = null;
  if (run && t.engine === "pipewire") badge = proc ? (proc.running ? h("span", { className: "badge b-ok" }, `running${proc.restarts ? ` · ${proc.restarts} restarts` : ""}`) : h("span", { className: "badge b-bad" }, "down")) : h("span", { className: "badge b-none" }, "not deployed");
  if (run && t.engine === "device") badge = proc ? (proc.running ? h("span", { className: "badge b-ok", title: proc.node }, "plugged in") : h("span", { className: "badge b-warn" }, "not plugged in")) : h("span", { className: "badge b-none" }, "not deployed");
  if (!run && t.engine === "device") badge = h("span", { className: "badge b-none", title: (t.match || {})["node.name"] }, "device");
  if (t.engine === "rtsp") {
    const p_ = b.params || {}, url = String(p_.url || "");
    badge = !url ? h("span", { className: "badge b-warn" }, "no URL")
      : !run ? h("span", { className: "badge b-none" }, "RTSP")
      : p_.audio === false ? h("span", { className: "badge b-ok" }, "video relay")
      : proc ? (proc.running ? h("span", { className: "badge b-ok" }, `pulling${proc.restarts ? ` · ${proc.restarts} restarts` : ""}`) : h("span", { className: "badge b-bad" }, "down"))
      : h("span", { className: "badge b-none" }, "not deployed");
  }
  if (t.engine === "stream") badge = !run ? h("span", { className: "badge b-none" }, "HTTP stream")
    : proc ? (proc.running ? h("span", { className: "badge b-ok" }, `serving${proc.restarts ? ` · ${proc.restarts} restarts` : ""}`) : h("span", { className: "badge b-bad" }, "down"))
    : h("span", { className: "badge b-none" }, "not deployed");
  const vb = t.engine === "voice" ? voiceOf(data.voice, data.voices, b.id) : null;
  if (t.engine === "voice") {
    const v = vb;
    badge = !data.voice ? h("span", { className: "badge b-none" }, "voice off")
      : !v ? h("span", { className: "badge b-warn", title: "Deploy to start this assistant with these wires" }, "not deployed")
      : v.ha !== "connected" ? h("span", { className: "badge b-bad", title: `Home Assistant is not connected to the Wyoming satellite (port ${v.port})` }, "HA not connected")
      : !v.mic_node ? h("span", { className: "badge b-bad" }, "no mic wired")
      : v.wake ? h("span", { className: "badge b-ok", title: `wake word: ${v.wake_word || "set in HA"}` }, v.state === "wake" ? "listening for wake word" : v.state)
      : h("span", { className: "badge b-warn" }, "push-to-talk only");
  }
  const summary = Object.entries(t.params || {}).filter(([k, s]) => s.live || s.type === "bool").slice(0, 3).map(([k, s]) => {
    const v = (b.params || {})[k] ?? s.default; return `${s.label || k}: ${typeof v === "boolean" ? (v ? "on" : "off") : v}`; }).join(" · ");
  return h("div", { className: `node proc ${t.engine === "voice" ? "voice" : ""} ${selected ? "selected" : ""}` },
    h("div", { className: "hd" }, h("b", null, b.label || t.label), badge, h("span", { className: "host" }, t.type + (b.host ? " @ " + b.host : ""))),
    h("div", { className: "sub" }, t.engine === "rtsp" ? rtspSummary(b.params || {}) : t.engine === "stream" ? streamSummary(b) : t.engine === "voice" ? (vb ? `hears ${vb.mic_node || "nothing"} · replies into ${vb.reply_node || "the default speaker"}` : "Home Assistant voice satellite") : (summary || t.description)),
    h("div", { className: "ports" }, rows));
}

// an RTSP URL without its credentials or token path: what the canvas may show
const rtspHost = (url) => { const m = /^(\w+):\/\/(?:[^@/]*@)?([^/]+)/.exec(String(url || "")); return m ? `${m[1]}://${m[2]}` : ""; };
const streamSummary = (b) => {
  const p = b.params || {}, name = String(p.path || "").trim().replace(/\.wav$/i, "") || b.id;
  return `http://<hub>:${p.port || 8370}/${name}.wav`;
};
const rtspSummary = (p) => [rtspHost(p.url) || "no URL yet", p.audio === false ? null : "audio", p.video === false ? null : "video"].filter(Boolean).join(" · ");

function portsOf(t, params) {
  const ch = (spec) => { const c = spec.channels == null ? 2 : spec.channels; if (typeof c === "string" && c.startsWith("$p.")) return Number((params || {})[c.slice(3)] ?? t.defaults[c.slice(3)] ?? 2); return Number(c); };
  const mk = (p) => { const media = p.media || "audio"; return { id: p.id, label: p.label || p.id, media, channels: media === "audio" ? ch(p) : null }; };
  return { inputs: (t.inputs || []).map(mk), outputs: (t.outputs || []).map(mk) };
}

// ------------------------------------------------------------------ boxes and notes
// Things that organize the canvas and change nothing in the room: coloured boxes behind groups of blocks, and notes.
// They live in design.canvas (with which devices sit on the canvas and which wires are drawn as signal names), so they
// travel with the design: draft, deploy, history, export.
const TINTS = { blue: "#3b82c4", green: "#3f9d63", amber: "#d99a2b", purple: "#7d67c9", teal: "#1f9aa5", red: "#cf5b50", grey: "#8a8983" };
const WIRE_COLORS = ["#e07a3f", "#3b8fd9", "#4caf6e", "#c95fb8", "#d1a52c", "#1fa5a8", "#8c7ae6", "#d9534f", "#6b9e2e", "#5c7cfa"];
const isAnnot = (id) => id.startsWith("box:") || id.startsWith("note:");
function BoxNode({ data, selected }) {
  return h("div", { className: `cbox${selected ? " selected" : ""}`, style: { "--tint": TINTS[data.color] || TINTS.blue } },
    !data.run && h(RF.NodeResizer, { isVisible: !!selected, minWidth: 160, minHeight: 90 }),
    h("div", { className: "cbox-hd", title: "Drag to move the box and what is in it" }, data.title || "Group"));
}
function NoteNode({ data, selected }) {
  return h("div", { className: `cnote${selected ? " selected" : ""}`, style: { "--tint": TINTS[data.color] || TINTS.amber } },
    !data.run && h(RF.NodeResizer, { isVisible: !!selected, minWidth: 120, minHeight: 60 }),
    h("div", { className: "cnote-tx" }, data.text || "Note"));
}
function AnnotInfo({ a, kind, run, set, remove }) {
  return h("div", { className: "insp" },
    h("h3", null, kind === "box" ? "Group box" : "Note"),
    kind === "box" ? [h("label", { key: "l" }, "Title"), h("input", { key: "i", type: "text", value: a.title || "", onChange: (e) => set("title", e.target.value) })]
      : [h("label", { key: "l" }, "Text"), h("textarea", { key: "i", rows: 9, value: a.text || "", onChange: (e) => set("text", e.target.value) })],
    h("label", null, "Colour"),
    h("div", { className: "swatches" }, Object.keys(TINTS).map((k) => h("button", { key: k, className: a.color === k ? "on" : "", style: { background: TINTS[k] }, title: k, onClick: () => set("color", k) }))),
    h("p", { className: "help" }, kind === "box" ? "Drag the title to move the box with everything in it; drag an edge to resize it. Organize keeps the blocks of a box together and fits the box around them. A box changes nothing in the room."
      : "Drag it anywhere; drag an edge to resize it. A note inside a box moves with the box."),
    !run && h("button", { className: "btn danger", onClick: remove, style: { marginTop: 8 } }, kind === "box" ? "Delete box (keeps the blocks)" : "Delete note"));
}
// a wire drawn as a signal name: nothing changes for the engine, the canvas shows a tag on both ports instead of a line
function SignalRow({ name, defName, run, set }) {
  return h("div", { className: "insp" },
    h("label", { className: "row", style: { marginTop: 8 } }, h("input", { type: "checkbox", checked: name != null, onChange: (e) => set(e.target.checked ? defName : null) }), "Show as a signal name (no line)"),
    name != null ? h("input", { type: "text", value: name, placeholder: "signal name", onChange: (e) => set(e.target.value) }) : null,
    h("p", { className: "help" }, "For long runs and loops: the wire stays and deploys the same, but the canvas shows a name tag on both ports instead of drawing it. Other inputs can pick the name up: select a block, Signals."));
}
function SignalPick({ inputs, named, connect }) {
  if (!named.length || !inputs.length) return null;
  return h("div", { className: "insp" },
    h("h3", null, "Signals"),
    inputs.map((p) => h("div", { key: p.id, className: "row", style: { marginBottom: 4 } }, h("span", { style: { width: 90, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap", fontSize: 12 } }, p.label),
      h("select", { value: "", onChange: (e) => { if (e.target.value !== "") connect(named[Number(e.target.value)], p.id); } },
        h("option", { value: "" }, "— connect a signal —"), named.map((n, i) => h("option", { key: i, value: i }, n.name || "signal"))))),
    h("p", { className: "help" }, "Connects a named signal to an input without drawing a wire across the canvas."));
}
function Guides({ guides }) {                 // the lines a dragged block snaps to
  const { x, y, zoom } = RF.useViewport();
  if (!guides.length) return null;
  return h("div", { className: "guides" }, guides.map((g_, i) => (g_.h != null ? h("i", { key: i, className: "gh", style: { top: g_.h * zoom + y } }) : h("i", { key: i, className: "gv", style: { left: g_.v * zoom + x } }))));
}

// ------------------------------------------------------------------ machine cards
// One card per machine (cards.js): its header says which machine and how it is; the blocks inside are its devices and
// the processing blocks that run on it. A folded card shows only its inputs and outputs; wires to what it folds away
// end at its edge (the two handles).
function CardNode({ data }) {
  const { card: c, run, onFold, drop } = data, m = c.m, st = m ? m.status : { level: "ok", chips: [] };
  const n = c.members.filter((b) => b.kind === "proc").length;
  return h("div", { className: `mcard${c.hub ? " hub" : ""}${c.folded ? " folded" : ""}${drop ? " drop-" + drop : ""} lv-${st.level}` },
    h(Handle, { type: "target", position: Position.Left, id: "in", className: "card-port", isConnectable: false }),
    h(Handle, { type: "source", position: Position.Right, id: "out", className: "card-port", isConnectable: false }),
    h("div", { className: "mcard-hd" },
      h("button", { className: "caret nodrag", title: c.folded ? "Unfold: show the blocks that run here" : "Fold: only its inputs and outputs", onClick: onFold }, c.folded ? "▸" : "▾"),
      h("span", { className: `dot ${st.level}` }),
      h("b", { title: c.host }, c.label),
      c.hub ? h("span", { className: "hubtag" }, "hub") : null,
      m && m.area ? h("span", { className: "area" }, m.area) : null,
      st.chips.map((x, i) => h("span", { key: i, className: `st ${x.level}`, title: x.title || "" }, x.text)),
      c.folded && n ? h("span", { className: "folded-n" }, `${n} block${n === 1 ? "" : "s"} folded`) : null),
    !c.members.length ? h("div", { className: "mcard-empty" }, run ? "Nothing on the canvas" : c.canRun ? "Drag a block in to run it on this machine" : "Nothing on the canvas") : null,
    drop === "no" && data.why ? h("div", { className: "mcard-why" }, data.why) : null);
}

const nodeTypes = { device: DeviceNode, proc: ProcNode, box: BoxNode, note: NoteNode, card: CardNode };

// ------------------------------------------------------------------ wires
// Every wire is routed by wires.js: right angles, around the blocks, parallel wires in lanes. The routes of all wires
// are worked out together (they make room for each other), once per change of the canvas, from what React Flow measured.
const blockGeometry = (n) => {
  const hb = (n[RF.internalsSymbol] || {}).handleBounds || {}, p = n.positionAbsolute || n.position;
  const ports = {};
  for (const b of hb.source || []) ports["s:" + b.id] = { x: b.x + b.width, y: b.y + b.height / 2 };
  for (const b of hb.target || []) ports["t:" + b.id] = { x: b.x, y: b.y + b.height / 2 };
  return { id: n.id, x: p.x, y: p.y, w: n.width, h: n.height, ports };
};
let routeMemo = { nodes: null, edges: null, sig: "", routes: new Map() };
const routesOf = (s) => {
  if (routeMemo.nodes === s.nodeInternals && routeMemo.edges === s.edges) return routeMemo.routes;
  const ns = [], geo = {};
  for (const n of s.nodeInternals.values()) if (n.width && n.height && !n.hidden && n.type !== "box" && n.type !== "note") { const g_ = blockGeometry(n); geo[n.id] = g_; if (n.type !== "card") ns.push(g_); }
  const es = [];
  for (const e of s.edges) {
    if (e.data && e.data.signal != null) continue;           // drawn as two name tags, not routed
    const a = geo[e.source], b = geo[e.target], sp = a && a.ports["s:" + e.sourceHandle], tp = b && b.ports["t:" + e.targetHandle];
    if (sp && tp) es.push({ id: e.id, net: e.source + "|" + e.sourceHandle, s: { node: a.id, x: a.x + sp.x, y: a.y + sp.y }, t: { node: b.id, x: b.x + tp.x, y: b.y + tp.y } });
  }
  const sig = JSON.stringify([ns.map((n) => [n.id, n.x, n.y, n.w, n.h]), es]);
  const routes = sig === routeMemo.sig ? routeMemo.routes : OwlWires.route(ns, es);
  routeMemo = { nodes: s.nodeInternals, edges: s.edges, sig, routes };
  return routes;
};
function WireEdge({ id, data, sourceX, sourceY, targetX, targetY, sourcePosition, targetPosition, label, labelStyle, labelBgStyle, markerEnd, style }) {
  const r = RF.useStore((s) => routesOf(s).get(id), (a, b) => a === b || (!!a && !!b && a.d === b.d));
  if (data && data.signal != null) {
    const full = data.signal || "signal", name = full.length > 24 ? full.slice(0, 23) + "…" : full, w = 16 + name.length * 6.1, col = style && style.stroke ? { stroke: style.stroke } : null;
    const tag = (x, y, key) => h("g", { key }, h("title", null, full), h("rect", { className: "sigtag", x, y: y - 9, width: w, height: 18, rx: 9, style: col }), h("text", { className: "sigtext", x: x + w / 2, y: y + 3.5, textAnchor: "middle" }, name));
    return h("g", { className: "sigtags" },
      h("path", { className: "react-flow__edge-path", d: `M${sourceX},${sourceY} h10`, style }), tag(sourceX + 10, sourceY, "s"),
      h("path", { className: "react-flow__edge-path", d: `M${targetX - 14},${targetY} H${targetX}`, style, markerEnd }), tag(targetX - 14 - w, targetY, "t"));
  }
  let path, lx, ly;
  if (r) { path = r.d; lx = r.lx; ly = r.ly; }
  else [path, lx, ly] = RF.getSmoothStepPath({ sourceX, sourceY, targetX, targetY, sourcePosition, targetPosition });   // not measured yet
  return h(RF.BaseEdge, { path, labelX: lx, labelY: ly, label, labelStyle, labelShowBg: true, labelBgStyle, labelBgPadding: [4, 2], labelBgBorderRadius: 3, markerEnd, style, interactionWidth: 14 });
}
const edgeTypes = { wire: WireEdge };

// ------------------------------------------------------------------ layout
function autoPlace(block, index, counts, hub) {
  // hub sources & apps left, processing middle, hub sinks right, satellites far right
  let col;
  if (block.kind === "proc") col = 1;
  else if (block.source === "sap") col = 0;            // an AES67 stream announced on the network: a source
  else if (block.source === "nmos" || (hub && block.host && block.host !== hub)) col = 3;
  else if (block.inputs.length && !block.outputs.some((p) => p.id === "out")) col = 2;
  else col = 0;
  const x = [40, 420, 800, 1180][col];
  const y = 40 + (counts[col] || 0) * 150;
  counts[col] = (counts[col] || 0) + 1;
  return { x, y };
}

// ------------------------------------------------------------------ app
function App() {
  const [mode, setMode] = useState(lsGet("owl.mode") || "design");
  const [inv, setInv] = useState(null);
  const [palette, setPalette] = useState([]);
  const [design, setDesign] = useState(null);          // the draft on the canvas
  const [deployedName, setDeployedName] = useState(null);
  const [status, setStatus] = useState(null);
  const [selNodes, setSelNodes] = useState([]);         // what is selected on the canvas: blocks, boxes, notes (ids) ...
  const [selEdge, setSelEdge] = useState(null);         // ... or one wire
  const sel = useMemo(() => (selEdge ? { kind: "edge", id: selEdge } : selNodes.length === 1 ? { kind: "node", id: selNodes[0] } : null), [selNodes, selEdge]);   // the one thing the inspector shows
  const setSel = (v) => { if (!v) { setSelNodes([]); setSelEdge(null); } else if (v.kind === "edge") { setSelEdge(v.id); setSelNodes([]); } else { setSelNodes([v.id]); setSelEdge(null); } };
  // transport: network transport (NMOS nodes, AES67 senders and receivers) on the canvas, for all machines or by host
  const [view, setViewState] = useState(() => { const d = { color: "source", trace: true, snap: true, minimap: true, transport: false, transportHosts: {}, hidden: false, collapsed: {} }; try { return { ...d, ...JSON.parse(lsGet("owl.view") || "{}") }; } catch (e) { return d; } });
  const setView = (k, v) => setViewState((o) => { const n = { ...o, [k]: v }; lsSet("owl.view", JSON.stringify(n)); return n; });
  const viewRef = useRef(view); viewRef.current = view;
  const [guides, setGuides] = useState([]);             // lines a dragged block snapped to
  const [find, setFind] = useState(null);               // Ctrl+F: {q, i}
  const [plan, setPlan] = useState(null);               // the diff modal
  const [checkOpen, setCheckOpen] = useState(false);    // the Check design list
  const [replan, setReplan] = useState(0);              // bump = plan again (a fix changed the draft under Deploy…)
  const [nodesList, setNodesList] = useState(null);     // api/dsp/nodes: the machines of the house (Check design, status strip)
  const [toasts, setToasts] = useState([]);            // messages at the bottom; several can show at once
  const [busy, setBusy] = useState(false);
  const [sheet, setSheet] = useState(null);             // phone: "palette" | "inspector"
  const [err, setErr] = useState(null);
  const [deployed, setDeployed] = useState(null);       // the deployed design (what the draft is compared with)
  const [deployedAt, setDeployedAt] = useState(null);
  const [notice, setNotice] = useState(null);           // {kind: "stale"|"moved", draft?, at?}
  const [flowKey, setFlowKey] = useState(0);            // bump = remount the canvas (Reset, Rollback, open a draft)
  const [pop, setPop] = useState(null);                 // the open toolbar menu: {name: block|view|design|events|add, anchor}
  const openPop = (name, e) => { const anchor = e && e.currentTarget; setPop((p) => (p && p.name === name ? null : { name, anchor })); };
  const closePop = useCallback(() => setPop(null), []);
  const [book, setBook] = useState(null);               // the Nodes list (api/dsp/nodes): machines added by address
  const loadBook = useCallback(() => api("GET", "api/dsp/nodes").then(setBook, () => {}), []);
  useEffect(() => { loadBook(); const t = setInterval(loadBook, 4000); return () => clearInterval(t); }, [loadBook]);
  const [probe, setProbe] = useState(null);             // {block, port, state, label, note, error}
  const [dragProbe, setDragProbe] = useState(null);     // {x, y, target, label, tool} while 🎧 or 🔊 is being dragged
  const [inject, setInject] = useState(null);           // {block, port, label, state: setup|playing|ended|error, id, ...}
  const [sounds, setSounds] = useState([]);             // the sound library (sounds.py)
  const loadSounds = () => api("GET", "api/dsp/sounds").then((r) => setSounds(r.sounds || []), () => {});
  useEffect(() => { loadSounds(); }, []);
  const playerRef = useRef(null);
  if (!playerRef.current) playerRef.current = new ProbePlayer(setProbe);
  useEffect(() => () => playerRef.current.stop(true), []);
  const designRef = useRef(design); designRef.current = design;
  const deployedRef = useRef(null); deployedRef.current = deployed;
  const live = useLive(true);
  const types = useMemo(() => Object.fromEntries(palette.map((t) => [t.type, t])), [palette]);
  const run = mode === "run";

  const say = (msg, isErr) => {
    const id = Math.random();
    setToasts((ts) => [...ts.filter((t) => t.msg !== msg), { id, msg, err: isErr }].slice(-3));
    setTimeout(() => setToasts((ts) => ts.filter((t) => t.id !== id)), isErr ? 8000 : 4000);
  };
  // every design that is put on the canvas comes through here: a repeated wire id is renamed, and the toast says so
  const opened = (d, msg, isErr) => {
    const [nd, rn] = uniqueWires(d);
    if (rn.length) {
      const lbl = Object.fromEntries(((nd && nd.blocks) || []).map((b) => [b.id, b.label || b.id]));
      const end = (ref) => { const [b, p] = ref.split("|"); return `${lbl[b] || b.split(":").pop()} · ${p}`; };
      say(`${msg ? msg + ". " : ""}${rn.map(([o, n, w]) => `Two wires had the id ${o}: the second (${end(w.from)} → ${end(w.to)}) is now ${n}`).join("; ")}. Deploy saves the new id${rn.length === 1 ? "" : "s"}.`, true);
    } else if (msg) say(msg, isErr);
    return nd;
  };

  // initial load: palette, deployed design (or baseline), server draft
  useEffect(() => {
    (async () => {
      try {
        const [p, d, dr, st] = await Promise.all([api("GET", "api/dsp/palette"), api("GET", "api/dsp/design"), api("GET", "api/dsp/draft"), api("GET", "api/dsp/status")]);
        setPalette(p.types);
        setDeployedName(d.deployed ? d.design.name : null);
        setDeployed(d.deployed ? d.design : null); setDeployedAt(st.deployed_at || null);
        const draft = dr.draft && dr.draft.wires ? dr.draft : null;
        // panels and presets live with the deployed design (and are edited there live); a draft that predates them takes them over
        if (draft && d.deployed) { if (!draft.panels) draft.panels = d.design.panels || []; if (!draft.presets) draft.presets = d.design.presets || []; }
        // The canvas opens what is RUNNING. A draft is resumed only when it was started from this very deploy; an older
        // one (a test design left over from another day) is set aside with a bar that says so, never opened silently.
        let open = d.design;
        if (draft && d.deployed && designDiff(draft, d.design).length) {
          if (draft.based_on && draft.based_on.deployed_at === st.deployed_at) open = draft;
          else { lsSet("owl.setAside", JSON.stringify(draft)); setNotice({ kind: "stale", draft }); }
        } else if (draft && !d.deployed) open = draft;
        // moving blocks, boxes, notes and signal names are no "changes": they are kept in the draft and survive a reload
        // (and so is what each device looked like when it was last seen, design.devices[id].seen)
        if (open === d.design && draft && d.deployed && draft.based_on && draft.based_on.deployed_at === st.deployed_at)
          open = { ...d.design, layout: draft.layout || d.design.layout, ...(draft.canvas ? { canvas: draft.canvas } : {}), devices: draft.devices || d.design.devices, based_on: draft.based_on };
        // what is opened from the running design is based on THIS deploy (the deployed file still carries the stamp of
        // the draft it was deployed from, which made the next draft look like an old one)
        if (open === d.design && d.deployed) open = { ...d.design, based_on: { name: d.design.name, deployed_at: st.deployed_at } };
        setDesign(opened(open));
        setErr(null);
      } catch (e) { setErr("dsp API: " + e.message); }
    })();
  }, []);
  // inventory 3 s; status 1 s in Run, 3 s otherwise
  useEffect(() => {
    let t; const f = async () => { try { setInv(await api("GET", "api/dsp/inventory")); setErr(null); } catch (e) { setErr("inventory: " + e.message); } t = setTimeout(f, 3000); };
    f(); return () => clearTimeout(t);
  }, []);
  useEffect(() => {
    let t; const f = async () => { try { setNodesList(await api("GET", "api/dsp/nodes")); } catch (e) {} t = setTimeout(f, 10000); };
    f(); return () => clearTimeout(t);
  }, []);
  useEffect(() => {
    let t; const f = async () => { try { const s = await api("GET", "api/dsp/status"); setStatus(s); setDeployedName(s.deployed ? s.name : null); setDeployedAt(s.deployed_at || null); } catch (e) {} t = setTimeout(f, run ? 1000 : 3000); };
    f(); return () => clearTimeout(t);
  }, [run]);
  // draft -> server (debounced) + localStorage
  const saveT = useRef(null);
  const save = (nd) => { clearTimeout(saveT.current); saveT.current = setTimeout(() => { api("PUT", "api/dsp/draft", { draft: { ...nd, based_on: nd.based_on || { name: deployedRef.current && deployedRef.current.name, deployed_at: deployedAtRef.current }, saved_at: Date.now() / 1000 } }).catch(() => {}); }, 800); };
  // every edit goes through update(): it is saved as the draft and can be undone. Edits in quick succession (a slider
  // being dragged, typing a name) are one undo step.
  const hist = useRef({ past: [], future: [], t: 0, seen: null });
  const update = useCallback((fn) => {
    setDesign((d) => {
      const nd = typeof fn === "function" ? fn(d) : fn;
      if (nd === d) return d;
      const H = hist.current, now = Date.now();
      if (d && H.seen !== d) { if (now - H.t > 500) { H.past.push(d); if (H.past.length > 100) H.past.shift(); } H.future = []; H.t = now; H.seen = d; }
      save(nd);
      return nd;
    });
  }, []);
  useEffect(() => { lsSet("owl.mode", mode); }, [mode]);
  // the top bar wraps on narrow screens: everything below follows its real height
  useEffect(() => {
    const el = document.querySelector(".top"); if (!el || !window.ResizeObserver) return;
    const ro = new ResizeObserver(() => document.documentElement.style.setProperty("--toph", el.offsetHeight + "px"));
    ro.observe(el); return () => ro.disconnect();
  });
  // the running design changed (a deploy or rollback, here or in another browser): follow it when the canvas has no
  // edits of its own, else say so
  const deployedAtRef = useRef(null);
  useEffect(() => {
    const prev = deployedAtRef.current; deployedAtRef.current = deployedAt;
    if (prev == null || deployedAt == null || prev === deployedAt) return;
    (async () => {
      try {
        const d = await api("GET", "api/dsp/design");
        const before = deployedRef.current;
        setDeployed(d.deployed ? d.design : null);
        if (!d.deployed || !designDiff(designRef.current, d.design).length) return;      // what the canvas shows (our own deploy)
        if (!designDiff(designRef.current, before).length) { setDesign(opened({ ...d.design, based_on: { name: d.design.name, deployed_at: deployedAt } })); setPositions({}); setFlowKey((k) => k + 1); }
        else setNotice({ kind: "moved", name: d.design && d.design.name, at: deployedAt });
      } catch (e) {}
    })();
  }, [deployedAt]);


  // ---- nodes & edges from inventory + design
  const transportOn = (host) => !!(view.transport || (view.transportHosts || {})[host]);
  const [blocks, drawer] = useMemo(() => {
    if (!inv || !design) return [[], []];
    const names = design.devices || {};
    const wired = new Set(); for (const w of design.wires || []) { wired.add(w.from.split("|")[0]); wired.add(w.to.split("|")[0]); }
    // the system's names are often ambiguous ("Ryzen HD Audio Controller Pro" twice: the speaker and the internal mic;
    // a USB mic that also has a headphone jack): drop the " Pro" of the pro-audio profile and say in/out when two share one
    const base = (b) => (b.label || "").replace(/ Pro$/, "").replace(/ Analog Stereo$/, "");
    const count = {}; for (const b of inv.blocks) if (b.source === "pipewire") { const k = b.host + "|" + base(b); count[k] = (count[k] || 0) + 1; }
    const shown = (design.canvas || {}).shown || {};
    // a device is drawn under the id the design already uses for it, also when PipeWire renamed its node since
    // (devices.js canvasIds; the engine finds it under that id too: inventory.py resolve)
    const rs = OwlDevices.refs(design), cid = OwlDevices.canvasIds(inv.blocks, rs, wired);
    const out = [], off = [];
    for (const b0 of inv.blocks) {
      const id = cid[b0.id], o = names[id] || names[b0.id] || {};
      let label = base(b0) || b0.label;
      if (b0.source === "pipewire" && count[b0.host + "|" + label] > 1) label += b0.class === "source" ? " (input)" : b0.class === "sink" ? " (output)" : "";
      const b = { ...b0, id, invId: b0.id, kind: "device", sysLabel: b0.label, autoLabel: label, label: o.label || label, hidden: !!o.hidden };
      b.wired = wired.has(b.id);
      // network transport (NMOS nodes, AES67 senders and receivers) is the compiler's: off the canvas and out of the
      // Devices list unless a wire of the design uses it directly or "Show network transport" is on for its machine.
      // An NMOS node put on the canvas for its video senders and receivers shows those.
      b.transport = OwlDevices.isTransport(b0);
      const video = b.source === "nmos" && b.inputs.concat(b.outputs).some((p) => p.media === "video");
      if (b.source === "nmos" && !transportOn(b.host)) b.sub = "video senders and receivers";
      if (b.transport && !b.wired && !transportOn(b.host) && !(video && shown[b.id])) { b.offReason = "transport"; off.push(b); continue; }
      if (b.hidden && !b.wired && !view.hidden) { b.offReason = "hidden"; off.push(b); continue; }
      // on the canvas: what is wired, and what was put there. The rest waits in the Devices list (left panel)
      if (!b.wired && !shown[b.id] && !(b.transport && transportOn(b.host))) { off.push(b); continue; }
      out.push(b);
    }
    for (const b of design.blocks || []) if (types[b.type]) out.push({ ...b, kind: "proc" });
    // devices of the design that are not in the inventory now: drawn as they were last seen (design.devices[id].seen),
    // with their own name and their ports, so their wires stay on the canvas (dashed). The ports their wires use are
    // drawn even for a device never seen since: an app's stream (it exists only while it plays) is idle, hardware missing
    const have = new Set(out.map((b) => b.id)), refs = {};
    const claimed = (b) => rs.has(cid[b.id]);              // a present device the design already uses under some name
    for (const w of design.wires || []) for (const [ref, dir] of [[w.from, "outputs"], [w.to, "inputs"]]) {
      const [bid, pid] = ref.split("|");
      if (have.has(bid) || /^[a-z][a-z0-9-]*$/.test(bid)) continue;          // a processing block's id has no ':'
      const r = refs[bid] || (refs[bid] = { inputs: [], outputs: [], move: false, wired: true });
      if (!r[dir].includes(pid)) r[dir].push(pid);
      if (w.move) r.move = true;
    }
    for (const bid of Object.keys(shown)) if (!have.has(bid) && !refs[bid] && (names[bid] || {}).seen) refs[bid] = { inputs: [], outputs: [], move: false, wired: false };
    for (const [bid, r] of Object.entries(refs)) {
      const o = names[bid] || {}, sn = o.seen || null, src = bid.startsWith("sap:") ? "sap" : bid.startsWith("nmos:") ? "nmos" : "pipewire";
      const ports = (dir) => { const ps = ((sn && sn[dir]) || []).slice(); for (const id of r[dir]) if (!ps.some((p) => p.id === id)) ps.push({ id, label: id, media: "audio", channels: null }); return ps; };
      const app = sn ? /^app-/.test(sn.class || "") : r.move;
      const hw = sn ? !app : src === "nmos" || /^(alsa_|bluez_)/.test(bid.split(":").slice(2).join(":"));
      const absent = src === "sap" ? "not announced" : app ? "idle" : hw ? "missing" : "not present";
      const sub = src === "sap" ? "not announced now (its device is off, or stopped announcing)" : app ? "idle: appears when it plays"
        : hw ? `missing: not seen on ${(sn && sn.host) || bid.split(":")[1] || "its machine"} now` : "not present now";
      out.push({ id: bid, kind: "device", source: src, host: (sn && sn.host) || (src === "sap" ? "aes67" : bid.split(":")[1] || "?"),
                 label: o.label || (sn && sn.label) || (src === "sap" ? "AES67 stream" : bid.split(":").pop()), sysLabel: (sn && sn.label) || bid.split(":").pop(),
                 sub, class: (sn && sn.class) || "gone", inputs: ports("inputs"), outputs: ports("outputs"), live: false, absent, wired: r.wired, seenAt: sn && sn.at });
      have.add(bid);
    }
    // "this looks like X, which was here before": a missing device and an unused one on the same machine that could be it
    // under a new name (another USB port, another profile). Offered, never applied by itself: it changes wires.
    const byInv = Object.fromEntries(out.concat(off).filter((b) => b.invId).map((b) => [b.invId, b]));
    for (const g of out) {
      if (!g.absent || g.source !== "pipewire") continue;
      const m = OwlDevices.lookalike(g.id, inv.blocks, claimed), nb = m && byInv[m.block.id];
      if (!nb) continue;
      g.lookalike = { id: nb.id, label: nb.label, why: m.why };
      nb.wasLike = { id: g.id, label: g.label, why: m.why };
      g.sub = `${g.sub} · ${nb.label} looks like it`;
    }
    off.sort((a, b) => (a.host || "").localeCompare(b.host || "") || (a.label || "").localeCompare(b.label || ""));
    for (const b of out.concat(off)) b.card = b.host || inv.hub;        // its machine card: where it runs (a device: its machine)
    return [out, off];
  }, [inv, design, types, view.hidden, view.transport, view.transportHosts]);
  // every device on the canvas that is present now is remembered as it looks (name, class, ports) in
  // design.devices[id].seen, with the time it was seen (refreshed daily: Check design names devices gone for 30 days).
  // Not an edit: no undo step, designDiff ignores it, and like an auto-placed block it is saved with the next edit or
  // deploy, never by itself (a designer left open in Home Assistant's sidebar must not overwrite another browser's draft)
  useEffect(() => {
    if (!inv || !design) return;
    const now = Math.round(inv.time || Date.now() / 1000), devs = design.devices || {}, fresh = {};
    for (const b of blocks) {
      if (b.kind !== "device" || b.absent || b.live === false) continue;
      const old = (devs[b.id] || {}).seen, sn = seenOf(b);
      if (!sameSeen(old, sn) || now - ((old && old.at) || 0) > 86400) fresh[b.id] = { ...sn, at: now };
    }
    if (!Object.keys(fresh).length) return;
    setDesign((d) => {
      if (!d) return d;
      const nd = { ...d, devices: { ...(d.devices || {}) } };
      for (const [id, sn] of Object.entries(fresh)) nd.devices[id] = { ...(nd.devices[id] || {}), seen: sn };
      return nd;
    });
  }, [blocks]);
  // the house by machine (devices.js): the Devices list, and the status of each machine
  const hubVersion = useMemo(() => { const n = inv && inv.blocks.find((b) => b.source === "nmos" && b.is_hub); return n && n.status ? n.status.version : null; }, [inv]);
  const machines = useMemo(() => (inv && design ? OwlDevices.machines({ hub: inv.hub, devices: blocks.filter((b) => b.kind === "device").concat(drawer), designBlocks: design.blocks || [],
    book: book && book.nodes, sats: inv.satellites, hubVersion }) : []), [blocks, drawer, design, book, inv, hubVersion]);

  const meterFor = useMemo(() => {
    const taps = (status && status.taps) || {};
    return (b, p) => {
      if (!run) return null;
      if (b.kind === "proc") { const t = taps[`${b.id}-${p.id}`]; return t ? { kind: "tap", stats: t.stats } : null; }
      if (p.pw) { const t = taps[tapName(p.pw.node, !!p.pw.monitor)]; return t ? { kind: "tap", stats: t.stats } : null; }
      if (p.nmos && b.status) {
        const s = p.nmos.receiver ? (b.status.receivers || {})[p.nmos.receiver] : (b.status.senders || {})[p.nmos.sender];
        if (!s) return null;
        let text = "";
        if (p.nmos.receiver) {
          if (!s.active) text = "idle";
          else if (s.fps != null) text = `${s.fps ?? 0} fps${s.lost ? ` · lost ${s.lost}` : ""}${s.latency_ms != null ? ` · ${s.latency_ms} ms` : ""}`;
          else text = `${s.pkts_per_s ?? 0} pkt/s${s.lost ? ` · lost ${s.lost}` : ""}${s.rms_dbfs && s.rms_dbfs[0] != null ? ` · ${s.rms_dbfs.map(fmtDb).join("/")} dB` : ""}`;
        } else text = s.active === false ? "parked" : s.running ? `${s.fps ?? 0} fps · ${s.callers ?? 0} rx` : "";
        return { kind: "nmos", s, text };
      }
      return null;
    };
  }, [status, run]);

  const [positions, setPositions] = useState({});      // live drag positions (layout saved on drag end)
  // the size React Flow measured for each node, handed back with every render: a node that comes back without it counts
  // as not measured yet, and is hidden, not clickable and not routed until the next measurement
  const dims = useRef({});
  const rf = useReactFlow(), rfStore = RF.useStoreApi();
  // the signal path through what is selected: everything upstream of it and everything it feeds (the rest is dimmed)
  const trace = useMemo(() => {
    if (!design || !sel || !view.trace || (sel.kind === "node" && isAnnot(sel.id))) return null;
    const wires = design.wires || [], proc = new Set((design.blocks || []).map((b) => b.id));
    const W = new Set(), B = new Set(), seenUp = new Set(), seenDown = new Set();
    // a processing block passes signal on; a device does not (what a satellite plays is not what its microphone sends)
    const up = (bid) => { for (const w of wires) if (w.to.split("|")[0] === bid && !seenUp.has(w.id)) { seenUp.add(w.id); W.add(w.id); const o = w.from.split("|")[0]; B.add(o); if (proc.has(o)) up(o); } };
    const down = (bid) => { for (const w of wires) if (w.from.split("|")[0] === bid && !seenDown.has(w.id)) { seenDown.add(w.id); W.add(w.id); const o = w.to.split("|")[0]; B.add(o); if (proc.has(o)) down(o); } };
    if (sel.kind === "edge") {
      const w = wires.find((x) => x.id === sel.id); if (!w) return null;
      const a = w.from.split("|")[0], b = w.to.split("|")[0];
      W.add(w.id); B.add(a); B.add(b); if (proc.has(a)) up(a); if (proc.has(b)) down(b);
    } else { B.add(sel.id); up(sel.id); down(sel.id); }
    return W.size ? { W, B } : null;
  }, [design, sel, view.trace]);
  const portUse = useMemo(() => {                       // block id -> the port ids wires of the design use
    const u = {}; for (const w of (design && design.wires) || []) for (const r of [w.from, w.to]) { const [b_, p_] = r.split("|"); (u[b_] = u[b_] || new Set()).add(p_); } return u;
  }, [design]);
  const fanIn = useMemo(() => {                          // block id -> {input port id: how many wires come in}
    const f = {}; for (const w of (design && design.wires) || []) { const [b_, p_] = w.to.split("|"); (f[b_] = f[b_] || {})[p_] = ((f[b_] || {})[p_] || 0) + 1; } return f;
  }, [design]);

  // ---- machine cards (cards.js): a block's card is the machine it runs on; its place is kept relative to its card
  // (design.layout[id]), the card's as design.layout["card:<host>"]; design.canvas.cards says the layout is by card
  const [dimsTick, setDimsTick] = useState(0);          // a block was measured anew: its card fits around it again
  const tickT = useRef(null);
  const dragging = useRef(new Set());                   // blocks being dragged: their card keeps its size meanwhile
  const [dropCard, setDropCard] = useState(null);       // the card a dragged block would move to: {host, ok, why}
  const cardMode = !!(design && design.canvas && design.canvas.cards);
  const folded = view.folded || {};
  const cardList = useMemo(() => {
    if (!inv) return [];
    const mm = Object.fromEntries(machines.map((m) => [m.host, m])), sats = inv.satellites || {}, by = new Map();
    const add = (host) => { if (!by.has(host)) by.set(host, { host, members: [] }); return by.get(host); };
    add(inv.hub);
    for (const h_ of Object.keys(sats)) add(h_);                      // a machine with a dsp role: blocks can be moved to it
    for (const b of blocks) add(b.card).members.push(b);
    return [...by.values()].map((c) => ({ ...c, id: OwlCards.id(c.host), hub: c.host === inv.hub, m: mm[c.host] || null, label: (mm[c.host] && mm[c.host].label) || c.host,
      folded: !!folded[c.host], canRun: c.host === inv.hub || !!sats[c.host] }));
  }, [blocks, inv, machines, view.folded]);
  const foldedAway = useMemo(() => new Set(cardList.filter((c) => c.folded).flatMap((c) => c.members.filter((b) => b.kind === "proc").map((b) => b.id))), [cardList]);
  // which column of its card a block belongs in: what makes signal on the left, what takes it on the right
  const sideOfBlock = (b) => {
    if (b.kind === "proc") return "mid";
    if (b.source === "nmos") {
      const keep = (p) => transportOn(b.host) || p.media === "video" || (portUse[b.id] || new Set()).has(p.id);
      const o = b.outputs.filter(keep).length, i = b.inputs.filter(keep).length;
      return o && !i ? "in" : i && !o ? "out" : "mid";
    }
    const sd = OwlDevices.sideOf(b);
    return sd === "both" ? "mid" : sd;
  };
  const EST = { device: { w: 220, h: 96 }, proc: { w: 250, h: 120 } };
  const sizeOf = (b) => { const d = dims.current[b.id]; return d && d.width ? { w: d.width, h: d.height } : EST[b.kind === "proc" ? "proc" : "device"]; };
  // what React Flow measured: size and where the ports are (a folded card's blocks are not drawn: their usual size)
  const measured = (b) => {
    const n = rfStore.getState().nodeInternals.get(b.id);
    if (!n || !n.width) return { ...sizeOf(b), ports: {} };
    const g_ = blockGeometry(n); return { w: g_.w, h: g_.h, ports: Object.fromEntries(Object.entries(g_.ports).map(([k, q]) => [k, q.y])) };
  };
  // the whole canvas by card: each card's blocks (inputs left, processing in the middle, outputs right), then the cards
  // placed so the wires between them are short. geoFor(b) -> {w, h, ports}; groupOf(b): the box it stays together with
  const layoutByCard = (geoFor, groupOf) => {
    const sg = (design.canvas || {}).signals || {}, byId = Object.fromEntries(blocks.map((b) => [b.id, b]));
    const ws = (design.wires || []).filter((w) => !(w.id in sg)).map((w) => { const [s_, sp] = w.from.split("|"), [t_, tp] = w.to.split("|"); return { s: s_, sp, t: t_, tp }; })
      .filter((e) => byId[e.s] && byId[e.t]);
    const geo = {}; for (const b of blocks) geo[b.id] = geoFor(b);
    const rel = {}, size = {};
    for (const c of cardList) {
      const ns = c.members.map((b) => ({ id: b.id, w: geo[b.id].w, h: geo[b.id].h, side: sideOfBlock(b), kind: b.kind, host: b.card, label: b.label || "", group: groupOf ? groupOf(b) : null, ports: geo[b.id].ports }));
      const pos = OwlCards.layoutCard(ns, ws.filter((e) => byId[e.s].card === c.host && byId[e.t].card === c.host),
        ws.filter((e) => byId[e.t].card === c.host && byId[e.s].card !== c.host));
      Object.assign(rel, pos);
      size[c.host] = OwlCards.fit(ns.map((n) => ({ ...pos[n.id], w: n.w, h: n.h })));
    }
    const py = (g_, k, id) => (g_.ports[k + ":" + id] != null ? g_.ports[k + ":" + id] : g_.h / 2);
    const links = ws.filter((e) => byId[e.s].card !== byId[e.t].card).map((e) => ({ s: byId[e.s].card, sx: rel[e.s].x + geo[e.s].w, sy: rel[e.s].y + py(geo[e.s], "s", e.sp),
      t: byId[e.t].card, tx: rel[e.t].x, ty: rel[e.t].y + py(geo[e.t], "t", e.tp) }));
    const cp = OwlCards.place(cardList.map((c) => ({ host: c.host, label: c.label, hub: c.hub, ...size[c.host] })), links);
    const lay = { ...rel }; for (const c of cardList) lay[c.id] = cp[c.host];
    return { layout: lay, rel, cardPos: cp };
  };
  // a design laid out before cards (its places are absolute): drawn by card at once with the sizes known so far, and laid
  // out properly when its blocks are measured (migrate, below)
  const provisional = useMemo(() => (design && inv && !cardMode ? layoutByCard((b) => ({ ...sizeOf(b), ports: {} })).layout : null), [design, inv, cardMode, cardList, dimsTick]);
  const geom = useMemo(() => {
    if (!design || !inv) return null;
    const L = cardMode ? (design.layout || {}) : provisional;
    const rel = {}, cardSize = {};
    for (const c of cardList) {
      if (c.folded) {                                   // only its inputs and outputs, one under the other
        const cp = OwlCards.compact(c.members.filter((b) => b.kind !== "proc").map((b) => ({ id: b.id, ...sizeOf(b), side: sideOfBlock(b), label: b.label || "" })));
        for (const b of c.members) rel[b.id] = cp.pos[b.id] || L[b.id] || { x: OwlCards.C.pad, y: OwlCards.C.head };
        cardSize[c.host] = { w: cp.w, h: cp.h };
        continue;
      }
      const rects = [], fresh = [];
      for (const b of c.members) {
        const q = positions[b.id] || L[b.id];
        if (!q) { fresh.push(b); continue; }
        rel[b.id] = q;
        rects.push({ ...(dragging.current.has(b.id) && L[b.id] ? L[b.id] : q), ...sizeOf(b) });     // a block being dragged does not stretch it
      }
      for (const b of fresh) {      // never placed (a device just put on the canvas, a block added by hand): a free spot, saved with the next edit
        const sz = sizeOf(b), q = OwlCards.freeSpot(rects, sz.w, sz.h, sideOfBlock(b));
        rel[b.id] = q; rects.push({ ...q, ...sz });
        if (cardMode && design.layout) design.layout[b.id] = q;
      }
      cardSize[c.host] = OwlCards.fit(rects);
    }
    const stored = {}; for (const c of cardList) { const q = L[c.id]; if (q) stored[c.host] = q; }
    return { rel, cardSize, cardPos: OwlCards.stack(cardList.map((c) => ({ host: c.host, ...cardSize[c.host] })), stored) };
  }, [design, inv, cardMode, provisional, cardList, positions, dimsTick, portUse, view.transport, view.transportHosts]);
  const geomRef = useRef(null); geomRef.current = geom;
  const cardAt = (x, y) => {
    const g_ = geomRef.current; if (!g_) return null;
    return cardList.find((c) => { const q = g_.cardPos[c.host], z = g_.cardSize[c.host]; return q && z && x >= q.x && x <= q.x + z.w && y >= q.y && y <= q.y + z.h; }) || null;
  };
  const cardLabel = (host) => (cardList.find((c) => c.host === host) || { label: host }).label;
  // why a block cannot move to card c (null: it can)
  const refuse = (b, c) => (b.kind !== "proc" ? `${b.label || "A device"} is a device of ${cardLabel(b.card)}: it stays in that machine's card`
    : OwlCards.hubOnly(types[b.type]) ? `${b.label || (types[b.type] || {}).label || b.id} runs only on the hub`
    : !c.canRun ? `${c.label} has no dsp role: blocks cannot run there` : null);
  const setFold = (host, v) => setView("folded", { ...(viewRef.current.folded || {}), [host]: v });

  const nodes = useMemo(() => {
    if (!geom) return [];
    const layout = (design && design.layout) || {};
    const cv = (design && design.canvas) || {};
    const annots = [];
    const sized = (n) => { const d = dims.current[n.id]; if (d) { n.width = d.width; n.height = d.height; } return n; };
    for (const bx of cv.boxes || []) annots.push({ id: bx.id, type: "box", position: positions[bx.id] || layout[bx.id] || { x: 0, y: 0 }, style: { width: bx.w, height: bx.h }, zIndex: -1,
      draggable: !run, deletable: !run, dragHandle: ".cbox-hd", selected: selNodes.includes(bx.id), data: { title: bx.title, color: bx.color, run } });
    for (const nt of cv.notes || []) annots.push({ id: nt.id, type: "note", position: positions[nt.id] || layout[nt.id] || { x: 0, y: 0 }, style: { width: nt.w, height: nt.h },
      draggable: !run, deletable: !run, selected: selNodes.includes(nt.id), data: { text: nt.text, color: nt.color, run } });
    const cards = cardList.map((c) => {
      const dz = dropCard && dropCard.host === c.host ? dropCard : null;
      return sized({ id: c.id, type: "card", position: geom.cardPos[c.host], style: { width: geom.cardSize[c.host].w, height: geom.cardSize[c.host].h }, zIndex: -2,
        draggable: false, selectable: false, deletable: false, focusable: false,
        data: { card: c, run, onFold: () => setFold(c.host, !c.folded), drop: dz ? (dz.ok ? "ok" : "no") : null, why: dz && dz.why } });
    });
    // children come after their card (React Flow wants a parent before what it holds)
    return cards.concat(annots.map(sized), blocks.map((b) => {
      const meters = {};
      for (const p of (b.kind === "proc" ? portsOf(types[b.type], b.params).inputs.concat(portsOf(types[b.type], b.params).outputs) : b.inputs.concat(b.outputs))) meters[p.id] = meterFor(b, p);
      return sized({ id: b.id, type: b.kind === "proc" ? "proc" : "device", parentNode: OwlCards.id(b.card), position: geom.rel[b.id], hidden: foldedAway.has(b.id),
               deletable: !run && (b.kind === "proc" || !b.wired), draggable: !run && !folded[b.card],
               data: { block: b, type: types[b.type], run, meters, hub: inv && inv.hub, proc: status && status.procs && status.procs[b.id], voice: status && status.voice, voices: status && status.voices,
                       ports: b.source === "nmos" && !transportOn(b.host) ? portUse[b.id] || new Set() : null, sums: fanIn[b.id],
                       probed: probe && probe.block === b.id && probe.state !== "error" && probe.state !== "stopped" ? probe.port : null },
               className: (probe && probe.block === b.id && probe.state === "playing" ? "probed" : "") + (trace && !trace.B.has(b.id) ? " dim" : ""),
               selected: selNodes.includes(b.id) });
    }));
  }, [geom, cardList, foldedAway, dropCard, blocks, positions, design, run, meterFor, types, status, selNodes, inv, probe, trace, portUse, fanIn, view.transport, view.transportHosts]);

  const edges = useMemo(() => {
    if (!design) return [];
    const ws = (status && status.wires) || {};
    const signals = (design.canvas || {}).signals || {};
    // a colour per source (or per machine), so a wire can be followed by eye; in Run mode the wire's state has the say
    const srcs = [...new Set((design.wires || []).map((w) => w.from.split("|")[0]))].sort();
    const hosts = [...new Set(blocks.map((b) => b.host || (inv && inv.hub) || ""))].sort();
    const colorOf = (sb, sblk) => (view.color === "none" ? null : view.color === "host" ? WIRE_COLORS[Math.max(0, hosts.indexOf((sblk && sblk.host) || (inv && inv.hub) || "")) % WIRE_COLORS.length] : WIRE_COLORS[srcs.indexOf(sb) % WIRE_COLORS.length]);
    const out = (design.wires || []).map((w) => {
      const [sb, sp] = w.from.split("|"), [tb, tp] = w.to.split("|");
      const st = ws[w.id];
      const sblk = blocks.find((b) => b.id === sb), tblk = blocks.find((b) => b.id === tb);
      const sf = foldedAway.has(sb), tf = foldedAway.has(tb);
      if ((sf || tf) && sblk && tblk && sblk.card === tblk.card) return null;
      const absent = !!((sblk && sblk.absent) || (tblk && tblk.absent));      // an end that is not there now: dashed
      const media = sblk && sblk.kind === "proc" && types[sblk.type] ? ((portsOf(types[sblk.type], sblk.params).outputs.find((p) => p.id === sp) || {}).media || "audio")
        : /^tx:/.test(sp) ? ((sblk || { outputs: [] }).outputs.find((p) => p.id === sp) || {}).media : "audio";
      const col = run && st ? null : colorOf(sb, sblk);
      const hl = trace ? trace.W.has(w.id) : !!(sel && sel.kind === "node" && (sel.id === sb || sel.id === tb));
      const cls = (run && st ? st.state : "") + (absent ? " absent" : "") + (media === "video" ? " video" : "") + (hl ? " hl" : "") + (trace && !hl ? " dim" : "") + (col ? " tinted" : "");
      let label;
      if (run && st && st.rx) label = `${st.rx.pkts_per_s ?? 0} pkt/s${st.rx.lost ? ` · lost ${st.rx.lost}` : ""}`;
      else if (run && st && st.state !== "ok") label = st.detail[0];
      else if (absent && !run) label = (sblk && sblk.absent === "idle") || (tblk && tblk.absent === "idle") ? "waits for the stream" : "waits for the device";
      else if (w.move) label = "moved";
      return { id: w.id, type: "wire", zIndex: hl ? 1 : 0, source: sf ? OwlCards.id(sblk.card) : sb, sourceHandle: sf ? "out" : sp, target: tf ? OwlCards.id(tblk.card) : tb, targetHandle: tf ? "in" : tp,
               className: cls + (sf || tf ? " folded" : ""), label, labelStyle: { fontSize: 10, fill: "var(--muted)" }, labelBgStyle: { fill: "var(--panel)" },
               data: w.id in signals ? { signal: signals[w.id] || "" } : undefined, style: col ? { stroke: col } : undefined,
               selected: selEdge === w.id, markerEnd: { type: MarkerType.ArrowClosed, width: 14, height: 14, ...(col ? { color: col } : {}) } };
    }).filter(Boolean);
    // links on the hub made by others (WirePlumber, apps), read-only
    const have = new Set(out.map((e) => `${e.source}|${e.sourceHandle}>${e.target}|${e.targetHandle}`));
    const byNode = {}; for (const b of blocks) if (b.node) byNode[b.node] = b;
    for (const l of (status && status.external_links) || []) {
      const sb = byNode[l.out_node], tb = byNode[l.in_node];
      if (!sb || !tb) continue;
      const sp = /^monitor/.test(l.out_port) ? "monitor" : "out";
      const key = `${sb.id}|${sp}>${tb.id}|in`;
      if (have.has(key)) continue; have.add(key);
      out.push({ id: "ext:" + key, type: "wire", source: sb.id, sourceHandle: sp, target: tb.id, targetHandle: "in", className: "ext" + (trace ? " dim" : ""), deletable: false, selectable: true, label: "existing link", labelStyle: { fontSize: 10, fill: "var(--muted)" }, labelBgStyle: { fill: "var(--panel)" } });
    }
    return out;
  }, [design, status, run, sel, selEdge, blocks, inv, types, trace, view.color, foldedAway]);

  // ---- editing
  const setCanvas = (fn) => update((d) => ({ ...d, canvas: fn(d.canvas || {}) }));
  const geoOf = (id) => { const n = rfStore.getState().nodeInternals.get(id); return n && n.width ? blockGeometry(n) : null; };
  // drag end / resize end: the live position becomes the layout
  const commit = (ids) => setPositions((p) => {
    const got = {}; for (const id of ids) if (p[id]) got[id] = p[id];
    if (Object.keys(got).length) update((d) => ({ ...d, layout: { ...(d.layout || {}), ...got } }));
    const np = { ...p }; for (const id of ids) delete np[id]; return np;
  });
  // a block dragged over another machine's card: that card says whether it can go there
  const overCard = (id, pos) => {
    const g_ = geomRef.current, b = blocks.find((x) => x.id === id);
    if (!g_ || !b || !g_.cardPos[b.card]) return;
    const own = g_.cardPos[b.card], sz = sizeOf(b), c = cardAt(own.x + pos.x + sz.w / 2, own.y + pos.y + sz.h / 2);
    const why = c && c.host !== b.card ? refuse(b, c) : null, next = c && c.host !== b.card ? { host: c.host, ok: !why, why } : null;
    setDropCard((cur) => (JSON.stringify(cur) === JSON.stringify(next) ? cur : next));
  };
  // a block let go: dropped into another machine's card it runs there now (a change of the design, which Deploy… shows);
  // hub-only blocks and devices go back. In its own card it stays where it was put; past the card's left or top edge,
  // everything in the card moves along (the card grows that way)
  const dropBlock = (id) => setPositions((p) => {
    const pos = p[id], np = { ...p }; delete np[id];
    if (!pos) return np;
    const g_ = geomRef.current, b = blocks.find((x) => x.id === id);
    if (!g_ || !b || !g_.cardPos[b.card]) { update((d) => ({ ...d, layout: { ...(d.layout || {}), [id]: pos } })); return np; }
    const own = g_.cardPos[b.card], sz = sizeOf(b), abs = { x: own.x + pos.x, y: own.y + pos.y };
    const c = cardAt(abs.x + sz.w / 2, abs.y + sz.h / 2);
    if (c && c.host !== b.card) {
      const why = refuse(b, c);
      if (why) { say(why, true); return np; }
      const tp = g_.cardPos[c.host], rp = { x: Math.max(OwlCards.C.pad, Math.round(abs.x - tp.x)), y: Math.max(OwlCards.C.head, Math.round(abs.y - tp.y)) };
      update((d) => ({ ...d, blocks: d.blocks.map((x) => (x.id === id ? (c.hub ? (({ host, ...rest }) => rest)(x) : { ...x, host: c.host }) : x)), layout: { ...(d.layout || {}), [id]: rp } }));
      say(`${b.label || (types[b.type] || {}).label || id} now runs on ${c.label}: Deploy… shows the change`);
      return np;
    }
    const mates = (cardList.find((x) => x.host === b.card) || { members: [] }).members;
    const o = OwlCards.overflow(mates.map((m) => ({ ...(m.id === id ? pos : g_.rel[m.id] || pos), ...sizeOf(m) })));
    if (!o.dx && !o.dy) { update((d) => ({ ...d, layout: { ...(d.layout || {}), [id]: pos } })); return np; }
    update((d) => {
      const lay = { ...(d.layout || {}) }, cid = OwlCards.id(b.card), cp = lay[cid] || own;
      for (const m of mates) { const q = m.id === id ? pos : lay[m.id] || g_.rel[m.id]; if (q) lay[m.id] = { x: q.x + o.dx, y: q.y + o.dy }; }
      lay[cid] = { x: cp.x - o.dx, y: cp.y - o.dy };
      return { ...d, layout: lay };
    });
    return np;
  });
  // a box takes along what sits in it: blocks and notes whose middle is inside, boxes that are wholly inside
  const boxDrag = useRef(null);
  const boxMembers = (id) => {
    const st = rfStore.getState().nodeInternals, bx = st.get(id), p = bx.positionAbsolute || bx.position, members = [];
    for (const n of st.values()) {
      if (n.id === id || n.selected || !n.width) continue;
      const q = n.positionAbsolute || n.position, cx = q.x + n.width / 2, cy = q.y + n.height / 2;
      if (n.type === "card") continue;
      if (n.type === "box" ? (q.x >= p.x && q.y >= p.y && q.x + n.width <= p.x + bx.width && q.y + n.height <= p.y + bx.height) : (cx > p.x && cx < p.x + bx.width && cy > p.y && cy < p.y + bx.height)) members.push({ id: n.id, x: n.position.x, y: n.position.y });
    }
    return { id, x: p.x, y: p.y, members };
  };
  // a dragged block snaps where a wire to a neighbour would run dead straight, else where it lines up with another block
  const snapDrag = (id, pos) => {
    const st = rfStore.getState().nodeInternals, me = st.get(id), T = 6;
    if (!me || !me.width) return { pos, guides: [] };
    const par = me.parentNode && st.get(me.parentNode), off = par ? par.positionAbsolute || par.position : { x: 0, y: 0 };
    const rel = pos; pos = { x: rel.x + off.x, y: rel.y + off.y };
    const g = blockGeometry(me), gs = [];
    let x = pos.x, y = pos.y, best = null;
    for (const w of (designRef.current && designRef.current.wires) || []) {
      const [sb, sp] = w.from.split("|"), [tb, tp] = w.to.split("|");
      if ((sb === id) === (tb === id)) continue;
      const o = st.get(sb === id ? tb : sb); if (!o || !o.width) continue;
      const og = blockGeometry(o), mp = g.ports[sb === id ? "s:" + sp : "t:" + tp], op = og.ports[sb === id ? "t:" + tp : "s:" + sp];
      if (!mp || !op) continue;
      const wy = og.y + op.y - mp.y, d = Math.abs(wy - pos.y);
      if (d < T && (!best || d < best.d)) best = { d, y: wy, line: og.y + op.y };
    }
    if (best) { y = best.y; gs.push({ h: best.line }); }
    let bx = null;
    for (const o of st.values()) {
      if (o.id === id || !o.width || o.type === "box" || o.type === "note" || o.type === "card" || o.hidden) continue;
      const q = o.positionAbsolute || o.position;
      if (!best && Math.abs(q.y - pos.y) < T && !gs.length) { y = q.y; gs.push({ h: q.y }); }
      for (const [mine, theirs, line] of [[pos.x, q.x, q.x], [pos.x + me.width, q.x + o.width, q.x + o.width]]) { const d = Math.abs(mine - theirs); if (d < T && (!bx || d < bx.d)) bx = { d, x: pos.x + theirs - mine, line }; }
    }
    if (bx) { x = bx.x; gs.push({ v: bx.line }); }
    return { pos: { x: x - off.x, y: y - off.y }, guides: gs };
  };
  const removeIds = (d, ids) => {
    const gone = new Set(ids), cv = d.canvas || {};
    const wires = d.wires.filter((w) => !gone.has(w.from.split("|")[0]) && !gone.has(w.to.split("|")[0]));
    const next = { ...d, blocks: d.blocks.filter((b) => !gone.has(b.id)), wires };
    if (d.canvas) {
      const left = new Set(wires.map((w) => w.id));
      next.canvas = { ...cv, boxes: (cv.boxes || []).filter((b) => !gone.has(b.id)), notes: (cv.notes || []).filter((b) => !gone.has(b.id)),
        shown: Object.fromEntries(Object.entries(cv.shown || {}).filter(([k]) => !gone.has(k))), signals: Object.fromEntries(Object.entries(cv.signals || {}).filter(([k]) => left.has(k))) };
    }
    return next;
  };
  // Blocks on top of each other (a block placed by an edit outside the canvas, without a measured size, like Bedroom
  // reference boost on Bedroom volume): once the blocks of an opened design are measured, a block that overlaps one
  // before it is moved below, clear of every block (wires.js separate). Like auto-placed blocks it is not an edit of its
  // own: the new place is saved with the next one. Organize tidies the whole canvas.
  const stackChecked = useRef(null);                    // the open (flowKey) whose blocks were checked
  // where every block on the canvas is in its card (as this render places it: React Flow's own copy lags a render behind
  // a move) and how big it is, or null while one is not measured. A folded card's blocks are left out.
  const placed = () => {
    const st = rfStore.getState().nodeInternals, ns = [], lay = (design && design.layout) || {};
    for (const b of blocks) {
      if (folded[b.card]) continue;
      const n = st.get(b.id), d = dims.current[b.id];
      if (!n || !d || !d.width) return null;
      const p = positions[b.id] || lay[b.id] || n.position;
      ns.push({ id: b.id, card: b.card, x: p.x, y: p.y, w: d.width, h: d.height });
    }
    return ns;
  };
  const unstack = () => {
    if (!cardMode || stackChecked.current === flowKey || !blocks.length) return;
    const ns = placed();
    if (!ns) return;                                    // not all measured yet: the next measurement tries again
    const byCard = {}; for (const q of ns) (byCard[q.card] = byCard[q.card] || []).push(q);
    stackChecked.current = flowKey;
    const moves = {}; for (const group of Object.values(byCard)) Object.assign(moves, OwlWires.separate(group));
    if (!Object.keys(moves).length) return;
    setDesign((d) => (d ? { ...d, layout: { ...(d.layout || {}), ...moves } } : d));
    const name = (id) => { const b = blocks.find((x) => x.id === id); return (b && (b.label || (types[b.type] || {}).label)) || id; };
    const over = (a, b) => a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;
    say(Object.keys(moves).map((id) => { const me = ns.find((q) => q.id === id), o = ns.find((q) => q.id !== id && q.card === me.card && over(me, q));
      return `${name(id)} sat on top of ${o ? name(o.id) : "another block"}: moved below it`; }).join("; ") + ". Organize tidies the whole canvas.");
  };
  const nodesChange = useRef(null);
  nodesChange.current = (changes) => {
    const moving = changes.filter((c) => c.type === "position" && c.dragging).length, gone = [];
    for (const c of changes) {
      if (c.type === "dimensions" && c.dimensions) {
        const o = dims.current[c.id], d = c.dimensions;
        dims.current[c.id] = d;
        // a block that changed size: its card fits around it again (cards and annotations do not count: no loop)
        if (!c.id.startsWith("card:") && !isAnnot(c.id) && (!o || Math.abs(o.width - d.width) > 0.5 || Math.abs(o.height - d.height) > 0.5) && !tickT.current)
          tickT.current = requestAnimationFrame(() => { tickT.current = null; setDimsTick((t) => t + 1); });
      }
      if (c.type === "position" && c.position) {
        let pos = c.position;
        if (c.dragging && moving === 1 && !isAnnot(c.id) && viewRef.current.snap) { const s_ = snapDrag(c.id, pos); pos = s_.pos; setGuides(s_.guides); }
        if (c.dragging && !isAnnot(c.id)) { dragging.current.add(c.id); overCard(c.id, pos); }
        const move = { [c.id]: pos };
        if (c.dragging && c.id.startsWith("box:")) {
          if (!boxDrag.current || boxDrag.current.id !== c.id) boxDrag.current = boxMembers(c.id);
          const bd = boxDrag.current;
          for (const m of bd.members) move[m.id] = { x: m.x + pos.x - bd.x, y: m.y + pos.y - bd.y };
        }
        setPositions((p) => ({ ...p, ...move }));
      }
      if (c.type === "position" && c.dragging === false) {
        setGuides([]);
        const bd = boxDrag.current && boxDrag.current.id === c.id ? boxDrag.current : null;
        if (!isAnnot(c.id)) { dragging.current.delete(c.id); setDropCard(null); dropBlock(c.id); }
        else commit([c.id, ...(bd ? bd.members.map((m) => m.id) : [])]);
        if (bd) boxDrag.current = null;
      }
      if (c.type === "dimensions" && c.resizing !== undefined && isAnnot(c.id)) {          // a box or a note being resized
        if (c.dimensions) { const w = Math.round(c.dimensions.width), h_ = Math.round(c.dimensions.height); setCanvas((cv) => ({ ...cv, boxes: (cv.boxes || []).map((b) => (b.id === c.id ? { ...b, w, h: h_ } : b)), notes: (cv.notes || []).map((b) => (b.id === c.id ? { ...b, w, h: h_ } : b)) })); }
        if (c.resizing === false) commit([c.id]);
      }
      if (c.type === "select") { setSelNodes((s) => (c.selected ? (s.includes(c.id) ? s : [...s, c.id]) : s.filter((x) => x !== c.id))); if (c.selected) setSelEdge(null); }
      if (c.type === "remove") gone.push(c.id);
    }
    if (gone.length) { update((d) => removeIds(d, gone)); setSelNodes((s) => s.filter((x) => !gone.includes(x))); }
    if (changes.some((c) => c.type === "dimensions")) unstack();
  };
  const onNodesChange = useCallback((changes) => nodesChange.current(changes), []);
  const onEdgesChange = useCallback((changes) => {
    for (const c of changes) {
      if (c.type === "select") setSelEdge((cur) => (c.selected ? c.id : cur === c.id ? null : cur));
      if (c.type === "remove" && !c.id.startsWith("ext:")) update((d) => removeIds({ ...d, wires: d.wires.filter((w) => w.id !== c.id) }, []));
    }
  }, [update]);
  const portMedia = (bid, pid) => {
    const b = blocks.find((x) => x.id === bid); if (!b) return null;
    if (b.kind === "proc") { const ps = portsOf(types[b.type], b.params); const p = ps.inputs.concat(ps.outputs).find((x) => x.id === pid); return p ? p.media : "audio"; }
    const p = b.inputs.concat(b.outputs).find((x) => x.id === pid); return p ? p.media : null; };
  const isValidConnection = useCallback((c) => {
    if (run || !c.sourceHandle || !c.targetHandle || c.source === c.target) return false;
    const sm = portMedia(c.source, c.sourceHandle), tm = portMedia(c.target, c.targetHandle);
    return !!sm && !!tm && (sm === tm || sm === "other" || tm === "other");
  }, [blocks, run]);
  const onConnect = useCallback((c) => {
    if (!isValidConnection(c)) return;
    update((d) => {
      const from = `${c.source}|${c.sourceHandle}`, to = `${c.target}|${c.targetHandle}`;
      if (d.wires.some((w) => w.from === from && w.to === to)) return d;
      return { ...d, wires: [...d.wires, { id: newId("w", new Set(d.wires.map((w) => w.id))), from, to }] };
    });
  }, [update, isValidConnection]);
  // the middle of what the canvas shows now, a little lower each time so two new things do not hide each other
  const viewCentre = () => {
    const el = document.querySelector(".canvas");
    if (!el || !el.offsetWidth) return null;
    const r = el.getBoundingClientRect(), k = ((design.blocks || []).length + Object.keys((design.canvas || {}).shown || {}).length + ((design.canvas || {}).notes || []).length) % 5;
    const at = rf.project({ x: r.width / 2 - 110 + k * 24, y: r.height / 3 + k * 24 });
    // ... and not on top of a block that is already there: down until there is room
    const busy = [...rfStore.getState().nodeInternals.values()].filter((n) => n.width && n.type !== "box" && n.type !== "card" && !n.hidden).map((n) => ({ ...(n.positionAbsolute || n.position), w: n.width, h: n.height }));
    for (let i = 0; i < 30 && busy.some((n) => at.x < n.x + n.w + 20 && at.x + 240 > n.x - 20 && at.y < n.y + n.h + 20 && at.y + 110 > n.y - 20); i++) at.y += 40;
    return at;
  };
  const addBlock = (t, where) => {
    const at = where || viewCentre(), g_ = geomRef.current, under = at && cardAt(at.x + 120, at.y + 40);
    let card = under || cardList.find((c) => c.hub);
    if (card && !card.hub && (OwlCards.hubOnly(t) || !card.canRun)) {
      say(OwlCards.hubOnly(t) ? `${t.label} runs only on the hub: it is in the hub's card` : `${card.label} has no dsp role: the block runs on the hub`);
      card = cardList.find((c) => c.hub);
    }
    const cp = card && g_ && g_.cardPos[card.host];
    const rects = card ? card.members.map((m) => ({ ...(g_.rel[m.id] || { x: 0, y: 0 }), ...sizeOf(m) })) : [];
    const rp = card === under && cp ? { x: Math.max(OwlCards.C.pad, Math.round(at.x - cp.x)), y: Math.max(OwlCards.C.head, Math.round(at.y - cp.y)) } : OwlCards.freeSpot(rects, 250, 120, "mid");
    update((d) => {
      const id = newId(t.type, new Set(d.blocks.map((b) => b.id)));
      const host = card && !card.hub ? { host: card.host } : {};
      return { ...d, blocks: [...d.blocks, { id, type: t.type, label: t.label, ...host, params: { ...t.defaults } }], layout: { ...(d.layout || {}), [id]: rp } };
    });
    setSheet(null);
  };
  const setParam = (bid, k, v) => update((d) => ({ ...d, blocks: d.blocks.map((b) => (b.id === bid ? { ...b, params: { ...(b.params || {}), [k]: v } } : b)) }));
  const setLabel = (bid, v) => update((d) => ({ ...d, blocks: d.blocks.map((b) => (b.id === bid ? { ...b, label: v } : b)) }));
  // D3: a processing block runs on the hub (no host key) or on a satellite with a dsp role
  const setHost = (bid, v) => {
    const host = v || inv.hub, c = cardList.find((x) => x.host === host), b = blocks.find((x) => x.id === bid), g_ = geomRef.current;
    const spot = c && b && g_ ? OwlCards.freeSpot(c.members.filter((m) => m.id !== bid).map((m) => ({ ...(g_.rel[m.id] || { x: 0, y: 0 }), ...sizeOf(m) })), sizeOf(b).w, sizeOf(b).h, "mid") : null;
    update((d) => ({ ...d, blocks: d.blocks.map((x) => (x.id === bid ? (host !== inv.hub ? { ...x, host } : (({ host: _h, ...rest }) => rest)(x)) : x)), layout: spot ? { ...(d.layout || {}), [bid]: spot } : d.layout }));
  };
  const liveSet = async (bid, k, v) => {
    setParam(bid, k, v);
    if (deployedName) { try { const r = await api("POST", "api/dsp/control", { block: bid, param: k, value: v }); if (!r.live) say(`${bid} restarted with ${k} = ${v}`); } catch (e) { say("control: " + e.message, true); } }
  };

  // ---- Organize: each machine's card laid out on its own (inputs left, processing in the middle, outputs right: wires.js
  // organize lines the processing up), then the cards placed so the wires between them are short (cards.js)
  const frame = () => setTimeout(() => rf.fitView({ padding: 0.06, duration: 350, nodes: cardList.map((c) => ({ id: c.id })) }), 80);
  // the new layout as an edit of the design: absOf(b) says where a block is now on the canvas, which decides the box it is in
  const byCard = (absOf) => {
    const lay = design.layout || {}, cv = design.canvas || {};
    const boxes = (cv.boxes || []).map((bx) => ({ ...bx, ...(lay[bx.id] || { x: 0, y: 0 }) })).sort((a, b) => a.w * a.h - b.w * b.h);
    const within = (q, cx, cy) => cx > q.x && cx < q.x + q.w && cy > q.y && cy < q.y + q.h;
    const inBox = {}, cardsOf = {};
    for (const b of blocks) { const a = absOf(b); const bx = a && boxes.find((q) => within(q, a.x + a.w / 2, a.y + a.h / 2)); if (bx) { inBox[b.id] = bx.id; (cardsOf[bx.id] = cardsOf[bx.id] || new Set()).add(b.card); } }
    // a box keeps its blocks together when they are all in one card; a box across machines stays where it is
    const group = (b) => (inBox[b.id] && cardsOf[inBox[b.id]].size === 1 ? inBox[b.id] : null);
    const r = layoutByCard(measured, group), next = { ...r.layout }, sizes = {}, P = OwlWires.BOX;
    for (const bx of boxes) {
      const ms = blocks.filter((b) => group(b) === bx.id);
      if (!ms.length) continue;
      const abs = ms.map((b) => { const z = measured(b), cp = r.cardPos[b.card], q = r.rel[b.id]; return { x: cp.x + q.x, y: cp.y + q.y, w: z.w, h: z.h }; });
      const x0 = Math.min(...abs.map((q) => q.x)) - P.side, y0 = Math.min(...abs.map((q) => q.y)) - P.top, x1 = Math.max(...abs.map((q) => q.x + q.w)) + P.side, y1 = Math.max(...abs.map((q) => q.y + q.h)) + P.bottom;
      for (const nt of cv.notes || []) { const q = lay[nt.id]; if (q && !next[nt.id] && within(bx, q.x + nt.w / 2, q.y + nt.h / 2)) next[nt.id] = { x: q.x + x0 - bx.x, y: q.y + y0 - bx.y }; }
      next[bx.id] = { x: x0, y: y0 }; sizes[bx.id] = { w: Math.round(x1 - x0), h: Math.round(y1 - y0) };
    }
    return (d) => ({ ...d, layout: { ...(d.layout || {}), ...next }, canvas: { ...(d.canvas || {}), cards: 1, ...(d.canvas && d.canvas.boxes ? { boxes: d.canvas.boxes.map((bx) => (sizes[bx.id] ? { ...bx, ...sizes[bx.id] } : bx)) } : {}) } });
  };
  const organize = () => {
    const now = (b) => { const z = geoOf(b.id); return z ? { x: z.x, y: z.y, w: z.w, h: z.h } : null; };
    const fn = byCard(now);
    setPositions({});
    update(fn);
    frame();
  };
  // a design laid out before cards (absolute places): the first time it is open and measured it is laid out by card,
  // once. Like an auto-placed block that is no edit of its own: no undo step, and it is saved with the next edit or deploy.
  const migrated = useRef(null);
  useEffect(() => {
    if (!design || !inv || cardMode || !blocks.length || migrated.current === design) return;
    const st = rfStore.getState().nodeInternals;
    for (const b of blocks) if (!foldedAway.has(b.id)) { const n = st.get(b.id); if (!n || !n.width) return; }
    migrated.current = design;
    const old = design.layout || {};
    const fn = byCard((b) => { const q = old[b.id], z = measured(b); return q ? { x: q.x, y: q.y, w: z.w, h: z.h } : null; });
    setDesign((d) => (d && !(d.canvas || {}).cards ? fn(d) : d));
    setPositions({});
    say("Laid out by machine: each block sits in the card of the machine it runs on. Only places changed (saved with your next edit); Organize tidies again.");
    frame();
  }, [dimsTick, cardMode, blocks, design]);
  // ---- undo / redo
  const stepHistory = (from, to) => {
    const H = hist.current, cur = designRef.current;
    if (!H[from].length || run) return;
    const d = H[from].pop(); H[to].push(cur); H.t = 0; H.seen = null;
    setDesign(d); save(d); setPositions({}); setSelNodes([]); setSelEdge(null);
  };
  const undo = () => stepHistory("past", "future"), redo = () => stepHistory("future", "past");
  // ---- boxes, notes, devices from the drawer
  const addBox = () => {
    const picked = selNodes.map(geoOf).filter(Boolean), P = OwlWires.BOX, c = viewCentre() || { x: 0, y: 0 };
    const r = picked.length ? { x: Math.min(...picked.map((g) => g.x)) - P.side, y: Math.min(...picked.map((g) => g.y)) - P.top, x1: Math.max(...picked.map((g) => g.x + g.w)) + P.side, y1: Math.max(...picked.map((g) => g.y + g.h)) + P.bottom }
      : { x: c.x - 80, y: c.y - 60, x1: c.x + 380, y1: c.y + 220 };
    const cv = design.canvas || {}, id = newId("box:", new Set((cv.boxes || []).map((b) => b.id)));
    update((d) => ({ ...d, layout: { ...(d.layout || {}), [id]: { x: r.x, y: r.y } }, canvas: { ...(d.canvas || {}), boxes: [...((d.canvas || {}).boxes || []), { id, w: Math.round(r.x1 - r.x), h: Math.round(r.y1 - r.y), title: "Group", color: Object.keys(TINTS)[(cv.boxes || []).length % 6] }] } }));
    setSel({ kind: "node", id }); setSheet(null);
  };
  const addNote = (where) => {
    const c = where || viewCentre() || { x: 0, y: 0 }, cv = design.canvas || {}, id = newId("note:", new Set((cv.notes || []).map((b) => b.id)));
    update((d) => ({ ...d, layout: { ...(d.layout || {}), [id]: c }, canvas: { ...(d.canvas || {}), notes: [...((d.canvas || {}).notes || []), { id, w: 200, h: 120, text: "", color: "amber" }] } }));
    setSel({ kind: "node", id }); setSheet(null);
  };
  const setAnnot = (id, k, v) => setCanvas((cv) => ({ ...cv, boxes: (cv.boxes || []).map((b) => (b.id === id ? { ...b, [k]: v } : b)), notes: (cv.notes || []).map((b) => (b.id === id ? { ...b, [k]: v } : b)) }));
  const showDevice = (id, where) => {
    const b = drawer.find((x) => x.id === id) || blocks.find((x) => x.id === id), g_ = geomRef.current;
    const c = b && cardList.find((x) => x.host === b.card), cp = c && g_ && g_.cardPos[c.host];
    let at = null;
    if (b && c && cp) {
      const sz = sizeOf(b), rects = c.members.filter((m) => m.id !== id).map((m) => ({ ...(g_.rel[m.id] || { x: 0, y: 0 }), ...sizeOf(m) }));
      const inside = where && cardAt(where.x + sz.w / 2, where.y + sz.h / 2) === c;
      at = inside ? { x: Math.max(OwlCards.C.pad, Math.round(where.x - cp.x)), y: Math.max(OwlCards.C.head, Math.round(where.y - cp.y)) } : OwlCards.freeSpot(rects, sz.w, sz.h, sideOfBlock(b));
    }
    update((d) => ({ ...d, layout: at ? { ...(d.layout || {}), [id]: at } : d.layout, canvas: { ...(d.canvas || {}), shown: { ...((d.canvas || {}).shown || {}), [id]: true } } }));
    setSel({ kind: "node", id }); setSheet(null);
  };
  const onDrop = (e) => {                    // a block type or a device dragged from the left panel
    let m = null; try { m = JSON.parse(e.dataTransfer.getData("application/x-owl") || "null"); } catch (err) {}
    if (!m || run) return;
    e.preventDefault();
    const r = e.currentTarget.getBoundingClientRect(), at = rf.project({ x: e.clientX - r.left - 100, y: e.clientY - r.top - 20 });
    if (m.block && types[m.block]) addBlock(types[m.block], at); else if (m.device) showDevice(m.device, at);
  };
  const dragFrom = (what) => ({ draggable: !run, onDragStart: (e) => { e.dataTransfer.setData("application/x-owl", JSON.stringify(what)); e.dataTransfer.effectAllowed = "copy"; } });
  // ---- signal names
  const setSignal = (wid, name) => setCanvas((cv) => { const sg = { ...(cv.signals || {}) }; if (name == null) delete sg[wid]; else sg[wid] = name; return { ...cv, signals: sg }; });
  const connectSignal = (n, to) => {
    const [sb, sp] = n.from.split("|"), [tb, tp] = to.split("|");
    if (!isValidConnection({ source: sb, sourceHandle: sp, target: tb, targetHandle: tp })) return say("That signal does not fit this input (audio and video do not mix)", true);
    update((d) => {
      if (d.wires.some((w) => w.from === n.from && w.to === to)) return d;
      const id = newId("w", new Set(d.wires.map((w) => w.id)));
      return { ...d, wires: [...d.wires, { id, from: n.from, to }], canvas: { ...(d.canvas || {}), signals: { ...((d.canvas || {}).signals || {}), [id]: n.name } } };
    });
  };
  // ---- several blocks at once: line up, spread out, copy
  const align = (how) => {
    const ns = selNodes.map(geoOf).filter(Boolean);
    if (ns.length < 2) return;
    const next = {}, X = how === "left" || how === "right" || how === "spread-x";
    const lo = Math.min(...ns.map((n) => (X ? n.x : n.y))), hi = Math.max(...ns.map((n) => (X ? n.x + n.w : n.y + n.h)));
    if (how.startsWith("spread")) {
      const sorted = ns.slice().sort((a, b) => (X ? a.x - b.x : a.y - b.y)), used = ns.reduce((a, n) => a + (X ? n.w : n.h), 0), gap = Math.max(12, (hi - lo - used) / (ns.length - 1));
      let at = lo; for (const n of sorted) { next[n.id] = X ? { x: at, y: n.y } : { x: n.x, y: at }; at += (X ? n.w : n.h) + gap; }
    } else for (const n of ns) next[n.id] = how === "left" ? { x: lo, y: n.y } : how === "right" ? { x: hi - n.w, y: n.y } : how === "top" ? { x: n.x, y: lo } : { x: n.x, y: hi - n.h };
    const st = rfStore.getState().nodeInternals;
    for (const id of Object.keys(next)) { const n = st.get(id), par = n && n.parentNode && st.get(n.parentNode), o = par ? par.positionAbsolute || par.position : null; if (o) next[id] = { x: next[id].x - o.x, y: next[id].y - o.y }; }
    setPositions({}); update((d) => ({ ...d, layout: { ...(d.layout || {}), ...next } }));
  };
  const clip = useRef(null);
  const copySel = (quiet) => {
    const d = designRef.current, ids = new Set(selNodes), bl = (d.blocks || []).filter((b) => ids.has(b.id));
    if (!bl.length) return false;
    clip.current = { blocks: bl, wires: d.wires.filter((w) => ids.has(w.from.split("|")[0]) && ids.has(w.to.split("|")[0])), layout: Object.fromEntries(bl.map((b) => [b.id, (d.layout || {})[b.id] || { x: 0, y: 0 }])), n: 0 };
    if (!quiet) say(`Copied ${bl.length} block${bl.length === 1 ? "" : "s"}: Ctrl+V pastes`);
    return true;
  };
  const pasteClip = () => {
    const c = clip.current, d = designRef.current;
    if (!c || run || !d) return;
    c.n++;
    const taken = new Set(d.blocks.map((b) => b.id)), wt = new Set(d.wires.map((w) => w.id)), map = {}, lay = {};
    const nb = c.blocks.filter((b) => types[b.type]).map((b) => { const id = newId(b.type, taken); taken.add(id); map[b.id] = id; lay[id] = { x: c.layout[b.id].x + 40 * c.n, y: c.layout[b.id].y + 40 * c.n }; return { ...b, id, label: b.label ? `${b.label} copy` : b.label, params: { ...(b.params || {}) } }; });
    const nw = c.wires.filter((w) => map[w.from.split("|")[0]] && map[w.to.split("|")[0]]).map((w) => { const id = newId("w", wt); wt.add(id); const [sb, sp] = w.from.split("|"), [tb, tp] = w.to.split("|"); return { id, from: `${map[sb]}|${sp}`, to: `${map[tb]}|${tp}` }; });
    update((x) => ({ ...x, blocks: [...x.blocks, ...nb], wires: [...x.wires, ...nw], layout: { ...(x.layout || {}), ...lay } }));
    setSelNodes(nb.map((b) => b.id)); setSelEdge(null);
  };
  // ---- find (Ctrl+F)
  const findHits = find && find.q.trim() ? blocks.filter((b) => `${b.label || ""} ${(types[b.type] || {}).label || ""} ${b.type || ""} ${b.id} ${b.host || ""}`.toLowerCase().includes(find.q.trim().toLowerCase())) : [];
  const findGo = (i) => {
    if (!findHits.length) return;
    const b = findHits[((i % findHits.length) + findHits.length) % findHits.length], g = geoOf(b.id);
    if (g) rf.setCenter(g.x + g.w / 2, g.y + g.h / 2, { zoom: Math.max(rf.getZoom(), 0.9), duration: 300 });
    setSel({ kind: "node", id: b.id });
  };
  const keys = useRef(null);
  keys.current = { undo, redo, copySel, pasteClip, mode, find: () => setFind((f) => f || { q: "", i: 0 }) };
  useEffect(() => {
    const on = (e) => {
      const k = keys.current, key = (e.key || "").toLowerCase();
      if (!(e.ctrlKey || e.metaKey) || (k.mode !== "design" && k.mode !== "run")) return;
      if (key === "f") { e.preventDefault(); k.find(); setTimeout(() => { const el = document.querySelector(".findbox input"); if (el) { el.focus(); el.select(); } }, 30); return; }
      const t = e.target;
      if (t && (t.tagName === "INPUT" || t.tagName === "TEXTAREA" || t.tagName === "SELECT" || t.isContentEditable)) return;
      if (key === "z") { e.preventDefault(); if (e.shiftKey) k.redo(); else k.undo(); }
      else if (key === "y") { e.preventDefault(); k.redo(); }
      else if (key === "c") { if (!String(window.getSelection && window.getSelection())) k.copySel(); }
      else if (key === "v") k.pasteClip();
      else if (key === "d") { e.preventDefault(); if (k.copySel(true)) k.pasteClip(); }
    };
    window.addEventListener("keydown", on);
    return () => window.removeEventListener("keydown", on);
  }, []);

  // ---- deploy / rollback
  // ---- deploy / rollback
  const doPlan = async () => {
    setBusy(true);
    try {
      const p = await api("POST", "api/dsp/plan", { design });
      if (!p.ok && p.errors.length && p.errors.every((e) => / no device /.test(e))) {
        // only absent devices (an app whose stream exists while it plays, a satellite that is down): offer to deploy anyway
        const p2 = await api("POST", "api/dsp/plan", { design, allow_missing: true });
        if (p2.ok) { p2.allowMissing = true; p2.absent = p.errors; setPlan(p2); setBusy(false); return; }
      }
      setPlan(p);
    } catch (e) { say(e.message, true); }
    setBusy(false);
  };
  useEffect(() => { if (replan) doPlan(); }, [replan]);
  const doDeploy = async (allowMissing) => {
    setBusy(true); setPlan(null);
    try {
      const r = await api("POST", "api/dsp/deploy", { design, allow_missing: !!allowMissing });
      say(`Deployed in ${r.seconds} s: ${r.links_created} links made, ${r.links_removed} removed, ${r.patch_changes.length} patch changes${r.pending.length ? `, pending: ${r.pending.join(", ")}` : ""}`);
      setDeployedName(design.name);
      const st = await api("GET", "api/dsp/status");
      setDeployed(design); setDeployedAt(st.deployed_at || null); setNotice(null);
      update((d) => ({ ...d, based_on: { name: d.name, deployed_at: st.deployed_at } }));
      setMode("run");
    } catch (e) { say("Deploy failed (rolled back): " + e.message, true); }
    setBusy(false);
  };
  const doRollback = async () => {
    if (!confirm(`Roll back to the previous design${status && status.prev_name ? ` "${status.prev_name}"` : ""}?`)) return;
    setBusy(true);
    try {
      const r = await api("POST", "api/dsp/rollback"); const d = await api("GET", "api/dsp/design"); const st = await api("GET", "api/dsp/status");
      setDeployed(d.design); setDeployedAt(st.deployed_at || null); setNotice(null);
      update(opened({ ...d.design, based_on: { name: d.design.name, deployed_at: st.deployed_at } }, `Rolled back in ${r.seconds} s`)); setPositions({}); setFlowKey((k) => k + 1);
    }
    catch (e) { say("Rollback failed: " + e.message, true); }
    setBusy(false);
  };
  const resetToDeployed = async () => {
    const d = await api("GET", "api/dsp/design");
    update(opened({ ...d.design, based_on: { name: d.design.name, deployed_at: deployedAtRef.current } }, d.deployed ? "Canvas reset to the deployed design" : "Canvas reset to the running state"));
    setPositions({}); setSel(null); setFlowKey((k) => k + 1);
    if (d.deployed) setDeployed(d.design);
    if (notice && notice.kind === "moved") setNotice(null);
  };
  // ---- export / import / history: a design as a file, or one deployed before, opened on the canvas (Deploy… shows the diff)
  const loadOnCanvas = (d, msg) => {
    update(opened({ ...d, based_on: { name: deployed && deployed.name, deployed_at: deployedAtRef.current } }, msg)); setPositions({}); setSel(null); setFlowKey((k) => k + 1);
  };
  const exportDesign = () => {
    const { based_on, ...rest } = designRef.current || design;
    const a = document.createElement("a");
    a.href = URL.createObjectURL(new Blob([JSON.stringify(rest, null, 1)], { type: "application/json" }));
    a.download = `${(rest.name || "design").replace(/[^A-Za-z0-9._-]+/g, "_")}.json`;
    a.click(); setTimeout(() => URL.revokeObjectURL(a.href), 2000);
  };
  const importDesign = (file) => file.text().then((t) => {
    let d; try { d = JSON.parse(t); } catch (e) { return say(`${file.name} is not JSON`, true); }
    if (d && d.design && Array.isArray(d.design.blocks)) d = d.design;          // a history entry or an API answer
    if (!d || !Array.isArray(d.blocks) || !Array.isArray(d.wires)) return say(`${file.name} is not an Owl Designer design (no blocks and wires)`, true);
    if (changes.length && !confirm(`Replace the canvas (${changes.length} undeployed change(s)) with "${d.name || file.name}"?`)) return;
    loadOnCanvas(d, `Opened "${d.name || file.name}" on the canvas: Deploy… shows what it would change`);
  });
  const openFromHistory = async (hid) => {
    const h = await api("GET", `api/dsp/history/${encodeURIComponent(hid)}`);
    if (changes.length && !confirm(`Replace the canvas (${changes.length} undeployed change(s)) with "${h.design.name}" as deployed ${new Date(h.deployed_at * 1000).toLocaleString()}?`)) return;
    loadOnCanvas(h.design, `Opened "${h.design.name}" (deployed ${new Date(h.deployed_at * 1000).toLocaleString()}): Deploy… shows what it would change`);
  };
  const openSetAside = () => {
    let dr = notice && notice.draft; if (!dr) { try { dr = JSON.parse(lsGet("owl.setAside") || "null"); } catch (e) {} }
    if (!dr) return;
    update(opened({ ...dr, based_on: { name: deployed && deployed.name, deployed_at: deployedAtRef.current } }, `Opened the old draft "${dr.name}". Deploying it REPLACES "${deployed && deployed.name}"`, true)); setPositions({}); setSel(null); setFlowKey((k) => k + 1);
    setNotice(null); lsSet("owl.setAside", null);
  };
  const dropSetAside = () => { setNotice(null); lsSet("owl.setAside", null); api("PUT", "api/dsp/draft", { draft: { ...designRef.current, based_on: { name: deployed && deployed.name, deployed_at: deployedAtRef.current } } }).catch(() => {}); };
  // ---- the probe: drop 🎧 on a port, a block or a wire
  const portsFor = (b) => b.kind === "proc" ? portsOf(types[b.type], b.params) : { inputs: b.inputs.filter((p) => p.media !== "video"), outputs: b.outputs.filter((p) => p.media !== "video") };
  const startProbe = (block, port) => { if (block && port) playerRef.current.start(block, port); };
  const probeTarget = (x, y) => {
    const el = document.elementFromPoint(x, y);
    if (!el) return null;
    const nodeEl = el.closest(".react-flow__node");
    if (nodeEl) {
      const bid = nodeEl.getAttribute("data-id"), b = blocks.find((q) => q.id === bid);
      if (!b) return null;
      const portEl = el.closest(".port");
      let pid = portEl && portEl.getAttribute("data-port");
      if (!pid) { const ps = portsFor(b); pid = (ps.outputs.find((q) => q.id !== "monitor") || ps.outputs[0] || ps.inputs[0] || {}).id; }
      return pid ? { block: bid, port: pid } : null;
    }
    const edgeEl = el.closest(".react-flow__edge");
    if (edgeEl) {
      const id = (edgeEl.getAttribute("data-testid") || "").replace(/^rf__edge-/, "");
      const w = (design.wires || []).find((q) => q.id === id);
      if (w) { const [b, p] = w.from.split("|"); return { block: b, port: p }; }
    }
    return null;
  };
  const probeLabel = (t) => {
    if (!t) return null;
    const b = blocks.find((q) => q.id === t.block); if (!b) return t.block + " · " + t.port;
    const ps = portsFor(b), p = [...ps.outputs, ...ps.inputs].find((q) => q.id === t.port);
    return `${b.label || (types[b.type] || {}).label || b.id} · ${p ? p.label : t.port}`;
  };
  // the injector plays INTO an input: an input port, a block (its first input) or a wire (its destination)
  const injectTarget = (x, y) => {
    const el = document.elementFromPoint(x, y);
    if (!el) return null;
    const nodeEl = el.closest(".react-flow__node");
    if (nodeEl) {
      const bid = nodeEl.getAttribute("data-id"), b = blocks.find((q) => q.id === bid);
      if (!b) return null;
      const portEl = el.closest(".port");
      if (portEl) return portEl.classList.contains("in") ? { block: bid, port: portEl.getAttribute("data-port") } : null;
      const ins = portsFor(b).inputs;
      return ins.length ? { block: bid, port: ins[0].id } : null;
    }
    const edgeEl = el.closest(".react-flow__edge");
    if (edgeEl) {
      const id = (edgeEl.getAttribute("data-testid") || "").replace(/^rf__edge-/, "");
      const w = (design.wires || []).find((q) => q.id === id);
      if (w) { const [b, p] = w.to.split("|"); return { block: b, port: p }; }
    }
    return null;
  };
  const probeTargetRef = useRef(null); probeTargetRef.current = probeTarget;
  const injectTargetRef = useRef(null); injectTargetRef.current = injectTarget;
  const probeLabelRef = useRef(null); probeLabelRef.current = probeLabel;
  // pointer drag (mouse, pen and touch alike; HTML5 drag-and-drop has no touch support and no feedback)
  const onProbeDown = (e) => onToolDown(e, "probe");
  const onInjectDown = (e) => onToolDown(e, "inject");
  const onToolDown = (e, tool) => {
    if (e.button != null && e.button !== 0) return;
    e.preventDefault();
    if (tool === "probe") playerRef.current.warm();
    const targetOf = (x, y) => (tool === "probe" ? probeTargetRef : injectTargetRef).current(x, y);
    let hover = null;
    const mark = (t) => {
      if (hover) hover.classList.remove("probe-hover");
      hover = null;
      if (t) { const el = document.querySelector(`.react-flow__node[data-id="${CSS.escape(t.block)}"] .port[data-port="${CSS.escape(t.port)}"]`); if (el) { el.classList.add("probe-hover"); hover = el; } }
    };
    const move = (ev) => { const t = targetOf(ev.clientX, ev.clientY); mark(t); setDragProbe({ x: ev.clientX, y: ev.clientY, target: t, label: probeLabelRef.current(t), tool }); };
    const up = (ev) => {
      window.removeEventListener("pointermove", move); window.removeEventListener("pointerup", up); window.removeEventListener("pointercancel", cancel);
      mark(null); setDragProbe(null);
      const t = targetOf(ev.clientX, ev.clientY);
      if (t && tool === "probe") startProbe(t.block, t.port);
      else if (t) setInject((cur) => (cur && cur.state === "playing") ? (say("The injector is playing: stop it first"), cur)
        : { block: t.block, port: t.port, label: probeLabelRef.current(t), state: "setup", kind: (cur && cur.kind) || "pink",
            level_db: (cur && cur.level_db) ?? -30, freq_hz: (cur && cur.freq_hz) || 1000, duration_s: (cur && cur.duration_s) || 30 });
      else if (Math.hypot(ev.clientX - e.clientX, ev.clientY - e.clientY) < 6) say(tool === "probe" ? "Drag 🎧 onto a port, a block or a wire to hear it here (or select one and press Listen)"
        : "Drag 🔊 onto an input (left side of a block), a block or a wire to play a test signal into it");
    };
    const cancel = () => { window.removeEventListener("pointermove", move); window.removeEventListener("pointerup", up); window.removeEventListener("pointercancel", cancel); mark(null); setDragProbe(null); };
    window.addEventListener("pointermove", move); window.addEventListener("pointerup", up); window.addEventListener("pointercancel", cancel);
    setDragProbe({ x: e.clientX, y: e.clientY, target: null, label: null, tool });
  };
  // "it is the same device": the design's wires, place and name for a missing device move to the present one
  const adoptDevice = (oldId, newId) => {
    update((d) => {
      const sw = (ref) => { const [b_, p_] = String(ref).split("|"); return b_ === oldId ? `${newId}|${p_}` : ref; };
      const ren = (o) => { if (!o || !(oldId in o)) return o; const n = { ...o }; if (!(newId in n)) n[newId] = n[oldId]; delete n[oldId]; return n; };
      const devs = { ...(d.devices || {}) };
      if (devs[oldId]) { devs[newId] = { ...(devs[newId] || {}), ...devs[oldId] }; delete devs[oldId]; }
      return { ...d, wires: (d.wires || []).map((w) => ({ ...w, from: sw(w.from), to: sw(w.to) })), layout: ren(d.layout || {}), devices: devs,
               ...(d.canvas ? { canvas: { ...d.canvas, shown: ren(d.canvas.shown || {}) } } : {}) };
    });
    setPositions({}); setSel({ kind: "node", id: newId });
    say("The design now uses it: Deploy… shows the changed wires");
  };
  const setDevice = (bid, k, v) => update((d) => { const devs = { ...(d.devices || {}) }; const o = { ...(devs[bid] || {}), [k]: v }; if (!o.label) delete o.label; if (!o.hidden) delete o.hidden; if (Object.keys(o).length) devs[bid] = o; else delete devs[bid]; return { ...d, devices: devs }; });

  if (err && !design) return h(EngineDown, { err });
  if (!design || !inv) return h("div", { className: "page" }, "loading…");

  const selBlock = sel && sel.kind === "node" ? blocks.find((b) => b.id === sel.id) : null;
  const cv = design.canvas || {};
  const selAnnot = sel && sel.kind === "node" && isAnnot(sel.id) ? (cv.boxes || []).concat(cv.notes || []).find((a) => a.id === sel.id) : null;
  const signals = cv.signals || {};
  const namedSignals = []; for (const w of design.wires || []) if (w.id in signals && !namedSignals.some((n) => n.from === w.from && n.name === signals[w.id])) namedSignals.push({ from: w.from, name: signals[w.id] });
  const selWire = sel && sel.kind === "edge" ? (design.wires || []).find((w) => w.id === sel.id) : null;
  const changes = deployed ? designDiff(design, deployed) : [];
  const blockName = (id) => { const b = blocks.find((x) => x.id === id); return (b && (b.label || (types[b.type] || {}).label)) || id; };
  const checks = checkDesign(design, { types, inv, nodes: nodesList, geo: mode === "design" || mode === "run" ? placed() : null, name: blockName, remove: removeIds, now: inv.time || Date.now() / 1000 });
  const fixCheck = (it) => { update((d) => it.apply(d)); say(`${it.fix}: done in the draft. Ctrl+Z undoes it.`); if (plan) setReplan((n) => n + 1); };
  // one status chip: what runs, whether the canvas differs from it, and whether values are live
  const liveTitle = live.connected ? "WebSocket to the dsp role: live values" : "no WebSocket: values poll";
  const statusChip = !deployedName ? h("span", { className: "chip warn", title: `Nothing is deployed. ${liveTitle}` }, h("i", { className: `ld${live.connected ? " on" : ""}` }), "nothing deployed")
    : changes.length ? h("span", { className: "chip warn", title: `Running: ${deployedName}\nNot deployed yet:\n${changes.join("\n")}\n${liveTitle}` }, h("i", { className: `ld${live.connected ? " on" : ""}` }), h("span", { className: "ct" }, `${deployedName} · `), `${changes.length} change${changes.length === 1 ? "" : "s"}`)
    : h("span", { className: "chip ok", title: `Running: ${deployedName}. The canvas shows exactly what is running. ${liveTitle}` }, h("i", { className: `ld${live.connected ? " on" : ""}` }), h("span", { className: "ct" }, `${deployedName} · `), "deployed");
  const events = (status && status.events) || [];
  const seenEv = Number(lsGet("owl.eventsSeen") || 0), newEv = events.filter((e) => e.time > seenEv).length;
  const onCanvas = new Set(blocks.map((b) => b.id));
  // the Devices list: click frames it on the canvas (and selects it)
  const focusIds = (ids) => {
    const have = ids.filter((id) => rfStore.getState().nodeInternals.has(id));
    if (!have.length) return;
    rf.fitView({ nodes: have.map((id) => ({ id })), duration: 300, padding: 0.5, maxZoom: 1.1 });
    if (have.length === 1) setSel({ kind: "node", id: have[0] }); else { setSelNodes(have); setSelEdge(null); }
  };
  const removeMachine = async (m) => {
    const n = m.book || { host: m.host, label: m.label };
    const inDesign = m.procs.length ? `\n\nThe design places ${m.procs.length} block(s) on it: they stop working until it is added again.` : "";
    if (!confirm(`Remove ${n.label} from this hub? Its devices leave the canvas and it is unpaired.${inDesign}`)) return;
    try { const r = await api("DELETE", `api/dsp/nodes/${encodeURIComponent(n.host)}`); say(r.warning || `Removed ${n.label}.`, !!r.warning); loadBook(); setTimeout(() => setFlowKey((k) => k + 1), 1500); }
    catch (e) { say(e.message, true); }
  };
  const issues = machineIssues(inv, nodesList);
  const stripH = issues.length ? 30 : 0;
  const strip = issues.length ? h("div", { className: `mstrip ${issues[0].level}` },
    issues.map((m) => h("span", { key: m.host, className: "m" }, h("b", null, m.label),
      m.items.map((it, i) => h("span", { key: i, className: `i ${it.level}`, title: it.title || undefined }, (i ? " · " : " ") + it.text))))) : null;
  const bar = (cls, content) => h("div", { className: `bar ${cls}`, style: stripH ? { top: `calc(var(--toph, 49px) + ${stripH}px)` } : null }, content);
  let noticeBar = null;
  if (notice && notice.kind === "stale") noticeBar = bar("warn", [
    h("span", { key: "t" }, `The canvas shows the running design "${deployedName}". An older draft "${notice.draft.name}"${notice.draft.saved_at ? ` (saved ${ago(notice.draft.saved_at)})` : ""} from before the last deploy was set aside: ${designDiff(notice.draft, deployed).length} differences, and deploying it would replace "${deployedName}".`),
    h("button", { key: "o", className: "btn", onClick: openSetAside }, "Open the old draft"), h("button", { key: "d", className: "btn", onClick: dropSetAside }, "Discard it")]);
  else if (notice && notice.kind === "moved") noticeBar = bar("warn", [
    h("span", { key: "t" }, `The running design changed to "${notice.name}" (a deploy or rollback, maybe in another browser) while you were editing. Your draft is kept; Deploy would replace what runs now.`),
    h("button", { key: "r", className: "btn", onClick: resetToDeployed }, "Show the running design"), h("button", { key: "k", className: "btn", onClick: () => setNotice(null) }, "Keep my draft")]);
  else if (deployed && design.name !== deployed.name) noticeBar = bar("bad", [
    h("span", { key: "t" }, `You are editing "${design.name}", not the running "${deployed.name}". Deploying it replaces the whole room design.`),
    h("button", { key: "r", className: "btn", onClick: resetToDeployed }, `Back to "${deployed.name}"`)]);

  const cm = mode === "design" || mode === "run";
  return h(React.Fragment, null,
    h("div", { className: "top" },
      h("h1", null, h("span", { className: "full" }, "Owl Designer"), h("span", { className: "short" }, "Owl")),
      h("div", { className: "tabs" }, [["design", "Design"], ["run", "Run"], ["panels", "Panels"], ["routing", "Network"]].map(([m, l]) => h("button", { key: m, className: mode === m ? "on" : "", onClick: () => setMode(m) }, l))),
      cm && h("button", { className: "btn sheet-tab", onClick: () => setSheet(sheet === "palette" ? null : "palette") }, "Devices"),
      cm && h("button", { className: `btn pop-btn${pop && pop.name === "block" ? " on" : ""}`, disabled: run, onClick: (e) => openPop("block", e), title: "Add a processing block, a box or a note" }, "＋ Block"),
      cm && h("button", { className: "btn", disabled: run || !hist.current.past.length, onClick: undo, title: "Undo (Ctrl+Z)" }, "↶"),
      cm && h("button", { className: "btn", disabled: run || !hist.current.future.length, onClick: redo, title: "Redo (Ctrl+Shift+Z)" }, "↷"),
      cm && h("button", { className: "btn", onClick: organize, title: "Tidy the canvas: signal flows left to right, wires run straight where they can, the blocks of a box stay together. Changes only where things sit, not the design. Ctrl+Z puts it back." }, "Organize"),
      cm && h("span", { className: `btn probe-tool ${probe && probe.state === "playing" ? "primary" : ""}`, title: "Probe: drag onto any port, block or wire to hear it on this computer",
        onPointerDown: onProbeDown }, "🎧", h("span", { className: "lbl" }, " Probe")),
      cm && h("span", { className: `btn probe-tool ${inject && inject.state === "playing" ? "primary" : ""}`, title: "Inject: drag onto an input, a block or a wire to play a test signal (noise, tone) into it",
        onPointerDown: onInjectDown }, "🔊", h("span", { className: "lbl" }, " Inject")),
      cm && h("button", { className: `btn pop-btn${pop && pop.name === "view" ? " on" : ""}`, onClick: (e) => openPop("view", e) }, "View ▾"),
      cm && h("button", { className: `btn pop-btn${pop && pop.name === "design" ? " on" : ""}`, onClick: (e) => openPop("design", e), title: "Name, network latency, export, import, history, sounds" }, "Design ▾"),
      h("span", { className: "sp" }),
      statusChip,
      err ? h("span", { className: "chip bad", title: err }, err) : (inv.error ? h("span", { className: "chip warn", title: inv.error }, "inventory: " + inv.error) : null),
      h("button", { className: `btn pop-btn bell${pop && pop.name === "events" ? " on" : ""}`, title: "Events", onClick: (e) => { lsSet("owl.eventsSeen", String(events.length ? events[0].time : 0)); openPop("events", e); } },
        "🔔", newEv ? h("span", { className: "cnt" }, newEv > 9 ? "9+" : newEv) : null),
      cm && h("button", { className: "btn", disabled: busy, onClick: () => { if (!changes.length || confirm(`Discard ${changes.length} undeployed change(s) and show the running design?\n\n${changes.join("\n")}`)) resetToDeployed(); }, title: "Discard the draft, show what is running" }, "Reset"),
      cm && h("button", { className: "btn", disabled: busy || !(status && status.has_prev), onClick: doRollback, title: "Go back to the design deployed before this one" }, "Rollback"),
      cm && h("button", { className: `btn ${checks.length ? "warn" : ""}`, onClick: () => setCheckOpen(true),
        title: checks.length ? checks.map((c) => "• " + c.text).join("\n") : "Check design: ids used twice, unwired blocks, panel items without a control, left-over layout, blocks on top of each other, devices gone for 30 days" }, checks.length ? `Check (${checks.length})` : "Check"),
      cm && h("button", { className: "btn primary", disabled: busy, onClick: doPlan }, "Deploy…")),
    strip, noticeBar,
    pop && pop.name === "block" && h(Pop, { anchor: pop.anchor, onClose: closePop, className: "pop-blocks" }, h(BlockPopover, { palette, run, add: (t) => addBlock(t), addBox, addNote: () => addNote(), dragFrom, close: closePop })),
    pop && pop.name === "view" && h(Pop, { anchor: pop.anchor, onClose: closePop }, h(ViewMenu, { view, setView, nHidden: drawer.filter((b) => b.offReason === "hidden").length, hosts: cardList.map((c) => c.host) })),
    pop && pop.name === "design" && h(Pop, { anchor: pop.anchor, onClose: closePop, className: "pop-design" }, h(DesignMenu, { design, update, run, exportDesign, importDesign, openFromHistory, deployedAt: deployedAtRef.current, sounds, loadSounds, say })),
    pop && pop.name === "events" && h(Pop, { anchor: pop.anchor, onClose: closePop, align: "right", className: "pop-events" }, h(EventsList, { events })),
    pop && pop.name === "add" && h(AddDeviceDialog, { preset: pop.preset, onClose: closePop, onAdded: () => { loadBook(); setTimeout(() => setFlowKey((k) => k + 1), 3500); } }),
    h("div", { className: "main", style: noticeBar || stripH ? { top: `calc(var(--toph, 49px) + ${stripH + (noticeBar ? 56 : 0)}px)` } : null },
      cm && h("div", { className: `side${sheet === "palette" ? "" : " hidden"}` },
        h(DevicesPanel, { machines, run, onCanvas, sel, view, setView, transportOn, setDevice, focusIds, showDevice, dragFrom, adopt: adoptDevice,
          onAdd: (preset) => setPop({ name: "add", preset }), onRemove: removeMachine })),
      (mode === "design" || mode === "run") && h("div", { className: `canvas${dragProbe ? " drop-probe" : ""}`, onDragOver: (e) => { if (!run) { e.preventDefault(); e.dataTransfer.dropEffect = "copy"; } }, onDrop },
        selNodes.length > 1 && !run && h("div", { className: "multibar" },
          h("span", null, `${selNodes.length} selected`),
          [["left", "⇤", "Line up the left edges"], ["right", "⇥", "Line up the right edges"], ["top", "⤒", "Line up the tops"], ["bottom", "⤓", "Line up the bottoms"], ["spread-x", "↔", "Spread out evenly, left to right"], ["spread-y", "↕", "Spread out evenly, top to bottom"]]
            .map(([k, icon, title]) => h("button", { key: k, className: "btn", title, onClick: () => align(k) }, icon)),
          h("button", { className: "btn", onClick: addBox, title: "A coloured box around the selection" }, "Box"),
          h("button", { className: "btn", onClick: () => { if (copySel(true)) pasteClip(); }, title: "Duplicate the selected processing blocks and the wires between them (Ctrl+D)" }, "Duplicate")),
        find && h("div", { className: "findbox" },
          h("input", { type: "search", autoFocus: true, placeholder: "Find a block…", value: find.q, onChange: (e) => setFind({ q: e.target.value, i: 0 }),
            onKeyDown: (e) => { if (e.key === "Enter") { findGo(find.i + (e.shiftKey ? -1 : 0)); setFind((f) => ({ ...f, i: f.i + (e.shiftKey ? -1 : 1) })); } else if (e.key === "Escape") setFind(null); } }),
          h("span", null, find.q.trim() ? `${findHits.length} found` : "Enter: next"),
          h("button", { className: "btn", onClick: () => setFind(null) }, "✕")),
        h(Flow, { key: flowKey, nodes, edges, nodeTypes, edgeTypes, connectionLineType: "smoothstep", onNodesChange, onEdgesChange, onConnect, isValidConnection, fitView: true,
                  fitViewOptions: { padding: 0.06, nodes: cardList.length ? cardList.map((c) => ({ id: c.id })) : undefined },
                  onNodeClick: (e, n) => { if (n.type === "card") setSel(null); },
                  minZoom: 0.2, maxZoom: 2, nodesConnectable: !run, elementsSelectable: true, deleteKeyCode: run ? null : ["Backspace", "Delete"],
                  onPaneClick: () => { setSel(null); setSheet(null); }, proOptions: { hideAttribution: true }, connectionRadius: 24 },
          h(Background, { gap: 24, size: 1 }), h(Controls, { showInteractive: false }), h(Guides, { guides }),
          view.minimap ? h(RF.MiniMap, { pannable: true, zoomable: true, nodeClassName: (n) => "mm-" + n.type, maskColor: "rgba(128,128,128,.22)", nodeStrokeWidth: 0 }) : null)),
      (mode === "design" || mode === "run") && (selBlock || selWire || selAnnot || selNodes.length > 1) && h("div", { className: "side right" },
        // (the panel stays while more blocks are added to the selection: a canvas that changes width under the pointer
        // turns the click into a click on the background, which clears the selection)
        selNodes.length > 1 && h("div", { className: "insp" }, h("h3", null, `${selNodes.length} selected`),
          h("p", { className: "help" }, "Drag one to move them all. The bar above the canvas lines them up, spreads them out, puts a box around them or duplicates them. Delete removes the processing blocks among them; Ctrl+C copies them.")),
        selAnnot && h(AnnotInfo, { a: selAnnot, kind: selAnnot.id.startsWith("box:") ? "box" : "note", run, set: (k, v) => setAnnot(selAnnot.id, k, v), remove: () => { update((d) => removeIds(d, [selAnnot.id])); setSel(null); } }),
        selBlock && selBlock.kind === "proc" && h(Inspector, { b: selBlock, t: types[selBlock.type], run, deployed: !!deployedName, voice: status && status.voice, voices: status && status.voices, sounds, say, setParam, setLabel, setHost, hub: inv.hub, sats: Object.values(inv.satellites || {}), liveSet, proc: status && status.procs && status.procs[selBlock.id], sums: fanIn[selBlock.id],
          remove: () => { update((d) => removeIds(d, [selBlock.id])); setSel(null); } }),
        selBlock && !run && h(SignalPick, { inputs: portsFor(selBlock).inputs, named: namedSignals.filter((n) => n.from.split("|")[0] !== selBlock.id), connect: (n, pid) => connectSignal(n, `${selBlock.id}|${pid}`) }),
        selBlock && selBlock.kind === "device" && !selBlock.wired && !run && h("div", { className: "insp" }, h("button", { className: "btn", onClick: () => { update((d) => removeIds(d, [selBlock.id])); setSel(null); }, title: "Back to the Devices list on the left; it stays available" }, "Take off the canvas")),
        selBlock && h(ListenRow, { b: selBlock, ports: portsFor(selBlock), probe, startProbe }),
        selBlock && selBlock.kind === "device" && h(DeviceInfo, { b: selBlock, hub: inv.hub, run, setDevice, adopt: adoptDevice, override: (design.devices || {})[selBlock.id] || {}, sums: fanIn[selBlock.id] }),
        selWire && h("div", { className: "insp" }, h("button", { className: "btn", style: { marginBottom: 6 }, onClick: () => { const [b_, p_] = selWire.from.split("|"); startProbe(b_, p_); } }, "🎧 Listen to this wire")),
        selWire && h(SignalRow, { name: selWire.id in signals ? signals[selWire.id] : null, run, set: (v) => setSignal(selWire.id, v),
          defName: (() => { const [bid, pid] = selWire.from.split("|"), b = blocks.find((x) => x.id === bid), ps = b ? portsFor(b).outputs : [], p = ps.find((x) => x.id === pid); return b ? (b.label || (types[b.type] || {}).label || bid) + (ps.length > 1 && p ? ` · ${p.label}` : "") : bid; })() }),
        selWire && h(WireInfo, { w: selWire, blocks, st: status && status.wires && status.wires[selWire.id], plan, run, others: (((fanIn[selWire.to.split("|")[0]] || {})[selWire.to.split("|")[1]]) || 1) - 1,
          setMove: (v) => update((d) => ({ ...d, wires: d.wires.map((w) => (w.id === selWire.id ? (v ? { ...w, move: true } : (({ move, ...rest }) => rest)(w)) : w)) })),
          designLatency: design.latency_ms,
          setLatency: (v) => update((d) => ({ ...d, wires: d.wires.map((w) => (w.id === selWire.id ? (v === "" ? (({ latency_ms, ...rest }) => rest)(w) : { ...w, latency_ms: Number(v) }) : w)) })),
          remove: () => { update((d) => removeIds({ ...d, wires: d.wires.filter((w) => w.id !== selWire.id) }, [])); setSel(null); } }),
        sel && sel.kind === "edge" && !selWire && h("div", { className: "insp" }, h("h3", null, "Existing link"), h("p", { className: "help" }, "Made by WirePlumber or an app, not by a design. The designer never removes it."))),
      mode === "panels" && h(Panels, { design, update, deployed: !!deployedName, live, say }),
      mode === "routing" && h("div", { className: "page", style: { padding: 0 } }, h("iframe", { src: "routing", title: "Routing" })),
      probe && h(ProbePanel, { probe, player: playerRef.current, onStop: () => playerRef.current.stop() }),
      inject && h(InjectPanel, { inject, setInject, raised: !!probe, say })),
    plan && h(PlanModal, { plan, designChanges: changes, onClose: () => setPlan(null), onApply: () => doDeploy(plan.allowMissing), busy, checks, onFix: fixCheck, run }),
    checkOpen && h("div", { className: "modal-bg", onClick: () => setCheckOpen(false) }, h("div", { className: "modal", onClick: (e) => e.stopPropagation() },
      h("h2", null, checks.length ? `Check design: ${checks.length} thing${checks.length === 1 ? "" : "s"} to fix` : "Check design"),
      h(CheckList, { items: checks, onFix: fixCheck, run }),
      h("div", { className: "acts" }, h("button", { className: "btn", onClick: () => setCheckOpen(false) }, "Close")))),
    toasts.length > 0 && h("div", { className: "toasts" }, toasts.map((t) => h("div", { key: t.id, className: `toast ${t.err ? "err" : ""}` }, t.msg))),
    dragProbe && h("div", { className: `probe-ghost ${dragProbe.target ? "" : "none"}`, style: { left: dragProbe.x, top: dragProbe.y } },
      dragProbe.tool === "inject" ? "🔊 " + (dragProbe.label || "drop on an input") : "🎧 " + (dragProbe.label || "drop on a port")));
}

// the engine (dsp role) does not answer: say what to fix, for the hub install and for the Home Assistant add-on (F1)
function EngineDown({ err }) {
  const [info, setInfo] = useState(null);
  useEffect(() => { api("GET", "api/info").then(setInfo).catch(() => {}); }, []);
  const addon = info && info.addon;
  return h("div", { className: "page", style: { maxWidth: 640 } }, h("h2", null, "Owl Designer"), h("p", { className: "chip bad", style: { whiteSpace: "normal" } }, err),
    addon ? [
      h("p", { key: "a" }, "This is the Home Assistant add-on: the designer runs here, the audio engine runs on another machine (the hub install of owl-node). It cannot reach the engine at ", h("code", null, info.dsp_api || "(not set)"), "."),
      h("p", { key: "b" }, "In Home Assistant: Settings → Add-ons → Owl Designer → Configuration, set ", h("b", null, "engine_url"), " to ", h("code", null, "http://<engine IP>:8362"), " and restart the add-on. The engine machine needs owl-node installed with ", h("code", null, "install.sh --hub"), ".")]
    : h("p", null, "The dsp role is not answering", info && info.dsp_api ? [" at ", h("code", { key: "c" }, info.dsp_api)] : null, ". On the hub: ", h("code", null, "docker compose ... --profile hub ps"), "."));
}

// ------------------------------------------------------------------ the toolbar's menus
// A menu opens under its button and closes on Escape or a press anywhere else (a press, not a backdrop: a backdrop would
// swallow a block dragged from the menu onto the canvas).
function Pop({ anchor, onClose, className, align, children }) {
  const ref = useRef(null);
  useEffect(() => {
    const down = (e) => { if (ref.current && !ref.current.contains(e.target) && !(e.target.closest && e.target.closest(".pop-btn"))) onClose(); };
    const key = (e) => { if (e.key === "Escape") onClose(); };
    window.addEventListener("pointerdown", down, true); window.addEventListener("keydown", key);
    return () => { window.removeEventListener("pointerdown", down, true); window.removeEventListener("keydown", key); };
  }, [onClose]);
  const r = anchor && anchor.isConnected ? anchor.getBoundingClientRect() : { left: 8, right: window.innerWidth - 8, bottom: 48 };
  const style = align === "right" ? { right: Math.max(8, window.innerWidth - r.right), top: r.bottom + 6 } : { left: Math.max(8, Math.min(r.left, window.innerWidth - 360)), top: r.bottom + 6 };
  return h("div", { ref, className: `pop ${className || ""}`, style }, children);
}

// ＋ Block: the block types by group, searchable; click adds one in the middle of the view, drag puts it where it drops
function BlockPopover({ palette, run, add, addBox, addNote, dragFrom, close }) {
  const [q, setQ] = useState("");
  const [dragging, setDragging] = useState(false);
  const words = q.trim().toLowerCase().split(/\s+/).filter(Boolean);
  const list = palette.filter((t) => words.every((w) => `${t.label} ${t.type} ${t.group || ""} ${t.description || ""}`.toLowerCase().includes(w)));
  const groups = {}; for (const t of list) (groups[t.group || "Other"] = groups[t.group || "Other"] || []).push(t);
  return h("div", { className: dragging ? "dragging" : "" },
    h("input", { type: "search", autoFocus: true, placeholder: "Find a block: gain, ducker, AEC, voice…", value: q, onChange: (e) => setQ(e.target.value),
      onKeyDown: (e) => { if (e.key === "Enter" && list.length && !run) { add(list[0]); close(); } } }),
    h("div", { className: "pop-list" }, Object.entries(groups).map(([g, ts]) => h(React.Fragment, { key: g },
      h("div", { className: "pop-group" }, g),
      ts.map((t) => h("button", { key: t.type, className: "pop-item", disabled: run, title: t.description, onClick: () => { add(t); close(); },
        ...dragFrom({ block: t.type }), onDragStart: (e) => { dragFrom({ block: t.type }).onDragStart(e); setDragging(true); }, onDragEnd: () => close() },
        h("b", null, t.label), h("small", null, t.description))))),
      !list.length ? h("div", { className: "help", style: { padding: 8 } }, "No block matches.") : null),
    h("div", { className: "pop-foot" },
      h("button", { className: "btn", disabled: run, onClick: () => { addBox(); close(); }, title: "A coloured box behind a group of blocks (around the selected ones, if any)" }, "＋ Box"),
      h("button", { className: "btn", disabled: run, onClick: () => { addNote(); close(); }, title: "A note on the canvas" }, "＋ Note"),
      h("span", { className: "help" }, "Click adds it in view; or drag it onto the canvas.")));
}

function ViewMenu({ view, setView, nHidden, hosts }) {
  return h("div", { className: "viewopts" },
    h("label", null, "Wire colours ", h("select", { value: view.color, onChange: (e) => setView("color", e.target.value) }, h("option", { value: "source" }, "by source"), h("option", { value: "host" }, "by machine"), h("option", { value: "none" }, "plain"))),
    h("label", null, h("input", { type: "checkbox", checked: view.trace, onChange: (e) => setView("trace", e.target.checked) }), "Trace the signal path of what is selected"),
    h("label", null, h("input", { type: "checkbox", checked: view.snap, onChange: (e) => setView("snap", e.target.checked) }), "Snap blocks into line while dragging"),
    h("label", null, h("input", { type: "checkbox", checked: view.minimap, onChange: (e) => setView("minimap", e.target.checked) }), "Minimap"),
    h("label", { title: "NMOS nodes and the AES67 senders and receivers that carry wires between machines. The compiler manages them; show them to wire one by hand." },
      h("input", { type: "checkbox", checked: !!view.transport, onChange: (e) => setView("transport", e.target.checked) }), "Show network transport (all machines)"),
    h("label", null, h("input", { type: "checkbox", checked: !!view.hidden, onChange: (e) => setView("hidden", e.target.checked) }), `Show hidden devices${nHidden ? ` (${nHidden})` : ""}`),
    h("div", { className: "row", style: { display: "flex", gap: 6, margin: "6px 0" } },
      h("button", { className: "btn", title: "Every machine's card shows only its inputs and outputs: the whole house on one screen", onClick: () => setView("folded", Object.fromEntries((hosts || []).map((x) => [x, true]))) }, "Fold all machines"),
      h("button", { className: "btn", onClick: () => setView("folded", {}) }, "Unfold all")),
    h("p", { className: "help" }, "Shift+drag selects several blocks; Ctrl+C / Ctrl+V / Ctrl+D copy them; Ctrl+F finds a block; Ctrl+Z undoes."));
}

function DesignMenu({ design, update, run, exportDesign, importDesign, openFromHistory, deployedAt, sounds, loadSounds, say }) {
  return h("div", { className: "insp" },
    h("label", null, "Design name"),
    h("input", { type: "text", value: design.name || "", disabled: run, onChange: (e) => update((d) => ({ ...d, name: e.target.value })) }),
    h("label", null, "Network latency (ms)"),
    h("input", { type: "number", min: 1, max: 500, step: 1, value: design.latency_ms ?? "", placeholder: "each node's default (6)", disabled: run,
      onChange: (e) => { const v = e.target.value; update((d) => { const { latency_ms, ...rest } = d; return v === "" ? rest : { ...rest, latency_ms: Number(v) }; }); } }),
    h("p", { className: "help" }, "How long receivers buffer streams between machines. One value for every room keeps them in step; raise it if a busy network makes audio drop out. A wire can set its own."),
    h("div", { className: "row", style: { marginTop: 6 } },
      h("button", { className: "btn", onClick: exportDesign, title: "Download the canvas as a JSON file" }, "Export"),
      h("label", { className: "btn", style: { cursor: run ? "default" : "pointer", opacity: run ? 0.5 : 1, margin: 0, color: "var(--ink)", fontSize: 14 }, title: "Open a design file on the canvas" }, "Import…",
        h("input", { type: "file", accept: ".json,application/json", disabled: run, style: { display: "none" }, onChange: (e) => { const f = e.target.files[0]; e.target.value = ""; if (f) importDesign(f); } }))),
    h(HistoryPanel, { onOpen: openFromHistory, disabled: run, deployedAt }),
    h(SoundsPanel, { sounds, reload: loadSounds, say }));
}

function EventsList({ events }) {
  return h("div", { className: "events" }, h("h3", null, "Events"),
    events.length ? events.map((e, i) => h("div", { key: i }, h("time", null, new Date(e.time * 1000).toLocaleString([], { month: "short", day: "numeric", hour: "2-digit", minute: "2-digit", second: "2-digit" })), " ", e.msg))
      : h("p", { className: "help" }, "Nothing has happened since the engine started."));
}

// ------------------------------------------------------------------ E1: a machine added by address, with its pairing code
function AddDeviceDialog({ preset, onClose, onAdded }) {
  const [addr, setAddr] = useState((preset && preset.address) || "");
  const [code, setCode] = useState("");
  const [busy, setBusy] = useState(false);
  const [msg, setMsg] = useState(null);
  const add = async () => {
    if (!addr.trim()) return;
    setBusy(true); setMsg(null);
    try {
      const r = await api("POST", "api/dsp/nodes", { address: addr.trim(), code: code.trim() || undefined });
      setMsg({ ok: true, text: `Added ${r.label || r.host} (owl-node ${r.version || "?"}).` + (r.paired ? " Paired: it registers with this hub." : r.pair_error ? ` Not paired: ${r.pair_error}` : "") + " Its inputs and outputs appear in a few seconds." });
      setAddr(""); setCode(""); onAdded && onAdded(r);
    } catch (e) { setMsg({ ok: false, text: e.message }); }
    setBusy(false);
  };
  const key = (e) => { if (e.key === "Enter") add(); };
  return h("div", { className: "modal-bg", onClick: onClose }, h("div", { className: "modal", style: { width: "min(460px, 100%)" }, onClick: (e) => e.stopPropagation() },
    h("h2", null, "Add a device"),
    h("p", { className: "help" }, "A machine running owl-node with the dsp role: a satellite speaker, a room's microphone, a video receiver. Its inputs and outputs join the Devices list."),
    h("label", null, "Address"),
    h("input", { type: "text", autoFocus: true, value: addr, placeholder: "IP or IP:port, e.g. 192.0.2.20 (port 8362 by default)", onChange: (e) => setAddr(e.target.value), onKeyDown: key, disabled: busy }),
    h("label", null, "Pairing code"),
    h("input", { type: "text", value: code, placeholder: "e.g. K7QF-2M9X: install.sh printed it on that machine", autoComplete: "off", spellCheck: false, onChange: (e) => setCode(e.target.value.toUpperCase()), onKeyDown: key, disabled: busy }),
    h("p", { className: "help" }, "install.sh --pairing-code shows the code again on the machine."),
    msg ? h("p", { className: `chip ${msg.ok ? "ok" : "bad"}`, style: { whiteSpace: "normal", display: "block", padding: 8 } }, msg.text) : null,
    h("div", { className: "acts" }, h("button", { className: "btn", onClick: onClose }, msg && msg.ok ? "Done" : "Cancel"),
      h("button", { className: "btn primary", onClick: add, disabled: busy || !addr.trim() }, busy ? "Adding…" : "Add"))));
}

// ------------------------------------------------------------------ the Devices list (left panel)
// One entry per machine (devices.js machines): its status, its inputs and outputs (rename and hide inline; what is not on
// the canvas is dimmed and can be added), the blocks that run there, and its network transport when shown.
const ICON = { "app-out": "♪", source: "🎙", sink: "🔈", duplex: "⇄", "app-in": "⏺", gone: "?", video: "▣" };
function DevRow({ e, run, onCanvas, selected, setDevice, focusIds, showDevice, dragFrom, adopt }) {
  const b = e.block, [edit, setEdit] = useState(false);
  const video = e.media === "video", here = onCanvas.has(b.id);
  const missing = b.class === "gone" || b.live === false;
  const app = b.class === "app-out" || b.class === "app-in" || (b.class === "gone" && !/^(alsa|bluez)_/.test(String(b.id).split(":").pop()));
  const stop = (fn) => (ev) => { ev.stopPropagation(); fn(); };
  const commit = (v) => { setEdit(false); if (v !== b.label) setDevice(b.id, "label", v.trim()); };
  return h("div", { className: `dv${here ? "" : " off"}${missing ? " missing" : ""}${selected ? " sel" : ""}`, title: [b.sysLabel && b.sysLabel !== e.label ? `System name: ${b.sysLabel}` : null, b.sub].filter(Boolean).join("\n"),
      onClick: () => (here ? focusIds([b.id]) : null), ...(here || run ? {} : dragFrom({ device: b.id })) },
    h("span", { className: "ic" }, video ? ICON.video : ICON[b.class] || "•"),
    edit ? h("input", { autoFocus: true, defaultValue: b.label, onClick: (ev) => ev.stopPropagation(), onBlur: (ev) => commit(ev.target.value), onKeyDown: (ev) => { if (ev.key === "Enter") ev.target.blur(); if (ev.key === "Escape") setEdit(false); } })
      : h("span", { className: "nm" }, e.label),
    missing ? h("span", { className: "tag", title: b.sub || (app ? "An app's stream exists only while it plays" : "Not plugged in, or its machine is down") }, b.absent || (app ? "idle" : "missing")) : null,
    b.lookalike || b.wasLike ? h("button", { className: "tag like", title: (b.lookalike ? `${b.lookalike.label} looks like it` : `Looks like ${b.wasLike.label}, which was here before`) + ": click to use it for the design", onClick: stop(() => (b.lookalike ? adopt(b.id, b.lookalike.id) : adopt(b.wasLike.id, b.id))), disabled: run }, b.lookalike ? "new name?" : `= ${b.wasLike.label}?`) : null,
    !run && !video && b.source === "pipewire" && b.class !== "gone" ? h("button", { className: "ib", title: "Rename (saved with the design)", onClick: stop(() => setEdit(true)) }, "✎") : null,
    !run && !video && b.source === "pipewire" && !b.wired && b.class !== "gone" ? h("button", { className: `ib${b.hidden ? " on" : ""}`, title: b.hidden ? "Hidden: click to show it again" : "Hide it (e.g. a USB mic's headphone jack)", onClick: stop(() => setDevice(b.id, "hidden", !b.hidden)) }, b.hidden ? "◌" : "◉") : null,
    !here && !run ? h("button", { className: "ib add", title: "Add to the canvas", onClick: stop(() => showDevice(b.id)) }, "＋") : null);
}

function MachineItem({ m, run, onCanvas, sel, view, setView, transportOn, setDevice, focusIds, showDevice, dragFrom, adopt, onAdd, onRemove }) {
  const [menu, setMenu] = useState(false);
  const open = !(view.collapsed || {})[m.host];
  const toggle = () => setView("collapsed", { ...(view.collapsed || {}), [m.host]: open });
  const tOn = transportOn(m.host);
  const visible = (e) => !e.block.hidden || view.hidden || e.block.wired;
  const ins = m.inputs.filter(visible), outs = m.outputs.filter(visible);
  const nHidden = m.inputs.concat(m.outputs).length - ins.length - outs.length;
  const row = (e) => h(DevRow, { key: e.key, e, run, onCanvas, selected: !!(sel && sel.kind === "node" && sel.id === e.block.id), setDevice, focusIds, showDevice, dragFrom, adopt });
  const notAdded = m.book && !m.book.added;
  return h("div", { className: `mach lv-${m.status.level}` },
    h("div", { className: "mh", onClick: toggle },
      h("span", { className: "caret" }, open ? "▾" : "▸"),
      h("span", { className: `dot ${m.status.level}` }),
      h("b", { title: m.host }, m.label),
      m.isHub ? h("span", { className: "hubtag" }, "hub") : null,
      m.kind === "node" ? h("button", { className: "ib", title: "More", onClick: (e) => { e.stopPropagation(); setMenu(!menu); } }, "⋯") : null),
    h("div", { className: "ms" }, m.area ? h("span", { className: "area" }, m.area) : null,
      m.status.chips.map((c, i) => h("span", { key: i, className: `st ${c.level}`, title: c.title || "" }, c.text))),
    menu && h("div", { className: "mmenu" },
      notAdded ? h("button", { onClick: () => { setMenu(false); onAdd({ address: (m.book.url || "").replace(/^https?:\/\//, "") }); } }, "Add with its pairing code…") : null,
      h("button", { onClick: () => { setMenu(false); setView("transportHosts", { ...(view.transportHosts || {}), [m.host]: !tOn }); } }, tOn ? "Hide network transport" : "Show network transport"),
      m.book && m.book.url ? h("div", { className: "help", style: { padding: "2px 8px" } }, m.book.url.replace(/^https?:\/\//, "")) : null,
      h("button", { className: "danger", onClick: () => { setMenu(false); onRemove(m); } }, notAdded ? "Ignore it" : "Remove from this hub")),
    open && h("div", { className: "mb" },
      notAdded ? h("div", { className: "help" }, "Found in the registry. ", h("a", { href: "#", onClick: (e) => { e.preventDefault(); onAdd({ address: (m.book.url || "").replace(/^https?:\/\//, "") }); } }, "Add it with its pairing code"), " to use it.") : null,
      h("div", { className: "sec" }, "Inputs"), ins.length ? ins.map(row) : h("div", { className: "none" }, "none"),
      h("div", { className: "sec" }, "Outputs"), outs.length ? outs.map(row) : h("div", { className: "none" }, "none"),
      m.procs.length ? h("div", { className: "procs", onClick: () => focusIds(m.procs.map((b) => b.id)), title: m.procs.map((b) => b.label || b.id).join(", ") },
        `${m.procs.length} block${m.procs.length === 1 ? "" : "s"} run${m.procs.length === 1 ? "s" : ""} here`) : null,
      tOn && m.transport.length ? [h("div", { key: "t", className: "sec" }, "Network transport"), ...m.transport.map((b) => row({ key: "t:" + b.id, block: b, label: b.label, media: "audio" }))] : null,
      nHidden ? h("div", { className: "none" }, `${nHidden} hidden (View ▾ shows them)`) : null));
}

function DevicesPanel(props) {
  const { machines, run, onAdd } = props;
  return h("div", { className: "devices" },
    h("div", { className: "dh" }, h("h3", null, "Devices"), h("button", { className: "btn", disabled: run, onClick: () => onAdd(null), title: "Add a machine running owl-node, with its pairing code" }, "＋ Add a device…")),
    machines.map((m) => h(MachineItem, { key: m.host, m, ...props })),
    h("p", { className: "help" }, "Click a device to find it on the canvas; drag one in, or ＋, to put it there. Wires between machines travel as AES67 streams by themselves."));
}

function ListenRow({ b, ports, probe, startProbe }) {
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

const HUB_ONLY_ENGINES = new Set(["voice", "rtsp", "stream"]);      // block engines that cannot run on a satellite
const HUB_ONLY = { has: (engine, t) => HUB_ONLY_ENGINES.has(engine) || !!(t && t.hub_only) };

function TextParam({ value, secret, onChange }) {
  const [show, setShow] = useState(false);
  return h("div", null,
    h("input", { type: secret && !show ? "password" : "text", value, autoComplete: "off", spellCheck: false, onChange: (e) => onChange(e.target.value.trim()) }),
    secret ? h("label", { className: "row", style: { margin: "4px 0 0", fontSize: 11 } }, h("input", { type: "checkbox", checked: show, onChange: (e) => setShow(e.target.checked) }), "show (it holds the camera's password or token)") : null);
}

// the camera's video through the hub's MediaMTX (WHEP, relayed by the controller like the Routing page's previews)
function RtspPreview({ b, deployed }) {
  const [state, setState] = useState(null);
  const vref = useRef(null), pcRef = useRef(null);
  const stop = () => { if (pcRef.current) pcRef.current.close(); pcRef.current = null; setState(null); };
  useEffect(() => stop, [b.id]);
  const start = async () => {
    stop(); setState("connecting…");
    const pc = pcRef.current = new RTCPeerConnection();
    pc.addTransceiver("video", { direction: "recvonly" }); pc.addTransceiver("audio", { direction: "recvonly" });
    pc.ontrack = (e) => { if (vref.current && e.track.kind === "video") vref.current.srcObject = e.streams[0] || new MediaStream([e.track]); };
    pc.onconnectionstatechange = () => setState(pc.connectionState === "connected" ? "live (WebRTC from the hub)" : pc.connectionState);
    try {
      await pc.setLocalDescription(await pc.createOffer());
      await new Promise((r) => { if (pc.iceGatheringState === "complete") return r(); pc.addEventListener("icegatheringstatechange", () => pc.iceGatheringState === "complete" && r()); setTimeout(r, 1500); });
      const res = await fetch(`api/whep/owl-cam-${b.id}`, { method: "POST", headers: { "Content-Type": "application/sdp" }, body: pc.localDescription.sdp });
      if (!res.ok) throw new Error(res.status === 404 ? "the hub is not pulling this camera (deploy first; video on?)"
        : res.status === 400 ? "this browser cannot receive the camera's codec over WebRTC (H.265 cameras: most browsers need H.264 here). The camera still plays on video receivers; for a preview, use the camera's lower-resolution H.264 stream if it has one"
        : `WHEP HTTP ${res.status}`);
      await pc.setRemoteDescription({ type: "answer", sdp: await res.text() });
    } catch (e) { setState("preview failed: " + e.message); }
  };
  const p_ = b.params || {};
  if (p_.video === false || !p_.url) return null;
  return h("div", { className: "kv", style: { marginTop: 10 } }, h("h3", null, "Video"),
    state ? h("video", { ref: vref, autoPlay: true, muted: true, playsInline: true, controls: false, style: { width: "100%", borderRadius: 6, background: "#000", aspectRatio: "16/9" } }) : null,
    h("div", { className: "row", style: { marginTop: 6 } },
      state ? h("button", { className: "btn", onClick: stop }, "Stop preview") : h("button", { className: "btn", disabled: !deployed, onClick: start }, "▶ Preview"),
      h("span", { className: "help" }, state || (deployed ? "" : "deploy to preview"))),
    h("p", { className: "help" }, "Wire the video output to a node's video receiver to show the camera there. A browser shows H.265 cameras only where it can decode H.265."));
}

// 0.14: one Wyoming satellite per Voice assistant block; status.voices lists them (block = the design block each is bound to)
function voiceOf(voice, voices, bid) {
  const vs = voices || (voice ? [voice] : []);
  return vs.find((x) => x.block === bid) || null;
}

function VoiceInfo({ b, voice: primary, voices }) {
  const [note, setNote] = useState(null);
  if (!primary) return h("p", { className: "help" }, "The voice satellite is not running in the dsp role (OWL_VOICE off?).");
  const bound = voiceOf(primary, voices, b.id);
  const v = bound || primary;
  const mine = !!bound;
  const port = (b.params && b.params.port) || 10700;
  const forget = async () => {
    if (!confirm(`Forget Home Assistant's address ${v.ha_ip}? The next Home Assistant that connects is trusted instead.`)) return;
    try { await api("POST", "api/dsp/voice/forget", { block: b.id }); setNote("Forgotten: the next Home Assistant to connect is pinned."); }
    catch (e) { setNote(e.message); }
  };
  return h("div", { className: "kv", style: { marginTop: 10 } },
    h("h3", null, "Voice assistant now"),
    mine ? null : h("p", { className: "chip warn", style: { whiteSpace: "normal" } }, v.wired_by === "guess" ? "The running design has no Voice assistant block, so the assistant guesses its mic. Deploy this design to make these wires the real ones." : `Deploy to start this assistant (Wyoming on port ${port}) with these wires.`),
    mine ? h("div", null, h("b", null, "Wyoming: "), `port ${v.port}${v.satellite ? ` · in HA as “${v.name}”` : ""}`) : null,
    h("div", null, h("b", null, "Hears: "), v.mic_node || "nothing (wire a source into listen)"), h("div", null, h("b", null, "Replies into: "), v.reply_node || "the default speaker"),
    h("div", null, h("b", null, "Home Assistant: "), v.ha, v.ha_peer ? ` (${v.ha_peer})` : ""),
    v.ha_ip ? h("div", null, h("b", null, "Answers only: "), [v.ha_ip, ...(v.ha_allow || [])].join(", "),
      v.ha !== "connected" ? h("button", { className: "btn", style: { marginLeft: 8, padding: "1px 8px", fontSize: 12 }, title: "Home Assistant moved to another address", onClick: forget }, "Forget") : null) : null,
    note ? h("div", { className: "help" }, note) : null,
    h("div", null, h("b", null, "Wake word: "), v.wake ? `on (“${v.wake_word || "chosen in HA"}”, ${v.wake_detections || 0} detections)` : "off (push-to-talk only)"),
    v.last_text ? h("div", null, h("b", null, "Last heard: "), v.last_text) : null,
    v.last_error ? h("div", { style: { color: "var(--bad)" } }, h("b", null, "Last error: "), v.last_error) : null,
    h("p", { className: "help" }, "The wake word and the pipeline are chosen in Home Assistant (Settings → Voice assistants). Push to talk and the wake-word switch are on the Panels page and in HA. Another room's assistant: a second Voice assistant block with its own Wyoming port (add it in HA by the hub's address and that port)."));
}

function Inspector({ b, t, run, deployed, setParam, setLabel, setHost, hub, sats, liveSet, remove, proc, voice, voices, sounds, say, sums }) {
  const trigger = (action) => api("POST", "api/dsp/controls/set", { key: `${b.id}.${action}` }).catch((e) => say && say(e.message, true));
  return h("div", { className: "insp" },
    h("h3", null, b.label || t.label),
    h("p", { className: "help" }, h("b", null, t.label), " · ", t.description),
    h("label", null, "Label"), h("input", { type: "text", value: b.label || "", onChange: (e) => setLabel(b.id, e.target.value) }),
    !HUB_ONLY.has(t.engine, t) && h("label", null, "Runs on"), !HUB_ONLY.has(t.engine, t) && h("select", { value: b.host || hub || "", disabled: run, onChange: (e) => setHost(b.id, e.target.value) },
      h("option", { value: hub || "" }, `${hub || "hub"} (hub)`),
      (sats || []).filter((s_) => s_.host !== hub).map((s_) => h("option", { key: s_.host, value: s_.host }, `${s_.host} (satellite${s_.ok ? "" : ", unreachable"})`)),
      b.host && b.host !== hub && !(sats || []).some((s_) => s_.host === b.host) ? h("option", { value: b.host }, `${b.host} (no dsp role seen)`) : null),
    !HUB_ONLY.has(t.engine, t) && h("p", { className: "help" }, "Its card on the canvas is the machine it runs on: drag it into another machine's card, or pick one here. The hub compiles the block and pushes it to that machine's dsp role; wires between machines get AES67 transport automatically."),
    HUB_ONLY.has(t.engine, t) && h("p", { className: "help" }, "Runs on the hub: it stays in the hub's card."),
    h(SumNote, { ports: portsOf(t, b.params).inputs, sums }),
    Object.entries(t.params || {}).map(([k, s]) => {
      const v = (b.params || {})[k] ?? s.default;
      const set = (nv) => (s.live && deployed && run ? liveSet(b.id, k, nv) : setParam(b.id, k, nv));
      let ctl;
      if (s.type === "text") ctl = [h("label", { key: "l" }, s.label || k), h(TextParam, { key: "t", value: v || "", secret: !!s.secret, onChange: set })];
      else if (s.type === "sound") ctl = [h("label", { key: "l" }, s.label || k, s.live ? " " : null, s.live ? h("span", { className: "badge b-ok" }, "live") : null),
        h("select", { key: "s", value: v || "", onChange: (e) => set(e.target.value) }, h("option", { value: "" }, (sounds || []).length ? "— choose a sound —" : "— the library is empty —"),
          (sounds || []).map((x) => h("option", { key: x.name, value: x.name }, x.name)), v && !(sounds || []).some((x) => x.name === v) ? h("option", { value: v }, `${v} (not in the library)`) : null)];
      else if (s.type === "bool") ctl = h("label", { className: "row", style: { margin: 0 } }, h("input", { type: "checkbox", checked: !!v, onChange: (e) => set(e.target.checked) }), s.label || k, s.live ? h("span", { className: "badge b-ok" }, "live") : null);
      else if (s.type === "select") ctl = [h("label", { key: "l" }, s.label || k, s.live ? " " : null, s.live ? h("span", { className: "badge b-ok" }, "live") : null), h("select", { key: "s", value: String(v), onChange: (e) => set(e.target.value) }, (s.options || []).map((o) => h("option", { key: o, value: String(o) }, String(o))))];
      else ctl = [h("label", { key: "l" }, s.label || k, s.live ? " " : null, s.live ? h("span", { className: "badge b-ok" }, "live") : null),
        h("div", { key: "r", className: "row" },
          s.min != null && s.max != null ? h("input", { type: "range", min: s.min, max: s.max, step: s.step || 1, value: v, onChange: (e) => set(Number(e.target.value)) }) : null,
          h("input", { type: "number", min: s.min, max: s.max, step: s.step || 1, value: v, onChange: (e) => set(Number(e.target.value)) }))];
      return h("div", { key: k }, ctl, s.help ? h("div", { className: "help" }, s.help) : null);
    }),
    (t.triggers || []).length ? h("div", { className: "row", style: { display: "flex", gap: 6, marginTop: 8 } },
      t.triggers.map((tr) => h("button", { key: tr.id, className: `btn ${tr.id === "play" ? "primary" : ""}`, disabled: !deployed, onClick: () => trigger(tr.id),
        title: deployed ? `${b.id}.${tr.id}` : "Deploy first" }, tr.id === "play" ? `▶ ${tr.label}` : tr.id === "stop" ? `■ ${tr.label}` : tr.label))) : null,
    (t.triggers || []).length ? h("p", { className: "help" }, `Also Panels buttons, Home Assistant buttons and the API: ${t.triggers.map((tr) => `${b.id}.${tr.id}`).join(", ")}.`) : null,
    t.engine === "voice" && h(VoiceInfo, { b, voice, voices }),
    t.engine === "rtsp" && h(RtspPreview, { b, deployed }),
    // ids, stable control keys and PipeWire node names: what the API, Home Assistant and debugging need, not the room
    h("details", { className: "adv" }, h("summary", null, "Advanced"),
      h("div", { className: "kv" }, h("b", null, "Block id: "), h("code", null, b.id), " · type ", h("code", null, t.type)),
      t.engine !== "voice" && h("p", { className: "names" }, "Named controls (API, Panels, HA): ", Object.keys(t.params || {}).filter((k) => !(t.params[k].secret || t.params[k].type === "text")).map((k, i) => h(React.Fragment, { key: k }, i ? ", " : "", h("code", null, `${slug(b.label || t.label)}.${k}`))), t.engine === "meter" ? [", ", h("code", { key: "m" }, `${slug(b.label || t.label)}.level`)] : (t.outputs || []).filter((p) => (p.media || "audio") === "audio").map((p) => [", ", h("code", { key: p.id }, `${slug(b.label || t.label)}.${p.id}.level`)]), ". Stable key: ", h("code", null, b.id + ".<param>"), " (what panels, presets and HA use, so renaming the block is safe)."),
      t.engine === "pipewire" && h("p", { className: "help" }, "PipeWire nodes: " + (proc && proc.nodes ? Object.entries(proc.nodes).map(([n, ok]) => `${n}${ok ? "" : " (missing)"}`).join(", ") : Object.values(t.nodes || {}).map((n) => n.replace("${id}", b.id).replace(/\$\{[^}]*\}/g, "…")).join(", ") || "owl-" + b.id + "-*"))),
    !run && h("button", { className: "btn danger", onClick: remove, style: { marginTop: 12 } }, "Delete block"));
}

// a device that is missing and one that is here and looks like it: offer to use the one that is here
function LookalikeRow({ b, run, adopt }) {
  const m = b.lookalike || b.wasLike;
  if (!m) return null;
  const why = m.why && m.why.length ? ` (${m.why.join(", ")})` : "";
  return h("div", { className: "lookalike" },
    b.lookalike ? [h("b", { key: "b" }, "Not here now. "), `${m.label} on ${b.host} looks like it${why}: it may have come back under a new name.`]
      : [h("b", { key: "b" }, "This looks like "), `${m.label}, which was here before${why} and is in the design.`],
    !run && h("button", { className: "btn", style: { marginTop: 6 }, onClick: () => (b.lookalike ? adopt(b.id, m.id) : adopt(m.id, b.id)),
      title: "Its wires, place and name in the design move to this device; Deploy… shows the change" }, b.lookalike ? `Use ${m.label} for it` : "It is the same device"));
}

// an input that takes two or more wires adds their signals up (PipeWire mixes what is linked to one port): say so
function SumNote({ ports, sums }) {
  const many = (ports || []).filter((p) => sums && sums[p.id] > 1);
  if (!many.length) return null;
  return h("p", { className: "help sumnote" }, many.map((p, i) => h(React.Fragment, { key: p.id }, i ? h("br") : null, h("b", null, "Σ "), `${p.label}: ${sums[p.id]} wires come in, their signals are added together`)));
}

function DeviceInfo({ b, hub, run, setDevice, override, adopt, sums }) {
  const st = b.status;
  return h("div", { className: "insp" },
    h("h3", null, b.label),
    h(LookalikeRow, { b, run, adopt }),
    b.source === "pipewire" && !run ? [
      h("label", { key: "nl" }, "Name on the canvas"),
      h("input", { key: "ni", type: "text", value: override.label || "", placeholder: b.label, onChange: (e) => setDevice(b.id, "label", e.target.value) }),
      h("p", { key: "nh", className: "help" }, `The system calls it “${b.sysLabel}”. The name is saved with the design.`),
      h("label", { key: "hl", className: "row" }, h("input", { type: "checkbox", checked: !!override.hidden, onChange: (e) => setDevice(b.id, "hidden", e.target.checked) }), "Hide when not wired (e.g. a USB mic's headphone jack)")] : null,
    h("div", { className: "kv" }, h("b", null, b.host === hub ? "hub" : "satellite"), ` · ${b.host}`, b.area ? ` · ${b.area}` : "", h("br"), b.sub),
    st ? h("div", { className: "kv", style: { marginTop: 8 } }, `owl-node ${st.version || "?"} · ${st.registered ? "registered" : "NOT registered"} · roles ${(st.roles || []).join(", ") || "?"}`, h("br"), st.ptp && st.ptp.state ? `PTP ${st.ptp.state}${st.ptp.offset_ns != null ? ` ${st.ptp.offset_ns} ns` : ""}` : `clock ${st.clock || "?"}`) : null,
    h("h3", null, "Ports"),
    h("ul", null, b.inputs.map((p) => h("li", { key: p.id }, `in · ${p.label} (${p.media}${p.channels ? `, ${p.channels} ch` : ""}${p.media_types ? ", " + p.media_types.join("/") : ""})${sums && sums[p.id] > 1 ? ` · Σ ${sums[p.id]} wires, added together` : ""}`)),
      b.outputs.map((p) => h("li", { key: p.id }, `out · ${p.label} (${p.media}${p.channels ? `, ${p.channels} ch` : ""}${p.media_type ? ", " + p.media_type : ""})`))),
    b.live === false ? h("p", { className: `chip ${b.absent === "missing" ? "bad" : "warn"}`, style: { whiteSpace: "normal" } }, b.absent ? `${b.sub}${b.seenAt ? ` (last seen ${ago(b.seenAt)})` : ""}. Its wires are kept and wait for it.` : "not present now") : null,
    h("details", { className: "adv" }, h("summary", null, "Advanced"),
      h("div", { className: "kv" }, h("b", null, "Id in the design: "), h("code", null, b.id)),
      b.invId && b.invId !== b.id ? h("div", { className: "kv" }, h("b", null, "Id now: "), h("code", null, b.invId), h("div", { className: "help" }, "PipeWire renamed it since the design was made; the design's id still finds it.")) : null,
      b.node ? h("div", { className: "kv" }, h("b", null, "PipeWire node: "), h("code", null, b.node)) : null,
      b.node_id ? h("div", { className: "kv" }, h("b", null, "NMOS node: "), h("code", null, b.node_id)) : null));
}

function SoundsPanel({ sounds, reload, say }) {
  const [busy, setBusy] = useState(false);
  const audio = useRef(null);
  const upload = async (files) => {
    setBusy(true);
    for (const f of files) {
      try {
        const r = await fetch(`api/dsp/sounds?name=${encodeURIComponent(f.name)}`, { method: "POST", body: f, headers: { "Content-Type": f.type || "application/octet-stream" } });
        const j = await r.json().catch(() => ({ error: `HTTP ${r.status}` }));
        if (!r.ok) throw new Error(j.error || `HTTP ${r.status}`);
        say(`Added ${j.name}`);
      } catch (e) { say(`${f.name}: ${e.message}`, true); }
    }
    setBusy(false); reload();
  };
  const del = (name) => { if (confirm(`Delete ${name} from the library? Sound players that use it go quiet.`)) api("DELETE", `api/dsp/sounds/${encodeURIComponent(name)}`).then(reload, (e) => say(e.message, true)); };
  const preview = (name) => {
    if (audio.current) audio.current.pause();
    audio.current = new Audio(`api/dsp/sounds/${encodeURIComponent(name)}/file`);
    audio.current.play().catch((e) => say(`This browser cannot play ${name} (${e.message}); the hub can still play it`, true));
  };
  const size = (n) => n > 1048576 ? `${(n / 1048576).toFixed(1)} MB` : `${Math.max(1, Math.round(n / 1024))} kB`;
  return h("details", { className: "insp", style: { marginTop: 6, fontSize: 12 } },
    h("summary", { style: { cursor: "pointer" } }, `Sounds (${sounds.length})`),
    h("p", { className: "help", style: { fontSize: 11, color: "var(--muted)", margin: "4px 0" } }, "Doorbells, chimes, alarms: a Sound player block plays one when triggered. WAV, FLAC, Ogg, MP3 up to 25 MB."),
    h("ul", { style: { listStyle: "none", padding: 0, margin: "4px 0" } }, sounds.map((x) => h("li", { key: x.name, style: { display: "flex", gap: 4, alignItems: "center", padding: "2px 0" } },
      h("span", { style: { flex: 1, minWidth: 0, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }, title: x.name }, x.name),
      h("span", { style: { color: "var(--muted)" } }, x.duration_s != null ? `${x.duration_s.toFixed(1)} s` : size(x.size)),
      h("button", { className: "btn", style: { padding: "1px 6px" }, title: "Listen here", onClick: () => preview(x.name) }, "▶"),
      h("button", { className: "btn", style: { padding: "1px 6px" }, title: "Delete", onClick: () => del(x.name) }, "✕")))),
    h("label", { className: "btn", style: { cursor: busy ? "default" : "pointer", display: "inline-block" } }, busy ? "Uploading…" : "Upload…",
      h("input", { type: "file", multiple: true, accept: "audio/*,.wav,.flac,.ogg,.oga,.opus,.mp3", disabled: busy, style: { display: "none" },
        onChange: (e) => { const fs = [...e.target.files]; e.target.value = ""; if (fs.length) upload(fs); } })));
}

function HistoryPanel({ onOpen, disabled, deployedAt }) {
  const [open, setOpen] = useState(false);
  const [items, setItems] = useState(null);
  useEffect(() => { if (open) api("GET", "api/dsp/history").then((r) => setItems(r.history || []), () => setItems([])); }, [open, deployedAt]);
  return h("details", { className: "insp", style: { marginTop: 6, fontSize: 12 }, onToggle: (e) => setOpen(e.target.open) },
    h("summary", { style: { cursor: "pointer" } }, "History (last deploys)"),
    items === null ? h("div", { className: "help" }, "…") : !items.length ? h("div", { className: "help" }, "Nothing deployed yet.") :
      h("ul", { style: { listStyle: "none", padding: 0, margin: "4px 0" } }, items.map((it) => h("li", { key: it.id, style: { display: "flex", gap: 6, alignItems: "center", padding: "2px 0" } },
        h("span", { style: { flex: 1, minWidth: 0, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap" }, title: `${it.blocks} blocks, ${it.wires} wires` },
          `${new Date(it.deployed_at * 1000).toLocaleString([], { month: "short", day: "numeric", hour: "2-digit", minute: "2-digit" })} · ${it.name}${it.reason !== "deploy" ? ` (${it.reason})` : ""}`),
        h("button", { className: "btn", disabled, style: { padding: "1px 6px" }, onClick: () => onOpen(it.id) }, "Open")))));
}

function WireInfo({ w, blocks, st, plan, run, remove, setMove, setLatency, designLatency, others }) {
  const name = (ref) => { const [bid, pid] = ref.split("|"); const b = blocks.find((x) => x.id === bid); const p = b && (b.kind === "proc" ? { label: pid } : b.inputs.concat(b.outputs).find((x) => x.id === pid)); return `${b ? b.label : bid} · ${p ? p.label : pid}`; };
  const impl = plan && plan.wires && plan.wires[w.id];
  const src = blocks.find((x) => x.id === w.from.split("|")[0]), dst = blocks.find((x) => x.id === w.to.split("|")[0]);
  const movable = src && src.kind === "device" && src.class === "app-out" && dst && dst.kind === "proc";
  // a wire between machines rides an AES67 stream: its receiver's playout latency can be set (the design's, else this)
  const hostOf = (b) => (b && b.card) || null;
  const network = impl ? impl.some((s) => s.startsWith("IS-05 patch")) : (src && dst && (src.source === "sap" || hostOf(src) !== hostOf(dst)));
  return h("div", { className: "insp" },
    h("h3", null, "Wire"),
    h("div", { className: "kv" }, h("b", null, "from "), name(w.from), h("br"), h("b", null, "to "), name(w.to)),
    others ? h("p", { className: "help sumnote" }, h("b", null, "Σ "), `${others} other wire${others === 1 ? "" : "s"} come${others === 1 ? "s" : ""} into this input too: their signals are added together.`) : null,
    movable && h("label", { className: "row", style: { marginTop: 8 } }, h("input", { type: "checkbox", checked: !!w.move, disabled: run, onChange: (e) => setMove(e.target.checked) }), "Move the stream into this block"),
    movable && h("p", { className: "help" }, w.move ? "The app's stream is taken off its current output (the speaker) and plays only through this block: PipeWire target.object metadata, which WirePlumber follows and remembers. When the block is gone the stream falls back to its own output." : "Tap: the block gets a copy and the app keeps playing where it does (the AEC's reference works this way)."),
    network && h("label", { className: "row", style: { marginTop: 8, gap: 6, display: "flex", alignItems: "center" } }, "Latency (ms)",
      h("input", { type: "number", min: 1, max: 500, step: 1, value: w.latency_ms ?? "", disabled: run, style: { width: 80 },
        placeholder: designLatency != null ? String(designLatency) : "default", onChange: (e) => setLatency(e.target.value) })),
    network && h("p", { className: "help" }, "The receiving machine buffers this stream this long (empty: the design's network latency). Wires that share a stream share its latency."),
    st ? h("div", { className: "kv", style: { marginTop: 8 } }, h("span", { className: `badge ${st.state === "ok" ? "b-ok" : st.state === "missing" ? "b-bad" : "b-warn"}` }, st.state), " ", (st.detail || []).join("; "),
      st.rx ? h("div", null, `${st.rx.pkts_per_s} pkt/s · lost ${st.rx.lost} · ${(st.rx.rms_dbfs || []).map(fmtDb).join("/")} dBFS on the wire`) : null) : null,
    impl ? [h("h3", { key: "h" }, "Compiles to"), h("ul", { key: "u" }, impl.map((s, i) => h("li", { key: i }, s)))] : h("p", { className: "help" }, "Press Deploy… to see what this wire compiles to."),
    h("details", { className: "adv" }, h("summary", null, "Advanced"), h("div", { className: "kv" }, h("b", null, "Wire id: "), h("code", null, w.id)),
      h("div", { className: "kv" }, h("code", null, w.from), " → ", h("code", null, w.to))),
    !run && h("button", { className: "btn danger", onClick: remove, style: { marginTop: 12 } }, "Delete wire"));
}

function PlanModal({ plan, onClose, onApply, busy, designChanges, checks, onFix, run }) {
  const sec = (title, items, cls) => (items && items.length ? [h("h4", { key: "h" + title }, title), h("ul", { key: "u" + title }, items.map((x, i) => h("li", { key: i, className: cls }, x)))] : null);
  // Check design: what is broken or left over in the draft, fixed here (the plan is made again after a fix)
  const check = checks && checks.length ? h("div", { className: "impact warn" }, h("b", null, `Check design: ${checks.length} thing${checks.length === 1 ? "" : "s"} to fix`), h(CheckList, { items: checks, onFix, run }))
    : checks ? h("p", { className: "help" }, "Check design: nothing to fix.") : null;
  if (!plan.ok) return h("div", { className: "modal-bg", onClick: onClose }, h("div", { className: "modal", onClick: (e) => e.stopPropagation() },
    h("h2", null, "The design does not compile"), h("ul", null, plan.errors.map((e, i) => h("li", { key: i, className: "rm" }, e))),
    check,
    h("div", { className: "acts" }, h("button", { className: "btn", onClick: onClose }, "Close"))));
  const d = plan.diff;
  const im = plan.impact || {};
  const vw = (im.voice && im.voice.warnings) || [];
  const voiceBad = vw.filter((w) => /loses|instead of/.test(w));
  return h("div", { className: "modal-bg", onClick: onClose }, h("div", { className: "modal", onClick: (e) => e.stopPropagation() },
    h("h2", null, im.replaces ? `Replace “${im.current_name}” with “${im.new_name}”` : plan.changes ? `Deploy: ${plan.changes} change${plan.changes === 1 ? "" : "s"}` : designChanges && designChanges.length ? "Deploy: no audio path changes" : "Deploy: nothing changes (already running)"),
    !plan.changes && designChanges && designChanges.length ? h("p", { className: "help" }, "The PipeWire graph stays as it is; deploying saves these design changes: " + designChanges.join(", ") + ".") : null,
    im.replaces ? h("div", { className: "impact bad" }, h("b", null, `This is not an edit of the running design. “${im.current_name}” stops and “${im.new_name}” runs in its place.`),
      im.removed_blocks && im.removed_blocks.length ? h("ul", null, h("li", null, `Removed: ${im.removed_blocks.map((x) => x.label).join(", ")}`),
        im.lost_controls ? h("li", null, `${im.lost_controls} Home Assistant entities and named controls go away with them`) : null,
        im.lost_panel_items && im.lost_panel_items.length ? h("li", null, `Panel controls left without a block: ${im.lost_panel_items.join("; ")}`) : null) : null)
      : im.removed_blocks && im.removed_blocks.length ? h("div", { className: "impact warn" }, `Removes ${im.removed_blocks.map((x) => x.label).join(", ")}${im.lost_controls ? ` (${im.lost_controls} Home Assistant entities / controls go with them)` : ""}.`) : null,
    vw.length ? h("div", { className: `impact ${voiceBad.length ? "bad" : "warn"}` }, h("b", null, "Voice assistant"), h("ul", null, vw.map((w, i) => h("li", { key: i }, w)))) : null,
    im.voice && im.voice.mic_after && !vw.length ? h("p", { className: "help" }, `Voice assistant: hears ${im.voice.mic_after}, replies into ${im.voice.reply_after || "the default speaker"}.`) : null,
    check,
    plan.allowMissing ? h("div", { className: "chip warn", style: { display: "block", whiteSpace: "normal", padding: 8, margin: "6px 0" } }, "Some devices are absent right now (an app's stream only exists while it plays; a satellite may be down). Their wires stay pending and are wired within 5 s of the device appearing: ", h("ul", null, plan.absent.map((e, i) => h("li", { key: i }, e.replace(/^wire \w+ /, ""))))) : null,
    plan.warnings && plan.warnings.length ? h("ul", null, plan.warnings.map((w, i) => h("li", { key: i, style: { color: "var(--warn)" } }, w))) : null,
    sec("Start block processes", d.procs.start, "add"), sec("Restart (params changed)", d.procs.restart, "add"), sec("Stop block processes", d.procs.stop, "rm"),
    sec("Make PipeWire links", d.links.add, "add"), sec("Remove PipeWire links", d.links.remove, "rm"),
    sec("Set IS-05 patches", d.patches.set, "add"), sec("Disconnect IS-05 patches", d.patches.clear, "rm"),
    sec("Start meters", d.taps.start, "add"), sec("Stop meters", d.taps.stop, "rm"),
    d.moves ? sec("Move app streams into blocks", d.moves.set, "add") : null, d.moves ? sec("Release app streams (back to their own output)", d.moves.clear, "rm") : null,
    sec("Unchanged", [...d.procs.keep.map((x) => "process " + x), ...d.links.keep.map((x) => "link " + x), ...d.patches.keep.map((x) => "patch " + x)], "keep"),
    h("h4", null, "Wires"), h("ul", null, Object.entries(plan.wires).map(([k, v]) => h("li", { key: k }, h("b", null, k + ": "), v.join("; ")))),
    h("div", { className: "acts" }, h("button", { className: "btn", onClick: onClose }, "Cancel"), h("button", { className: `btn primary ${im.replaces || voiceBad.length ? "danger-fill" : ""}`, disabled: busy, onClick: onApply }, im.replaces ? `Replace “${im.current_name}”` : plan.allowMissing ? `Deploy anyway (${Object.keys(plan.pending || {}).length} wire${Object.keys(plan.pending || {}).length === 1 ? "" : "s"} pending)` : plan.changes || (designChanges && designChanges.length) ? "Apply" : "Re-apply anyway"))));
}

const slug = (x) => (String(x || "").toLowerCase().replace(/[^a-z0-9]+/g, "_").replace(/^_+|_+$/g, "") || "x");
const widgetFor = (c) => !c ? "fader" : c.kind === "meter" ? "meter" : c.type === "bool" ? "toggle" : c.type === "select" ? "select" : c.type === "trigger" ? "button" : c.type === "text" ? "text" : "fader";
const fmtVal = (c, v) => v == null ? "–" : typeof v === "boolean" ? (v ? "on" : "off") : typeof v === "number" ? (Math.abs(v) >= 100 ? v.toFixed(0) : v.toFixed(1).replace(/\.0$/, "")) + (c && c.unit ? " " + c.unit : "") : String(v);

// ------------------------------------------------------------------ live values over the WebSocket (D2)
function useLive(enabled) {
  const [st, setSt] = useState({ connected: false, listing: null, values: {}, meters: {}, detail: {}, lastPreset: null });
  const wsRef = useRef(null), pend = useRef({});
  useEffect(() => {
    if (!enabled) return;
    let ws, stop = false, timer;
    const url = (location.protocol === "https:" ? "wss://" : "ws://") + location.host + location.pathname.replace(/[^/]*$/, "") + "api/dsp/ws";
    const connect = () => {
      try { ws = new WebSocket(url); } catch (e) { timer = setTimeout(connect, 3000); return; }
      wsRef.current = ws;
      ws.onopen = () => setSt((s) => ({ ...s, connected: true }));
      ws.onclose = () => { setSt((s) => ({ ...s, connected: false })); if (!stop) timer = setTimeout(connect, 2000); };
      ws.onerror = () => { try { ws.close(); } catch (e) {} };
      ws.onmessage = (ev) => {
        let m; try { m = JSON.parse(ev.data); } catch (e) { return; }
        if (m.type === "hello") { const values = {}; for (const c of m.controls) values[c.key] = c.value; setSt((s) => ({ ...s, listing: m, values, lastPreset: m.last_preset })); }
        else if (m.type === "control") { const p = pend.current[m.key]; if (p && Date.now() - p < 500 && m.source === "ws") return; setSt((s) => ({ ...s, values: { ...s.values, [m.key]: m.value } })); }
        else if (m.type === "meters") setSt((s) => ({ ...s, meters: m.values || {}, detail: m.detail || {} }));
        else if (m.type === "preset") setSt((s) => ({ ...s, lastPreset: m.name }));
        else if (m.type === "voice") { const p = m.prefix || "voice"; setSt((s) => ({ ...s, values: { ...s.values, [`${p}.state`]: m.state, [`${p}.mic_live`]: m.mic_live, [`${p}.last_text`]: m.last_text, [`${p}.last_reply`]: m.last_reply, [`${p}.ha`]: m.ha, [`${p}.ptt_hold`]: m.hold, [`${p}.wake_word`]: m.wake } })); }
        else if (m.type === "design") { try { ws.send(JSON.stringify({ type: "list" })); } catch (e) {} }
      };
    };
    connect();
    return () => { stop = true; clearTimeout(timer); if (ws) ws.close(); };
  }, [enabled]);
  const set = useCallback((key, value, fade) => {
    pend.current[key] = Date.now();
    setSt((s) => ({ ...s, values: { ...s.values, [key]: value } }));
    const ws = wsRef.current;
    if (ws && ws.readyState === 1) ws.send(JSON.stringify({ type: "set", key, value, fade_s: fade || 0 }));
    else api("POST", "api/dsp/controls/set", { key, value, fade_s: fade || 0 }).catch(() => {});
  }, []);
  const refresh = useCallback(() => { const ws = wsRef.current; if (ws && ws.readyState === 1) ws.send(JSON.stringify({ type: "list" })); }, []);
  return { ...st, set, refresh };
}

// ------------------------------------------------------------------ Page meter
// Per-channel bars, peak hold, clip/hot lamp, stale state and a dBFS readout.
const PM_FLOOR = -60;
const PM_CH = ["L", "R", "3", "4"];
const pmPct = (db) => (db == null || !isFinite(db) ? 0 : Math.max(0, Math.min(100, ((db - PM_FLOOR) / -PM_FLOOR) * 100)));
const pmDb = (db) => (db == null || !isFinite(db) ? "–" : db.toFixed(1));

function PageMeter({ label, lvl, d }) {
  const rms = d.rms || [], pk = d.peak || [];
  const n = Math.max(1, Math.min(4, rms.length || pk.length || 1));
  const ref = useRef({ hold: [], t: 0 });
  const now = typeof performance !== "undefined" ? performance.now() : Date.now();
  const st = ref.current;
  const dt = st.t ? Math.min(0.9, Math.max(0.05, (now - st.t) / 1000)) : 0.25;
  st.t = now;
  const rows = [];
  for (let ch = 0; ch < n; ch++) {
    const r = rms[ch] != null ? rms[ch] : null;
    const p = pk[ch] != null ? pk[ch] : null;
    const top = r == null ? p : p == null ? r : Math.max(r, p);
    let held = st.hold[ch] == null ? null : st.hold[ch] - 12 * dt;   // 12 dB/s decay
    if (top != null && (held == null || top > held)) held = top;
    if (held != null && held < PM_FLOOR) held = null;
    st.hold[ch] = held;
    rows.push({ ch, r, held });
  }
  const clip = (d.clip || 0) > 0.0005;
  const hot = !clip && pk.some((x) => x != null && x > -3);
  const stale = !!d.stale;
  const badge = stale ? h("span", { className: "pmbadge nodata", title: "This tap delivered no frames in the last second: the block is not running or its output is not linked" }, "no data")
    : clip ? h("span", { className: "pmbadge clip" }, "CLIP") : hot ? h("span", { className: "pmbadge hot" }, "hot")
    : (lvl == null || d.signal === false) ? h("span", { className: "pmbadge", title: "Tap is running; the audio is silent (below −70 dBFS)" }, "silent") : null;
  return h("div", { className: "pm" + (stale ? " stale" : "") },
    h("div", { className: "pmh" }, h("b", null, label), h("span", { className: "pmr" }, badge, h("span", { className: "pmn" }, pmDb(lvl), " dBFS"))),
    rows.map((x) => h("div", { key: x.ch, className: "pmrow" },
      n > 1 ? h("span", { className: "ch" }, PM_CH[x.ch]) : null,
      h("div", { className: "pmbar" },
        h("i", { className: "pmfill", style: { width: pmPct(x.r) + "%" } }),
        x.held != null ? h("i", { className: "pmhold", style: { left: Math.min(99, pmPct(x.held)) + "%" } }) : null),
      h("span", { className: "pmn num" }, pmDb(x.r)))),
    n === 1 ? h("div", { className: "pmscale" }, h("span", null, "−60"), h("span", null, "−36"), h("span", null, "−24"), h("span", null, "−12"), h("span", null, "0")) : null);
}

// ------------------------------------------------------------------ Panels (D2)
function Widget({ item, c, live, edit, onCfg, editing, onPatch, onRemove, dragProps }) {
  const v = c ? live.values[c.key] : undefined;
  const w = item.widget || widgetFor(c);
  // "Speaker level" + "level" -> "Speaker level", not "Speaker level level"
  const joinLabel = (a, b) => (!a ? b || "" : !b ? a : a.toLowerCase().endsWith(b.toLowerCase()) ? a : `${a} ${b}`);
  const label = item.label || (c ? joinLabel((c.block_label || "").trim(), (c.label || "").trim()) : item.key);
  let body;
  if (!c) body = h("div", { className: "help" }, `control ${item.key} is not in the deployed design`);
  else if (w === "fader") {
    const min = item.min != null ? item.min : (c.min != null ? c.min : 0), max = item.max != null ? item.max : (c.max != null ? c.max : 100);
    body = [h("div", { key: "l", className: "wl" }, h("span", null, label), h("span", { className: "wv" }, fmtVal(c, v))),
      h("input", { key: "r", type: "range", min, max, step: c.step || (c.type === "int" ? 1 : 0.5), value: v == null ? min : v, disabled: edit, onInput: (e) => live.set(c.key, Number(e.target.value)) })];
  } else if (w === "toggle") body = [h("div", { key: "l", className: "wl" }, h("span", null, label)), h("button", { key: "b", className: v ? "on" : "", disabled: edit, onClick: () => live.set(c.key, !v) }, v ? (item.on_label || "On") : (item.off_label || "Off"))];
  else if (w === "select") body = [h("div", { key: "l", className: "wl" }, h("span", null, label)), h("select", { key: "s", value: v == null ? "" : String(v), disabled: edit, onChange: (e) => live.set(c.key, e.target.value) }, (c.options || []).map((o) => h("option", { key: o, value: String(o) }, String(o))))];
  else if (w === "button") body = [h("div", { key: "l", className: "wl" }, h("span", null, label)), h("button", { key: "b", className: c.kind === "preset" && live.lastPreset && c.label === `Recall ${live.lastPreset}` ? "on" : "", disabled: edit, onClick: () => live.set(c.key, true) }, item.button_label || c.label)];
  else if (w === "meter") {
    body = h(PageMeter, { label, lvl: live.meters[c.key], d: live.detail[c.key] || {} });
  } else body = [h("div", { key: "l", className: "wl" }, h("span", null, label), h("span", { className: "wv" + (/^voice(\..+)?\.mic_live$/.test(c.key) && v ? " miclive" : ""), style: /^voice(\..+)?\.mic_live$/.test(c.key) && v ? { color: "#fff", background: "#c62828", padding: "2px 8px", borderRadius: 99 } : undefined }, c.key === "voice.mic_live" ? (v ? "MIC LIVE" : "mic off") : fmtVal(c, v)))];
  const cfg = editing && c && h("div", { className: "cfg" },
    "Label", h("input", { type: "text", value: item.label || "", placeholder: `${c.block_label || ""} ${c.label}`.trim(), onChange: (e) => onPatch({ label: e.target.value }) }),
    "Widget", h("select", { value: w, onChange: (e) => onPatch({ widget: e.target.value }) }, (c.kind === "meter" ? ["meter"] : c.type === "bool" ? ["toggle"] : c.type === "select" ? ["select"] : c.type === "trigger" ? ["button"] : ["fader", "text"]).map((o) => h("option", { key: o, value: o }, o))),
    "Size", h("select", { value: item.size || "half", onChange: (e) => onPatch({ size: e.target.value }) }, ["half", "full"].map((o) => h("option", { key: o, value: o }, o))),
    w === "fader" && c.type !== "bool" ? ["Range", h("div", { key: "rg", style: { display: "flex", gap: 4 } }, h("input", { type: "number", value: item.min != null ? item.min : (c.min != null ? c.min : ""), onChange: (e) => onPatch({ min: e.target.value === "" ? null : Number(e.target.value) }) }), h("input", { type: "number", value: item.max != null ? item.max : (c.max != null ? c.max : ""), onChange: (e) => onPatch({ max: e.target.value === "" ? null : Number(e.target.value) }) }))] : null,
    h("span"), h("button", { className: "btn danger", onClick: onRemove }, "Remove"));
  return h("div", { className: `w k-${w} ${item.size === "full" ? "full" : ""} ${editing ? "editing" : ""} ${c ? "" : "missing"}`, ...(edit ? dragProps : {}) },
    edit && h("span", { className: "gear", title: "Configure", onClick: onCfg }, "⚙"), body, cfg);
}

function Panels({ design, update, deployed, live, say }) {
  const [edit, setEdit] = useState(false);
  const [pageId, setPageId] = useState(localStorage.getItem("owl.page") || null);
  const [editing, setEditing] = useState(null);
  const [filter, setFilter] = useState("");
  const [over, setOver] = useState(false);
  const [savePreset, setSavePreset] = useState(null);
  const panels = (design && design.panels) || [];
  const page = panels.find((p) => p.id === pageId) || panels[0] || null;
  useEffect(() => { if (page) localStorage.setItem("owl.page", page.id); }, [page && page.id]);
  const listing = live.listing;
  const controls = useMemo(() => { const m = {}; if (listing) { for (const c of listing.controls) m[c.key] = c; for (const c of listing.meters) m[c.key] = c; } return m; }, [listing]);
  const saveT = useRef(null);
  const setPanels = (fn) => update((d) => {
    const np = typeof fn === "function" ? fn(d.panels || []) : fn;
    if (deployed) { clearTimeout(saveT.current); saveT.current = setTimeout(() => api("PUT", "api/dsp/panels", { panels: np }).catch((e) => say("panels: " + e.message, true)), 600); }
    return { ...d, panels: np };
  });
  const patchPage = (fn) => setPanels((ps) => ps.map((p) => (p.id === page.id ? fn(p) : p)));
  const addPage = () => { const name = prompt("Page name (a room, a design)", "Living room"); if (!name) return; const id = newId("page", new Set(panels.map((p) => p.id))); setPanels((ps) => [...ps, { id, name, items: [] }]); setPageId(id); setEdit(true); };
  const addMetersPage = () => {
    const ms = (listing && listing.meters) || Object.values(controls).filter((c) => c.kind === "meter");
    if (!ms.length) return say("This design has no meters to show", true);
    const seen = new Set();
    const items = ms.map((m) => { const id = newId("i", seen); seen.add(id); return { id, key: m.key, widget: "meter", size: "half" }; });
    const id = newId("page", new Set(panels.map((p) => p.id)));
    setPanels((ps) => [...ps, { id, name: "Signals", items }]); setPageId(id); setEdit(false);
    say(`${items.length} meters on a new Signals page — drag to reorder, Edit page to rename`);
  };
  const addItem = (key, before) => { const c = controls[key]; if (!c || !page) return; patchPage((p) => { if (p.items.some((it) => it.key === key)) return p; const it = { id: newId("i", new Set(p.items.map((x) => x.id))), key, widget: widgetFor(c), size: ["fader", "meter"].includes(widgetFor(c)) ? "full" : "half" }; const items = [...p.items]; const idx = before ? items.findIndex((x) => x.id === before) : -1; if (idx >= 0) items.splice(idx, 0, it); else items.push(it); return { ...p, items }; }); };
  const moveItem = (id, beforeId) => patchPage((p) => { const items = [...p.items]; const from = items.findIndex((x) => x.id === id); if (from < 0 || id === beforeId) return p; const [it] = items.splice(from, 1); const to = beforeId ? items.findIndex((x) => x.id === beforeId) : items.length; items.splice(to < 0 ? items.length : to, 0, it); return { ...p, items }; });
  const onDrop = (e, beforeId) => { e.preventDefault(); e.stopPropagation(); setOver(false); const key = e.dataTransfer.getData("text/owl-control"); const id = e.dataTransfer.getData("text/owl-item"); if (key) addItem(key, beforeId); else if (id) moveItem(id, beforeId); };
  const presets = (listing && listing.presets) || (design && design.presets) || [];
  const recall = async (p) => { try { const r = await api("POST", "api/dsp/presets/recall", { preset: p.id }); say(`Preset "${p.name}" recalled${r.fade_s ? ` (${r.fade_s} s fade)` : ""}${r.skipped.length ? `; skipped ${r.skipped.join(", ")}` : ""}`); } catch (e) { say(e.message, true); } };
  const delPreset = async (p) => { if (!confirm(`Delete preset "${p.name}"?`)) return; try { await api("DELETE", "api/dsp/presets/" + encodeURIComponent(p.id)); live.refresh(); } catch (e) { say(e.message, true); } };
  const doSavePreset = async (f) => {
    const keys = f.scope === "page" && page ? page.items.map((it) => it.key).filter((k) => controls[k] && controls[k].kind === "param") : Object.values(controls).filter((c) => c.kind === "param" && c.live).map((c) => c.key);
    try { const r = await api("POST", "api/dsp/presets", { name: f.name, keys, fade_s: Number(f.fade) || 0, id: f.id || undefined }); say(`Preset "${r.name}" saved with ${Object.keys(r.values).length} controls`); setSavePreset(null); live.refresh(); } catch (e) { say(e.message, true); }
  };
  if (!design) return h("div", { className: "page" }, "loading…");
  const groups = {};
  if (listing) for (const c of [...listing.controls, ...listing.meters]) { if (filter && !(`${c.name} ${c.label} ${c.block_label || ""}`.toLowerCase().includes(filter.toLowerCase()))) continue; (groups[c.block_label || (c.kind === "preset" ? "Presets" : "Other")] = groups[c.block_label || (c.kind === "preset" ? "Presets" : "Other")] || []).push(c); }
  return h("div", { className: "pan" },
    h("div", { className: "pages" }, h("h3", null, "Pages"),
      panels.map((p) => h("button", { key: p.id, className: `pagebtn ${page && p.id === page.id ? "on" : ""}`, onClick: () => setPageId(p.id) }, p.name || p.id)),
      h("button", { className: "pagebtn", onClick: addPage, style: { color: "var(--accent)" } }, "＋ New page"),
      h("button", { className: "pagebtn", onClick: addMetersPage, title: "New page with a meter for every signal in the deployed design", style: { color: "var(--accent)" } }, "＋ Signals page")),
    h("div", { className: "body" },
      !deployed && h("p", { className: "chip warn", style: { display: "inline-block", marginBottom: 10 } }, "Nothing is deployed: pages are saved in the draft and go live with Deploy"),
      page ? [
        h("div", { key: "h", className: "hdr" },
          edit ? h("input", { type: "text", value: page.name || "", onChange: (e) => patchPage((p) => ({ ...p, name: e.target.value })), style: { fontSize: 18, fontWeight: 650, padding: 4, border: "1px solid var(--line)", borderRadius: 6, background: "var(--bg)", color: "var(--ink)", flex: 1 } }) : h("h2", null, page.name),
          live.connected ? h("span", { className: "chip ok" }, "live") : h("span", { className: "chip bad" }, "no live link"),
          edit && h("button", { className: "btn danger", onClick: () => { if (confirm(`Delete page "${page.name}"?`)) { setPanels((ps) => ps.filter((p) => p.id !== page.id)); setPageId(null); } } }, "Delete page"),
          h("button", { className: `btn ${edit ? "primary" : ""}`, onClick: () => { setEdit(!edit); setEditing(null); } }, edit ? "Done" : "Edit page")),
        (presets.length || edit) && h("div", { key: "p", className: "presets" },
          presets.map((p) => h("button", { key: p.id, className: `pb ${live.lastPreset === p.name ? "on" : ""}`, onClick: () => (edit ? setSavePreset({ name: p.name, fade: p.fade_s || 0, scope: "page", id: p.id, update: true }) : recall(p)), title: edit ? "Update this preset from the live values" : `Recall (${Object.keys(p.values || {}).length} controls${p.fade_s ? `, ${p.fade_s} s fade` : ""})` },
            p.name, p.fade_s ? h("small", null, `${p.fade_s} s`) : null, edit ? h("span", { className: "x", onClick: (e) => { e.stopPropagation(); delPreset(p); } }, "✕") : null)),
          edit && deployed && h("button", { className: "pb", style: { color: "var(--accent)" }, onClick: () => setSavePreset({ name: "", fade: 1, scope: "page" }) }, "＋ Save preset…")),
        (() => {
          const ms = page.items.filter((it) => controls[it.key] && controls[it.key].kind === "meter");
          if (!ms.length) return null;
          const ds = ms.map((it) => live.detail[it.key] || {});
          const nodata = ds.filter((d) => d.stale).length;
          const hot = ds.filter((d) => !d.stale && ((d.peak_level != null && d.peak_level > -3) || d.clip > 0.0005)).length;
          const silent = ds.filter((d) => !d.stale && d.level == null).length;
          const ok = ds.length - nodata - hot - silent;
          return h("div", { key: "st", className: "sigstrip" },
            h("span", { className: "ss ok" }, `${ok} reporting`),
            hot ? h("span", { className: "ss hot" }, `${hot} hot/clipping`) : null,
            silent ? h("span", { className: "ss" }, `${silent} silent`) : null,
            nodata ? h("span", { className: "ss bad", title: "Taps that delivered no levels in the last update — check the block is running and its output is connected" }, `${nodata} no data`) : null);
        })(),
        h("div", { key: "g", className: "pgrid", onDragOver: (e) => { if (edit) { e.preventDefault(); setOver(true); } }, onDragLeave: () => setOver(false), onDrop: (e) => edit && onDrop(e, null) },
          page.items.map((it) => h(Widget, { key: it.id, item: it, c: controls[it.key], live, edit, editing: editing === it.id, onCfg: () => setEditing(editing === it.id ? null : it.id),
            onPatch: (patch) => patchPage((p) => ({ ...p, items: p.items.map((x) => (x.id === it.id ? { ...x, ...patch } : x)) })),
            onRemove: () => { patchPage((p) => ({ ...p, items: p.items.filter((x) => x.id !== it.id) })); setEditing(null); },
            dragProps: { draggable: true, onDragStart: (e) => { e.dataTransfer.setData("text/owl-item", it.id); e.dataTransfer.effectAllowed = "move"; }, onDragOver: (e) => { e.preventDefault(); e.stopPropagation(); }, onDrop: (e) => onDrop(e, it.id) } })),
          edit && h("div", { className: `drop ${over ? "over" : ""}` }, page.items.length ? "Drop a control here to add it (drag items to reorder)" : "Drag controls from the list, or tap ＋ next to one"),
          !edit && !page.items.length && h("div", { className: "drop" }, "This page is empty. Press Edit page to add controls."))]
        : h("div", { className: "drop", style: { maxWidth: 760 } }, "No pages yet. ＋ New page, then drag the controls of the deployed design onto it. A page is a phone remote for one room.")),
    edit && h("div", { className: "ctls" }, h("h3", null, "Controls of the deployed design"),
      !listing && h("p", { className: "help" }, deployed ? "waiting for the live link…" : "Deploy a design first: its controls appear here."),
      h("div", { className: "ctl-list" }, h("input", { type: "search", placeholder: "filter", value: filter, onChange: (e) => setFilter(e.target.value) }),
        Object.entries(groups).map(([g, cs]) => [h("div", { key: "g" + g, className: "cg" }, g), ...cs.map((c) => h("div", { key: c.key, className: "ci", draggable: true, onDragStart: (e) => { e.dataTransfer.setData("text/owl-control", c.key); e.dataTransfer.effectAllowed = "copy"; }, title: `${c.name}  (${c.key})` },
          h("b", null, c.label), h("code", null, c.kind === "meter" ? "meter" : c.type + (c.live === false ? " · restart" : "")), page && h("button", { onClick: () => addItem(c.key) }, "＋")))]))),
    savePreset && h("div", { className: "modal-bg", onClick: () => setSavePreset(null) }, h("div", { className: "modal", onClick: (e) => e.stopPropagation() },
      h("h2", null, savePreset.update ? `Update preset "${savePreset.name}"` : "Save a preset"),
      h("p", { className: "help" }, "A preset stores the live values of the chosen controls. Recall sets them back, fading gains over the fade time; it is also a control (presets.recall) and an HA select and button."),
      !savePreset.update && [h("label", { key: "l" }, "Name"), h("input", { key: "i", type: "text", value: savePreset.name, onChange: (e) => setSavePreset({ ...savePreset, name: e.target.value }), autoFocus: true })],
      h("label", null, "Fade (s) for numeric live controls"), h("input", { type: "number", min: 0, step: 0.5, value: savePreset.fade, onChange: (e) => setSavePreset({ ...savePreset, fade: e.target.value }) }),
      h("label", null, "Which controls"), h("select", { value: savePreset.scope, onChange: (e) => setSavePreset({ ...savePreset, scope: e.target.value }) }, h("option", { value: "page" }, `the controls on this page (${page ? page.items.filter((it) => controls[it.key] && controls[it.key].kind === "param").length : 0})`), h("option", { value: "all" }, "every live control of the design")),
      h("div", { className: "acts" }, h("button", { className: "btn", onClick: () => setSavePreset(null) }, "Cancel"), h("button", { className: "btn primary", disabled: !savePreset.name, onClick: () => doSavePreset(savePreset) }, savePreset.update ? "Update" : "Save")))));
}

ReactDOM.createRoot(document.getElementById("app")).render(h(ReactFlowProvider, null, h(App)));
