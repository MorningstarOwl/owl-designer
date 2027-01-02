// Owl Designer: helpers on the design itself: what a draft changes, names and ids, a block type's ports, the canvas's
// colours, and how a control is shown.


export const tapName = (node, monitor) => (node + (monitor ? "-mon" : "")).replace(/[.:]/g, "_").toLowerCase().slice(0, 40);
export const fmtDb = (v) => v == null ? "–" : (v <= -99 ? "-∞" : v.toFixed(0));
// what a draft changes against the deployed design (layout, panels and presets are not "changes": they apply live)
export const designDiff = (a, b) => {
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
// The same design but for which TV shows what (the Network page's Video grid switches that while somebody may be drawing here)
export const samePictures = (a, b) => {
  const old = new Set(((b && b.blocks) || []).map((x) => x.id)), added = new Set(((a && a.blocks) || []).filter((x) => x.type === "screen" && !old.has(x.id)).map((x) => x.id));
  const plain = (d0) => {
    const d = { ...d0, blocks: (d0.blocks || []).filter((x) => !added.has(x.id)), wires: (d0.wires || []).filter((w) => ![w.from, w.to].some((e) => added.has(String(e).split("|")[0]))) };
    const tv = new Set((d.blocks || []).filter((x) => x.type === "screen").map((x) => x.id));
    return { ...d, blocks: (d.blocks || []).map((x) => { if (!tv.has(x.id)) return x; const { show, rest, phones, ...params } = x.params || {}; return { ...x, params }; }),
      wires: (d.wires || []).filter((w) => { const [to, port] = String(w.to).split("|"); return !(tv.has(to) && /^(in\d|cast)$/.test(port)); }) };
  };
  return !!a && !!b && designDiff(plain(a), plain(b)).length === 0;
};
// design.devices: {<device id>: {label, hidden, seen}}. label and hidden are the user's; seen is what the device looked
// like the last time it was present (seenOf), which is no change of the design
function deviceNames(devs) {
  return JSON.stringify(Object.keys(devs || {}).sort().map((k) => [k, devs[k].label || null, !!devs[k].hidden]).filter(([, l, hd]) => l || hd));
}
export const seenOf = (b) => ({ label: b.autoLabel || b.label, class: b.class || null, host: b.host || null, sub: b.sub || null,
  inputs: (b.inputs || []).map((p) => ({ id: p.id, label: p.label, media: p.media || "audio", channels: p.channels ?? null })),
  outputs: (b.outputs || []).map((p) => ({ id: p.id, label: p.label, media: p.media || "audio", channels: p.channels ?? null })) });
export const sameSeen = (a, b) => !!a && !!b && JSON.stringify([a.label, a.class, a.host, a.sub, a.inputs, a.outputs]) === JSON.stringify([b.label, b.class, b.host, b.sub, b.inputs, b.outputs]);
export const ago = (t) => { if (!t) return "some time ago"; const s_ = Math.max(0, Date.now() / 1000 - t); return s_ < 90 ? "just now" : s_ < 5400 ? `${Math.round(s_ / 60)} min ago` : s_ < 129600 ? `${Math.round(s_ / 3600)} h ago` : new Date(t * 1000).toLocaleString(); };
export const newId = (prefix, taken) => { let n = 1; while (taken.has(`${prefix}${n}`)) n++; return `${prefix}${n}`; };
// Two wires with one id (a design edited outside the canvas; the live one had two `wbv4`): React keeps adding copies of
// their elements on every refresh, both are drawn on one route and deleting one deletes both. When a design is opened
// the later wire is renamed `<id>_2` (like the engine does with a deployed design that repeats one; a plan, a deploy
// and the draft refuse a repeat). -> [design, [[old id, new id, wire], ...]]
export const uniqueWires = (d) => {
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

// an RTSP URL without its credentials or token path: what the canvas may show
// (a password with a / in it: nothing is shown rather than a piece of it; the same rule as dsp/hidden.py address)
export const rtspHost = (url) => {
  const m = /^(\w+):\/\/([^/?#\s]*)(.*)$/s.exec(String(url || "")); if (!m || m[3].includes("@")) return "";
  const at = m[2].split("@").pop(); return /^([\w.-]+|\[[0-9A-Fa-f:.]+\])(:\d{1,5})?$/.test(at) ? `${m[1]}://${at}` : "";
};
// The hub never sends a camera's link: a design holds a stand-in for it, which the hub turns back when the design is
// saved or deployed (dsp/hidden.py). A link pasted here is whole until the hub has it and has answered with its stand-in.
export const isHidden = (v) => /#hidden:[0-9a-f]{32}$/.test(String(v || ""));
export const typedLinks = (d, types) => ((d && d.blocks) || []).flatMap((b) => (((types || {})[b.type] || {}).secret_params || []).filter((k) => (b.params || {})[k] && !isHidden(b.params[k])).map((k) => [b.id, k]));
// hidden: {block id: {parameter: stand-in}} as the hub answered for the design `sent`; a link changed since stays
export const withHidden = (d, hidden, sent) => {
  const was = Object.fromEntries(((sent && sent.blocks) || []).map((b) => [b.id, b.params || {}]));
  const swap = (b) => Object.fromEntries(Object.entries((hidden || {})[b.id] || {}).filter(([k]) => (b.params || {})[k] === (was[b.id] || {})[k]));
  return d && (d.blocks || []).some((b) => Object.keys(swap(b)).length) ? { ...d, blocks: d.blocks.map((b) => ({ ...b, params: { ...b.params, ...swap(b) } })) } : d;
};
export const streamSummary = (b) => {
  const p = b.params || {}, name = String(p.path || "").trim().replace(/\.wav$/i, "") || b.id;
  return `http://<hub>:${p.port || 8370}/${name}.wav`;
};
export const rtspSummary = (p) => [rtspHost(p.url) || (p.url ? "a camera" : "no URL yet"), p.audio === false ? null : "audio", p.video === false ? null : "video"].filter(Boolean).join(" · ");

export function portsOf(t, params) {
  const ch = (spec) => { const c = spec.channels == null ? 2 : spec.channels; if (typeof c === "string" && c.startsWith("$p.")) return Number((params || {})[c.slice(3)] ?? t.defaults[c.slice(3)] ?? 2); return Number(c); };
  const mk = (p) => { const media = p.media || "audio"; return { id: p.id, label: p.label || p.id, media, channels: media === "audio" ? ch(p) : null, ...(p.only ? { only: p.only } : {}) }; };
  return { inputs: (t.inputs || []).map(mk), outputs: (t.outputs || []).map(mk) };
}

// What a Screen block's `show`, `rest` or `popup` can be, as [value, name]: the pictures wired into it by name (a pop-up:
// cameras only), and what may be cast there. The same as choices() in dsp/screen.py (tests/fixtures/screen-choices.json holds both to it).
const castCard = (d, types, id) => (d.wires || []).some((w) => { const [s, port] = String(w.from).split("|"), b = w.to === `${id}|cast` && port === "picture" && (d.blocks || []).find((x) => x.id === s);
  return !!b && !!types[b.type] && types[b.type].engine === "cast"; });
export function screenChoices(d, types, b, param) {
  const t = types[b.type], p = { ...t.defaults, ...b.params }, taken = new Set(["Automatic", "Jellyfin", "Phone", "Nothing"]);
  const out = param === "show" ? [["Automatic", "Automatic"]] : [];
  for (const { id } of t.inputs || []) {
    const w = (d.wires || []).find((x) => x.to === `${b.id}|${id}`), src = w && (d.blocks || []).find((x) => x.id === w.from.split("|")[0]);
    const st = src && types[src.type];
    if (!st || !(param === "popup" ? ["rtsp"] : ["computer", "rtsp", "screen"]).includes(st.engine)) continue;
    const own = src.label || st.label, name = taken.has(own) ? `${own} (${id})` : own;
    taken.add(name);
    out.push([id, name]);
  }
  if (param === "show") for (const [v, on] of [["Jellyfin", p.jellyfin], ["Phone", p.phones && castCard(d, types, b.id)]]) if (on) out.push([v, v]);
  out.push(["Nothing", "Nothing"]);
  const v = p[param];
  if (!out.some(([x]) => x === v)) out.push([v, v === "Media Machine" && !taken.has(v) ? v : `${v} (nothing there)`]);
  return out;
}

// ------------------------------------------------------------------ boxes and notes
// Things that organize the canvas and change nothing in the room: coloured boxes behind groups of blocks, and notes.
// They live in design.canvas (with which devices sit on the canvas and which wires are drawn as signal names), so they
// travel with the design: draft, deploy, history, export.
export const TINTS = { blue: "#3b82c4", green: "#3f9d63", amber: "#d99a2b", purple: "#7d67c9", teal: "#1f9aa5", red: "#cf5b50", grey: "#8a8983" };
export const WIRE_COLORS = ["#e07a3f", "#3b8fd9", "#4caf6e", "#c95fb8", "#d1a52c", "#1fa5a8", "#8c7ae6", "#d9534f", "#6b9e2e", "#5c7cfa"];
export const isAnnot = (id) => id.startsWith("box:") || id.startsWith("note:");

const HUB_ONLY_ENGINES = new Set(["voice", "rtsp", "stream"]);      // block engines that cannot run on a satellite
export const HUB_ONLY = { has: (engine, t) => HUB_ONLY_ENGINES.has(engine) || !!(t && t.hub_only) };

// 0.14: one Wyoming satellite per Voice assistant block; status.voices lists them (block = the design block each is bound to)
export function voiceOf(voice, voices, bid) {
  const vs = voices || (voice ? [voice] : []);
  return vs.find((x) => x.block === bid) || null;
}

export const slug = (x) => (String(x || "").toLowerCase().replace(/[^a-z0-9]+/g, "_").replace(/^_+|_+$/g, "") || "x");
export const widgetFor = (c) => !c ? "fader" : c.kind === "meter" ? "meter" : c.type === "bool" ? "toggle" : c.type === "select" ? "select" : c.type === "trigger" ? "button" : c.type === "text" ? "text" : "fader";
export const fmtVal = (c, v) => v == null ? "–" : typeof v === "boolean" ? (v ? "on" : "off") : typeof v === "number" ? (Math.abs(v) >= 100 ? v.toFixed(0) : v.toFixed(1).replace(/\.0$/, "")) + (c && c.unit ? " " + c.unit : "") : String(v);
