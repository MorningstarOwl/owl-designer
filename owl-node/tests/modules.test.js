// Owl Designer's page code (owlnode/web/designer.js and the modules in designer/) under node: every module is reached
// from designer.js, each one loads, and every import names a module and an export that exist (a browser refuses the
// whole page otherwise). The files are copied to a temporary folder marked "type": "module", so that any node with
// import() reads them as modules.
"use strict";
const assert = require("assert");
const fs = require("fs"), os = require("os"), path = require("path");
const { pathToFileURL } = require("url");

const web = path.join(__dirname, "../owlnode/web");
const files = ["designer.js", ...fs.readdirSync(path.join(web, "designer")).filter((f) => f.endsWith(".js")).map((f) => "designer/" + f)];

// every module is reached from designer.js (one left out would be served and never run)
const reached = new Set();
const follow = (f) => {
  if (reached.has(f)) return;
  reached.add(f);
  const src = fs.readFileSync(path.join(web, f), "utf8");
  for (const m of src.matchAll(/^import\b[^;]*?from\s+"(\.[^"]+)";/gm)) {
    const to = path.posix.normalize(path.posix.join(path.posix.dirname(f), m[1]));
    assert.ok(files.includes(to), `${f} imports ${m[1]}, which is not a module of the page`);
    follow(to);
  }
};
follow("designer.js");
for (const f of files) {       // the canvas helpers are taken from lib.js; a missing import only shows when that part is drawn
  const src = fs.readFileSync(path.join(web, f), "utf8"), named = (src.match(/^import \{([^}]*)\} from ".*lib\.js";/m) || [])[1] || "";
  for (const k of ["OwlDevices", "OwlWires", "OwlCards"]) if (!f.endsWith("lib.js") && src.includes(k + ".")) assert.ok(named.includes(k), `${f} uses ${k} without importing it`);
}
assert.deepStrictEqual([...reached].sort(), [...files].sort(), "every module is imported from designer.js");

// what designer.html's plain scripts leave on window: the canvas helpers as they are; React, React DOM and React Flow
// as stand-ins (nothing renders here)
const stub = () => new Proxy(function () {}, {
  get: (t, k) => (typeof k === "symbol" || k === "default" || k === "then" ? undefined : stub()),
  apply: () => stub(),
});
let rendered = 0;
Object.assign(globalThis, {
  window: globalThis,
  document: { getElementById: (id) => ({ id }) },
  React: stub(),
  ReactFlow: stub(),
  ReactDOM: { createRoot: (el) => ({ render: () => { assert.strictEqual(el.id, "app"); rendered++; } }) },
  OwlWires: require(path.join(web, "wires.js")),
  OwlDevices: require(path.join(web, "devices.js")),
  OwlCards: require(path.join(web, "cards.js")),
});

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "owl-designer-modules-"));
(async () => {
  try {
    fs.mkdirSync(path.join(tmp, "designer"));
    fs.writeFileSync(path.join(tmp, "package.json"), '{"type": "module"}\n');
    for (const f of files) fs.copyFileSync(path.join(web, f), path.join(tmp, f));
    await import(pathToFileURL(path.join(tmp, "designer.js")).href);
    assert.strictEqual(rendered, 1, "designer.js mounts the page once");
    const app = await import(pathToFileURL(path.join(tmp, "designer/app.js")).href);
    assert.strictEqual(typeof app.App, "function");
    const lib = await import(pathToFileURL(path.join(tmp, "designer/lib.js")).href);
    assert.strictEqual(lib.OwlCards, globalThis.OwlCards);
    // a Screen block's choices are the names of what is wired in, the same here as on the hub (tests/test_screen.py)
    const model = await import(pathToFileURL(path.join(tmp, "designer/model.js")).href);
    // camera links: the canvas shows the address at most, and swaps a pasted link for the hub's stand-in (tests/test_hidden.py)
    for (const [url, want] of [["rtsps://u:p@192.0.2.20:7441/T0ken", "rtsps://192.0.2.20:7441"], ["rtsp://u:pa/55@cam/x", ""], ["rtsp://u:12/3@cam/x", ""], ["rtsp://u:p@ss@cam/x", "rtsp://cam"],
      ["rtsp://[2001:db8::1]:554/x", "rtsp://[2001:db8::1]:554"], ["", ""]]) assert.strictEqual(model.rtspHost(url), want, url);
    const secret = { rtsp: { secret_params: ["url"] } }, stand = "rtsp://cam/#hidden:" + "a".repeat(32);
    const sent = { blocks: [{ id: "cam", type: "rtsp", params: { url: "rtsp://u:p@cam/x", video: true } }, { id: "v", type: "gain", params: {} }] };
    assert.deepStrictEqual(model.typedLinks(sent, secret), [["cam", "url"]]);
    const swapped = model.withHidden(sent, { cam: { url: stand } }, sent);
    assert.deepStrictEqual(swapped.blocks[0].params, { url: stand, video: true });
    assert.deepStrictEqual(model.typedLinks(swapped, secret), []);
    const edited = { blocks: [{ id: "cam", type: "rtsp", params: { url: "rtsp://u:p@cam/y" } }] };
    assert.strictEqual(model.withHidden(edited, { cam: { url: stand } }, sent), edited, "a link changed since stays");
    assert.strictEqual(model.withHidden(sent, undefined, sent), sent, "an engine that answers without stand-ins");
    const fx = JSON.parse(fs.readFileSync(path.join(__dirname, "fixtures/screen-choices.json"), "utf8"));
    const types = { cast: { label: "Nyx cast", engine: "cast" }, computer: { label: "Computer", engine: "computer" }, rtsp: { label: "RTSP", engine: "rtsp" }, screen: { engine: "screen", defaults: { show: "Automatic", rest: "in1", phones: true, jellyfin: true, popup: "Nothing" },
      inputs: [1, 2, 3, 4, 5, 6].map((n) => ({ id: `in${n}` })) } };
    for (const [bid, want] of Object.entries(fx.choices)) for (const [param, list] of Object.entries(want))
      assert.deepStrictEqual(model.screenChoices(fx.design, types, fx.design.blocks.find((b) => b.id === bid), param), list, `${bid}.${param}`);
    // the strip under the toolbar: a healthy clock is no news, a real fault is, and past trouble is a note
    const check = await import(pathToFileURL(path.join(tmp, "designer/check.js")).href);
    const strip = (ptp) => check.machineIssues({ hub: "h", blocks: [{ source: "nmos", host: "n", label: "N", status: { version: "1", ptp, clock: "ptp", registered: true } }] }, null)
      .flatMap((m) => m.items.map((i) => `${i.level} ${i.text}`));
    const quiet = { day: 0, last: null, longest_s: 0 }, once = { day: 1, last: 1798875693, longest_s: 23 };
    for (const [ptp, want] of [
      [{ state: "SLAVE", offset_ns: 2161, typical_ns: 1777, ok: true, trouble: quiet }, []],
      [{ state: "SLAVE", offset_ns: 90000000, typical_ns: 8000, ok: true, trouble: null }, []],
      [{ state: "SLAVE", offset_ns: 60000 }, []],                                    // an older hub
      [{ state: "SLAVE", offset_ns: 50000000 }, ["warn sound clock off"]],
      [{ state: "MASTER", offset_ns: 0, ok: true, trouble: quiet }, []],
      [{ state: "SLAVE", offset_ns: 2161, ok: true, trouble: once }, ["note clock held up 1× in a day"]],
      [{ state: "SLAVE", offset_ns: 5000000, ok: false, trouble: once }, ["warn sound clock off"]],
      [{ state: "SLAVE", offset_ns: 5, ok: false, stale: true, trouble: once }, ["bad PTP status stale"]],
      [{ state: "LISTENING", ok: false, trouble: quiet }, ["bad PTP LISTENING"]],
      [{}, ["bad PTP: no data"]],
    ]) assert.deepStrictEqual(strip(ptp), want, JSON.stringify(ptp));
    assert.deepStrictEqual([84, 12345, 4812345, null].map((v) => OwlDevices.clockText({ typical_ns: v })), ["84 ns", "12 µs", "4.8 ms", ""]);
    // a hub without video is not among the blocks: its status comes on its own
    const hubless = (status, hubB, satB) => check.machineIssues({ hub: "h", hub_version: "1", hub_build: hubB, hub_status: status, blocks: [], satellites: { n: { ok: true, version: "1", build: satB } } }, null)
      .flatMap((m) => m.items.map((i) => `${m.host} ${i.level} ${i.text}`));
    const fine = { version: "1", build: "a", ptp: { state: "MASTER", ok: true }, clock: "ptp", registered: true };
    assert.deepStrictEqual(hubless(fine, "a", "a"), []);
    assert.deepStrictEqual(hubless(fine, "a", "b"), ["n warn another build"]);
    assert.deepStrictEqual(hubless(null, "a", "a"), []);
    assert.deepStrictEqual(hubless({ ...fine, ptp: { state: "FAULTY" } }, "a", "a"), ["h bad PTP FAULTY"]);
    const routing = fs.readFileSync(path.join(web, "routing.html"), "utf8"), at = routing.indexOf("function ptpState(");
    const ptpState = new Function(routing.slice(at, routing.indexOf("\nconst ptpBadge", at)) + "; return ptpState;")();
    for (const [v, want] of [[2276, "ok"], [500000, "warn"]]) assert.strictEqual(ptpState({ ptp: { port_state: "SLAVE", offset_ns: 9e7, typical_ns: v } }, {}).cls, want);
    // a TV switched on the Network page is not somebody else's deploy: the canvas takes it over without a question
    const run = { blocks: [{ id: "tv", type: "screen", params: { rest: "in1" } }, { id: "v", type: "gain", params: { gain_db: 0 } }], wires: [{ id: "a", from: "v|out", to: "o|in" }] };
    const on = { ...run, blocks: [{ id: "tv", type: "screen", params: { show: "Automatic", rest: "in2" } }, run.blocks[1]], wires: [...run.wires, { id: "b", from: "mm|picture", to: "tv|in2" }] };
    assert.ok(model.samePictures(on, run));
    const nyx = { ...run, blocks: [{ id: "tv", type: "screen", params: { rest: "in1", phones: true } }, run.blocks[1]], wires: [...run.wires, { id: "c", from: "cast1|picture", to: "tv|cast" }] };
    assert.ok(model.samePictures(nyx, run), "phones let onto a TV");
    const ports = model.portsOf({ defaults: {}, outputs: [{ id: "out" }, { id: "picture", media: "video", only: "cast" }] }, {}).outputs;
    assert.deepStrictEqual(ports.map((p) => [p.media, p.only]), [["audio", undefined], ["video", "cast"]]);
    assert.ok(!model.samePictures({ ...on, wires: on.wires.slice(1) }, run), "another wire is gone");
    assert.ok(!model.samePictures({ ...on, blocks: [on.blocks[0], { id: "v", type: "gain", params: { gain_db: -3 } }] }, run), "another block changed");
    // a TV that "Which TV is this?" added, with its sound: nothing of anybody's work
    const more = { ...on, blocks: [...on.blocks, { id: "screen2", type: "screen", host: "k", params: {} }], wires: [...on.wires, { id: "wtv1", from: "screen2|out", to: "pw:k:x|in" }] };
    assert.ok(model.samePictures(more, run));
    assert.ok(!model.samePictures(run, more), "a TV is gone");
    assert.ok(!model.samePictures({ ...more, blocks: [...more.blocks, { id: "g", type: "gain", params: {} }] }, run), "another block is new");
    console.log(`ok: ${files.length} modules`);
  } finally {
    fs.rmSync(tmp, { recursive: true, force: true });
  }
})().catch((e) => { console.error(e); process.exit(1); });
