# 13. Running the house

[← Block reference](12-blocks.md) · [Guide](README.md) · **Running the house** · [Troubleshooting →](14-troubleshooting.md)

## Updating

1. **The hub first**: `git fetch --tags && git checkout v0.15.0` in the checkout (the newest version is on the
   [releases page](https://github.com/MorningstarOwl/owl-designer/releases)), then the same `owl-node/install.sh --hub` command as before. Add
   `--dry-run` to see the difference first.
2. **Then each node**: press **Devices → ＋ Add a machine…** and paste the line there, as when it was new. It brings the
   machine to the hub's version and keeps its name, senders and receivers. (From a checkout: the same two steps as on the
   hub, with `owl-node/install.sh` and no `--hub`.) A node of 0.14 or later cannot be paired by an older hub.
3. **The Home Assistant add-on**: Home Assistant offers the update by itself when a version is released.

The sound stops for up to half a minute while a machine changes over. A node with a TV: run `owl-node/screen/install.sh`
there too (`~/.local/share/owl-node/kit/screen/install.sh` after the line), for the programs that show pictures.

**To go back**, get the version you had (`git checkout vX.Y.Z`) and run the same command. From 0.15 to an older version, do that
on every machine, each from a checkout, and add the nodes again on the hub: the older hub does not know their keys. The
settings of the version before are in `/opt/owl-node/.env.old`.

A re-run also brings improved settings for the sound clock and keeps the old ones beside them (`.cfg.old`).

A re-run keeps the machine's name, roles, senders, receivers, MQTT settings and start-at-boot choice. Versions are
plain `X.Y.Z` everywhere (the add-on, the image, the release tag `vX.Y.Z`); the add-on's changelog says which hub
version it needs. The status strip names any node whose version differs from the hub's, and one that says the same
version but runs other code (**another build**); the inspector shows each machine's build.

## Monitoring

The hub watches itself and every node. The same list of issues is in three places:

- **Home Assistant**: the hub's device has a **Needs attention** problem sensor; its attributes list what is wrong.
  Build a notification automation on it.
- **Prometheus / Grafana**: `http://<hub>:8362/metrics`: PTP lock and offset per node, packets and losses per
  receiver, block restarts, meter levels, the health issues by kind; per sender `owl_tx_stalled`,
  `owl_tx_graph_errors_total` and `owl_tx_stall_heals_total`, per receiver `owl_rx_pipewire_no_packets`.
- **The API**: `GET http://<hub>:8362/api/dsp/health` returns the issues as JSON.

What counts as an issue: a node whose PTP is not locked; packet loss on a receiver in the last minute; a patched
receiver that gets no packets; a block that restarted in the last 10 minutes; a node that does not answer; a sound
card a wire waits for that is missing on a machine that is up; a Meter block with *Expect signal* that is silent; a
design that does not apply.

**Stalled streams.** An AES67 sender or receiver that PipeWire still calls "running" but that no longer processes
(its `pw-top` ERR count keeps rising) is a `stalled` issue. A unicast stream to a Wi-Fi node, which no packet counter
can watch, is `silent` when the receiving node's PipeWire says nothing arrives (about 40 s in). After 30 s stalled,
the node restarts that one stream's process (at most every 10 minutes, logged as "self-heal");
`OWL_STALL_HEAL=0` in the node's `.env` turns that off and keeps only the report. This is verified with PipeWire 1.6
(the owl-node image's, on a host running 1.6); with an older PipeWire on the host it is not checked yet, and on 1.0 a
stuck stream is not seen.

In the designer, the status strip, the [Network tab](09-network.md) and the 🔔 events show the same from the inside.

**Logs.** Each role is a container; on the hub, `docker logs -f owl-node-dsp-1` follows the engine (deploys, blocks,
the voice satellite) and `docker logs -f owl-node-audio-1` the AES67 senders and receivers. On a node,
`journalctl -u owl-node-netwatch` shows what its network watchdog did.

## Backups

The hub keeps a backup of everything that is not on a node already: the running design with its panels and presets,
the previous design, the canvas draft, the list of nodes, the wake-word switch and the MQTT settings (without the
password). **Every paired node keeps a copy**, refreshed within about 30 seconds of any change, so losing the hub does
not lose the house.

- `GET http://<hub>:8362/api/dsp/backup` downloads it at any time. `POST :8362/api/dsp/restore` with
  `{"code": "<the hub's pairing code>", "backup": …}` restores one; `owl-node/install.sh --pairing-code` on the hub shows
  the code.
- The cameras' links and the secrets the nodes' keys are made from never leave the hub, so they are in neither
  copy. A copy of the hub's whole `/var/lib/owl-node`, kept somewhere safe and put on a machine with the hub's name and
  address, has them too. It holds passwords: keep it to yourself.
- **Design ▾ → Export** saves just the design as a file (see [Deploying](06-deploy.md#export-and-import)).
- Not in the backup: the sound library (**Design ▾ → Sounds**: keep your originals), the MQTT password, and custom
  wake-word models.

## If the hub fails

**While it is off**, streams between nodes keep playing: each node keeps its own patches and its part of the design,
and with PTP hardware clocks one node takes over as the clock (`--ptp backup`, a node's default), so they stay in
step. What stops is what runs on the hub: its own sound devices and the blocks on it, wires that pass through it, the
designer, Home Assistant controls, the voice assistant and the camera relay.

### Replacing the hub

(On a machine that joined with the designer's line, the installer is `~/.local/share/owl-node/kit/install.sh`.)

On the replacement machine, restore from any node's copy:

```bash
owl-node/install.sh --hub --restore-from 192.0.2.21      # a node's address; it asks for that node's pairing code
```

or turn a node into the hub, from the copy it holds:

```bash
owl-node/install.sh --hub --restore-from /var/lib/owl-node/hub-backup.json
```

The designs come back. The nodes do not know the new hub yet: add each one again, with a new line from **＋ Add a machine…**
or its pairing code. (A copy made by 0.14.1 or earlier may hold the house key; then the nodes accept the new hub by
themselves.)

Then redo what the backup leaves out:

- the MQTT password (`--mqtt …`);
- the cameras' links: open each RTSP block and paste its link again;
- Home Assistant's address and token, if you use them ([Rooms and TVs](10-home-assistant.md#rooms-and-tvs));
- wires to the old hub's own sound devices, if the new machine's are different (they show as missing until re-wired);
- in Home Assistant, the Wyoming satellite's address.

### Moving the hub to another machine

Home Assistant knows the hub by the hub's name: its MQTT entities (`owl_dsp_<name>_…`) and its voice satellites
(`owl-dsp-<name>`) carry it. A new machine with another name would show up as a new device with new entities. To keep
them, give the new hub the old one's name for Home Assistant. When the old hub stays on as a node (it keeps its
speakers and sound devices), restore its backup with `--old-hub-stays`, so its devices and blocks keep their names:

```bash
owl-node/install.sh --hub --restore-from /var/lib/owl-node/hub-backup.json --old-hub-stays \
  --ha-name livingroom --ha-label "Living Room"
```

Before you start, check what can leave the hub. A voice assistant runs on the hub only, and so does a **stream move**
(a wire from an app's stream, such as a squeezelite player, into a block): a block fed by a move must stay on the hub,
or the app must play into the old hub's sound device without a move. The designer says "stream moves work on the hub
only" when a design breaks this.

Do it in this order, so the house never has two hubs or two clocks:

1. On the old hub, deploy the design with its own blocks marked as running on it (`host` = its name), so they stay
   with its sound devices once it is a node.
2. Turn the old hub into a node: `owl-node/install.sh --roles agent,audio,dsp` (with its video roles, if any). Its
   designer, registry and camera relay stop and its engine restarts as a node; its clock turns backup and it drops its
   own registry (the new hub gives it one when it pairs). Its MQTT bridge goes offline before the new one starts, so
   the two never fight over the same entities.
3. Copy `/var/lib/owl-node/mqtt.json` (and `dsp-mqtt.json`, the list of entities it published) to the new machine,
   then install the new hub as above. It becomes the grandmaster.
4. Add the old hub on the new one as a node (**Devices → ＋ Add a machine… → By its address…**, its pairing code), and then
   **every other machine** the same way or with a new line: they obey only the hub they were added on. Paste the cameras'
   links again, and set Home Assistant's address and token ([Rooms and TVs](10-home-assistant.md#rooms-and-tvs)).
5. In Home Assistant, point the Wyoming satellites at the new address if it has not followed them itself.

## Network ports

| Port | What | Where |
|---|---|---|
| 8361/tcp | the designer | hub |
| 8362/tcp | the engine's API | hub and nodes |
| 8360/tcp | NMOS node API | every machine |
| 8010-8011/tcp | NMOS registry | hub |
| 5004/udp, 239.69.x.x | AES67 audio (multicast; unicast to a Wi-Fi node) | every machine |
| PTP | layer 2 (Ethernet); with `--ptp-udp` also 319-320/udp | every machine |
| 9875/udp, 239.255.255.255 | SAP stream announcements | every machine |
| 10700/tcp (10701 and up) | the voice satellite, one port per room's assistant | hub |
| 8370/tcp (and up) | Stream out blocks, one port per block | hub |
| 8889/tcp, 8189/udp | browser previews (WebRTC) | hub |
| 8890/udp | SRT (video, camera relay) | hub and video nodes |
| 1883/tcp | MQTT, to your broker | hub |

## Security

- **Nodes obey only their hub.** A node is paired with a pairing code and from then on accepts its share of the design
  only from the hub it is paired with. A share carries block types, labels and parameters, never code or
  configuration of its own.
- **Other web pages cannot drive the designer.** The designer and the APIs answer only requests that name the machine
  by its address or a local name (`.local`, `.lan`, `.home.arpa`, `.internal`, a single-label name), and refuse
  writes and WebSockets that another site's page sends through your browser. Behind a reverse proxy or Tailscale's
  names, allow the name: `install.sh --hub --allowed-host owl.example.org`.
- **The voice satellite answers only Home Assistant** (the first address that connects; `--voice-allow` adds
  another).
- **Secrets**: the MQTT password is never shown or copied, and state files are readable by their owner only.
- **Camera links stay on the hub.** A link holds the camera's password, so the designer, the API, exported designs and
  downloaded backups get a stand-in that names only the camera's address. To change a link, paste a new one. The link
  itself is only in the hub's own files. The *picture* is not protected: anyone who can open the designer can watch its preview. Give each
  camera an account that can only watch.
- **No login on the LAN yet.** Anyone on your network who can reach the hub's port 8361 or 8362 can change the design.
  Home Assistant's sidebar is behind Home Assistant's login; for anything more, keep the hub on a trusted network.

Next: [Troubleshooting →](14-troubleshooting.md)
