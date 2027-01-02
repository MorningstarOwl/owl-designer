"""What needs attention, from what the hub already knows (each owl-node's /x-owl/v1/status, the deployer, the
satellites): one list of issues for the designer, Home Assistant (a "problem" binary sensor whose attributes list
them) and the API; and the same facts as Prometheus metrics (GET /metrics on the hub's dsp role).

Issues:
  ptp       a node with a PTP hardware clock is not locked (no data, stale, faulty, or more than ptp.TOLERANCE_NS off)
  loss      an active AES67 receiver lost packets in the last LOSS_WINDOW_S
  silent    an active AES67 receiver gets no packets at all: from the node's wire monitor (multicast), or from its
            PipeWire (graphstat.NoPackets: a unicast receiver, which the wire monitor cannot watch)
  stalled   an AES67 sender or receiver is stuck in its machine's PipeWire graph: its ERR count (pw-top) rose at every
            one of the node's last samples (graphstat.Trend). PipeWire still calls it "running", with no error; a
            sender sends nothing (the hub's unicast sender to Sleepy-Owl, 2026-12-05, while every check said green)
  restart   a block process restarted in the last RESTART_WINDOW_S
  node      a node does not answer (its status, or its dsp role)
  device    a sound card a wire needs is missing on a machine that is up (unplugged after a move, a dead USB hub):
            hardware only (alsa_*), for DEVICE_GRACE_S; apps such as squeezelite come and go by design
  design    the design does not apply / the registry does not answer
"""
import re, time

from .. import ptp, sdp

LOSS_WINDOW_S = 60
RESTART_WINDOW_S = 600
DEVICE_GRACE_S = 60
MISSING_DEVICE = re.compile(r"no device (pw:[^:\s]+:\S+) in the inventory")


def _ptp_issue(name, st):
    clock = st.get("clock") or {}
    if clock.get("ref_type") != "ptp":
        return None                                   # a system-clock (test) node: nothing to lock to
    p = st.get("ptp") or {}
    state = p.get("port_state")
    if not p or p.get("error"):
        return f"PTP on {name}: no data ({p.get('error') or 'owl-node-ptpstat not running?'})"
    if p.get("stale"):
        return f"PTP on {name}: status is stale"
    if state == "MASTER":
        return None
    if state != "SLAVE":
        return f"PTP on {name}: {state or 'unknown'} (not following a grandmaster)"
    off = ptp.off_ns(p)
    if off is None:
        return f"{name}'s sound clock: no reading"
    if off > ptp.TOLERANCE_NS:
        return f"{name}'s sound clock is {off / 1e6:.1f} ms off: rooms can play out of step"
    return None


def _stalled(g):
    """A stream's graph report (audio.py, graphstat.Trend.info) -> what to say when it is stalled, else None."""
    if not (g or {}).get("stalled"):
        return None
    wait = g.get("wait")
    woke = f", WAIT {wait}" if wait and not wait[0].isdigit() else ""
    rate = g.get("err_per_s")
    rate = f"{rate:g}" if isinstance(rate, (int, float)) else "?"
    return (f"stalled in its PipeWire graph for {g.get('stalled_s', 0)} s (ERR +{rate}/s{woke}; "
            f"PipeWire still calls it running)")


def _unicast(s):
    g, m = s.get("group"), s.get("multicast_group")
    return " (unicast)" if g and m and g != m else ""


class Health:
    def __init__(self, dep, inv):
        self.dep, self.inv = dep, inv
        self.loss = {}                 # receiver id -> [(time, lost_total)]
        self.restarts = {}             # block id -> [(time, total_restarts)]
        self.absent = {}               # device block id -> first seen missing

    def _from(self, r):
        """'unicast from <sender>; ' for a receiver's stream: what the wire monitor cannot see."""
        tx = (getattr(self.inv, "senders", None) or {}).get(r.get("sender_id")) or {}
        ip = (r.get("transport") or {}).get("multicast_ip")
        uni = "unicast " if ip and not sdp.is_multicast(ip) else ""
        who = tx.get("label") or (r.get("sender_id") or "")[:8]
        return f"{uni}from {who}; " if who else (f"{uni.strip()}; " if uni else "")

    def _nodes(self):
        nmos = self.inv.nmos or {}
        labels = {n["id"]: n.get("label") or n["id"][:8] for n in nmos.get("nodes") or []}
        for nid, st in (nmos.get("status") or {}).items():
            yield nid, (st or {}).get("label") or labels.get(nid) or nid[:8], st

    def check(self, now=None):
        now = time.time() if now is None else now
        issues = []

        def add(kind, where, text):
            issues.append({"kind": kind, "where": where, "text": text})
        if getattr(self.dep, "design_error", None):
            add("design", "hub", f"the design does not apply: {self.dep.design_error}")
        if getattr(self.inv, "error", None):
            add("design", "hub", f"registry / graph: {self.inv.error}")
        for nid, name, st in self._nodes():
            if st is None:
                continue                              # not an owl-node (no status service)
            if st.get("error"):
                add("node", name, f"{name} does not answer ({st['error']})")
                continue
            msg = _ptp_issue(name, st)
            if msg:
                add("ptp", name, msg)
            for rid, r in (st.get("receivers") or {}).items():
                if not r.get("master_enable"):
                    self.loss.pop(rid, None)
                    continue
                w = r.get("wire") or {}
                pr = r.get("process") or {}
                label = f"{name} {r.get('key') or rid[:8]}"
                if w.get("pkts_per_s") == 0:
                    add("silent", name, f"{label}: patched but no packets arrive")
                elif pr.get("no_packets"):
                    add("silent", name, f"{label}: patched but no packets arrive ({self._from(r)}its PipeWire "
                                        "receives nothing)")
                msg = _stalled(pr.get("graph"))
                if msg:
                    add("stalled", name, f"{label}: {msg}, so it plays nothing")
                hist = self.loss.setdefault(rid, [])
                if w.get("lost_total") is not None:
                    hist.append((now, w["lost_total"]))
                hist[:] = [x for x in hist if now - x[0] <= LOSS_WINDOW_S]
                if len(hist) >= 2 and hist[-1][1] > hist[0][1]:
                    add("loss", name, f"{label}: {hist[-1][1] - hist[0][1]} packet(s) lost in the last {LOSS_WINDOW_S} s")
            for sid, s in (st.get("senders") or {}).items():
                msg = _stalled((s.get("process") or {}).get("graph")) if s.get("master_enable", True) else None
                if msg:
                    dest = s.get("group")
                    add("stalled", name, f"{name} {s.get('key') or sid[:8]}: {msg}, so it sends nothing"
                                         + (f" to {dest}" if dest else "") + _unicast(s))
        for bid, p in list(getattr(self.dep, "procs", {}).items()):
            hist = self.restarts.setdefault(bid, [])
            hist.append((now, getattr(p, "total_restarts", 0)))
            hist[:] = [x for x in hist if now - x[0] <= RESTART_WINDOW_S]
            if hist[-1][1] > hist[0][1]:
                add("restart", "hub", f"block {bid} restarted {hist[-1][1] - hist[0][1]} time(s) in the last {RESTART_WINDOW_S // 60} min")
        for host, c in list((getattr(self.inv, "sats", None) or {}).items()):
            if not getattr(c, "ok", True):
                add("node", host, f"{host}'s dsp role does not answer")
        for dev, (host, wires) in self._missing_devices(now).items():
            add("device", host, f"{host}: {dev.split(':', 2)[2]} is missing (unplugged, or its USB hub has no power?): "
                                f"wire{'s' if len(wires) > 1 else ''} {', '.join(sorted(wires))} wait{'' if len(wires) > 1 else 's'} for it")
        return {"ok": not issues, "issues": issues, "time": now}

    def _missing_devices(self, now):
        """Sound cards the deployed design waits for (its pending wires) on machines that are up: the hub, and every
        satellite that answers (one that does not is a `node` issue already). -> {device id: (host, {wire ids})}"""
        pending = getattr(getattr(self.dep, "desired", None), "pending", None) or {}
        up = {getattr(getattr(self.dep, "cfg", None), "name", None)}
        up |= {h for h, c in (getattr(self.inv, "sats", None) or {}).items() if getattr(c, "ok", False)}
        found = {}
        for wid, why in pending.items():
            for dev in MISSING_DEVICE.findall(str(why)):
                host, name = dev.split(":", 2)[1:]
                if host in up and name.startswith("alsa_"):
                    found.setdefault(dev, (host, set()))[1].add(wid)
        for dev in list(self.absent):
            if dev not in found:
                del self.absent[dev]
        return {dev: v for dev, v in found.items() if now - self.absent.setdefault(dev, now) >= DEVICE_GRACE_S}


def _esc(v):
    return str(v).replace("\\", "\\\\").replace('"', '\\"').replace("\n", " ")


def metrics(dep, inv, taps=None, health=None, version=""):
    """Prometheus text exposition (version 0.0.4) of the hub's view of the system."""
    out, seen = [], set()

    def m(name, value, help_, mtype="gauge", **labels):
        if value is None:
            return
        if name not in seen:
            seen.add(name)
            out.append(f"# HELP {name} {help_}")
            out.append(f"# TYPE {name} {mtype}")
        lab = ",".join(f'{k}="{_esc(v)}"' for k, v in labels.items())
        out.append(f"{name}{{{lab}}} {float(value):g}" if lab else f"{name} {float(value):g}")
    m("owl_info", 1, "owl-node version of the hub", version=version)
    m("owl_design_ok", 0 if getattr(dep, "design_error", None) else 1 if getattr(dep, "design", None) else 0, "1 when a design is deployed and applies")
    m("owl_deploy_repairs_total", getattr(dep, "repairs", 0), "links the reconcile loop re-made", "counter")
    nmos = inv.nmos or {}
    labels = {n["id"]: n.get("label") or n["id"] for n in nmos.get("nodes") or []}
    for nid, st in (nmos.get("status") or {}).items():
        if st is None:
            continue
        node = (st or {}).get("name") or labels.get(nid, nid)
        m("owl_node_up", 0 if st.get("error") else 1, "1 when the node's status answers", node=node)
        if st.get("error"):
            continue
        m("owl_node_registered", 1 if st.get("registered") else 0, "1 when registered with the NMOS registry", node=node)
        p = st.get("ptp") or {}
        if (st.get("clock") or {}).get("ref_type") == "ptp":
            m("owl_ptp_locked", 1 if _ptp_issue(node, st) is None else 0, "1 when PTP is locked (or the node is the grandmaster)", node=node)
            m("owl_ptp_offset_ns", p.get("offset_ns"), "PTP offset from the grandmaster", node=node)
        for rid, r in (st.get("receivers") or {}).items():
            w = r.get("wire") or {}
            lab = dict(node=node, receiver=r.get("key") or rid)
            m("owl_rx_active", 1 if r.get("master_enable") else 0, "1 when the AES67 receiver is patched", **lab)
            m("owl_rx_packets_per_second", w.get("pkts_per_s"), "RTP packets per second arriving", **lab)
            m("owl_rx_lost_packets_total", w.get("lost_total"), "RTP packets lost (sequence gaps)", "counter", **lab)
            m("owl_rx_latency_ms", r.get("latency_ms"), "receiver playout latency", **lab)
            pr = r.get("process") or {}
            if "no_packets" in pr:
                m("owl_rx_pipewire_no_packets", 1 if pr["no_packets"] else 0,
                  "1 when the receiver's PipeWire says no packets arrive (also unicast receivers)", **lab)
            g = pr.get("graph") or {}
            m("owl_rx_graph_errors_total", g.get("err"), "times the PipeWire graph found the receiver unfinished (pw-top ERR)", "counter", **lab)
            if g:
                m("owl_rx_stalled", 1 if g.get("stalled") else 0, "1 when the receiver is stalled in its PipeWire graph", **lab)
        for sid, s in (st.get("senders") or {}).items():
            pr = s.get("process") or {}
            if not pr:
                continue
            lab = dict(node=node, sender=s.get("key") or sid)
            g = pr.get("graph") or {}
            m("owl_tx_running", 1 if pr.get("running") else 0, "1 when the AES67 sender's process runs", **lab)
            m("owl_tx_unicast", 1 if _unicast(s) else 0, "1 when the sender is aimed at one (Wi-Fi) receiver", **lab)
            m("owl_tx_graph_errors_total", g.get("err"), "times the PipeWire graph found the sender unfinished (pw-top ERR)", "counter", **lab)
            if g:
                m("owl_tx_stalled", 1 if g.get("stalled") else 0, "1 when the sender is stalled in its PipeWire graph", **lab)
            m("owl_tx_stall_heals_total", pr.get("heals"), "restarts of the sender's process because it stalled", "counter", **lab)
    for bid, p in list(getattr(dep, "procs", {}).items()):
        m("owl_block_running", 1 if p.running() else 0, "1 when the block process runs", block=bid)
        m("owl_block_restarts_total", getattr(p, "total_restarts", 0), "block process restarts", "counter", block=bid)
    for host, c in list((getattr(inv, "sats", None) or {}).items()):
        m("owl_satellite_up", 1 if getattr(c, "ok", False) else 0, "1 when the satellite's dsp role answers", host=host)
    ops = getattr(dep, "ops", None)
    if ops is not None and getattr(ops, "pwctl", None) is not None:
        st = ops.pwctl.status()
        m("owl_live_controls_sent_total", st["sent"], "live control changes sent to PipeWire", "counter")
        m("owl_live_control_errors_total", ops.pwctl.error_seq, "errors pw-cli reported", "counter")
    for name, s in ((taps.stats() if taps is not None else {}) or {}).items():
        lv = [v for v in (s.get("rms_dbfs") or []) if v is not None]
        m("owl_meter_rms_dbfs", max(lv) if lv else -120, "loudest channel of a meter tap (RMS, last second)", tap=name)
    if health is not None:
        h = health.check()
        m("owl_health_ok", 1 if h["ok"] else 0, "1 when nothing needs attention")
        kinds = {}
        for i in h["issues"]:
            kinds[i["kind"]] = kinds.get(i["kind"], 0) + 1
        for k in ("ptp", "loss", "silent", "stalled", "restart", "node", "device", "design"):
            m("owl_health_issues", kinds.get(k, 0), "issues by kind", kind=k)
    return "\n".join(out) + "\n"
