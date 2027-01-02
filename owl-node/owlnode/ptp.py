"""How a machine's sound clock is judged: one rule for the NMOS 'locked' flag, the health issues and the Designer.

owl-node-ptpstat (host) writes the raw status every 2 s. One reading means little: a clock message that was held up in
the network reads as an error of milliseconds while the clock itself never moved. So the judgement uses `typical_ns`,
the median of the last 10 s. A machine whose host helper is older sends only offset_ns."""
TOLERANCE_NS = 100_000      # 0.1 ms. A healthy follower swings by 10 to 80 us; rooms are audibly apart at 20 ms or more


def off_ns(p):
    """How far off the clock is, in ns, or None when unknown."""
    v = p.get("typical_ns")
    if v is None:
        v = p.get("offset_ns")
    return None if v is None else abs(v)


def locked(p):
    """True when this machine leads the clock or follows it closely enough."""
    if not p or p.get("stale") or p.get("error"):
        return False
    if p.get("port_state") == "MASTER":
        return True
    off = off_ns(p)
    return p.get("port_state") == "SLAVE" and off is not None and off <= TOLERANCE_NS


def summary(p):
    """What the Designer gets."""
    return {"state": p.get("port_state"), "offset_ns": p.get("offset_ns"), "typical_ns": p.get("typical_ns"),
            "stale": p.get("stale"), "ok": locked(p), "trouble": p.get("trouble")}
