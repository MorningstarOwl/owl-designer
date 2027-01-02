// Owl Designer: the designer page itself: its state, the toolbar, the canvas and the panels beside it.
import { Background, Controls, Flow, h, MarkerType, OwlCards, OwlDevices, OwlWires, React, RF, useCallback, useEffect, useMemo, useReactFlow, useRef, useState } from "./lib.js";
import { api, lsGet, lsSet, useLive } from "./api.js";
import { ago, designDiff, fmtDb, isAnnot, newId, portsOf, samePictures, sameSeen, seenOf, tapName, TINTS, typedLinks, uniqueWires, WIRE_COLORS, withHidden } from "./model.js";
import { checkDesign, CheckList, machineIssues } from "./check.js";
import { InjectPanel, ListenRow, ProbePanel, ProbePlayer } from "./probe.js";
import { blockGeometry, edgeTypes, Guides, nodeTypes } from "./canvas.js";
import { AnnotInfo, DeviceInfo, Inspector, SignalPick, SignalRow, WireInfo } from "./inspector.js";
import { AddMachineDialog, DevicesPanel, TvDialog } from "./devices.js";
import { BlockPopover, DesignMenu, EngineDown, EventsList, PlanModal, Pop, ViewMenu } from "./menus.js";
import { Panels } from "./panels.js";

// ------------------------------------------------------------------ app
export function App() {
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
  const [haAreas, setHaAreas] = useState(null);         // api/dsp/ha/areas: Home Assistant's rooms (Check: is a Nyx's room real?)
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
  // Home Assistant's rooms: Check asks whether a Nyx stands in a room that exists, and the Room field picks from them.
  // A failure leaves `haAreas` null and Check then says nothing about rooms rather than something untrue.
  useEffect(() => {
    let stop = false;
    const loadAreas = () => api("GET", "api/dsp/ha/areas")
      .then((r) => { if (!stop) setHaAreas((r.areas || []).map((a) => a.name)); }, () => { if (!stop) setHaAreas(null); });
    loadAreas();
    const t = setInterval(loadAreas, 120000);
    return () => { stop = true; clearInterval(t); };
  }, []);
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
  const putDraft = (nd) => api("PUT", "api/dsp/draft", { draft: { ...nd, based_on: nd.based_on || { name: deployedRef.current && deployedRef.current.name, deployed_at: deployedAtRef.current }, saved_at: Date.now() / 1000 } });
  const save = (nd) => { clearTimeout(saveT.current); saveT.current = setTimeout(() => { putDraft(nd).catch(() => {}); }, 800); };
  // A camera's link pasted here goes to the hub, and its stand-in takes its place on the canvas: before a deploy is planned
  // (the running design then compares equal to the canvas) and before an export. Not while it is being typed. -> the design
  const hideLinks = async () => {
    const d = designRef.current;
    if (!typedLinks(d, types).length) return d;
    clearTimeout(saveT.current);
    const r = await putDraft(d);
    setDesign((x) => withHidden(x, r.hidden, d));
    return withHidden(d, r.hidden, d);
  };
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
  const deployedAtRef = useRef(undefined);             // undefined: the engine's status is not known yet; null: nothing is deployed
  useEffect(() => {
    if (!status) return;
    if (deployedAtRef.current === undefined) deployedAtRef.current = status.deployed_at || null;       // what ran when this page was opened
    const prev = deployedAtRef.current; deployedAtRef.current = deployedAt ?? prev;
    if (deployedAt == null || prev === deployedAt) return;
    (async () => {
      try {
        const d = await api("GET", "api/dsp/design");
        const before = deployedRef.current || { name: d.design && d.design.name, blocks: [], wires: [] };      // the hub's first design
        const c = designRef.current, empty = !c || !(c.blocks || []).length && !(c.wires || []).length;
        setDeployed(d.deployed ? d.design : null);
        if (!d.deployed || !designDiff(designRef.current, d.design).length) return;      // what the canvas shows (our own deploy)
        if (samePictures(d.design, before)) {           // only a TV was switched: the engine has put that into the draft too (deploy.py route_picture)
          const dr = (await api("GET", "api/dsp/draft")).draft;
          if (dr && dr.wires && dr.based_on && dr.based_on.deployed_at === deployedAt && samePictures(dr, designRef.current)) { setDesign(opened(dr)); return; }
        }
        if (empty || !designDiff(c, before).length) { setDesign(opened({ ...d.design, based_on: { name: d.design.name, deployed_at: deployedAt } })); setPositions({}); setFlowKey((k) => k + 1); }
        else setNotice({ kind: "moved", name: d.design && d.design.name, at: deployedAt });
      } catch (e) {}
    })();
  }, [deployedAt, !status]);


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
  const hubRuns = useMemo(() => { const n = inv && inv.blocks.find((b) => b.source === "nmos" && b.is_hub); return (n && n.status) || {}; }, [inv]);
  const machines = useMemo(() => (inv && design ? OwlDevices.machines({ hub: inv.hub, devices: blocks.filter((b) => b.kind === "device").concat(drawer), designBlocks: design.blocks || [],
    book: book && book.nodes, sats: inv.satellites, hubVersion: hubRuns.version || null, hubBuild: hubRuns.build || null }) : []), [blocks, drawer, design, book, inv, hubRuns]);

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
  const reTick = () => { if (!tickT.current) tickT.current = requestAnimationFrame(() => { tickT.current = null; setDimsTick((t) => t + 1); }); };
  // how wide each card's header is with nothing cut off (CardNode measures it): a card is never narrower (cards.js fit)
  const headW = useRef({});
  const head = (host) => headW.current[host] || 0;
  const onHead = useCallback((host, w) => { if (Math.abs((headW.current[host] || 0) - w) >= 1) { headW.current[host] = w; reTick(); } }, []);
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
      size[c.host] = OwlCards.fit(ns.map((n) => ({ ...pos[n.id], w: n.w, h: n.h })), head(c.host));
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
    const rel = {}, cardSize = {}, openSize = {};
    for (const c of cardList) {
      if (c.folded) {                                   // only its inputs and outputs, one under the other
        const cp = OwlCards.compact(c.members.filter((b) => b.kind !== "proc").map((b) => ({ id: b.id, ...sizeOf(b), side: sideOfBlock(b), label: b.label || "" })), head(c.host));
        for (const b of c.members) rel[b.id] = cp.pos[b.id] || L[b.id] || { x: OwlCards.C.pad, y: OwlCards.C.head };
        cardSize[c.host] = { w: cp.w, h: cp.h };
        // ... and how big it is unfolded: what was drawn in it then (a box, a note) folds with it
        openSize[c.host] = OwlCards.fit(c.members.filter((b) => L[b.id]).map((b) => ({ ...L[b.id], ...sizeOf(b) })), head(c.host));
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
      cardSize[c.host] = openSize[c.host] = OwlCards.fit(rects, head(c.host));
    }
    const stored = {}; for (const c of cardList) { const q = L[c.id]; if (q) stored[c.host] = q; }
    const at = (sz) => OwlCards.stack(cardList.map((c) => ({ host: c.host, ...sz[c.host] })), stored);
    const cardPos = at(cardSize), openPos = cardList.some((c) => c.folded) ? at(openSize) : cardPos;
    return { rel, cardSize, cardPos, open: cardList.map((c) => ({ host: c.host, ...openPos[c.host], ...openSize[c.host] })) };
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
    // a box or a note in a card (cards.js holder) folds with it: hidden while the card is folded, as its blocks are
    const foldsAway = (a, p) => { const host = OwlCards.holder({ ...p, w: a.w, h: a.h }, geom.open); return !!host && !!folded[host]; };
    for (const bx of cv.boxes || []) { const p = positions[bx.id] || layout[bx.id] || { x: 0, y: 0 };
      annots.push({ id: bx.id, type: "box", position: p, style: { width: bx.w, height: bx.h }, zIndex: -1, hidden: foldsAway(bx, p),
        draggable: !run, deletable: !run, dragHandle: ".cbox-hd", selected: selNodes.includes(bx.id), data: { title: bx.title, color: bx.color, run } }); }
    for (const nt of cv.notes || []) { const p = positions[nt.id] || layout[nt.id] || { x: 0, y: 0 };
      annots.push({ id: nt.id, type: "note", position: p, style: { width: nt.w, height: nt.h }, hidden: foldsAway(nt, p),
        draggable: !run, deletable: !run, selected: selNodes.includes(nt.id), data: { text: nt.text, color: nt.color, run } }); }
    const cards = cardList.map((c) => {
      const dz = dropCard && dropCard.host === c.host ? dropCard : null;
      return sized({ id: c.id, type: "card", position: geom.cardPos[c.host], style: { width: geom.cardSize[c.host].w, height: geom.cardSize[c.host].h }, zIndex: -2,
        draggable: false, selectable: false, deletable: false, focusable: false,
        data: { card: c, run, onFold: () => setFold(c.host, !c.folded), onHead, drop: dz ? (dz.ok ? "ok" : "no") : null, why: dz && dz.why } });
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
        if (!c.id.startsWith("card:") && !isAnnot(c.id) && (!o || Math.abs(o.width - d.width) > 0.5 || Math.abs(o.height - d.height) > 0.5)) reTick();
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
  // a port that takes only one kind of thing: a Nyx cast's picture and the Screen's input for it
  const portOnly = (bid, pid) => {
    const b = blocks.find((x) => x.id === bid); if (!b || b.kind !== "proc") return null;
    const ps = portsOf(types[b.type], b.params), p = ps.inputs.concat(ps.outputs).find((x) => x.id === pid); return (p && p.only) || null; };
  const portMedia = (bid, pid) => {
    const b = blocks.find((x) => x.id === bid); if (!b) return null;
    if (b.kind === "proc") { const ps = portsOf(types[b.type], b.params); const p = ps.inputs.concat(ps.outputs).find((x) => x.id === pid); return p ? p.media : "audio"; }
    const p = b.inputs.concat(b.outputs).find((x) => x.id === pid); return p ? p.media : null; };
  const isValidConnection = useCallback((c) => {
    if (run || !c.sourceHandle || !c.targetHandle || c.source === c.target) return false;
    const sm = portMedia(c.source, c.sourceHandle), tm = portMedia(c.target, c.targetHandle);
    return !!sm && !!tm && (sm === tm || sm === "other" || tm === "other") && portOnly(c.source, c.sourceHandle) === portOnly(c.target, c.targetHandle);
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
    if (!isValidConnection({ source: sb, sourceHandle: sp, target: tb, targetHandle: tp })) return say("That signal does not fit this input (audio and video do not mix; a phone's picture goes into a Screen's Nyx cast input)", true);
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

  // ---- "Open in the designer" from the Network tab (routing.html, in the iframe): it posts {type: "owl:open-wire", wire}
  // for a wire a locked patch carries. Switch to Design, select the wire, frame its two ends (the card, when an end is
  // folded away) once the canvas has laid them out, and answer {type: "owl:open-wire:ok", wire} so the page closes its
  // dialog. Same origin only; a wire the draft does not have gets no answer (the page then says where to look).
  // The message comes while the canvas is unmounted, when `rf` is React Flow's stand-in whose fitView does nothing, so
  // the tries read rf and the blocks from `canvasNow`, which every render updates.
  const openWire = useRef(null), canvasNow = useRef(null);
  canvasNow.current = { rf, blocks, foldedAway };
  openWire.current = (id) => {
    const w = ((designRef.current || {}).wires || []).find((x) => x.id === id);
    if (!w) return false;
    setMode("design");
    setSel({ kind: "edge", id: w.id });
    const ends = [w.from, w.to].map((r) => r.split("|")[0]);
    let tries = 0;
    // wait until every block on the canvas is measured (what the first lay-out by card of an older design waits for,
    // which then fits all cards ~80 ms later, animated for 350 ms), let that settle, then frame the ends
    const frameEnds = () => {
      const { blocks, foldedAway } = canvasNow.current, have = rfStore.getState().nodeInternals;
      const ids = [...new Set(ends.map((bid) => {
        const b = blocks.find((x) => x.id === bid);
        return have.has(bid) ? bid : b && b.card && have.has(OwlCards.id(b.card)) ? OwlCards.id(b.card) : null;
      }).filter(Boolean))];
      const measured = ids.length && ids.every((x) => have.get(x).width)
        && blocks.every((b) => foldedAway.has(b.id) || !have.has(b.id) || have.get(b.id).width);
      if (!measured && ++tries < 40) return void setTimeout(frameEnds, 100);
      if (ids.length) setTimeout(() => canvasNow.current.rf.fitView({ nodes: ids.map((x) => ({ id: x })), duration: 300, padding: 0.4, maxZoom: 1.1 }), 600);
    };
    setTimeout(frameEnds, 100);
    return true;
  };
  useEffect(() => {
    const on = (e) => {
      if (e.origin !== location.origin || !e.data || e.data.type !== "owl:open-wire" || typeof e.data.wire !== "string") return;
      if (openWire.current(e.data.wire) && e.source) e.source.postMessage({ type: "owl:open-wire:ok", wire: e.data.wire }, location.origin);
    };
    window.addEventListener("message", on);
    return () => window.removeEventListener("message", on);
  }, []);

  // ---- deploy / rollback
  // ---- deploy / rollback
  const doPlan = async () => {
    setBusy(true);
    try {
      const design = await hideLinks().catch(() => designRef.current);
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
      setDeployed(withHidden(design, r.hidden, design)); setDeployedAt(st.deployed_at || null); setNotice(null);
      update((d) => ({ ...withHidden(d, r.hidden, design), based_on: { name: d.name, deployed_at: st.deployed_at } }));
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
  const exportDesign = async () => {
    let d; try { d = await hideLinks(); } catch (e) { return say(`Not exported: the hub did not take the camera's link (${e.message})`, true); }
    const { based_on, ...rest } = d;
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
  const checks = checkDesign(design, { types, inv, nodes: nodesList, geo: mode === "design" || mode === "run" ? placed() : null, name: blockName, remove: removeIds, now: inv.time || Date.now() / 1000, areas: haAreas });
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
    pop && pop.name === "add" && h(AddMachineDialog, { preset: pop.preset, onClose: closePop, onAdded: () => { loadBook(); setTimeout(() => setFlowKey((k) => k + 1), 3500); }, onTv: (host) => setPop({ name: "tv", host }) }),
    pop && pop.name === "tv" && h(TvDialog, { key: pop.host, host: pop.host, onClose: closePop, onAdded: loadBook, onNetwork: () => { closePop(); setMode("routing"); } }),
    h("div", { className: "main", style: noticeBar || stripH ? { top: `calc(var(--toph, 49px) + ${stripH + (noticeBar ? 56 : 0)}px)` } : null },
      cm && h("div", { className: `side${sheet === "palette" ? "" : " hidden"}` },
        h(DevicesPanel, { machines, run, onCanvas, sel, view, setView, transportOn, setDevice, focusIds, showDevice, dragFrom, adopt: adoptDevice,
          onAdd: (preset) => setPop({ name: "add", preset }), onRemove: removeMachine, onTv: (host) => setPop({ name: "tv", host }) })),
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
        selBlock && selBlock.kind === "proc" && h(Inspector, { b: selBlock, t: types[selBlock.type], design, types, run, deployed: !!deployedName, voice: status && status.voice, voices: status && status.voices, sounds, say, setParam, setLabel, setHost, hub: inv.hub, sats: Object.values(inv.satellites || {}), liveSet, proc: status && status.procs && status.procs[selBlock.id], sums: fanIn[selBlock.id],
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
      mode === "routing" && h("div", { className: "page", style: { padding: 0 } }, h("iframe", { src: "routing", title: "Network" })),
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
