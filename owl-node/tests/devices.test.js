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
