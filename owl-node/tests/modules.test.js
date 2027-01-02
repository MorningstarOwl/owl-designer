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
    const fx = JSON.parse(fs.readFileSync(path.join(__dirname, "fixtures/screen-choices.json"), "utf8"));
    const types = { cast: { label: "Nyx cast", engine: "cast" }, computer: { label: "Computer", engine: "computer" }, rtsp: { label: "RTSP", engine: "rtsp" }, screen: { engine: "screen", defaults: { show: "Automatic", rest: "in1", phones: true, jellyfin: true, popup: "Nothing" },
      inputs: [1, 2, 3, 4, 5, 6].map((n) => ({ id: `in${n}` })) } };
    for (const [bid, want] of Object.entries(fx.choices)) for (const [param, list] of Object.entries(want))
      assert.deepStrictEqual(model.screenChoices(fx.design, types, fx.design.blocks.find((b) => b.id === bid), param), list, `${bid}.${param}`);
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
