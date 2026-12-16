# The Owl Designer guide

This guide takes you from an empty network to a house where every room plays, listens and answers. Read it in order
the first time; later, jump to the page you need.

![The designer: the Devices tree on the left, one card per machine on the canvas](../images/designer-overview.png)

| | Page | What it covers |
|---|---|---|
| 1 | [Concepts](01-concepts.md) | Hub, nodes, devices, blocks, wires, the draft and the running design; AES67, PTP and NMOS in a few lines each |
| 2 | [Installing](02-install.md) | What you need, the hub, every other machine, the Home Assistant add-on, every `install.sh` option |
| 3 | [A tour of the designer](03-designer-tour.md) | The toolbar, the Devices tree, machine cards, the inspector, the menus |
| 4 | [Your first design](04-first-design.md) | Step by step: a test tone to one speaker, then music in two rooms with a fader on your phone |
| 5 | [Working on the canvas](05-canvas.md) | Adding and wiring blocks, moving a block to another machine, Organize, boxes, notes, signal names, Check |
| 6 | [Deploying, history and files](06-deploy.md) | What Deploy… shows, Reset, Rollback, History, Export and Import, network latency |
| 7 | [Run mode, the probe and the injector](07-run-mode.md) | Live meters, wire health, listening to any point, playing a test signal into any input |
| 8 | [Panels and presets](08-panels.md) | Pages of faders and buttons for your phone, presets with fades |
| 9 | [The Network tab](09-network.md) | Machines, PTP, every AES67 sender and receiver, patches the design owns |
| 10 | [Home Assistant](10-home-assistant.md) | Entities over MQTT, the voice satellite, echo cancellation, one assistant per room |
| 11 | [Recipes](11-recipes.md) | Multi-room music, a doorbell, TV sound in another room, ESPHome speakers, cameras, Dante |
| 12 | [Block reference](12-blocks.md) | Every block: what it does, its ports and its parameters |
| 13 | [Running the house](13-operations.md) | Updating, monitoring, backups, replacing the hub, network ports, security |
| 14 | [Troubleshooting](14-troubleshooting.md) | What to check when something is silent, crackles or does not appear |

The screenshots show a demo house with four machines: **Living Room** (the hub), **Kitchen**, **Bedroom** and
**Office** (a laptop on Wi-Fi). Addresses in the examples are documentation addresses (`192.0.2.x`): use your own.
