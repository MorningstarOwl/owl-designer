// Owl Designer: talking to the controller and the engine: the JSON API, the page's settings in localStorage, and the controls'
// live values over the WebSocket.
import { useCallback, useEffect, useRef, useState } from "./lib.js";

export const api = async (method, path, body) => {
  const r = await fetch(path, { method, headers: { "Content-Type": "application/json" }, body: body == null ? undefined : JSON.stringify(body), cache: "no-store" });
  let j = null; try { j = await r.json(); } catch (e) { j = { error: `HTTP ${r.status}` }; }
  if (!r.ok) throw new Error(j.error || (j.errors && j.errors.join("; ")) || `HTTP ${r.status}`);
  return j;
};
export const lsGet = (k) => { try { return localStorage.getItem(k); } catch (e) { return null; } };
export const lsSet = (k, v) => { try { v == null ? localStorage.removeItem(k) : localStorage.setItem(k, v); } catch (e) {} };

// ------------------------------------------------------------------ live values over the WebSocket (D2)
export function useLive(enabled) {
  const [st, setSt] = useState({ connected: false, listing: null, values: {}, meters: {}, detail: {}, lastPreset: null });
  const wsRef = useRef(null), pend = useRef({});
  useEffect(() => {
    if (!enabled) return;
    let ws, stop = false, timer;
    const url = (location.protocol === "https:" ? "wss://" : "ws://") + location.host + location.pathname.replace(/[^/]*$/, "") + "api/dsp/ws";
    const connect = () => {
      try { ws = new WebSocket(url); } catch (e) { timer = setTimeout(connect, 3000); return; }
      wsRef.current = ws;
      ws.onopen = () => setSt((s) => ({ ...s, connected: true }));
      ws.onclose = () => { setSt((s) => ({ ...s, connected: false })); if (!stop) timer = setTimeout(connect, 2000); };
      ws.onerror = () => { try { ws.close(); } catch (e) {} };
      ws.onmessage = (ev) => {
        let m; try { m = JSON.parse(ev.data); } catch (e) { return; }
        if (m.type === "hello") { const values = {}; for (const c of m.controls) values[c.key] = c.value; setSt((s) => ({ ...s, listing: m, values, lastPreset: m.last_preset })); }
        else if (m.type === "control") { const p = pend.current[m.key]; if (p && Date.now() - p < 500 && m.source === "ws") return; setSt((s) => ({ ...s, values: { ...s.values, [m.key]: m.value } })); }
        else if (m.type === "meters") setSt((s) => ({ ...s, meters: m.values || {}, detail: m.detail || {} }));
        else if (m.type === "preset") setSt((s) => ({ ...s, lastPreset: m.name }));
        else if (m.type === "voice") { const p = m.prefix || "voice"; setSt((s) => ({ ...s, values: { ...s.values, [`${p}.state`]: m.state, [`${p}.mic_live`]: m.mic_live, [`${p}.last_text`]: m.last_text, [`${p}.last_reply`]: m.last_reply, [`${p}.ha`]: m.ha, [`${p}.ptt_hold`]: m.hold, [`${p}.wake_word`]: m.wake, [`${p}.timer_sound`]: m.timer_sound } })); }
        else if (m.type === "design") { try { ws.send(JSON.stringify({ type: "list" })); } catch (e) {} }
      };
    };
    connect();
    return () => { stop = true; clearTimeout(timer); if (ws) ws.close(); };
  }, [enabled]);
  const set = useCallback((key, value, fade) => {
    pend.current[key] = Date.now();
    setSt((s) => ({ ...s, values: { ...s.values, [key]: value } }));
    const ws = wsRef.current;
    if (ws && ws.readyState === 1) ws.send(JSON.stringify({ type: "set", key, value, fade_s: fade || 0 }));
    else api("POST", "api/dsp/controls/set", { key, value, fade_s: fade || 0 }).catch(() => {});
  }, []);
  const refresh = useCallback(() => { const ws = wsRef.current; if (ws && ws.readyState === 1) ws.send(JSON.stringify({ type: "list" })); }, []);
  return { ...st, set, refresh };
}
