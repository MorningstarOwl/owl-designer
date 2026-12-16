// Owl Designer cards.js under node: what sits where in a machine's card, and where the cards go.
"use strict";
const assert = require("assert");
const K = require("../owlnode/web/cards.js");
const C = K.C;

const over = (a, b) => a.x < b.x + b.w && b.x < a.x + a.w && a.y < b.y + b.h && b.y < a.y + a.h;
const rectsOf = (nodes, pos) => nodes.map((n) => ({ id: n.id, ...pos[n.id], w: n.w, h: n.h }));
const noOverlap = (rs) => { for (let i = 0; i < rs.length; i++) for (let j = i + 1; j < rs.length; j++) assert.ok(!over(rs[i], rs[j]), `${rs[i].id} overlaps ${rs[j].id}`); };
const node = (id, side, kind, w, h, ports) => ({ id, side, kind: kind || (side === "mid" ? "proc" : "device"), w: w || 220, h: h || 100, label: id, host: "hub", ports: ports || {} });

// hub-only types
assert.ok(K.hubOnly({ engine: "voice" }) && K.hubOnly({ engine: "rtsp" }) && K.hubOnly({ engine: "stream" }) && K.hubOnly({ engine: "pipewire", hub_only: true }));
assert.ok(!K.hubOnly({ engine: "pipewire" }) && !K.hubOnly(null));
assert.strictEqual(K.hostOf(K.id("sleepy-owl")), "sleepy-owl");

// one card: inputs on the left, processing in the middle, outputs on the right; nothing under the header, nothing overlaps
{
  const nodes = [node("tv", "in"), node("mic", "in"), node("app", "in", "device", 200, 80), node("duck", "mid", "proc", 250, 140), node("vol", "mid"), node("lim", "mid"),
    node("spk", "out"), node("hdmi", "out"), node("meter", "mid", "proc", 200, 90)];
  const edges = [{ s: "tv", sp: "out", t: "duck", tp: "in" }, { s: "app", sp: "out", t: "duck", tp: "side" }, { s: "duck", sp: "out", t: "vol", tp: "in" },
    { s: "vol", sp: "out", t: "lim", tp: "in" }, { s: "lim", sp: "out", t: "spk", tp: "in" }, { s: "lim", sp: "out", t: "meter", tp: "in" }];
  const pos = K.layoutCard(nodes, edges), rs = rectsOf(nodes, pos);
  noOverlap(rs);
  for (const r of rs) assert.ok(r.y >= C.head && r.x >= C.pad, `${r.id} clears the header and the edge`);
  const right = (id) => pos[id].x + nodes.find((n) => n.id === id).w;
  const midL = Math.min(...["duck", "vol", "lim", "meter"].map((id) => pos[id].x)), midR = Math.max(...["duck", "vol", "lim"].map(right));
  for (const id of ["tv", "mic", "app"]) assert.ok(right(id) <= midL - 40, `input ${id} left of the processing`);
  for (const id of ["spk", "hdmi"]) assert.ok(pos[id].x >= midR + 40, `output ${id} right of the processing`);
  assert.ok(pos.duck.x < pos.vol.x && pos.vol.x < pos.lim.x, "signal flows left to right");
  // the meter only ends the chain: it shares the outputs' column
  assert.strictEqual(pos.meter.x, pos.spk.x);
  // inputs are right-aligned (their outputs in one line); the unwired input (mic) is under the wired ones
  assert.strictEqual(right("tv"), right("mic"));
  assert.ok(pos.mic.y > pos.tv.y && pos.mic.y > pos.app.y);
  // the wired output sits level-ish with what feeds it; the unwired one under it
  assert.ok(pos.hdmi.y > pos.spk.y);
  const f = K.fit(rs);
  for (const r of rs) assert.ok(r.x + r.w + C.pad <= f.w && r.y + r.h + C.pad <= f.h, `${r.id} inside the card`);
}

// a voice loop (the living room's): the AEC's reference comes back from the speaker side, so the voice path reads left
// to right from the mic and the card is no wider than its longest chain
{
  const nodes = [node("music", "in"), node("mic", "in"), node("duck", "mid"), node("vol", "mid"), node("lim", "mid"), node("aec", "mid"),
    node("assist", "mid"), node("reply", "mid"), node("spk", "out")].map((n, i) => ({ ...n, x: i * 10, y: 0 }));    // (organize looks from the music first)
  const edges = [{ s: "music", sp: "out", t: "duck", tp: "in" }, { s: "duck", sp: "out", t: "vol", tp: "in" }, { s: "vol", sp: "out", t: "lim", tp: "in" },
    { s: "lim", sp: "out", t: "spk", tp: "in" }, { s: "lim", sp: "out", t: "aec", tp: "reference" }, { s: "mic", sp: "out", t: "aec", tp: "mic" },
    { s: "aec", sp: "clean", t: "assist", tp: "listen" }, { s: "assist", sp: "reply", t: "reply", tp: "in" }, { s: "reply", sp: "out", t: "duck", tp: "sidechain" }];
  const pos = K.layoutCard(nodes, edges);
  noOverlap(rectsOf(nodes, pos));
  assert.ok(pos.aec.x < pos.assist.x && pos.assist.x < pos.reply.x && pos.reply.x < pos.duck.x, "mic -> AEC -> assistant -> reply -> ducker");
  assert.ok(pos.duck.x < pos.vol.x && pos.vol.x < pos.lim.x && pos.lim.x < pos.spk.x, "ducker -> volume -> limiter -> speaker");
  const cols = new Set(["duck", "vol", "lim", "aec", "assist", "reply"].map((id) => pos[id].x));
  assert.strictEqual(cols.size, 6, "one chain of six: six columns");
}

// fed from another card (the bedroom's AEC on the hub, fed by Sleepy-Owl's mic): with the card's first blocks, not in a
// column of its own before them; a block wired only to other cards is laid out with them, not parked underneath
{
  const nodes = [node("tv", "in", "device", 350), node("duck", "mid"), node("vol", "mid"), node("spk", "out"), node("aec", "mid", "proc", 320, 130), node("assist", "mid"), node("send", "mid")];
  const edges = [{ s: "tv", sp: "out", t: "duck", tp: "in" }, { s: "duck", sp: "out", t: "vol", tp: "in" }, { s: "vol", sp: "out", t: "spk", tp: "in" },
    { s: "aec", sp: "clean", t: "assist", tp: "listen" }];
  const from = [{ t: "aec", tp: "mic" }, { t: "send", tp: "in" }, { t: "nothere", tp: "in" }];
  const pos = K.layoutCard(nodes, edges, from);
  noOverlap(rectsOf(nodes, pos));
  assert.strictEqual(pos.aec.x, pos.duck.x, "the AEC in the first column of processing");
  assert.strictEqual(pos.send.x, pos.duck.x, "a block fed from elsewhere: laid out, not parked");
  assert.ok(pos.send.y < Math.max(pos.aec.y, pos.duck.y) + 400);
  assert.ok(!Object.keys(pos).some((id) => id.includes("in:")), "no stand-ins in what comes back");
}

// a meter at the end of the chain is not a column of its own; one in the middle of it is (it is fed, then feeds on)
{
  const nodes = [node("eq", "mid"), node("vol", "mid"), node("lim", "mid"), node("meter", "mid"), node("spk", "out")];
  const edges = [{ s: "eq", sp: "out", t: "vol", tp: "in" }, { s: "vol", sp: "out", t: "lim", tp: "in" }, { s: "lim", sp: "out", t: "spk", tp: "in" }, { s: "lim", sp: "out", t: "meter", tp: "in" }];
  const pos = K.layoutCard(nodes, edges, [{ t: "eq", tp: "in" }]);
  noOverlap(rectsOf(nodes, pos));
  assert.strictEqual(pos.meter.x, pos.spk.x);
  assert.ok(pos.spk.x >= pos.lim.x + 220 + 40);
  const p2 = K.layoutCard(nodes, edges.concat([{ s: "meter", sp: "out", t: "spk", tp: "in2" }]));
  assert.ok(p2.spk.x >= p2.meter.x + 220 + 40);
}

// a card with only devices (a satellite whose blocks run elsewhere): inputs left, outputs right
{
  const nodes = [node("bmic", "in"), node("btv", "in"), node("bspk", "out")];
  const pos = K.layoutCard(nodes, []);
  noOverlap(rectsOf(nodes, pos));
  assert.ok(pos.bspk.x >= pos.bmic.x + 220 + 40);
  assert.deepStrictEqual(K.layoutCard([], []), {});
  assert.deepStrictEqual(K.fit([]), { w: C.minW, h: C.minH });
}

// the cards: the hub's first, the one with most wires to it next to it (below), the next above; each moved sideways so
// its wires to the others are short and run left to right where they can
{
  const cards = [{ host: "hub", w: 2000, h: 900, hub: true }, { host: "loud", w: 1200, h: 400 }, { host: "sleepy", w: 900, h: 400 }, { host: "wise", w: 600, h: 150 }];
  // six wires between the hub and Loud-Owl: the hub's TV and ducked music into its source (x 100 in its card), its
  // output back to the hub's AEC (x 1500 in the hub's card), the voice reply into its reply ducker
  const links = [
    { s: "hub", sx: 300, sy: 100, t: "loud", tx: 100, ty: 100 }, { s: "hub", sx: 700, sy: 300, t: "loud", tx: 100, ty: 160 },
    { s: "hub", sx: 1900, sy: 600, t: "loud", tx: 400, ty: 200 }, { s: "loud", sx: 1150, sy: 100, t: "hub", tx: 1500, ty: 400 },
    { s: "hub", sx: 650, sy: 200, t: "loud", tx: 100, ty: 220 }, { s: "hub", sx: 640, sy: 220, t: "loud", tx: 100, ty: 240 },
    // the bedroom voice loop: its mic to the hub's AEC, two wires back
    { s: "sleepy", sx: 250, sy: 100, t: "hub", tx: 1000, ty: 700 }, { s: "hub", sx: 1600, sy: 800, t: "sleepy", tx: 500, ty: 150 }, { s: "hub", sx: 1700, sy: 820, t: "sleepy", tx: 700, ty: 250 }];
  const p = K.place(cards, links);
  assert.ok(p.loud.y > p.hub.y, "most wires: right under the hub");
  assert.ok(p.sleepy.y < p.hub.y, "the next: right above it");
  assert.ok(p.wise.y > p.loud.y, "no wires: at the bottom");
  const all = cards.map((c) => ({ id: c.host, ...p[c.host], w: c.w, h: c.h }));
  noOverlap(all);
  assert.strictEqual(Math.min(...all.map((r) => r.x)), 0);
  for (const r of all) for (const q of all) if (r !== q && r.y < q.y) assert.ok(q.y >= r.y + r.h + C.gap - 1 || q.y >= r.y + r.h, "stacked with a gap");
  // no card sticks out past the widest one (the house stays as wide as its widest machine) ...
  for (const r of all) assert.ok(r.x + r.w <= 2000, `${r.id} within the hub's width`);
  // ... and none could do better sideways within that: its wires cost no less anywhere else. A loop (the bedroom's) has
  // to turn back somewhere.
  const cost = (host, xc) => links.filter((l) => (l.s === host) !== (l.t === host)).reduce((a, l) => {
    const xs = l.s === host ? xc : p[l.s].x, xt = l.t === host ? xc : p[l.t].x;
    return a + K.linkCost(xt + l.tx - (xs + l.sx));
  }, 0);
  for (const host of ["loud", "sleepy"]) for (let xc = 0; xc + cards.find((c) => c.host === host).w <= 2000; xc += 25)
    assert.ok(cost(host, p[host].x) <= cost(host, xc) + 1, `${host} at ${xc} would be better than ${p[host].x}`);
  const fwd = links.filter((l) => p[l.t].x + l.tx - (p[l.s].x + l.sx) >= 0).length;
  assert.ok(fwd >= 5, `${fwd} of ${links.length} wires run left to right`);
  assert.deepStrictEqual(K.place([], []), {});
  assert.deepStrictEqual(K.place([{ host: "hub", w: 300, h: 100, hub: true }], []), { hub: { x: 0, y: 0 } });
}

// stacking: a card that grew pushes the next one down; a new card goes at the bottom; order and x are kept
{
  const st = { hub: { x: 0, y: 0 }, loud: { x: 120, y: 500 } };
  const p = K.stack([{ host: "hub", w: 800, h: 700 }, { host: "loud", w: 400, h: 200 }, { host: "wise", w: 300, h: 100 }], st);
  assert.deepStrictEqual(p.hub, { x: 0, y: 0 });
  assert.deepStrictEqual(p.loud, { x: 120, y: 700 + C.gap });
  assert.deepStrictEqual(p.wise, { x: 0, y: 700 + C.gap + 200 + C.gap });
  const q = K.stack([{ host: "hub", w: 800, h: 300 }, { host: "loud", w: 400, h: 200 }], st);
  assert.deepStrictEqual(q.loud, { x: 120, y: 500 }, "room to spare: it stays where it was put");
}

// a folded card: inputs left, outputs right, nothing else
{
  const c = K.compact([node("a", "in"), node("b", "in", "device", 180, 60), node("s", "out")]);
  assert.ok(c.pos.s.x > c.pos.a.x + 220);
  assert.strictEqual(c.pos.a.x + 220, c.pos.b.x + 180);
  noOverlap(rectsOf([node("a", "in"), node("b", "in", "device", 180, 60), node("s", "out")], c.pos));
  assert.ok(c.h >= c.pos.b.y + 60);
}
// a card is never narrower than its header: a folded one with one device used to cut "2 blocks folded" off at 300 px
{
  const one = [node("spk", "out")];
  assert.strictEqual(K.compact(one).w, C.minW);
  assert.strictEqual(K.compact(one, 358.4).w, 359, "as wide as the header");
  assert.strictEqual(K.compact(one, 120).w, C.minW, "a short header changes nothing");
  const both = [node("a", "in"), node("s", "out")], c = K.compact(both);
  assert.strictEqual(K.compact(both, c.w + 80).w, c.w + 80);
  assert.deepStrictEqual(K.compact(both, c.w + 80).pos, c.pos, "what is in it stays where it was");
  const rs = [{ x: 24, y: 50, w: 220, h: 100 }];
  assert.strictEqual(K.fit(rs, 410).w, 410);
  assert.strictEqual(K.fit(rs, 100).w, K.fit(rs).w);
  assert.deepStrictEqual(K.fit([], 410), { w: 410, h: C.minH });
}
// a box or a note folds with the card it is in (where its middle is, the cards as they are unfolded): the hub's Voice
// box with the hub; one beside a card, or across two, with none
{
  const cards = [{ host: "hub", x: 0, y: 0, w: 2660, h: 540 }, { host: "kitchen", x: 1200, y: 620, w: 900, h: 200 }, { host: "office", x: 0, y: 900, w: 300, h: 100 }];
  assert.strictEqual(K.holder({ x: 312, y: 343, w: 859, h: 172 }, cards), "hub");
  assert.strictEqual(K.holder({ x: 1300, y: 660, w: 300, h: 120 }, cards), "kitchen");
  assert.strictEqual(K.holder({ x: 320, y: 905, w: 260, h: 70 }, cards), null, "a note beside the Office card");
  assert.strictEqual(K.holder({ x: 100, y: 400, w: 300, h: 400 }, cards), null, "middle between two cards");
  assert.strictEqual(K.holder({ x: 0, y: 0, w: 10, h: 10 }, []), null);
}

// a free spot never overlaps; inputs go left, outputs right
{
  const rs = [{ x: 24, y: 50, w: 220, h: 100 }, { x: 400, y: 50, w: 250, h: 120 }, { x: 800, y: 50, w: 220, h: 100 }];
  for (const side of ["in", "mid", "out"]) {
    const s = K.freeSpot(rs, 220, 100, side);
    assert.ok(!rs.some((r) => over(r, { ...s, w: 220, h: 100 })), side);
    assert.ok(s.y >= C.head);
  }
  assert.strictEqual(K.freeSpot(rs, 220, 100, "in").x, C.pad);
  assert.strictEqual(K.freeSpot(rs, 220, 100, "out").x, 800);
  assert.deepStrictEqual(K.overflow([{ x: -30, y: 20, w: 10, h: 10 }, { x: 50, y: 80, w: 10, h: 10 }]), { dx: C.pad + 30, dy: C.head - 20 });
  assert.deepStrictEqual(K.overflow([{ x: 30, y: 60, w: 10, h: 10 }]), { dx: 0, dy: 0 });
}

console.log("cards: ok");
