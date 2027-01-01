# The programs a Screen block shows

A **Screen** block decides what the TV on a machine's HDMI shows. The programs run on the machine itself, as services of the user whose
desktop is on that screen. This folder installs them. The block only starts and stops them.

| Source in the block | Service | Comes from |
|---|---|---|
| Jellyfin | `owl-screen-jellyfin.service` | this folder ([jellyfin-mpv-shim](https://github.com/jellyfin/jellyfin-mpv-shim) and mpv) |
| Phone | `owl-screen-phone.service` | this folder (`phone.py` and mpv) |
| a wired Computer | `owl-screen-computer@….service`, one per computer and setting | this folder (`owl-screen-computer`) and [Moonlight](https://moonlight-stream.org) |
| a wired camera, or the pop-up | `owl-screen-stream@….service`, `owl-screen-popup@….service` | this folder (`owl-screen-stream`) and mpv |
| a phone that another Screen shows | `owl-screen-relay@….service` | this folder (`phone.py --watch`) and mpv |

## Install
The designer's **Add a machine** line does this by itself on a machine with a TV on its HDMI. By hand, on that machine (Raspberry Pi OS with its
desktop, labwc), not as root; `--get` installs missing packages, after asking:

    ./install.sh --get --name "Living room TV" --jellyfin http://nas:30013 --sink media-machine
    owl-screen-signin

Without `--jellyfin` there is no Jellyfin player, and no sign-in. `--name` is what the Jellyfin app shows under its Cast button. `--sink` is the null sink the sound goes into; the default is `screen`, made here.
Give the Screen block the same name under *Sound sink*, and wire its sound output into the room. `owl-screen-signin` shows a code to type into a Jellyfin app
that is already signed in (user picture > Quick Connect). The player then belongs to that account.

A phone's screen needs the same `/etc/owl-node/cast.key` as the Phone cast block, readable by the desktop's user, and tcp/10740 open to the Wi-Fi.
The hub and other screens hear on tcp/10741 what is on this one. The pop-up needs Xwayland, which the Raspberry Pi desktop has.

A computer's screen needs Moonlight here (`moonlight-qt`), paired once with that computer's Sunshine: open Moonlight on this machine and add it there.

Then add a Screen block on this machine in the designer and deploy. Take it away again with `./install.sh --remove`.

## What it plays
Measured on a Raspberry Pi 5 at 3840x2160, 60 Hz, 24-frame films:

| File | Decoded by | Dropped frames in 8 s |
|---|---|---|
| HEVC 10-bit, 1080p and 4K, HDR10 included (shown in normal range) | hardware | 0 |
| H.264 1080p | processor, 0.3 of a core | 0 |
| H.264 10-bit 1080p | processor, 1.1 cores | 1 |
| H.264 4K | processor, 1.5 cores | 0 |

AV1 and Dolby Vision profile 5 are converted by the Jellyfin server.

## A phone's screen
Phone Nyx's Cast button sends it as HEVC, up to 1080 lines and 60 pictures a second. It is shown only once the phone has proved it holds the
key; it is not encrypted on the way. The sound does not come here: it goes to the room's Phone cast block as always, and `phone.py` holds the
picture back so that the two meet. Measured on Loud-Owl 2026-12-26: the sound needs 183 ms to the speaker output, the picture 145 ms to the
desktop, and the TV adds its own. If lips and voices don't match, set `PHONE_PICTURE_DELAY_MS` (140; more = later picture) in
`~/.config/owl-screen/env` and run `systemctl --user restart owl-screen-phone`.

## When nothing is cast
A Screen that rests on *Nothing* shows the machine's desktop. `idle/quiet.png` makes that a page that says how to cast from a phone (drawn from
`idle/quiet.html` at 1920x1080; it names the room, so another room needs its own). On Raspberry Pi OS:

- Copy it to `~/.local/share/owl-screen/idle.png`, and name it as `wallpaper` in `~/.config/pcmanfm/default/desktop-items-0.conf` and
  `desktop-items-<output>.conf`, with `wallpaper_mode=fit`, `desktop_bg=#000000` and `show_trash=0`.
- The top bar can only be hidden down to a white line, so end it: `~/.config/labwc/autostart` stops `lwrespawn /usr/bin/wf-panel-pi` and the bar itself.
- A TV input that offers 4K at 30 only is better off at 1080p 60 for phones: a profile in `~/.config/kanshi/config`, then `pkill -HUP kanshi`.

## Troubleshooting
- What a computer's screen did: `systemctl --user list-units 'owl-screen-computer@*'`, then `journalctl _SYSTEMD_USER_UNIT=<that name>`.
- What a phone's screen did: `journalctl _SYSTEMD_USER_UNIT=owl-screen-phone.service`.
- Nothing under the Cast button: `systemctl --user status owl-screen-jellyfin`. "Condition check failed" means it is not signed in yet.
- What the block thinks: `docker logs owl-node-dsp-1 | grep screen:`
- Settings: `~/.config/owl-screen` (`env`, `jellyfin/conf.json`, `jellyfin/mpv.conf`). The installer writes its own values over them each time.
  `jellyfin/users.json` holds the sign-in: keep it private.
