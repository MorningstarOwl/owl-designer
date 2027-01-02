// Owl Designer: what the canvas draws: blocks, boxes, notes, the machine cards, and the routed wires.
import { h, Handle, OwlDevices, OwlWires, Position, RF, useLayoutEffect, useRef } from "./lib.js";
import { fmtDb, portsOf, rtspSummary, streamSummary, TINTS, voiceOf } from "./model.js";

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
    else if (st.ptp && st.ptp.state === "SLAVE") badge = h("span", { className: `badge ${OwlDevices.clockOk(st.ptp) ? "b-ok" : "b-warn"}` }, `PTP ${OwlDevices.clockText(st.ptp)}`.trim());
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
  const room = (b.params || {}).area || "";        // a Nyx's room: what "here" and "the lights" mean (L1)
  return h("div", { className: `node proc ${t.engine === "voice" ? "voice" : ""} ${selected ? "selected" : ""}` },
    h("div", { className: "hd" }, h("b", null, b.label || t.label), badge,
      room ? h("span", { className: "badge b-ok", title: "the room this assistant is in: \"here\" and \"the lights\" mean this" }, room) : null,
      h("span", { className: "host" }, t.type + (b.host ? " @ " + b.host : ""))),
    h("div", { className: "sub" }, t.engine === "rtsp" ? rtspSummary(b.params || {}) : t.engine === "stream" ? streamSummary(b) : t.engine === "voice" ? (vb ? `hears ${vb.mic_node || "nothing"} · replies into ${vb.reply_node || "the default speaker"}` : "Home Assistant voice satellite") : (summary || t.description),
      t.type === "nyx" && room && (b.params || {}).scope === "house" ? " · may reach the house" : null),
    h("div", { className: "ports" }, rows));
}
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
export function Guides({ guides }) {                 // the lines a dragged block snaps to
  const { x, y, zoom } = RF.useViewport();
  if (!guides.length) return null;
  return h("div", { className: "guides" }, guides.map((g_, i) => (g_.h != null ? h("i", { key: i, className: "gh", style: { top: g_.h * zoom + y } }) : h("i", { key: i, className: "gv", style: { left: g_.v * zoom + x } }))));
}

// ------------------------------------------------------------------ machine cards
// One card per machine (cards.js): its header says which machine and how it is; the blocks inside are its devices and
// the processing blocks that run on it. A folded card shows only its inputs and outputs; wires to what it folds away
// end at its edge (the two handles). The header says how wide it is with nothing cut off (onHead): the card is made at
// least that wide (cards.js fit).
function CardNode({ data }) {
  const { card: c, run, onFold, onHead, drop } = data, m = c.m, st = m ? m.status : { level: "ok", chips: [] };
  const n = c.members.filter((b) => b.kind === "proc").length;
  const hd = useRef(null);
  useLayoutEffect(() => {                 // its items do not shrink: the last one's right edge is where the header ends
    const el = hd.current, last = el && el.lastElementChild, card = el && el.parentElement;
    if (!last || !onHead) return;
    onHead(c.host, last.offsetLeft + last.offsetWidth + parseFloat(getComputedStyle(el).paddingRight) + card.offsetWidth - card.clientWidth);
  });
  return h("div", { className: `mcard${c.hub ? " hub" : ""}${c.folded ? " folded" : ""}${drop ? " drop-" + drop : ""} lv-${st.level}` },
    h(Handle, { type: "target", position: Position.Left, id: "in", className: "card-port", isConnectable: false }),
    h(Handle, { type: "source", position: Position.Right, id: "out", className: "card-port", isConnectable: false }),
    h("div", { className: "mcard-hd", ref: hd },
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

export const nodeTypes = { device: DeviceNode, proc: ProcNode, box: BoxNode, note: NoteNode, card: CardNode };

// ------------------------------------------------------------------ wires
// Every wire is routed by wires.js: right angles, around the blocks, parallel wires in lanes. The routes of all wires
// are worked out together (they make room for each other), once per change of the canvas, from what React Flow measured.
export const blockGeometry = (n) => {
  const hb = (n[RF.internalsSymbol] || {}).handleBounds || {}, p = n.positionAbsolute || n.position;
  const ports = {};
  for (const b of hb.source || []) ports["s:" + b.id] = { x: b.x + b.width, y: b.y + b.height / 2 };
  for (const b of hb.target || []) ports["t:" + b.id] = { x: b.x, y: b.y + b.height / 2 };
  return { id: n.id, x: p.x, y: p.y, w: n.width, h: n.height, ports };
};
// how wide a box's title bar is: its text in the title's font, and its padding (designer.css .cbox-hd)
const titleWidths = new Map();
let titleCtx = null;
const titleWidth = (text) => {
  if (titleWidths.has(text)) return titleWidths.get(text);
  if (!titleCtx) { titleCtx = document.createElement("canvas").getContext("2d"); titleCtx.font = `650 13px ${getComputedStyle(document.body).fontFamily}`; }
  const w = titleCtx.measureText(text).width + 2 * 12 + 2;
  titleWidths.set(text, w);
  return w;
};
let routeMemo = { nodes: null, edges: null, sig: "", routes: new Map() };
const routesOf = (s) => {
  if (routeMemo.nodes === s.nodeInternals && routeMemo.edges === s.edges) return routeMemo.routes;
  const ns = [], geo = {};
  for (const n of s.nodeInternals.values()) {
    if (!n.width || !n.height || n.hidden || n.type === "note") continue;
    if (n.type === "box") {                                   // a box is no obstacle, its title bar is (wires.js titleOf)
      const p = n.positionAbsolute || n.position;
      ns.push(OwlWires.titleOf({ id: n.id, x: p.x, y: p.y, w: n.width }, titleWidth((n.data && n.data.title) || "Group")));
      continue;
    }
    const g_ = blockGeometry(n); geo[n.id] = g_; if (n.type !== "card") ns.push(g_);
  }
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
export const edgeTypes = { wire: WireEdge };
