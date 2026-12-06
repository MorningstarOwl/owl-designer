// Owl Designer: the Panels tab: the room's controls as faders, toggles, lists and meters.
import { h, useEffect, useMemo, useRef, useState } from "./lib.js";
import { api } from "./api.js";
import { fmtVal, newId, widgetFor } from "./model.js";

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

export function Panels({ design, update, deployed, live, say }) {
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
