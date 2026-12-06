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

  const api = { refs, refersTo, canvasIds, lookalike, baseName, parseRef, anatomy };
  if (typeof module !== "undefined" && module.exports) module.exports = api; else root.OwlDevices = api;
})(typeof window !== "undefined" ? window : globalThis);
