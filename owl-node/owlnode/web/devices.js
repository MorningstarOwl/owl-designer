// Owl Designer: devices and machines as the page sees them. No dependencies; designer.js uses it in the page and
// tests/devices.test.js runs it under node.
//
//   refs(design)               every device id the design mentions (wires, layout, names, devices put on the canvas)
//   refersTo(ref, block)       whether a design's device id means this inventory device: its id, an alias, or the same
//                              base name on the same machine (the engine renames nothing: inventory.py resolve())
//   canvasIds(blocks, refs)    the id each inventory device is drawn under: the one the design already uses for it, so
//                              its wires, place and name stay attached when PipeWire renamed its node
//   lookalike(ref, blocks, taken)  for a device the design mentions that is not here: a present device on the same
//                              machine that looks like it ("this looks like X, which was here before"), or null
//   isTransport(block)         an NMOS node block or an AES67 sender/receiver node: what the compiler allocates for
//                              wires between machines, kept off the canvas unless a design wires it by hand
//   machines(...)              the house by machine: its devices (inputs, outputs, network transport), the processing
//                              blocks that run there, and its status from the NMOS node, the Nodes book and the
//                              satellite's dsp role, merged
"use strict";
(function (root) {
  const DEV = /^(alsa|bluez)_(input|output)\.(.+)\.([a-z][a-z0-9-]*)(?:\.(\d{1,3}))?$/;
  const parseRef = (ref) => {
    const m = /^pw:([^:]+):(.+)$/.exec(String(ref || ""));
    return m ? { host: m[1], name: m[2] } : null;
  };
  // a node name without WirePlumber's numeric suffix (inventory.py base_name, without the node's props)
  const baseName = (name) => {
    const m = DEV.exec(name || "");
    return m && m[5] != null ? name.slice(0, -(m[5].length + 1)) : name;
  };

  function refs(design) {
    const out = new Set();
    if (!design) return out;
    const add = (id) => { if (typeof id === "string" && /^(pw|nmos|sap):/.test(id)) out.add(id); };
    for (const w of design.wires || []) { add(String(w.from || "").split("|")[0]); add(String(w.to || "").split("|")[0]); }
    for (const k of Object.keys(design.layout || {})) add(k);
    for (const k of Object.keys(design.devices || {})) add(k);
    for (const k of Object.keys((design.canvas || {}).shown || {})) add(k);
    return out;
  }

  function refersTo(ref, b) {
    if (!b || !ref) return false;
    if (ref === b.id || (b.aliases || []).includes(ref)) return true;
    if (b.source !== "pipewire") return false;
    const r = parseRef(ref);
    if (!r || r.host !== b.host) return false;
    const base = (b.ident && b.ident.base) || baseName(b.node);
    return r.name === b.node || r.name === base || baseName(r.name) === base;
  }

  // inventory id -> the id it is drawn under. A design that mentions a device by two of its names (a wire under the
  // old one, a name under the new one) keeps the one its wires use.
  function canvasIds(blocks, rs, wired) {
    const out = {};
    for (const b of blocks) {
      if (rs.has(b.id)) { out[b.id] = b.id; continue; }
      let pick = null;
      for (const r of rs) if (refersTo(r, b) && (!pick || (wired && wired.has(r) && !wired.has(pick)))) pick = r;
      out[b.id] = pick || b.id;
    }
    return out;
  }

  // what a device's node name says about it: direction, bus kind, the device (vendor and model for USB) and profile
  function anatomy(name) {
    const m = DEV.exec(name || "");
    if (!m) return { app: String(name || "").replace(/[._-]?\d+$/, "").toLowerCase() };
    const dev = m[3];
    // usb-<vendor>_<model>[_<serial>]-<interface>: the family is vendor and model, without serial and interface
    const family = dev.replace(/-\d{2}$/, "").replace(/_[0-9A-Fa-f]{8,}$/, "").replace(/^usb-/, "usb:");
    return { dir: m[2], bus: dev.split("-")[0], dev, family, profile: m[4] };
  }

  function lookalike(ref, blocks, taken) {
    const r = parseRef(ref);
    if (!r) return null;
    const a = anatomy(r.name);
    let best = null, tie = false;
    for (const b of blocks) {
      if (b.source !== "pipewire" || b.host !== r.host || b.live === false || (taken && taken(b))) continue;
      const o = anatomy(b.node), why = [];
      let score = 0;
      if (a.app != null || o.app != null) {
        if (a.app == null || o.app == null || a.app !== o.app) continue;
        score = 3; why.push("same app");
      } else {
        if (a.dir !== o.dir) continue;                       // a microphone never looks like a speaker
        if (a.dev === o.dev) { score += 3; why.push("same device"); }
        else if (a.family === o.family) { score += 2; why.push(a.bus === "usb" ? "same USB model" : "same card"); }
        else continue;
        if (a.profile === o.profile) { score += 1; why.push("same profile"); }
        else why.push(`profile ${o.profile} (was ${a.profile})`);
      }
      if (!best || score > best.score) { best = { block: b, score, why }; tie = false; }
      else if (score === best.score) tie = true;
    }
    return best && !tie ? best : null;
  }

  const isTransport = (b) => !!b && (b.source === "nmos" || (b.source === "pipewire" && (/^aes67-/.test(b.node || "") || /^AES67 (receiver|sender)/.test(b.sub || ""))));
  // an input of the machine: something that makes signal (a mic, a line in, an app's stream, a camera or video sender);
  // an output: something that takes it (a speaker, HDMI, a display or video receiver). Duplex devices are both.
  const sideOf = (b) => (b.class === "sink" || b.class === "app-in" ? "out" : b.class === "duplex" ? "both" : (b.outputs || []).length ? "in" : (b.inputs || []).length ? "out" : "in");
  const majorMinor = (v) => String(v || "").split(".").slice(0, 2).join(".");
  // the same version, but not the same code (a fix tried on one machine); unknown builds (before 0.15) say nothing
  const otherBuild = (v, build, hubV, hubBuild) => !!(build && hubBuild && v === hubV && build !== hubBuild);
  const LEVEL = { ok: 0, off: 1, warn: 2, bad: 3 };

  // what the machine's header says: answering, paired, PTP, version; level = the worst of them
  function machineStatus(m, hubVersion, hubBuild, hubStatus) {
    const chips = [];
    let level = "ok";
    const add = (text, lv, title) => { chips.push({ text, level: lv, title }); if (LEVEL[lv] > LEVEL[level]) level = lv; };
    const st = (m.node && m.node.status) || (m.isHub && hubStatus), b = m.book, s = m.sat;
    if (m.kind === "node") {
      const ok = !!((b && b.ok) || (s && s.ok));
      if (!ok) add(b && b.seen ? "not answering" : b && b.from_registry ? "no dsp role" : "not answering", "bad", (b && b.error) || (s && s.error) || undefined);
      if (b && !b.added) add("not added", "warn", "Found in the registry: add it with its pairing code to use it");
      else if (ok && b && b.auth === "unpaired") add("not paired", "warn", "Add it again with its pairing code");
      else if (ok && b && b.key_ok === false) add("another hub's key", "bad", "Holds another hub's key: add it again with its pairing code");
      else if (ok && b && b.auth === "legacy") add("pairing…", "warn", "Paired before 0.14: handing it this hub's key");
      else if (ok && b && b.added && b.auth == null) add("update owl-node", "warn", "owl-node older than 0.14 accepts calls from anyone");
    }
    if (st) {
      const p = st.ptp || {};
      if (st.registered === false) add("not registered", "warn", "Its NMOS node is not in the registry");
      if (p.state === "MASTER") add("PTP GM", "ok", "This machine is the PTP grandmaster");
      else if (p.state === "SLAVE") add(`PTP ${clockText(p)}`.trim(), clockOk(p) ? "ok" : "warn", clockOk(p) ? "Its sound clock follows the hub's; this is how far off it is" : "Its sound clock is off: rooms can play out of step");
      else if (p.state) add(`PTP ${p.state}`, "warn", "No PTP lock: streams to and from this machine drift");
      else if (st.clock === "internal") add("no PTP", "warn", "Runs on its own clock: streams to and from this machine drift");
    }
    const from = [st, b, s].find((x) => x && x.version), v = from && from.version, build = from && from.build;
    if (v) {
      if (!m.isHub && hubVersion && majorMinor(v) !== majorMinor(hubVersion)) add(`owl-node ${v}`, "warn", `The hub runs ${hubVersion}: update this machine`);
      else if (!m.isHub && otherBuild(v, build, hubVersion, hubBuild)) add(`${v}, another build`, "warn", `Build ${build}; the hub runs build ${hubBuild} of the same version: update this machine`);
      else chips.push({ text: v, level: "muted", title: `owl-node ${v}${build ? `, build ${build}` : ""}` });
    }
    return { level, chips };
  }

  // hub: the hub's name. devices: the device blocks as the canvas has them (ids as drawn; on canvas or not; missing ones
  // too; the hub is among them only when it has video: hubStatus). designBlocks: the design's processing blocks. book: the Nodes list (api/dsp/nodes). sats: inventory.satellites.
  function machines({ hub, devices, designBlocks, book, sats, hubVersion, hubBuild, hubStatus }) {
    const M = new Map();
    const get = (host) => {
      if (!M.has(host)) M.set(host, { host, label: host, area: null, isHub: host === hub, kind: host === "aes67" ? "streams" : host === hub ? "hub" : "node",
                                      node: null, book: null, sat: null, inputs: [], outputs: [], transport: [], procs: [] });
      return M.get(host);
    };
    get(hub);
    for (const b of devices || []) {
      if (b.source === "nmos") {
        const m = get(b.host);
        m.node = b;
        if (b.label) m.label = b.label;
        if (b.area) m.area = b.area;
        m.transport.push(b);
        // video senders and receivers are the machine's own inputs and outputs (audio ones are transport)
        for (const p of b.outputs || []) if (p.media === "video") m.inputs.push({ key: `${b.id}|${p.id}`, block: b, port: p, label: p.label, media: "video" });
        for (const p of b.inputs || []) if (p.media === "video") m.outputs.push({ key: `${b.id}|${p.id}`, block: b, port: p, label: p.label, media: "video" });
        continue;
      }
      const m = get(b.host || hub);
      if (isTransport(b)) { m.transport.push(b); continue; }
      const side = sideOf(b), e = { key: b.id, block: b, label: b.label, media: "audio" };
      if (side === "in" || side === "both") m.inputs.push(e);
      if (side === "out" || side === "both") m.outputs.push(e);
    }
    for (const n of book || []) { const m = get(n.host); m.book = n; if (n.label && !m.node) m.label = n.label; if (n.area && !m.area) m.area = n.area; }
    for (const [h, s] of Object.entries(sats || {})) get(h).sat = s;
    for (const b of designBlocks || []) get(b.host || hub).procs.push(b);
    if (M.has("aes67")) M.get("aes67").label = "Network streams";
    const out = [...M.values()];
    for (const m of out) m.status = m.kind === "streams" ? { level: "ok", chips: [{ text: "announced (SAP)", level: "muted" }] } : machineStatus(m, hubVersion, hubBuild, hubStatus);
    const byLabel = (a, b) => (a.label || "").localeCompare(b.label || "");
    for (const m of out) { m.inputs.sort(byLabel); m.outputs.sort(byLabel); }
    const rank = (m) => (m.isHub ? 0 : m.kind === "streams" ? 2 : 1);
    return out.sort((a, b) => rank(a) - rank(b) || byLabel(a, b));
  }

  // a machine's sound clock, judged as the hub does (owlnode/ptp.py): by the median of 10 s (typical_ns), not by one
  // reading, which a late message can spoil. `ok` is the hub's own verdict; a hub older than the page does not send it.
  const clockOff = (p) => { const v = p.typical_ns != null ? p.typical_ns : p.offset_ns; return v == null ? null : Math.abs(v); };
  const clockOk = (p) => (p.ok != null ? p.ok : clockOff(p) != null && clockOff(p) <= 100000);
  const clockText = (p) => { const v = clockOff(p); return v == null ? "" : v < 1000 ? `${v} ns` : v < 1e6 ? `${Math.round(v / 1000)} µs` : `${(v / 1e6).toFixed(1)} ms`; };

  const api = { clockOff, clockOk, clockText, refs, refersTo, canvasIds, lookalike, baseName, parseRef, anatomy, isTransport, sideOf, machines, machineStatus, otherBuild };
  if (typeof module !== "undefined" && module.exports) module.exports = api; else root.OwlDevices = api;
})(typeof window !== "undefined" ? window : globalThis);
