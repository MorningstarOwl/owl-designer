// Owl Designer: the toolbar's menus and the deploy plan; the page shown when the engine does not answer.
import { h, React, useEffect, useRef, useState } from "./lib.js";
import { api } from "./api.js";
import { CheckList } from "./check.js";

// the engine (dsp role) does not answer: say what to fix, for the hub install and for the Home Assistant add-on (F1)
export function EngineDown({ err }) {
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
export function Pop({ anchor, onClose, className, align, children }) {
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
export function BlockPopover({ palette, run, add, addBox, addNote, dragFrom, close }) {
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

export function ViewMenu({ view, setView, nHidden, hosts }) {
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

export function DesignMenu({ design, update, run, exportDesign, importDesign, openFromHistory, deployedAt, sounds, loadSounds, say }) {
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

export function EventsList({ events }) {
  return h("div", { className: "events" }, h("h3", null, "Events"),
    events.length ? events.map((e, i) => h("div", { key: i }, h("time", null, new Date(e.time * 1000).toLocaleString([], { month: "short", day: "numeric", hour: "2-digit", minute: "2-digit", second: "2-digit" })), " ", e.msg))
      : h("p", { className: "help" }, "Nothing has happened since the engine started."));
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

export function PlanModal({ plan, onClose, onApply, busy, designChanges, checks, onFix, run }) {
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
