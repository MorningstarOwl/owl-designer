// Owl Designer: the Devices list (the left panel), and adding a machine: one line to paste there, or by its address.
import { h, useState, useEffect, useRef } from "./lib.js";
import { api } from "./api.js";

// ------------------------------------------------------------------ a machine that joins by itself (dsp/join.py)
// The hub makes a one-time pass and the line that holds it; the machine that runs the line says how far it is.
function copyText(text, el) {
  if (navigator.clipboard && window.isSecureContext) return navigator.clipboard.writeText(text);
  const r = document.createRange(), s = window.getSelection();             // http: no clipboard API, the old way works
  r.selectNodeContents(el); s.removeAllRanges(); s.addRange(r);
  return document.execCommand("copy") ? Promise.resolve() : Promise.reject(new Error("copy"));
}
export function AddMachineDialog({ preset, onClose, onAdded, onTv }) {
  const [byAddress, setByAddress] = useState(!!(preset && preset.address));
  const [pass, setPass] = useState(null), [state, setState] = useState(null), [err, setErr] = useState(null);
  const [copied, setCopied] = useState(null), [round, setRound] = useState(0);
  const line = useRef(null);
  useEffect(() => {
    if (byAddress) return undefined;
    let live = true, t = null, done = false;
    setPass(null); setState(null); setErr(null); setCopied(null);
    api("POST", "api/dsp/join", {}).then((p) => {
      if (!live) return;
      setPass(p); setState(p);
      const look = async () => {
        try {
          const s = ((await api("GET", "api/dsp/join")).joins || []).find((j) => j.id === p.id);
          if (!live) return;
          setState(s || { state: "expired" });
          if (s && s.state === "joined" && !done) { done = true; onAdded && onAdded(s); }
          if (!s || done) return;
        } catch (e) { /* the hub is busy or restarting: look again */ }
        if (live) t = setTimeout(look, 2000);
      };
      t = setTimeout(look, 2000);
    }, (e) => live && setErr(e.message));
    return () => { live = false; clearTimeout(t); };
  }, [byAddress, round]);
  if (byAddress) return h(AddDeviceDialog, { preset, onClose, onAdded });
  const st = (state && state.state) || "waiting";
  const copy = () => copyText(pass.line, line.current).then(() => setCopied("Copied"), () => setCopied("Select the line and copy it"));
  const again = h("button", { className: "btn", onClick: () => setRound(round + 1) }, st === "joined" ? "Add another" : "Make a new line");
  const says = {
    waiting: () => [h("span", { className: "spin", key: "s" }), "Waiting for the machine…"],
    installing: () => [h("span", { className: "spin", key: "s" }), h("b", { key: "b" }, state.name), `: ${state.step || "starting"}…`],
    joining: () => [h("span", { className: "spin", key: "s" }), h("b", { key: "b" }, state.name || "The machine"), ": joining…"],
    joined: () => [h("b", { key: "b" }, state.label), " has joined. Its inputs and outputs appear in a few seconds."],
    failed: () => [h("b", { key: "b" }, state.name || "The machine"), `: ${state.error || "it stopped"}. The same line can be pasted again.`],
    expired: () => ["This line has run out."],
  };
  return h("div", { className: "modal-bg", onClick: onClose }, h("div", { className: "modal", style: { width: "min(620px, 100%)" }, onClick: (e) => e.stopPropagation() },
    h("h2", null, "Add a machine"),
    err ? h("p", { className: "chip bad", style: { whiteSpace: "normal", display: "block", padding: 8 } }, err) : null,
    st === "joined" && state.tv ? h("p", { className: "help" }, state.tv === "ready" ? "A TV is on its HDMI. One question is left: which one is it?" : `The TV on its HDMI is not set up: ${state.tv}.`) : null,
    st === "joined" || st === "expired" ? null : [
      h("p", { key: "p", className: "help" }, "Paste this line into a terminal on the new machine (Linux), as the user who plays sound there (it needs curl: sudo apt install curl). It installs Owl, or updates it, asks for that machine's password, and the machine appears here."),
      h("div", { key: "l", className: "joinline" }, h("code", { ref: line, "data-testid": "join-line" }, pass ? pass.line : "…"),
        h("button", { className: "btn primary", disabled: !pass, onClick: copy }, copied === "Copied" ? "Copied" : "Copy"))],
    copied && copied !== "Copied" ? h("p", { className: "help" }, copied) : null,
    pass ? h("p", { className: `joinstate ${st}`, role: "status", "aria-live": "polite" }, says[st]()) : null,
    pass && st === "waiting" ? h("p", { className: "help" }, "For one machine, and for 30 minutes.") : null,
    h("div", { className: "acts" },
      st === "waiting" || st === "expired" ? h("button", { className: "btn", style: { marginRight: "auto" }, onClick: () => setByAddress(true) }, "By its address…") : null,
      st === "joined" || st === "expired" ? again : null,
      st === "joined" && state.tv === "ready" && onTv ? h("button", { className: "btn primary", onClick: () => onTv(state.host) }, "Set up its TV…")
        : h("button", { className: `btn${st === "joined" ? " primary" : ""}`, onClick: onClose }, st === "joined" ? "Done" : "Close"))));
}

// ------------------------------------------------------------------ the TV on a machine's HDMI: which one is it?
// The cable says which input it is in, Home Assistant which TVs and inputs there are; a person says which TV, and only when its inputs have
// names of their own, which input. Adding it puts a Screen block into the running design (POST api/dsp/tv).
const NO_TV = "-";
export function TvDialog({ host, onClose, onAdded, onNetwork }) {
  const [d, setD] = useState(null), [f, setF] = useState(null), [err, setErr] = useState(null), [busy, setBusy] = useState(false), [done, setDone] = useState(null);
  useEffect(() => {
    if (done) return undefined;
    let live = true, t = null;
    const look = async () => {
      try {
        const r = await api("GET", "api/dsp/tv/" + encodeURIComponent(host));
        if (!live) return;
        setD(r); setErr(null);
        if (!r.why) setF((o) => o || { label: `${r.area || r.label} TV`.slice(0, 40), tv: null, input: null, sound: null });
      } catch (e) { if (live) setErr(e.message); }
      if (live) t = setTimeout(look, 3000);
    };
    look();
    return () => { live = false; clearTimeout(t); };
  }, [host, done]);
  const tv = f && d ? f.tv ?? (d.tvs.length ? d.suggested || "" : NO_TV) : "";
  const it = d && d.tvs.find((x) => x.entity === tv), input = it ? f.input ?? (it.input || "") : "";
  const sound = f && d ? f.sound ?? ((d.sounds.find((s) => s.hdmi) || {}).id || "") : "";
  const set = (k, v) => setF((o) => ({ ...o, [k]: v }));
  const add = async () => {
    setBusy(true); setErr(null);
    try { const r = await api("POST", "api/dsp/tv", { host, label: f.label.trim(), tv: it ? tv : "", tv_input: input, sound: sound || null }); setDone(f.label.trim()); onAdded && onAdded(r); }
    catch (e) { setErr(e.message); }
    setBusy(false);
  };
  const box = (...kids) => h("div", { className: "modal-bg", onClick: onClose }, h("div", { className: "modal", style: { width: "min(460px, 100%)" }, onClick: (e) => e.stopPropagation() }, ...kids));
  const bad = err ? h("p", { className: "chip bad", style: { whiteSpace: "normal", display: "block", padding: 8 } }, err) : null;
  if (done) return box(h("h2", null, done), h("p", { className: "help" }, "Ready. Choose what it shows on the Network page, under Video."),
    h("div", { className: "acts" }, h("button", { className: "btn", onClick: onNetwork }, "Open the Network page"), h("button", { className: "btn primary", onClick: onClose }, "Done")));
  if (!f || d.why) return box(h("h2", null, "Which TV is this?"), bad, h("p", { className: "joinstate", role: "status" }, d && d.why ? `${d.why[0].toUpperCase()}${d.why.slice(1)}.` : [h("span", { className: "spin", key: "s" }), "Asking the machine…"]),
    h("div", { className: "acts" }, h("button", { className: "btn", onClick: onClose }, "Close")));
  const c = d.connected, other = d.tvs.length && tv === "";
  return box(h("h2", null, "Which TV is this?"), bad,
    h("p", { className: "help" }, c ? `${d.label} is connected to ${c.name ? `"${c.name}"` : "a TV"}${c.input ? `, in its HDMI ${c.input}` : ""}.` : `Nothing is plugged into ${d.label}'s HDMI right now.`),
    h("label", { htmlFor: "tv-ha" }, "TV in Home Assistant"),
    d.ha_error ? h("p", { className: "help" }, `Home Assistant can't be asked (${d.ha_error}). The TV works without it, but does not turn on by itself.`)
      : h("select", { id: "tv-ha", value: tv, disabled: busy, onChange: (e) => setF((o) => ({ ...o, tv: e.target.value, input: null })) },
        other ? h("option", { value: "", disabled: true }, "Choose…") : null,
        d.tvs.map((x) => h("option", { key: x.entity, value: x.entity, disabled: !!x.used_by }, x.name + (x.used_by ? ` (is ${x.used_by})` : ""))),
        h("option", { value: NO_TV }, "Not in Home Assistant")),
    it && !it.input ? [h("label", { key: "l", htmlFor: "tv-input" }, "Its input"),
      it.inputs.length ? h("select", { key: "s", id: "tv-input", value: input, disabled: busy, onChange: (e) => set("input", e.target.value) },
        h("option", { value: "" }, c && c.input ? `Choose the name of HDMI ${c.input}…` : "Choose…"), it.inputs.map((x) => h("option", { key: x, value: x }, x)))
        : h("p", { key: "p", className: "help" }, "The TV lists its inputs only while it is on. Turn it on, or go on without: it is then turned on, but not switched to this input.")] : null,
    it && it.input ? h("p", { className: "help" }, `It is turned on and switched to ${it.input} when a picture is chosen for it or cast to it.`) : null,
    h("label", { htmlFor: "tv-sound" }, "Sound comes out of"),
    h("select", { id: "tv-sound", value: sound, disabled: busy, onChange: (e) => set("sound", e.target.value) },
      d.sounds.map((s) => h("option", { key: s.id, value: s.id }, s.hdmi ? `The TV (${s.label})` : s.label)), h("option", { value: "" }, "Nothing yet")),
    h("label", { htmlFor: "tv-name" }, "Name"),
    h("input", { id: "tv-name", type: "text", value: f.label, maxLength: 40, disabled: busy, onChange: (e) => set("label", e.target.value) }),
    d.programs.moonlight ? null : h("p", { className: "help" }, "Moonlight is not installed there, so this TV can't show computers yet."),
    h("div", { className: "acts" }, h("button", { className: "btn", onClick: onClose }, "Cancel"),
      h("button", { className: "btn primary", disabled: busy || !f.label.trim() || other, onClick: add }, busy ? "Adding…" : "Add this TV")));
}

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
    h("h2", null, "Add a machine by its address"),
    h("p", { className: "help" }, "For a machine where owl-node is installed already. Its inputs and outputs join the Devices list."),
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

function MachineItem({ m, run, onCanvas, sel, view, setView, transportOn, setDevice, focusIds, showDevice, dragFrom, adopt, onAdd, onRemove, onTv }) {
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
      !run && m.book && m.book.added && m.book.ok && m.book.tv && m.book.tv.connected && m.book.tv.programs && !m.book.screen
        ? h("button", { className: "btn settv", onClick: () => onTv(m.host), title: "A TV is on this machine's HDMI, and not in the design yet" }, `▣ Set up ${m.book.tv.connected.name || "its TV"}…`) : null,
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
    h("div", { className: "dh" }, h("h3", null, "Devices"), h("button", { className: "btn", disabled: run, onClick: () => onAdd(null), title: "Another computer or Raspberry Pi of the house: one line to paste there" }, "＋ Add a machine…")),
    machines.map((m) => h(MachineItem, { key: m.host, m, ...props })),
    h("p", { className: "help" }, "Click a device to find it on the canvas; drag one in, or ＋, to put it there. Wires between machines travel as AES67 streams by themselves."));
}
