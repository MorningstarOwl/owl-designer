# 2. Installing

[← Concepts](01-concepts.md) · [Guide](README.md) · **Installing** · [A tour of the designer →](03-designer-tour.md)

You install the **hub** first, then every other machine as a **node**, then (optionally) the **Home Assistant
add-on**. Each machine takes a few minutes.

## Before you start

On **every machine**:

- **Linux with PipeWire.** A desktop install has it; owl-node is in use on Ubuntu 26.04, Raspberry Pi OS 64-bit,
  Debian 12 and Debian 13. `ls /run/user/$(id -u)/pipewire-0` finds its socket when it runs.
- **Docker Engine with the compose plugin.** `docker compose version` should print a version. Install it from
  [docs.docker.com/engine/install](https://docs.docker.com/engine/install/) and add yourself to the `docker` group
  (then log in again): `sudo usermod -aG docker $USER`. The designer's line offers to do this on the other machines
  (not on Debian 12, whose own Docker packages are too old: install it there first).
- **git** on the hub and **curl** on the others: `sudo apt-get install -y git curl`.
- **Your desktop user.** Run the installer as the user whose PipeWire plays the sound, not as root; it asks for
  `sudo` when it needs it. owl-node waits for that user's PipeWire, so that user's session has to start at boot (a
  desktop that logs in by itself, or user lingering on a machine without a desktop).

For **the network**:

- **Wired Ethernet** for anything that plays music in step with other rooms. AES67 and PTP do not work well over
  Wi-Fi. A Wi-Fi machine can still be a node (see [Wi-Fi nodes](#wi-fi-nodes)): fine for a microphone or a voice
  assistant, not for in-sync music.
- **A PTP hardware clock** on the hub's network card, and on every node that should stay in step. Most Intel
  i210/i225/i226 cards have one, and so does the Raspberry Pi 5's built-in port. Check with
  `ethtool -T <interface>`: `PTP Hardware Clock: 0` (any number) means yes, `none` means no. Without one a machine
  still shows its devices in the designer, but its network audio drifts against the others.
- **A switch that passes multicast.** Most home switches do. An 8-channel stream is about 10 Mbit/s of multicast; a
  switch with **IGMP snooping** sends it only to the machines that play it, one without sends it to every port.
- **Fixed addresses** (a DHCP reservation per machine) make life easier, though the hub follows a paired node that
  moves.

For **Home Assistant** (optional): an **MQTT broker** (the Mosquitto add-on) for entities, and for the voice assistant
an **Assist pipeline**, the **Wyoming** integration and a wake word engine (openWakeWord).

## 1. The hub

```bash
git clone -q -b v0.15.0 https://github.com/MorningstarOwl/owl-designer.git
cd owl-designer
owl-node/install.sh --hub --dry-run      # optional: see every file it would write, change nothing
owl-node/install.sh --hub
```

What it does, in order:

1. Finds the wired interface of the default route, the network card with a PTP hardware clock, and whether a PTP
   service already runs. It makes the hub the network's clock (grandmaster).
2. Creates one 8-channel AES67 sender named after the machine and one receiver (`<name> RX 1`).
3. Downloads the engine image for its version (about 400 MB) from `ghcr.io/morningstarowl/owl-node` (amd64 and arm64), or
   builds it from the checkout when none is published (a few minutes on a PC, 20-40 on a Pi). A release such as `v0.15.0`
   always has one; `main`, where the next version is made, may not.
4. Asks whether to **start at boot** (`--enable` / `--no-enable` answer it in advance). Without it nothing comes back
   after a reboot.
5. Starts everything and prints the designer's address: `http://<hub>:8361/`.

Open that address. The **Devices** tree on the left lists the hub with its inputs and outputs. If you use Home
Assistant, add `--mqtt mqtt://user:password@<broker>:1883` now or later (see [Home Assistant](10-home-assistant.md)).

## 2. Every other machine

In the designer, press **Devices → ＋ Add a machine…**. It shows one line, for example:

```bash
curl -fsSL http://192.0.2.10:8361/join/K7QF-2M9X-R4TB | bash
```

Copy it, paste it into a terminal on the new machine as the user whose desktop or music runs there, and answer what it
asks: that machine's `sudo` password, whether to install Docker from the system's own packages when it is missing, and
whether Owl starts at boot. The designer shows how far it is, and the machine appears in the Devices tree by itself.
There is no address or code to type.

- The line works for **one machine** and for **30 minutes**. If something stops it, it says what; paste it again.
- The machine gets the **hub's own version** of Owl, from the hub. Only the system software under it (the published
  owl-node image) and Docker come from the internet.
- Two machines with the same name (fresh Raspberry Pis are all `raspberrypi`) get different ones: the second becomes
  `raspberrypi-2`. Options of [`install.sh`](#installsh-options) go at the end: `… | bash -s -- --name kitchen --label "Kitchen"`.
- On a machine where owl-node runs already it joins it to this hub, and **updates** it when it has another version than the
  hub. Its name, senders and receivers stay.
- Anyone who can open the designer can make such a line, as they can change anything else there.

What gets installed: the same detection as on the hub, with a stereo sender, a receiver, and the **dsp role** (it can run
processing blocks). The PTP service is installed as **backup**: it follows the hub and takes over as the clock when the
hub is off.

### A TV on its HDMI

When a TV is plugged into the new machine and its desktop is on that screen (Raspberry Pi OS with desktop), the line also asks
whether Owl may show pictures there. Say yes, and it installs what that takes: mpv, and on a Raspberry Pi
[Moonlight](https://moonlight-stream.org) from its makers' signed package source, to show computers. `… | bash -s -- --no-tv` skips it.

The designer then asks one thing, **Which TV is this?**, with the TVs that [Home Assistant](10-home-assistant.md) knows:

- **Its input is found by itself.** The TV tells the machine over the cable which HDMI socket it is in, and the hub looks up what Home
  Assistant calls that one. Only when the input has been given a name of its own ("PC") does the dialog ask for it.
- **Sound** goes to the TV when the machine has HDMI sound; pick another output, or nothing yet.
- **Add this TV** puts a [Screen](12-blocks.md#screen) block with that sound wire into the running design, and the TV is a row in the Network page's
  [Video grid](09-network.md). Unfinished work on the canvas stays as it was.

You can also answer later: the machine has a **Set up …** button in the Devices tree until its TV is in the design. Not set up by the line:

- pairing Moonlight with each computer (once, in Moonlight's own window on that machine);
- casting a phone's screen (the [cast key](12-blocks.md#nyx-cast) has to be copied there first) and Jellyfin
  (`~/.local/share/owl-node/kit/screen/install.sh --name "Kitchen TV" --jellyfin http://nas:30013`, then `owl-screen-signin`).

### By its address

The way without the line, for a machine you install from a checkout (`git clone`, then `owl-node/install.sh`): its last
lines print the node's **pairing code**; `owl-node/install.sh --pairing-code` shows it again later
(`~/.local/share/owl-node/kit/install.sh` on a machine that joined with the line). In the designer,
**Devices → ＋ Add a machine… → By its address…**, type the node's address (`192.0.2.21`, or
`192.0.2.21:8362`) and its pairing code, press **Add**.

<p><img src="../images/add-device.png" alt="Adding a machine by its address and pairing code" width="420"></p>

The hub pairs it, and within a few seconds the node appears in the Devices tree with its status, inputs and outputs,
and as a new card on the canvas. If it does not, the dialog says why (see
[Troubleshooting](14-troubleshooting.md#a-machine-does-not-appear-when-i-add-it)).

### Wi-Fi nodes

`install.sh` refuses a Wi-Fi interface unless you ask for it:

```bash
owl-node/install.sh --wifi
```

There is no PTP over the air, so the node runs on its system clock: the designer shows it with a **no PTP** chip and
the status strip names it. Its audio can drift and drop out, which is fine for a microphone or a room's voice
assistant, not for music in step with wired rooms. The hub sends a stream to a Wi-Fi node as unicast when that node is
the stream's only receiver, which Wi-Fi delivers far better than multicast; give such a wire 100-200 ms of latency
(select the wire).

### More senders and receivers

A machine's sender carries several sources side by side, each on its own channels (1-2, 3-4, …), and a receiving
machine takes the stream once and plays only the channels wired to it. The hub's 8-channel sender can carry four
different stereo sources to other rooms at once. If you need more, re-run `install.sh` with the full list:

```bash
owl-node/install.sh --hub --tx 'Living Room|channels=8' --tx 'Living Room 2|channels=8' \
  --rx 'Living Room RX 1' --rx 'Living Room RX 2'
```

Any `--tx`, `--rx`, `--vtx` or `--vrx` replaces all of them, so list every one you want. With too few channels,
Deploy… warns and sources share channels, which mixes them.

### Raspberry Pi notes

- The **Pi 5**'s Ethernet port has a PTP hardware clock; earlier Pis do not.
- An **I2S DAC HAT** without an ID EEPROM needs its overlay in `/boot/firmware/config.txt` (the maker names it, e.g.
  `dtoverlay=hifiberry-dacplus-std`) and a reboot before it appears as a sound card. If it crackles, see
  [Troubleshooting](14-troubleshooting.md#a-sound-card-is-silent-or-crackles-dac-hats).
- Building the image on a Pi takes 20-40 minutes; a released version is pulled instead.

## 3. The Home Assistant add-on (optional)

1. **Settings → Add-ons → Add-on store → ⋮ → Repositories**, add `https://github.com/MorningstarOwl/owl-designer`.
2. Install **Owl Designer**. It is a prebuilt image; nothing is compiled on your Home Assistant host.
3. In its **Configuration**, set `engine_url` to your hub, e.g. `192.0.2.10` (port 8362 is assumed). Start it and turn
   on **Show in sidebar**.

The add-on uses about 15 MB of RAM. Its port 8361 is off by default: set it in the add-on's **Network** section only
if you want the designer on your network without Home Assistant's login (the hub's own `:8361` already offers that).

## Checking that it works

- Each machine in the Devices tree has a green dot, a **PTP** chip (*PTP GM* on the hub, *PTP 84 ns* or similar on a
  node: its offset from the hub's clock) and its owl-node version.
- No strip under the toolbar. When there is one, it names the machines that need a look: *not answering*,
  *not paired*, *no PTP*, or a different owl-node version than the hub.
- The **Network** tab lists every machine with *PTP locked* or *PTP grandmaster*.

Then build [your first design](04-first-design.md).

## `install.sh` options

Everything is detected when not given. A re-run keeps the machine's name, roles, senders, receivers, MQTT settings
and start-at-boot choice.

| Option | What it does |
|---|---|
| `--hub` / `--node` | Install the hub (roles agent, audio, hub) or a node (agent, audio, dsp; the default). |
| `--dry-run` | Show every file and service it would change, change nothing. |
| `--yes`, `-y` | Answer every question with its default. |
| `--enable` / `--no-enable` | Start at boot, or not. Without it nothing comes back after a reboot. |
| `--no-start` | Write the files only. |
| `--remove` | Undo everything the installer did, the sound clock's service included. Your designs and settings move to `/var/lib/owl-node.removed-…`, passwords among them; delete that folder to forget them. |
| `--pairing-code` | Show this machine's pairing code and exit. |
| `--name NAME`, `--label LABEL`, `--area AREA` | The machine's id, its name in the designer, its Home Assistant area. |
| `--roles LIST` | `agent`, `audio`, `hub`, `dsp`, `video-enc`, `video-dec`, comma-separated. |
| `--media-if IF`, `--phc-if IF` | The network interface for media (a bridge such as `br0` is fine) and the one with the PTP hardware clock. |
| `--ptp keep\|grandmaster\|backup\|follower\|none` | `keep` uses an existing PTP service; the hub defaults to `grandmaster`, a node to `backup` (takes over when the hub is gone); `follower` never leads; `none`: no sound clock here, and later updates leave it so (chosen before 0.15, say it once more with the update). |
| `--ptp-udp` / `--no-ptp-udp` | Hub: also serve PTP over UDP, for Dante and other AES67 gear (see [Recipes](11-recipes.md#dante-and-other-aes67-gear)). Needs the hardware clock on the media interface itself. |
| `--wifi` | Accept a Wi-Fi media interface (no PTP: the system clock). Needed again on every re-run while on Wi-Fi. |
| `--tx 'LABEL[@GROUP][\|channels=N]'` | A sender (repeatable). Channels 1-8; 8 by default on a hub, 2 on a node. |
| `--rx 'LABEL[>SINK]'` | A stereo receiver (repeatable); `>SINK` links it to a sound card by itself. |
| `--vtx`, `--vrx`, `--video-dev` | Video senders, receivers and capture devices (experimental; see the comments at the top of `install.sh`). |
| `--mqtt URL` | Hub: Home Assistant over MQTT, `mqtt://user:password@host:1883`. |
| `--allowed-host NAME` | A name, besides addresses and local names, the designer may be opened by (a reverse proxy, Tailscale). Repeatable. |
| `--voice-allow IP` | An address, besides Home Assistant's first one, that may use the voice satellite. Repeatable. |
| `--restore-from NODE\|FILE`, `--restore-code CODE` | Hub: restore the previous hub's backup from a node (its address and pairing code) or a file. See [Replacing the hub](13-operations.md#replacing-the-hub). |
| `--old-hub-stays` | With `--restore-from`: the old hub stays on as a node, so its devices and the blocks on it keep their names. See [Moving the hub to another machine](13-operations.md#moving-the-hub-to-another-machine). |
| `--ha-name NAME`, `--ha-label LABEL` | Hub: the name and label Home Assistant knows it by (MQTT entities, the voice satellites), when it is not the machine's own. See [Moving the hub to another machine](13-operations.md#moving-the-hub-to-another-machine). |
| `--registry none` | A node: drop the registry of an install from before pairing existed. |
| `--image TAG`, `--build`, `--no-build` | Use a given image, always build it here, or use only what is loaded already (no build and no download). |

## Updating and removing

**Update** the hub first: `git fetch --tags && git checkout v0.15.0`, then the same `install.sh` command again; `--dry-run`
shows the difference first. Then the other machines: paste a new line there ([Updating](13-operations.md#updating)). The Home Assistant add-on is offered
as an update by Home Assistant itself.

**Remove** owl-node from a machine with `owl-node/install.sh --remove` (one that joined with the line has the installer in
`~/.local/share/owl-node/kit/install.sh`). Remove a node from the hub with its **⋯** menu
in the Devices tree, **Remove from this hub**.

Next: [A tour of the designer →](03-designer-tour.md)
