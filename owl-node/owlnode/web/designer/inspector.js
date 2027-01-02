// Owl Designer: the inspector (the right panel): what is selected, a block, a device, a wire, a box or a note, and its settings.
import { h, OwlDevices, React, useEffect, useRef, useState } from "./lib.js";
import { api } from "./api.js";
import { ago, fmtDb, HUB_ONLY, isHidden, portsOf, rtspHost, screenChoices, slug, TINTS, voiceOf } from "./model.js";

export function AnnotInfo({ a, kind, run, set, remove }) {
  return h("div", { className: "insp" },
    h("h3", null, kind === "box" ? "Group box" : "Note"),
    kind === "box" ? [h("label", { key: "l" }, "Title"), h("input", { key: "i", type: "text", value: a.title || "", onChange: (e) => set("title", e.target.value) })]
      : [h("label", { key: "l" }, "Text"), h("textarea", { key: "i", rows: 9, value: a.text || "", onChange: (e) => set("text", e.target.value) })],
    h("label", null, "Colour"),
    h("div", { className: "swatches" }, Object.keys(TINTS).map((k) => h("button", { key: k, className: a.color === k ? "on" : "", style: { background: TINTS[k] }, title: k, onClick: () => set("color", k) }))),
    h("p", { className: "help" }, kind === "box" ? "Drag the title to move the box with everything in it; drag an edge to resize it. Organize keeps the blocks of a box together and fits the box around them. A box changes nothing in the room."
      : "Drag it anywhere; drag an edge to resize it. A note inside a box moves with the box."),
    !run && h("button", { className: "btn danger", onClick: remove, style: { marginTop: 8 } }, kind === "box" ? "Delete box (keeps the blocks)" : "Delete note"));
}
// a wire drawn as a signal name: nothing changes for the engine, the canvas shows a tag on both ports instead of a line
export function SignalRow({ name, defName, run, set }) {
  return h("div", { className: "insp" },
    h("label", { className: "row", style: { marginTop: 8 } }, h("input", { type: "checkbox", checked: name != null, onChange: (e) => set(e.target.checked ? defName : null) }), "Show as a signal name (no line)"),
    name != null ? h("input", { type: "text", value: name, placeholder: "signal name", onChange: (e) => set(e.target.value) }) : null,
    h("p", { className: "help" }, "For long runs and loops: the wire stays and deploys the same, but the canvas shows a name tag on both ports instead of drawing it. Other inputs can pick the name up: select a block, Signals."));
}
export function SignalPick({ inputs, named, connect }) {
  if (!named.length || !inputs.length) return null;
  return h("div", { className: "insp" },
    h("h3", null, "Signals"),
    inputs.map((p) => h("div", { key: p.id, className: "row", style: { marginBottom: 4 } }, h("span", { style: { width: 90, overflow: "hidden", textOverflow: "ellipsis", whiteSpace: "nowrap", fontSize: 12 } }, p.label),
      h("select", { value: "", onChange: (e) => { if (e.target.value !== "") connect(named[Number(e.target.value)], p.id); } },
        h("option", { value: "" }, "— connect a signal —"), named.map((n, i) => h("option", { key: i, value: i }, n.name || "signal"))))),
    h("p", { className: "help" }, "Connects a named signal to an input without drawing a wire across the canvas."));
}

function TextParam({ value, secret, onChange }) {
  const [show, setShow] = useState(false);
  if (secret && isHidden(value)) return h("div", null,
    h("input", { type: "password", value: "", placeholder: "saved on the hub: paste a new link to replace it", autoComplete: "off", spellCheck: false, onChange: (e) => onChange(e.target.value.trim()) }),
    h("p", { className: "help" }, `The link of ${rtspHost(value)} is kept on the hub and not shown again: it holds the camera's password or token.`));
  return h("div", null,
    h("input", { type: secret && !show ? "password" : "text", value, autoComplete: "off", spellCheck: false, onChange: (e) => onChange(e.target.value.trim()) }),
    secret ? h("label", { className: "row", style: { margin: "4px 0 0", fontSize: 11 } }, h("input", { type: "checkbox", checked: show, onChange: (e) => setShow(e.target.checked) }), "show (it holds the camera's password or token)") : null);
}

// the camera's video through the hub's MediaMTX (WHEP, relayed by the controller like the Routing page's previews)
function RtspPreview({ b, deployed }) {
  const [state, setState] = useState(null);
  const vref = useRef(null), pcRef = useRef(null);
  const stop = () => { if (pcRef.current) pcRef.current.close(); pcRef.current = null; setState(null); };
  useEffect(() => stop, [b.id]);
  const start = async () => {
    stop(); setState("connecting…");
    const pc = pcRef.current = new RTCPeerConnection();
    pc.addTransceiver("video", { direction: "recvonly" }); pc.addTransceiver("audio", { direction: "recvonly" });
    pc.ontrack = (e) => { if (vref.current && e.track.kind === "video") vref.current.srcObject = e.streams[0] || new MediaStream([e.track]); };
    pc.onconnectionstatechange = () => setState(pc.connectionState === "connected" ? "live (WebRTC from the hub)" : pc.connectionState);
    try {
      await pc.setLocalDescription(await pc.createOffer());
      await new Promise((r) => { if (pc.iceGatheringState === "complete") return r(); pc.addEventListener("icegatheringstatechange", () => pc.iceGatheringState === "complete" && r()); setTimeout(r, 1500); });
      const res = await fetch(`api/whep/owl-cam-${b.id}`, { method: "POST", headers: { "Content-Type": "application/sdp" }, body: pc.localDescription.sdp });
      if (!res.ok) throw new Error(res.status === 404 ? "the hub is not pulling this camera (deploy first; video on?)"
        : res.status === 400 ? "this browser cannot receive the camera's codec over WebRTC (H.265 cameras: most browsers need H.264 here). The camera still plays on video receivers; for a preview, use the camera's lower-resolution H.264 stream if it has one"
        : `WHEP HTTP ${res.status}`);
      await pc.setRemoteDescription({ type: "answer", sdp: await res.text() });
    } catch (e) { setState("preview failed: " + e.message); }
  };
  const p_ = b.params || {};
  if (p_.video === false || !p_.url) return null;
  return h("div", { className: "kv", style: { marginTop: 10 } }, h("h3", null, "Video"),
    state ? h("video", { ref: vref, autoPlay: true, muted: true, playsInline: true, controls: false, style: { width: "100%", borderRadius: 6, background: "#000", aspectRatio: "16/9" } }) : null,
    h("div", { className: "row", style: { marginTop: 6 } },
      state ? h("button", { className: "btn", onClick: stop }, "Stop preview") : h("button", { className: "btn", disabled: !deployed, onClick: start }, "▶ Preview"),
      h("span", { className: "help" }, state || (deployed ? "" : "deploy to preview"))),
    h("p", { className: "help" }, "Wire the video output to a node's video receiver to show the camera there. A browser shows H.265 cameras only where it can decode H.265."));
}

function VoiceInfo({ b, voice: primary, voices }) {
  const [note, setNote] = useState(null);
  if (!primary) return h("p", { className: "help" }, "The voice satellite is not running in the dsp role (OWL_VOICE off?).");
  const bound = voiceOf(primary, voices, b.id);
  const v = bound || primary;
  const mine = !!bound;
  const port = (b.params && b.params.port) || 10700;
  const forget = async () => {
    if (!confirm(`Forget Home Assistant's address ${v.ha_ip}? The next Home Assistant that connects is trusted instead.`)) return;
    try { await api("POST", "api/dsp/voice/forget", { block: b.id }); setNote("Forgotten: the next Home Assistant to connect is pinned."); }
    catch (e) { setNote(e.message); }
  };
  return h("div", { className: "kv", style: { marginTop: 10 } },
    h("h3", null, "Voice assistant now"),
    mine ? null : h("p", { className: "chip warn", style: { whiteSpace: "normal" } }, v.wired_by === "guess" ? "The running design has no Voice assistant block, so the assistant guesses its mic. Deploy this design to make these wires the real ones." : `Deploy to start this assistant (Wyoming on port ${port}) with these wires.`),
    mine ? h("div", null, h("b", null, "Wyoming: "), `port ${v.port}${v.satellite ? ` · in HA as “${v.name}”` : ""}`) : null,
    h("div", null, h("b", null, "Hears: "), v.mic_node || "nothing (wire a source into listen)"), h("div", null, h("b", null, "Replies into: "), v.reply_node || "the default speaker"),
    h("div", null, h("b", null, "Home Assistant: "), v.ha, v.ha_peer ? ` (${v.ha_peer})` : ""),
    v.ha_ip ? h("div", null, h("b", null, "Answers only: "), [v.ha_ip, ...(v.ha_allow || [])].join(", "),
      v.ha !== "connected" ? h("button", { className: "btn", style: { marginLeft: 8, padding: "1px 8px", fontSize: 12 }, title: "Home Assistant moved to another address", onClick: forget }, "Forget") : null) : null,
    note ? h("div", { className: "help" }, note) : null,
    h("div", null, h("b", null, "Wake word: "), v.wake ? `on (“${v.wake_word || "chosen in HA"}”, ${v.wake_detections || 0} detections)` : "off (push-to-talk only)"),
    v.last_text ? h("div", null, h("b", null, "Last heard: "), v.last_text) : null,
    v.last_error ? h("div", { style: { color: "var(--bad)" } }, h("b", null, "Last error: "), v.last_error) : null,
    h("p", { className: "help" }, "The wake word and the pipeline are chosen in Home Assistant (Settings → Voice assistants). Push to talk and the wake-word switch are on the Panels page and in HA. Another room's assistant: a second Voice assistant block with its own Wyoming port (add it in HA by the hub's address and that port)."));
}

function PhoneInfo({ b, deployed, say }) {
  const [there, setThere] = useState(null);        // null = not asked yet, else the /health answer (or false)
  const [when, setWhen] = useState(null);
  const [text, setText] = useState("");
  const [last, setLast] = useState(null);          // what the phone answered to the last announcement
  const [busy, setBusy] = useState(false);
  const check = async () => {
    try {
      const r = await api("GET", `api/dsp/phone/${encodeURIComponent(b.id)}`);
      setThere(r.health || false);
      setWhen(Date.now());
    } catch (e) {
      setThere(false);
      setWhen(Date.now());
      setLast({ err: e.message });
    }
  };
  useEffect(() => { check(); }, [b.id]);
  const send = async () => {
    const msg = text.trim();
    if (!msg) return;
    setBusy(true);
    try {
      const r = await api("POST", "api/dsp/announce", { block: b.id, text: msg });
      setLast({ ok: `The phone took it${r.phone && r.phone.queued ? ` (“${r.phone.queued}”)` : ""}.` });
      setText("");
    } catch (e) {
      setLast({ err: e.message });                // the phone's own words: 503 "her voice loop isn't running"
    } finally {
      setBusy(false);
    }
  };
  const addr = (b.params || {}).address || "";
  return h("div", { className: "kv", style: { marginTop: 10 } },
    h("h3", null, "The phone now"),
    !addr ? h("p", { className: "chip warn", style: { whiteSpace: "normal" } },
      "No address: set the phone's address above (host:port of its API, 8370 by default) and this block can make her speak on it.")
      : h("div", null, h("b", null, "At: "), addr, " · ",
        there === null ? "asking…" : there ? h("span", { className: "badge b-ok" }, "here") : h("span", { className: "badge b-bad" }, "not answering"),
        when ? h("span", { className: "help", style: { marginLeft: 8 } }, `checked ${ago(when)}`) : null,
        h("button", { className: "btn", style: { marginLeft: 8, padding: "1px 8px", fontSize: 12 }, onClick: check }, "Check again")),
    there && h("div", null, h("b", null, "Build: "), there.version || "?",
      there.battery && there.battery.level != null ? ` · battery ${there.battery.level}%${there.battery.status === "charging" ? ", charging" : ""}` : "",
      there.uptime_s != null ? ` · up ${Math.floor(there.uptime_s / 3600)} h` : ""),
    h("label", { style: { marginTop: 8 } }, "Say something on the phone"),
    h("div", { className: "row", style: { display: "flex", gap: 6 } },
      h("input", { type: "text", value: text, maxLength: 300, placeholder: "up to 300 characters",
                   onChange: (e) => setText(e.target.value), onKeyDown: (e) => { if (e.key === "Enter") send(); } }),
      h("button", { className: "btn primary", disabled: !deployed || busy || !text.trim(), title: deployed ? "" : "Deploy first", onClick: send },
        busy ? "…" : "▶ Say it")),
    last ? h("p", { className: last.err ? "chip bad" : "chip ok", style: { whiteSpace: "normal" } }, last.err || last.ok) : null,
    h("p", { className: "help" }, "The block sends the sentence with the phone's announce token (the least-privileged one: it can make her speak and nothing else). If the phone says “her voice loop isn't running”, the app's voice loop is asleep — that is the phone answering, not the hub."));
}

function FaceInfo({ b, deployed }) {
  const [mine, setMine] = useState(undefined);     // undefined = not asked, null = not beating
  useEffect(() => {
    let stop = false;
    const look = async () => {
      try {
        const r = await api("GET", "api/dsp/clients");
        const c = (r.clients || []).find((x) => x.block === b.id);
        if (!stop) setMine(c || null);
      } catch (e) {
        if (!stop) setMine(null);
      }
    };
    look();
    const t = setInterval(look, 15000);
    return () => { stop = true; clearInterval(t); };
  }, [b.id]);
  return h("div", { className: "kv", style: { marginTop: 10 } },
    h("h3", null, "The screen now"),
    mine === undefined ? h("p", { className: "help" }, "asking…")
      : mine ? h("div", null, h("b", null, "Here: "), `${mine.app || "a client"} on ${mine.host || "?"}`, " · ",
        mine.stale ? h("span", { className: "badge b-warn" }, `quiet ${mine.age_s} s`) : h("span", { className: "badge b-ok" }, `beating ${mine.age_s} s ago`))
        : h("p", { className: "help" }, "Not asking (the screen is off, or it has no OWL_AVATAR_BLOCK yet). It takes its parameters from this block when it does."),
    !b.params || !b.params.nyx ? h("p", { className: "chip warn", style: { whiteSpace: "normal" } }, "No Nyx named: this screen follows the primary assistant by default.") : null,
    h("p", { className: "help" }, "The face asks this block what it should be: which Nyx it belongs to, which alarm block rings, which entity carries her mood. Change it here, then restart the face (or it picks the change up within half a minute for the next start)."));
}

function AreaSelect({ value, onChange, label }) {
  const [areas, setAreas] = useState(null);        // null = asking, [] = Home Assistant has none to give
  const [err, setErr] = useState("");
  const [busy, setBusy] = useState(false);
  const load = async (fresh) => {
    setBusy(true);
    try {
      const r = await api("GET", "api/dsp/ha/areas" + (fresh ? "?fresh=1" : ""));
      setAreas(r.areas || []);
      setErr("");
    } catch (e) {
      setAreas([]);
      setErr(e.message);
    } finally {
      setBusy(false);
    }
  };
  useEffect(() => { load(false); }, []);
  const list = areas || [];
  const known = list.some((a) => a.name === value);
  return h("div", null,
    h("label", null, label, " ", h("button", { className: "btn", style: { padding: "0 6px", fontSize: 11, marginLeft: 4 },
      disabled: busy, title: "Ask Home Assistant again (the list is a minute old at most)", onClick: () => load(true) }, busy ? "…" : "⟳")),
    list.length ? h("select", { value: value || "", onChange: (e) => onChange(e.target.value) },
      h("option", { value: "" }, "— no room —"),
      list.map((a) => h("option", { key: a.area_id || a.name, value: a.name }, a.name)),
      value && !known ? h("option", { value }, `${value} (not in Home Assistant)`) : null)
      // free text when there is no list: a room that HA has not got yet must not be unpickable
      : h("input", { type: "text", value: value || "", placeholder: areas === null ? "asking Home Assistant…" : "(type a room)",
                     onChange: (e) => onChange(e.target.value) }),
    err ? h("div", { className: "help" }, `Home Assistant's rooms are not available: ${err}`) : null,
    list.length ? h("div", { className: "help" }, `${list.length} rooms from Home Assistant. This is the room "here" and "the lights" mean.`) : null);
}

export function Inspector({ b, t, run, deployed, setParam, setLabel, setHost, hub, sats, liveSet, remove, proc, voice, voices, sounds, say, sums, design, types }) {
  const trigger = (action) => api("POST", "api/dsp/controls/set", { key: `${b.id}.${action}` }).catch((e) => say && say(e.message, true));
  return h("div", { className: "insp" },
    h("h3", null, b.label || t.label),
    h("p", { className: "help" }, h("b", null, t.label), " · ", t.description),
    h("label", null, "Label"), h("input", { type: "text", value: b.label || "", onChange: (e) => setLabel(b.id, e.target.value) }),
    !HUB_ONLY.has(t.engine, t) && h("label", null, "Runs on"), !HUB_ONLY.has(t.engine, t) && h("select", { value: b.host || hub || "", disabled: run, onChange: (e) => setHost(b.id, e.target.value) },
      h("option", { value: hub || "" }, `${hub || "hub"} (hub)`),
      (sats || []).filter((s_) => s_.host !== hub).map((s_) => h("option", { key: s_.host, value: s_.host }, `${s_.host} (satellite${s_.ok ? "" : ", unreachable"})`)),
      b.host && b.host !== hub && !(sats || []).some((s_) => s_.host === b.host) ? h("option", { value: b.host }, `${b.host} (no dsp role seen)`) : null),
    !HUB_ONLY.has(t.engine, t) && h("p", { className: "help" }, "Its card on the canvas is the machine it runs on: drag it into another machine's card, or pick one here. The hub compiles the block and pushes it to that machine's dsp role; wires between machines get AES67 transport automatically."),
    HUB_ONLY.has(t.engine, t) && h("p", { className: "help" }, "Runs on the hub: it stays in the hub's card."),
    h(SumNote, { ports: portsOf(t, b.params).inputs, sums }),
    Object.entries(t.params || {}).map(([k, s]) => {
      const v = (b.params || {})[k] ?? s.default;
      const set = (nv) => (s.live && deployed && run ? liveSet(b.id, k, nv) : setParam(b.id, k, nv));
      let ctl;
      if (s.options_from === "ha_areas") ctl = h(AreaSelect, { key: "a", value: v || "", onChange: set, label: s.label || k });
      else if (s.type === "text") ctl = [h("label", { key: "l" }, s.label || k), h(TextParam, { key: "t", value: v || "", secret: !!s.secret, onChange: set })];
      else if (s.type === "sound") ctl = [h("label", { key: "l" }, s.label || k, s.live ? " " : null, s.live ? h("span", { className: "badge b-ok" }, "live") : null),
        h("select", { key: "s", value: v || "", onChange: (e) => set(e.target.value) }, h("option", { value: "" }, (sounds || []).length ? "— choose a sound —" : "— the library is empty —"),
          (sounds || []).map((x) => h("option", { key: x.name, value: x.name }, x.name)), v && !(sounds || []).some((x) => x.name === v) ? h("option", { value: v }, `${v} (not in the library)`) : null)];
      else if (s.type === "bool") ctl = h("label", { className: "row", style: { margin: 0 } }, h("input", { type: "checkbox", checked: !!v, onChange: (e) => set(e.target.checked) }), s.label || k, s.live ? h("span", { className: "badge b-ok" }, "live") : null);
      else if (s.type === "select") ctl = [h("label", { key: "l" }, s.label || k, s.live ? " " : null, s.live ? h("span", { className: "badge b-ok" }, "live") : null), h("select", { key: "s", value: String(v), onChange: (e) => set(e.target.value) }, (t.engine === "screen" ? screenChoices(design, types, b, k) : (s.options || []).map((o) => [o, o])).map(([o, name]) => h("option", { key: o, value: String(o) }, String(name))))];
      else ctl = [h("label", { key: "l" }, s.label || k, s.live ? " " : null, s.live ? h("span", { className: "badge b-ok" }, "live") : null),
        h("div", { key: "r", className: "row" },
          s.min != null && s.max != null ? h("input", { type: "range", min: s.min, max: s.max, step: s.step || 1, value: v, onChange: (e) => set(Number(e.target.value)) }) : null,
          h("input", { type: "number", min: s.min, max: s.max, step: s.step || 1, value: v, onChange: (e) => set(Number(e.target.value)) }))];
      return h("div", { key: k }, ctl, s.help ? h("div", { className: "help" }, s.help) : null);
    }),
    (t.triggers || []).length ? h("div", { className: "row", style: { display: "flex", gap: 6, marginTop: 8 } },
      t.triggers.map((tr) => h("button", { key: tr.id, className: `btn ${tr.id === "play" ? "primary" : ""}`, disabled: !deployed, onClick: () => trigger(tr.id),
        title: deployed ? `${b.id}.${tr.id}` : "Deploy first" }, tr.id === "play" ? `▶ ${tr.label}` : tr.id === "stop" ? `■ ${tr.label}` : tr.label))) : null,
    (t.triggers || []).length ? h("p", { className: "help" }, `Also Panels buttons, Home Assistant buttons and the API: ${t.triggers.map((tr) => `${b.id}.${tr.id}`).join(", ")}.`) : null,
    t.engine === "voice" && h(VoiceInfo, { b, voice, voices }),
    t.engine === "phone" && h(PhoneInfo, { b, deployed, say }),
    t.engine === "client" && h(FaceInfo, { b, deployed }),
    t.engine === "rtsp" && h(RtspPreview, { b, deployed }),
    // ids, stable control keys and PipeWire node names: what the API, Home Assistant and debugging need, not the room
    h("details", { className: "adv" }, h("summary", null, "Advanced"),
      h("div", { className: "kv" }, h("b", null, "Block id: "), h("code", null, b.id), " · type ", h("code", null, t.type)),
      t.engine !== "voice" && h("p", { className: "names" }, "Named controls (API, Panels, HA): ", Object.keys(t.params || {}).filter((k) => !(t.params[k].secret || t.params[k].type === "text")).map((k, i) => h(React.Fragment, { key: k }, i ? ", " : "", h("code", null, `${slug(b.label || t.label)}.${k}`))), t.engine === "meter" ? [", ", h("code", { key: "m" }, `${slug(b.label || t.label)}.level`)] : (t.outputs || []).filter((p) => (p.media || "audio") === "audio").map((p) => [", ", h("code", { key: p.id }, `${slug(b.label || t.label)}.${p.id}.level`)]), ". Stable key: ", h("code", null, b.id + ".<param>"), " (what panels, presets and HA use, so renaming the block is safe)."),
      t.engine === "pipewire" && h("p", { className: "help" }, "PipeWire nodes: " + (proc && proc.nodes ? Object.entries(proc.nodes).map(([n, ok]) => `${n}${ok ? "" : " (missing)"}`).join(", ") : Object.values(t.nodes || {}).map((n) => n.replace("${id}", b.id).replace(/\$\{[^}]*\}/g, "…")).join(", ") || "owl-" + b.id + "-*"))),
    !run && h("button", { className: "btn danger", onClick: remove, style: { marginTop: 12 } }, "Delete block"));
}

// a device that is missing and one that is here and looks like it: offer to use the one that is here
function LookalikeRow({ b, run, adopt }) {
  const m = b.lookalike || b.wasLike;
  if (!m) return null;
  const why = m.why && m.why.length ? ` (${m.why.join(", ")})` : "";
  return h("div", { className: "lookalike" },
    b.lookalike ? [h("b", { key: "b" }, "Not here now. "), `${m.label} on ${b.host} looks like it${why}: it may have come back under a new name.`]
      : [h("b", { key: "b" }, "This looks like "), `${m.label}, which was here before${why} and is in the design.`],
    !run && h("button", { className: "btn", style: { marginTop: 6 }, onClick: () => (b.lookalike ? adopt(b.id, m.id) : adopt(m.id, b.id)),
      title: "Its wires, place and name in the design move to this device; Deploy… shows the change" }, b.lookalike ? `Use ${m.label} for it` : "It is the same device"));
}

// an input that takes two or more wires adds their signals up (PipeWire mixes what is linked to one port): say so
function SumNote({ ports, sums }) {
  const many = (ports || []).filter((p) => sums && sums[p.id] > 1);
  if (!many.length) return null;
  return h("p", { className: "help sumnote" }, many.map((p, i) => h(React.Fragment, { key: p.id }, i ? h("br") : null, h("b", null, "Σ "), `${p.label}: ${sums[p.id]} wires come in, their signals are added together`)));
}

export function DeviceInfo({ b, hub, run, setDevice, override, adopt, sums }) {
  const st = b.status;
  return h("div", { className: "insp" },
    h("h3", null, b.label),
    h(LookalikeRow, { b, run, adopt }),
    b.source === "pipewire" && !run ? [
      h("label", { key: "nl" }, "Name on the canvas"),
      h("input", { key: "ni", type: "text", value: override.label || "", placeholder: b.label, onChange: (e) => setDevice(b.id, "label", e.target.value) }),
      h("p", { key: "nh", className: "help" }, `The system calls it “${b.sysLabel}”. The name is saved with the design.`),
      h("label", { key: "hl", className: "row" }, h("input", { type: "checkbox", checked: !!override.hidden, onChange: (e) => setDevice(b.id, "hidden", e.target.checked) }), "Hide when not wired (e.g. a USB mic's headphone jack)")] : null,
    h("div", { className: "kv" }, h("b", null, b.host === hub ? "hub" : "satellite"), ` · ${b.host}`, b.area ? ` · ${b.area}` : "", h("br"), b.sub),
    st ? h("div", { className: "kv", style: { marginTop: 8 } }, `owl-node ${st.version || "?"}${st.build ? `, build ${st.build}` : ""} · ${st.registered ? "registered" : "NOT registered"} · roles ${(st.roles || []).join(", ") || "?"}`, h("br"), st.ptp && st.ptp.state ? `PTP ${st.ptp.state}${st.ptp.state === "SLAVE" ? ` ${OwlDevices.clockText(st.ptp)}` : ""}` : `clock ${st.clock || "?"}`) : null,
    h("h3", null, "Ports"),
    h("ul", null, b.inputs.map((p) => h("li", { key: p.id }, `in · ${p.label} (${p.media}${p.channels ? `, ${p.channels} ch` : ""}${p.media_types ? ", " + p.media_types.join("/") : ""})${sums && sums[p.id] > 1 ? ` · Σ ${sums[p.id]} wires, added together` : ""}`)),
      b.outputs.map((p) => h("li", { key: p.id }, `out · ${p.label} (${p.media}${p.channels ? `, ${p.channels} ch` : ""}${p.media_type ? ", " + p.media_type : ""})`))),
    b.live === false ? h("p", { className: `chip ${b.absent === "missing" ? "bad" : "warn"}`, style: { whiteSpace: "normal" } }, b.absent ? `${b.sub}${b.seenAt ? ` (last seen ${ago(b.seenAt)})` : ""}. Its wires are kept and wait for it.` : "not present now") : null,
    h("details", { className: "adv" }, h("summary", null, "Advanced"),
      h("div", { className: "kv" }, h("b", null, "Id in the design: "), h("code", null, b.id)),
      b.invId && b.invId !== b.id ? h("div", { className: "kv" }, h("b", null, "Id now: "), h("code", null, b.invId), h("div", { className: "help" }, "PipeWire renamed it since the design was made; the design's id still finds it.")) : null,
      b.node ? h("div", { className: "kv" }, h("b", null, "PipeWire node: "), h("code", null, b.node)) : null,
      b.node_id ? h("div", { className: "kv" }, h("b", null, "NMOS node: "), h("code", null, b.node_id)) : null));
}

export function WireInfo({ w, blocks, st, plan, run, remove, setMove, setLatency, designLatency, others }) {
  const name = (ref) => { const [bid, pid] = ref.split("|"); const b = blocks.find((x) => x.id === bid); const p = b && (b.kind === "proc" ? { label: pid } : b.inputs.concat(b.outputs).find((x) => x.id === pid)); return `${b ? b.label : bid} · ${p ? p.label : pid}`; };
  const impl = plan && plan.wires && plan.wires[w.id];
  const src = blocks.find((x) => x.id === w.from.split("|")[0]), dst = blocks.find((x) => x.id === w.to.split("|")[0]);
  const movable = src && src.kind === "device" && src.class === "app-out" && dst && dst.kind === "proc";
  // a wire between machines rides an AES67 stream: its receiver's playout latency can be set (the design's, else this)
  const hostOf = (b) => (b && b.card) || null;
  const network = impl ? impl.some((s) => s.startsWith("IS-05 patch")) : (src && dst && (src.source === "sap" || hostOf(src) !== hostOf(dst)));
  return h("div", { className: "insp" },
    h("h3", null, "Wire"),
    h("div", { className: "kv" }, h("b", null, "from "), name(w.from), h("br"), h("b", null, "to "), name(w.to)),
    others ? h("p", { className: "help sumnote" }, h("b", null, "Σ "), `${others} other wire${others === 1 ? "" : "s"} come${others === 1 ? "s" : ""} into this input too: their signals are added together.`) : null,
    movable && h("label", { className: "row", style: { marginTop: 8 } }, h("input", { type: "checkbox", checked: !!w.move, disabled: run, onChange: (e) => setMove(e.target.checked) }), "Move the stream into this block"),
    movable && h("p", { className: "help" }, w.move ? "The app's stream is taken off its current output (the speaker) and plays only through this block: PipeWire target.object metadata, which WirePlumber follows and remembers. When the block is gone the stream falls back to its own output." : "Tap: the block gets a copy and the app keeps playing where it does (the AEC's reference works this way)."),
    network && h("label", { className: "row", style: { marginTop: 8, gap: 6, display: "flex", alignItems: "center" } }, "Latency (ms)",
      h("input", { type: "number", min: 1, max: 500, step: 1, value: w.latency_ms ?? "", disabled: run, style: { width: 80 },
        placeholder: designLatency != null ? String(designLatency) : "default", onChange: (e) => setLatency(e.target.value) })),
    network && h("p", { className: "help" }, "The receiving machine buffers this stream this long (empty: the design's network latency). Wires that share a stream share its latency."),
    st ? h("div", { className: "kv", style: { marginTop: 8 } }, h("span", { className: `badge ${st.state === "ok" ? "b-ok" : st.state === "missing" ? "b-bad" : "b-warn"}` }, st.state), " ", (st.detail || []).join("; "),
      st.rx ? h("div", null, `${st.rx.pkts_per_s} pkt/s · lost ${st.rx.lost} · ${(st.rx.rms_dbfs || []).map(fmtDb).join("/")} dBFS on the wire`) : null) : null,
    impl ? [h("h3", { key: "h" }, "Compiles to"), h("ul", { key: "u" }, impl.map((s, i) => h("li", { key: i }, s)))] : h("p", { className: "help" }, "Press Deploy… to see what this wire compiles to."),
    h("details", { className: "adv" }, h("summary", null, "Advanced"), h("div", { className: "kv" }, h("b", null, "Wire id: "), h("code", null, w.id)),
      h("div", { className: "kv" }, h("code", null, w.from), " → ", h("code", null, w.to))),
    !run && h("button", { className: "btn danger", onClick: remove, style: { marginTop: 12 } }, "Delete wire"));
}
