// Owl Designer devices.js under node: a design's device ids find renamed devices, and look-alikes are offered.
"use strict";
const assert = require("assert");
const D = require("../owlnode/web/devices.js");

const SPK = "alsa_output.pci-0000_c5_00.6.analog-stereo", MIC = "alsa_input.pci-0000_c5_00.6.analog-stereo";
const dev = (host, node, extra) => ({ id: `pw:${host}:${D.baseName(node)}`, source: "pipewire", host, node, live: true,
  class: node.startsWith("alsa_input") ? "source" : "sink", ident: { base: D.baseName(node) },
  aliases: D.baseName(node) !== node ? [`pw:${host}:${node}`] : undefined, ...(extra || {}) });

// base names: WirePlumber's suffix goes, device parts and app names stay
assert.strictEqual(D.baseName(SPK + ".39"), SPK);
assert.strictEqual(D.baseName("alsa_output.pci-0000_c5_00.6"), "alsa_output.pci-0000_c5_00.6");
assert.strictEqual(D.baseName("SqueezeLite"), "SqueezeLite");

// refs: wires, layout, names, devices put on the canvas; processing block ids are not devices
{
  const r = D.refs({ wires: [{ from: "pw:h:a|out", to: "vol|in" }], layout: { "pw:h:b": {}, vol: {} }, devices: { "pw:h:c": {} }, canvas: { shown: { "nmos:x": true } } });
  assert.deepStrictEqual([...r].sort(), ["nmos:x", "pw:h:a", "pw:h:b", "pw:h:c"]);
}

// a device renamed by PipeWire is drawn under the id the design uses: its old name, or another suffix
{
  const spk = dev("wiseowl", SPK + ".39"), mic = dev("wiseowl", MIC + ".38"), other = dev("sleepy-owl", SPK);
  for (const old of [`pw:wiseowl:${SPK}`, `pw:wiseowl:${SPK}.39`, `pw:wiseowl:${SPK}.7`]) assert.ok(D.refersTo(old, spk), old);
  assert.ok(!D.refersTo(`pw:wiseowl:${SPK}`, mic));
  assert.ok(!D.refersTo(`pw:wiseowl:${SPK}`, other));                 // the same card on another machine is another device
  const ids = D.canvasIds([spk, mic, other], new Set([`pw:wiseowl:${SPK}.7`]), new Set());
  assert.deepStrictEqual(ids, { [spk.id]: `pw:wiseowl:${SPK}.7`, [mic.id]: mic.id, [other.id]: other.id });
  // two names for one device: the wired one wins
  const two = D.canvasIds([spk], new Set([`pw:wiseowl:${SPK}.7`, `pw:wiseowl:${SPK}.8`]), new Set([`pw:wiseowl:${SPK}.8`]));
  assert.strictEqual(two[spk.id], `pw:wiseowl:${SPK}.8`);
}

// look-alikes: same machine, same direction, the same USB model on another port or with another profile
{
  const oldMic = "pw:sleepy-owl:alsa_input.usb-C-Media_Electronics_Inc._USB_PnP_Sound_Device-00.analog-mono";
  const now = dev("sleepy-owl", "alsa_input.usb-C-Media_Electronics_Inc._USB_PnP_Sound_Device-01.analog-mono");
  const spkNow = dev("sleepy-owl", "alsa_output.usb-C-Media_Electronics_Inc._USB_PnP_Sound_Device-01.analog-stereo");
  const elsewhere = dev("wiseowl", "alsa_input.usb-C-Media_Electronics_Inc._USB_PnP_Sound_Device-00.analog-mono");
  const m = D.lookalike(oldMic, [spkNow, now, elsewhere]);
  assert.ok(m && m.block === now, "the same USB model, still a microphone, on the same machine");
  assert.deepStrictEqual(m.why, ["same USB model", "same profile"]);
  // another profile of the very same device still counts
  const prof = dev("sleepy-owl", "alsa_input.usb-C-Media_Electronics_Inc._USB_PnP_Sound_Device-00.mono-fallback");
  assert.strictEqual(D.lookalike(oldMic, [prof]).block, prof);
  // a device the design already uses is not offered; nor is a different card
  assert.strictEqual(D.lookalike(oldMic, [now], (b) => b === now), null);
  assert.strictEqual(D.lookalike(oldMic, [dev("sleepy-owl", "alsa_input.pci-0000_c5_00.6.analog-stereo")]), null);
  // two equally good candidates: no guess
  const twin = dev("sleepy-owl", "alsa_input.usb-C-Media_Electronics_Inc._USB_PnP_Sound_Device-02.analog-mono");
  assert.strictEqual(D.lookalike(oldMic, [now, twin]), null);
  // an app stream looks like the same app under a numbered name, never like a sound card
  const sq = { id: "pw:h:SqueezeLite-2", source: "pipewire", host: "h", node: "SqueezeLite-2", live: true };
  assert.strictEqual(D.lookalike("pw:h:SqueezeLite", [sq]).block, sq);
  assert.strictEqual(D.lookalike("pw:h:SqueezeLite", [dev("h", SPK)]), null);
}
console.log("devices: ok");

// machines: the snapshot of the house on 2026-12-06 (inventory and Nodes list, trimmed)
{
  const nm = (host, label, area, ptp, version, extra) => ({ id: `nmos:${host}`, source: "nmos", host, label, area, class: "node", inputs: [], outputs: [],
    status: { version, registered: true, ptp: { state: ptp, offset_ns: ptp === "SLAVE" ? 58 : 0 }, clock: ptp ? "ptp" : "internal" }, ...(extra || {}) });
  const pwd = (host, node, cls, label, sub) => ({ id: `pw:${host}:${node}`, source: "pipewire", host, node, class: cls, label, sub,
    inputs: cls === "sink" ? [{ id: "in" }] : [], outputs: cls === "sink" ? [] : [{ id: "out" }] });
  const devices = [
    nm("livingroom", "Living Room", "Living Room", "MASTER", "0.14.1", { is_hub: true, outputs: [{ id: "tx:a", label: "Living Room JPEG XS", media: "video" }] }),
    nm("loud-owl", "Loud-Owl", "Living Room", "SLAVE", "0.14.0", { inputs: [{ id: "rx:1", label: "Loud-Owl RX 1", media: "audio" }], outputs: [{ id: "tx:1", label: "Loud-Owl", media: "audio" }] }),
    nm("sleepy-owl", "Sleepy-Owl", "Master Bedroom", "FAULTY", "0.14.0"),
    nm("wiseowl", "WiseOwl", "Office", null, "0.13.2", { inputs: [{ id: "rx:v", label: "WiseOwl JPEG XS RX", media: "video" }] }),
    pwd("livingroom", "SqueezeLite", "app-out", "Music", "SqueezeLite"),
    pwd("livingroom", "alsa_output.pci-0000_c5_00.6.pro-output-0", "sink", "Living room speaker", "ALSA output"),
    pwd("loud-owl", "aes67-tx-loud-owl", "sink", "AES67 TX: Loud-Owl", "AES67 sender"),
    pwd("loud-owl", "aes67-rx-loud-owl-1", "source", "AES67 RX Loud-Owl RX 1", "AES67 receiver"),
    pwd("loud-owl", "alsa_output.platform-soc_107c000000_sound.stereo-fallback", "sink", "Loud-Owl speakers", "ALSA output"),
    pwd("sleepy-owl", "alsa_input.usb-x-00.mono-fallback", "source", "Bedroom TV", "ALSA input"),
    { id: "sap:1", source: "sap", host: "aes67", class: "source", label: "Dante flow", inputs: [], outputs: [{ id: "out" }] },
  ];
  const book = [{ host: "loud-owl", label: "Loud-Owl", ok: true, seen: true, added: true, auth: "key", key_ok: true, version: "0.14.0" },
    { host: "sleepy-owl", label: "Sleepy-Owl", ok: true, seen: true, added: true, auth: "key", key_ok: true, version: "0.14.0" },
    { host: "wiseowl", label: "WiseOwl", ok: false, seen: true, added: true, auth: "key", error: "timed out", version: "0.13.2" }];
  const ms = D.machines({ hub: "livingroom", devices, designBlocks: [{ id: "vol1" }, { id: "eqlo", host: "loud-owl" }], book, sats: {}, hubVersion: "0.14.1" });
  assert.deepStrictEqual(ms.map((m) => m.label), ["Living Room", "Loud-Owl", "Sleepy-Owl", "WiseOwl", "Network streams"]);
  const [lr, lo, so, wo, net] = ms;
  assert.ok(lr.isHub && lr.status.level === "ok" && lr.status.chips.some((c) => c.text === "PTP GM"));
  assert.deepStrictEqual(lr.inputs.map((e) => e.label), ["Living Room JPEG XS", "Music"]);        // a video sender is an input
  assert.deepStrictEqual(lr.outputs.map((e) => e.label), ["Living room speaker"]);
  assert.deepStrictEqual(lr.procs.map((b) => b.id), ["vol1"]);
  // the AES67 nodes and the NMOS node are transport, not inputs or outputs
  assert.deepStrictEqual(lo.transport.map((b) => b.id).sort(), ["nmos:loud-owl", "pw:loud-owl:aes67-rx-loud-owl-1", "pw:loud-owl:aes67-tx-loud-owl"]);
  assert.deepStrictEqual(lo.outputs.map((e) => e.label), ["Loud-Owl speakers"]);
  assert.strictEqual(lo.status.level, "ok");
  assert.deepStrictEqual(lo.procs.map((b) => b.id), ["eqlo"]);
  // Sleepy-Owl's PTP fault and WiseOwl's silence and old version are in their status
  assert.strictEqual(so.status.level, "warn");
  assert.ok(so.status.chips.some((c) => c.text === "PTP FAULTY"));
  assert.strictEqual(wo.status.level, "bad");
  assert.deepStrictEqual(wo.status.chips.map((c) => c.text), ["not answering", "no PTP", "owl-node 0.13.2"]);
  assert.deepStrictEqual(wo.outputs.map((e) => e.label), ["WiseOwl JPEG XS RX"]);                 // a video receiver is an output
  assert.strictEqual(net.kind, "streams");
  assert.ok(D.isTransport(devices[6]) && D.isTransport(devices[0]) && !D.isTransport(devices[5]));
}
// the same version is not the same code: a build of its own on one machine is named, in its card and in the strip
{
  const st = (version, build) => ({ kind: "node", isHub: false, sat: { ok: true, version, build }, node: null, book: null });
  const chips = (m, v, b) => D.machineStatus(m, v, b).chips.map((c) => c.text);
  assert.deepStrictEqual(chips(st("0.15.0", "aaaaaaaa"), "0.15.0", "aaaaaaaa"), ["0.15.0"]);
  assert.deepStrictEqual(chips(st("0.15.0", "bbbbbbbb"), "0.15.0", "aaaaaaaa"), ["0.15.0, another build"]);
  assert.strictEqual(D.machineStatus(st("0.15.0", "bbbbbbbb"), "0.15.0", "aaaaaaaa").level, "warn");
  assert.deepStrictEqual(chips(st("0.15.0", undefined), "0.15.0", "aaaaaaaa"), ["0.15.0"]);      // does not say: no claim
  assert.deepStrictEqual(chips(st("0.14.1", "bbbbbbbb"), "0.15.0", "aaaaaaaa"), ["owl-node 0.14.1"]);
  assert.ok(!D.otherBuild("0.15.1", "bbbbbbbb", "0.15.0", "aaaaaaaa"));                          // another version: its own words
}
// a hub without video has no block: its status comes on its own
{
  const [hub, n] = D.machines({ hub: "h", devices: [], designBlocks: [], book: [], sats: { n: { ok: true, version: "0.15.0", build: "b" } }, hubVersion: "0.15.0", hubBuild: "a",
    hubStatus: { version: "0.15.0", build: "a", registered: true, ptp: { state: "MASTER" } } });
  assert.deepStrictEqual(hub.status.chips.map((c) => c.text), ["PTP GM", "0.15.0"]);
  assert.deepStrictEqual(n.status.chips.map((c) => c.text), ["0.15.0, another build"]);
}
console.log("machines: ok");
