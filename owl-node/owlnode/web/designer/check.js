// Owl Designer: Check design, and the strip under the toolbar that names the machines that need a look.
import { h, OwlCards, OwlDevices, OwlWires } from "./lib.js";
import { newId, slug, uniqueWires } from "./model.js";

// ------------------------------------------------------------------ Check design
// What in a design is broken or left over, each with a fix that edits the draft like any other edit (Ctrl+Z undoes it,
// Deploy puts it in the room). Shown by the Check button and in Deploy….
// The controls a design has (controls.py): every block parameter (not secret, not text), trigger and audio output meter
// (a Meter block's own .level), its presets, the voice fields of the hub's and each room's satellite, and the system values
const SYSTEM_KEYS = ["design.name", "design.state", "ptp.state", "ptp.offset_ns", "registry.nodes"];
const VOICE_FIELDS = new Set(["ptt", "ptt_hold", "wake_word", "wake_model", "wake_model_2", "state", "mic_live", "last_text", "last_reply", "ha", "timer_sound"]);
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
export function checkDesign(d, { types, inv, nodes, geo, name, remove, now, areas }) {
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
  // a room Home Assistant does not have: she would be "here" nowhere, and every room-less request would fall through.
  // Only said when Home Assistant could be asked (areas null = it could not), so a house with no token asks nothing.
  if (Array.isArray(areas) && areas.length) {
    const known = new Set(areas);
    for (const b of blocks) {
      const t = types[b.type];
      if (!t || t.engine !== "voice") continue;
      const a = String((b.params || {}).area || "").trim();
      if (!a || known.has(a)) continue;
      out.push({ id: "area:" + b.id,
        text: `${name(b.id)} is in "${a}", which is not one of Home Assistant's rooms: "here" and "the lights" would have no room to mean`,
        fix: "Pick a room", apply: (x) => ({ ...x, blocks: x.blocks.map((y) => (y.id === b.id ? { ...y, params: { ...(y.params || {}), area: "" } } : y)) }) });
    }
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
export function machineIssues(inv, nodes) {
  if (!inv) return [];
  const st = {}, label = {};
  for (const b of inv.blocks || []) if (b.source === "nmos") { st[b.host] = b.status || {}; label[b.host] = b.label; }
  if (inv.hub_status && !st[inv.hub]) st[inv.hub] = inv.hub_status;      // without video it is not among the blocks
  const hubV = inv.hub_version || (st[inv.hub] || {}).version || null, hubB = inv.hub_build || (st[inv.hub] || {}).build || null, sats = inv.satellites || {};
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
        else if (p.state === "SLAVE") { if (!OwlDevices.clockOk(p)) add("warn", "sound clock off", "Its clock is more than 0.1 ms from the hub's: rooms can play out of step"); }
        else if (p.state && p.state !== "MASTER") add("bad", `PTP ${p.state}`, "No PTP lock: its AES67 streams drift against the others");
        else if (!p.state) add(s.clock === "internal" ? "warn" : "bad", s.clock === "internal" ? "no PTP (system clock)" : "PTP: no data", "No PTP lock: its AES67 streams drift against the others");
        const t = p.trouble;
        if (t && t.day && (p.state === "MASTER" || OwlDevices.clockOk(p))) add("note", `clock held up ${t.day}× in a day`, `Its clock messages came late or not at all, last at ${new Date(t.last * 1000).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}, for up to ${t.longest_s} s. Usually a big download or copy that filled the network.`);
      }
      const from = [s, n, sat].find((x) => x && x.version), v = from && from.version;
      const mm = (x) => String(x).split(".").slice(0, 2).join(".");
      if (host !== inv.hub && hubV && v && v !== hubV) add(mm(v) === mm(hubV) ? "note" : "warn", `owl-node ${v}`, `The hub runs owl-node ${hubV}`);
      else if (host !== inv.hub && v && OwlDevices.otherBuild(v, from.build, hubV, hubB)) add("warn", "another build", `It runs build ${from.build} of owl-node ${v}, the hub build ${hubB}: update this machine`);
    }
    if (items.length) out.push({ host, label: (n && n.label) || label[host] || host, items, level: LEVELS.find((l) => items.some((i) => i.level === l)) });
  }
  return out.sort((a, b) => LEVELS.indexOf(a.level) - LEVELS.indexOf(b.level) || a.label.localeCompare(b.label));
}

export function CheckList({ items, onFix, run }) {
  if (!items.length) return h("p", { className: "help" }, "Nothing to fix: no id is used twice, every processing block is wired, every panel item has its control, no layout is left over, no block sits on another and no device has been gone for 30 days.");
  return h("ul", { className: "checks" }, items.map((it) => h("li", { key: it.id }, h("span", { title: it.detail || undefined }, it.text),
    h("button", { className: "btn", disabled: run, title: run ? "Switch to Design to fix it" : "Changes the draft (Ctrl+Z undoes it); Deploy puts it in the room", onClick: () => onFix(it) }, it.fix))));
}
