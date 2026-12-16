// Owl Designer: machine cards. The canvas is a column of cards, one per machine; a block sits in the card of the machine
// it runs on (a device: its machine; a processing block: its host, the hub when it has none). designer.js draws the cards
// as React Flow parent nodes and keeps each block's place relative to its card (design.layout[<block id>]), and the
// card's own place as design.layout["card:<host>"]. No dependencies but wires.js (organize); tests/cards.test.js runs it
// under node.
//
//   hubOnly(type)               a block type that only runs on the hub (voice, RTSP, Stream out, `hub_only` types)
//   layoutCard(nodes, edges, from)  places inside one card: its inputs on the left, processing in the middle (laid out
//                               by wires.js organize), its outputs on the right; relative to the card's top left corner
//   fit(rects, head)            the size of a card around what it holds, at least as wide as its header (head px)
//   place(cards, links)         where each card goes: stacked in a column, the hub's first; the cards with the most wires
//                               to what is placed go next to it (below, then above, ...), each moved sideways (never
//                               past the widest card) so its wires to the others are short
//   stack(cards, stored)        the cards where they were placed, pushed down where one grew into the next
//   compact(nodes, head)        a folded card: only its inputs (left) and outputs (right), one under the other
//   freeSpot(rects, w, h, side) a place in a card for something new: inputs left, outputs right, the rest in between
//   holder(rect, cards)         the card a box or a note is in (where its middle is), so that it folds with that card
"use strict";
(function (root) {
  const W = typeof module !== "undefined" && module.exports ? require("./wires.js") : root.OwlWires;
  const C = { head: 50, pad: 24, gap: 80, colGap: 90, vgap: 24, minW: 300, minH: 100, run: 60 };
  const HUB_ONLY_ENGINES = new Set(["voice", "rtsp", "stream"]);
  // an input that takes what is played further on: an echo canceller's reference (what the speakers play). Its wire is
  // a loop's way back (mic -> AEC -> assistant -> reply -> ducker -> speaker -> reference), so the card is laid out as if
  // it ran the other way: the voice path reads left to right from the mic, the reference comes back from the speaker side
  const FEEDBACK = new Set(["reference"]);
  const hubOnly = (t) => !!t && (HUB_ONLY_ENGINES.has(t.engine) || !!t.hub_only);
  const id = (host) => "card:" + host;
  const hostOf = (cid) => String(cid).replace(/^card:/, "");
  const byLabel = (a, b) => String(a.label || a.id || "").localeCompare(String(b.label || b.id || "")) || (a.id < b.id ? -1 : 1);

  // nodes: [{id, w, h, side: "in"|"out"|"mid", kind, host, label, group, ports}] (ports as wires.js organize takes them)
  // edges: [{s, sp, t, tp}] between them. from: [{t, tp}], the ports of these nodes fed from another card: each is laid
  // out as if fed by an input of this card (a block fed only from elsewhere sits with the card's first blocks, not in a
  // column of its own before them, and is not parked underneath as unwired). -> {id: {x, y}} relative to the card
  function layoutCard(nodes, edges, from) {
    if (!nodes.length) return {};
    const ids = new Set(nodes.map((n) => n.id));
    const es = (edges || []).filter((e) => ids.has(e.s) && ids.has(e.t) && e.s !== e.t);
    const ghosts = [], gEdges = [];
    for (const f of from || []) {
      const g = "\u0000in:" + f.t;
      if (!ids.has(f.t) || FEEDBACK.has(f.tp) || ghosts.some((q) => q.id === g)) continue;
      ghosts.push({ id: g, w: 10, h: 10, side: "in", kind: "device", label: "", ports: {} });
      gEdges.push({ s: g, sp: "out", t: f.t, tp: f.tp });
    }
    const org = W.organize(nodes.concat(ghosts), es.concat(gEdges).map((e) => (FEEDBACK.has(e.tp) ? { s: e.t, sp: e.tp, t: e.s, tp: e.sp } : e)));
    const wired = new Set(); for (const e of es) { wired.add(e.s); wired.add(e.t); }
    const ins = nodes.filter((n) => n.side === "in"), outs = nodes.filter((n) => n.side === "out");
    const mid = nodes.filter((n) => n.side !== "in" && n.side !== "out");
    const pos = {};
    const inW = ins.length ? Math.max(...ins.map((n) => n.w)) : 0;
    const x0 = C.pad + (ins.length ? inW + C.colGap : 0);
    // one vertical reference for the middle and the two columns, so a device sits level with what it is wired to
    const ref = mid.length ? Math.min(...mid.map((n) => org[n.id].y)) : Math.min(0, ...nodes.filter((n) => wired.has(n.id)).map((n) => org[n.id].y));
    if (mid.length) {
      const mx = Math.min(...mid.map((n) => org[n.id].x));
      for (const n of mid) pos[n.id] = { x: Math.round(x0 + org[n.id].x - mx), y: Math.round(C.head + org[n.id].y - ref) };
    }
    // the outputs' column: right of the processing; where the last column of processing only ends things (meters), they
    // share it with the outputs
    const lastX = mid.length ? Math.max(...mid.filter((n) => wired.has(n.id)).map((n) => org[n.id].x), -Infinity) : -Infinity;
    const tail = mid.filter((n) => wired.has(n.id) && org[n.id].x === lastX);
    const merge = outs.length && tail.length && tail.length < mid.length && tail.every((n) => !es.some((e) => e.s === n.id));
    const body = merge ? mid.filter((n) => !tail.includes(n)) : mid;
    const xOut = merge ? Math.max(pos[tail[0].id].x, ...body.map((n) => pos[n.id].x + n.w + C.colGap))
      : mid.length ? Math.max(...mid.map((n) => pos[n.id].x + n.w)) + C.colGap : x0;
    // a column of devices: each one level with what it is wired to in the card where it can be, the others below
    const column = (list, x, right) => {
      const items = list.map((n) => ({ n, d: wired.has(n.id) ? C.head + org[n.id].y - ref : null })).sort((a, b) =>
        (a.d == null) - (b.d == null) || (a.d || 0) - (b.d || 0) || byLabel(a.n, b.n));
      let y = C.head;
      for (const it of items) {
        const yy = Math.max(it.d == null ? y : it.d, y);
        pos[it.n.id] = { x: Math.round(right ? x + inW - it.n.w : x), y: Math.round(yy) };
        y = yy + it.n.h + C.vgap;
      }
    };
    column(ins, C.pad, true);
    column(merge ? outs.concat(tail) : outs, xOut, false);
    // nothing overlaps (an unwired output stacked low in its column, next to blocks parked underneath): what does is
    // moved down, the processing first
    const order = mid.filter((n) => !merge || !tail.includes(n)).concat(ins, outs, merge ? tail : []);
    const moved = W.separate(order.map((n) => ({ id: n.id, x: pos[n.id].x, y: pos[n.id].y, w: n.w, h: n.h })));
    for (const id of Object.keys(moved)) pos[id] = { x: Math.round(moved[id].x), y: Math.round(moved[id].y) };
    return pos;
  }

  // head: how wide the card's header is (its name, status chips and, folded, "N blocks folded"; designer.js measures
  // it): a card is never narrower, so nothing in the header is cut off
  function fit(rects, head) {
    const hw = Math.ceil(head || 0);
    if (!rects.length) return { w: Math.max(C.minW, hw), h: C.minH };
    const r = Math.max(...rects.map((q) => q.x + q.w)), b = Math.max(...rects.map((q) => q.y + q.h));
    return { w: Math.round(Math.max(C.minW, r + C.pad, hw)), h: Math.round(Math.max(C.minH, b + C.pad)) };
  }

  // cards: [{host, w, h, hub, label}]. links: [{s, sx, sy, t, tx, ty}]: a wire from a port of card s (sx, sy inside it)
  // to a port of card t. -> {host: {x, y}}
  function place(cards, links) {
    if (!cards.length) return {};
    const by = new Map(cards.map((c) => [c.host, c]));
    const ls = (links || []).filter((l) => l.s !== l.t && by.has(l.s) && by.has(l.t));
    const hub = cards.find((c) => c.hub) || cards[0];
    const x = { [hub.host]: 0 }, placed = new Set([hub.host]), above = [], below = [], tail = [];
    const mine = (c) => ls.filter((l) => (l.s === c.host && placed.has(l.t)) || (l.t === c.host && placed.has(l.s)));
    const cost = (c, xc) => mine(c).reduce((a, l) => a + linkCost(l.t === c.host ? xc + l.tx - (x[l.s] + l.sx) : x[l.t] + l.tx - (xc + l.sx)), 0);
    const widest = Math.max(...cards.map((c) => c.w || 0));
    const rest = cards.filter((c) => c !== hub);
    let side = 1;
    while (rest.length) {
      rest.sort((a, b) => mine(b).length - mine(a).length || byLabel({ label: a.label || a.host, id: a.host }, { label: b.label || b.host, id: b.host }));
      const c = rest.shift(), ws = mine(c);
      if (!ws.length) { x[c.host] = 0; tail.push(c); placed.add(c.host); continue; }
      const lo = 0, hi = Math.max(0, widest - c.w), clamp = (v) => Math.min(hi, Math.max(lo, v));
      const cands = [lo, hi].concat(ws.map((l) => clamp(l.t === c.host ? x[l.s] + l.sx + C.run - l.tx : x[l.t] + l.tx - C.run - l.sx)));
      let best = null;
      for (const xc of cands) { const k = cost(c, xc); if (!best || k < best.k - 0.5 || (Math.abs(k - best.k) <= 0.5 && xc < best.x)) best = { k, x: xc }; }
      x[c.host] = Math.round(best.x);
      (side > 0 ? below : above).push(c); side = -side;
      placed.add(c.host);
    }
    const order = above.reverse().concat([hub], below, tail), out = {};
    const x0 = Math.min(...order.map((c) => x[c.host]));
    let y = 0;
    for (const c of order) { out[c.host] = { x: x[c.host] - x0, y }; y += c.h + C.gap; }
    return out;
  }

  // what a wire between two cards costs, by how far right its end is of its start (dx): a short run right is free, more
  // costs its length, one that turns back a little more (it goes round)
  function linkCost(dx) { return dx >= C.run ? dx - C.run : (C.run - dx) * 1.5; }

  // cards: [{host, w, h}]; stored: {host: {x, y}}. Cards keep their order and their x; one is pushed down only when the
  // card above it grew into it. A card that was never placed goes at the bottom.
  function stack(cards, stored) {
    const st = stored || {};
    const known = cards.filter((c) => st[c.host]).sort((a, b) => st[a.host].y - st[b.host].y || (a.host < b.host ? -1 : 1));
    const fresh = cards.filter((c) => !st[c.host]);
    const out = {}; let bottom = null;
    for (const c of known.concat(fresh)) {
      const s = st[c.host] || { x: 0, y: bottom == null ? 0 : bottom + C.gap };
      const y = bottom == null ? s.y : Math.max(s.y, bottom + C.gap);
      out[c.host] = { x: s.x, y }; bottom = y + c.h;
    }
    return out;
  }

  // a folded card: its inputs one under the other on the left, its outputs on the right. nodes: [{id, w, h, side, label}]
  // (processing blocks are not shown); head: how wide its header is (fit). -> {pos: {id: {x, y}}, w, h}
  function compact(nodes, head) {
    const ins = nodes.filter((n) => n.side === "in").sort(byLabel), outs = nodes.filter((n) => n.side === "out").sort(byLabel);
    const mids = nodes.filter((n) => n.side !== "in" && n.side !== "out").sort(byLabel);
    const inW = ins.length ? Math.max(...ins.map((n) => n.w)) : 0, midW = mids.length ? Math.max(...mids.map((n) => n.w)) : 0;
    const pos = {}, VG = 14;
    const col = (list, x, right, w) => { let y = C.head; for (const n of list) { pos[n.id] = { x: right ? x + w - n.w : x, y }; y += n.h + VG; } };
    col(ins, C.pad, true, inW);
    const xm = C.pad + (ins.length ? inW + 60 : 0);
    col(mids, xm, false, midW);
    col(outs, xm + (mids.length ? midW + 60 : ins.length ? 60 : 0), false);
    const rects = nodes.filter((n) => pos[n.id]).map((n) => ({ ...pos[n.id], w: n.w, h: n.h }));
    const f = fit(rects);
    return { pos, w: Math.max(f.w, ins.length && outs.length ? 0 : C.minW, Math.ceil(head || 0)), h: rects.length ? f.h : C.head + 10 };
  }

  function freeSpot(rects, w, h, side) {
    const right = rects.length ? Math.max(...rects.map((q) => q.x + q.w)) : C.pad + w;
    const x = side === "in" ? C.pad : side === "out" ? Math.max(C.pad, right - w) : Math.max(C.pad, Math.round((C.pad + right - w) / 2));
    const hit = (y) => rects.some((q) => x < q.x + q.w + 20 && q.x < x + w + 20 && y < q.y + q.h + 20 && q.y < y + h + 20);
    let y = C.head;
    for (let i = 0; i < 400 && hit(y); i++) y += 20;
    return { x, y };
  }

  // rect: {x, y, w, h} of a box or a note; cards: [{host, x, y, w, h}], where the cards are when unfolded (a box is drawn
  // around blocks as they sit in an unfolded card). -> the host of the card its middle is in, or null (outside every card)
  function holder(rect, cards) {
    const cx = rect.x + rect.w / 2, cy = rect.y + rect.h / 2;
    const c = (cards || []).find((q) => cx > q.x && cx < q.x + q.w && cy > q.y && cy < q.y + q.h);
    return c ? c.host : null;
  }

  // how far what a card holds must move to clear its header and its left edge (a block dragged up or left out of it)
  function overflow(rects) {
    if (!rects.length) return { dx: 0, dy: 0 };
    return { dx: Math.max(0, C.pad - Math.min(...rects.map((q) => q.x))), dy: Math.max(0, C.head - Math.min(...rects.map((q) => q.y))) };
  }

  const api = { C, hubOnly, id, hostOf, layoutCard, fit, place, linkCost, stack, compact, freeSpot, holder, overflow };
  if (typeof module !== "undefined" && module.exports) module.exports = api; else root.OwlCards = api;
})(typeof window !== "undefined" ? window : globalThis);
