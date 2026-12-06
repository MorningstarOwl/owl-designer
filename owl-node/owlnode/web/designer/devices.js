// Owl Designer: the Devices list (the left panel), and adding a machine by its address.
import { h, useState } from "./lib.js";
import { api } from "./api.js";

// ------------------------------------------------------------------ E1: a machine added by address, with its pairing code
export function AddDeviceDialog({ preset, onClose, onAdded }) {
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

export function DevicesPanel(props) {
  const { machines, run, onAdd } = props;
  return h("div", { className: "devices" },
    h("div", { className: "dh" }, h("h3", null, "Devices"), h("button", { className: "btn", disabled: run, onClick: () => onAdd(null), title: "Add a machine running owl-node, with its pairing code" }, "＋ Add a device…")),
    machines.map((m) => h(MachineItem, { key: m.host, m, ...props })),
    h("p", { className: "help" }, "Click a device to find it on the canvas; drag one in, or ＋, to put it there. Wires between machines travel as AES67 streams by themselves."));
}
