# Nyx phone: her big brain from anywhere

Phone Nyx (the S23+ kiosk) reaches Hermes and, through it, the DeepSeek cloud model, wherever she is: at home on
Wi-Fi, on a hotspot or on someone else's Wi-Fi. Each of her chats can be reviewed on a page in Hermes's dashboard.
This doc is the plan and its record. plan.md §3 has the escalation order, and §10 decisions 3 and 6 are what this
builds on.

Status (2026-12-11): **R0 and R1 done**: the `nyx-phone` Hermes profile and `nyx.schumannmedia.net` behind
Cloudflare Access. The phone side (R2 on) waits for Phase 3's conversation milestone (M5), because the phase3 work
owns ApiServer.java, tools/nyx and the app version numbers.


> **Since 2026-12-24** (Grace's call) the Hermes agents are named for the room a Nyx stands in. The kiosk's profile is
> **`nyx-bedroom`** and she reaches it over the home network only, with `[room: Master Bedroom]` in front of every
> question. The name `nyx-phone`, the tunnel route below and its Access policies now belong to the personal Nyx on the
> carried phone (`nyx-personal/`), which uses them from its Phase 3. The rest of this page is the record of how the
> kiosk's remote path was built.

## What was already true (checked 2026-12-10)

- **Hermes on WiseOwl (192.168.1.212):** one gateway (`hermes-gateway.service`) with `gateway.multiplex_profiles: true`.
  Its api_server listens on 0.0.0.0:8642 and serves each profile at `/p/<profile>/v1/...`, with **a key per profile**.
  - It's OpenAI-compatible. SSE streaming sends a `: keepalive` comment every 10 s, so Cloudflare's 100 s idle timeout
    is never hit.
  - `X-Hermes-Session-Id` continues a session. `X-Hermes-Session-Key` scopes memory.
- **DeepSeek:** the voice profile's default model is `deepseek-v4.1-flash:cloud` through WiseOwl's Ollama (Ollama Cloud),
  but HA asks for the `hermes-voice` route, which maps to the local `qwen4-64k`.
- **Hermes dashboard:** `hermes-dashboard.service` on 127.0.0.1:3000, published as `chat.schumannmedia.net` behind Access.
  It takes plugins: `~/.hermes/plugins/<name>/dashboard/manifest.json` adds a sidebar tab. The plain-JS IIFE entry uses
  `window.__HERMES_PLUGIN_SDK__.React`, so it needs no build. An optional FastAPI `plugin_api.py` is mounted at
  `/api/plugins/<name>/`.
- **Remote access:** no Tailscale or WireGuard. `schumannmedia.net` is on Cloudflare, with two tunnels:
  - **Tiny-Owl** on owlpi (arm64): the NAS and HA apps.
  - **Salty-Owl** on WiseOwl.

  The reusable Access policy **SecureApps** is the login wall on every gated app. The hourly `lan-security.sh` Edge
  check enforces `edge-expect.txt` (owlhouse).
- **The phone:**
  - No SIM: Wi-Fi only.
  - `Brain.java` already speaks the OpenAI SSE dialect.
  - `network_security.xml` allows cleartext only to HA.
  - Her admin API (:8370, token-guarded, with exec and install) binds every interface. That's fine at home, but it
    must close on other networks before she leaves (R5).

## The choice: Cloudflare Tunnel + Access service token (the user's go-ahead, 2026-12-11)

| | Cloudflare Tunnel + Access | Tailscale | WireGuard on the router |
|---|---|---|---|
| New on WiseOwl | nothing | tailscaled (~40 MB) | nothing |
| New on the phone | two HTTP headers | a VPN app, always-on | a VPN app, always-on |
| Revoke one device | revoke the service token / rotate the profile key | remove the node | remove the peer |
| Battery when idle | nothing (one HTTPS request per escalation) | keepalives | low |
| Privacy | Cloudflare terminates TLS (as for HA, Nextcloud) | end-to-end | end-to-end |

## R0, done 2026-12-11: the `nyx-phone` Hermes profile

- `hermes profile create nyx-phone --clone-from voice --no-alias`. That copies the voice SOUL, skills, plugins and
  curated memory (MEMORY.md and USER.md), but not the api_server settings.
  - Its model is the default `deepseek-v4.1-flash:cloud`. There's no `hermes-voice` route, so the phone never lands on
    the local Qwen.
  - Its chats go to its own `profiles/nyx-phone/state.db`, apart from HA's turns and the prewarm pings.
- Its own `API_SERVER_KEY` (64 hex) is in the profile's `.env` (0600), with a copy at `~/.config/nyx-phone/hermes.key`
  (0600). It was never printed. The running gateway picked it up with no restart.
- Tested from WiseOwl:
  - The phone key gets 200 on `/p/nyx-phone/v1/models` and 401 on `/p/voice/` and the default profile.
  - The voice key and no key both get 401 on `/p/nyx-phone/`.
  - A streamed turn got the reply "I'm Nyx, the voice of the Owl House, and it's midnight sharp" in 1.53 s from
    `deepseek-v4.1-flash:cloud`, and came back with an `X-Hermes-Session-Id` header.
- SOUL: its own file since 2026-12-11, `owlhouse/profiles/nyx-phone.SOUL.md` (the voice SOUL with a phone
  opening and stricter talk rules: two short sentences, about thirty words, the answer first, no "let me check").
  Install by copying it to `~/.hermes/profiles/nyx-phone/SOUL.md`; Hermes reads it fresh every message.
  `apply-hermes-profiles.sh` doesn't manage this profile.

## R1, done 2026-12-11: `nyx.schumannmedia.net`

- **The Access application** `nyx` (self-hosted, `nyx.schumannmedia.net`, the whole host) has two policies:
  1. **SecureApps** (Allow): the house login wall, for people.
  2. **Nyx phone (service token)** (Service Auth): includes only the service token **`nyx-phone-s23`**, which lasts
     1 year (to 2027-12-10).
- **The Tiny-Owl tunnel route:** `nyx.schumannmedia.net`, path `^/p/nyx-phone/v1/`, to `http://192.168.1.212:8642`.
  Anything else on the host never reaches Hermes.
- **Tested** with no credentials: `/`, `/p/voice/...` and `/p/nyx-phone/...` all return 302 to
  `wicked-owl.cloudflareaccess.com`.
- **Tested end to end** from WiseOwl through Cloudflare (2026-12-11):
  - Token only, no Hermes key: 401. Key only, no token: 302 to the login.
  - Token and key on `/p/voice/`: 404 (the tunnel's catch-all; it never reaches Hermes).
  - Token and key on `/p/nyx-phone/v1/chat/completions`: a streamed answer in 1.6 s. "Loud and clear, sweetheart, and
    it's 42 degrees at home with a few clouds…" She used Home Assistant's weather through Hermes.
- **The check:** owlhouse `edge-expect.txt` has `nyx.schumannmedia.net | access`, so the hourly sweep FAILs if it ever
  answers without the login.
- **The phone's request** carries three headers: `CF-Access-Client-Id`, `CF-Access-Client-Secret` (from
  `~/.config/nyx-phone/cf-access.env`) and `Authorization: Bearer <hermes.key>`.
- **If she's lost:** revoke `nyx-phone-s23` under Zero Trust → Access controls → Service credentials, and replace
  `API_SERVER_KEY` in `profiles/nyx-phone/.env`. Neither touches HA, the voice profile or any other app.

## Next milestones

- **R2 (phone, new files): `brain/BigBrain.java`.**
  - An OpenAI SSE client (the parser from `Brain.java`) with the three headers.
  - Credentials are pushed to `files/secrets/` with `tools/nyx push`. They never go in the APK, git or logs, and
    /health says only "configured".
  - A `tools/nyx big "…"` command: the caption shows the reply, with timings and the route taken.
- **R3: one Hermes session per conversation.**
  - `X-Hermes-Session-Id` is kept while follow-ups continue; a new one starts after 5 minutes idle or "never mind".
  - The phone's turn log stores the session id.
  - Test: a follow-up is answered in context.
- **R4: routes and fallbacks.**
  - Order: tunnel → LAN direct `http://192.168.1.212:8642`, only on home Wi-Fi (a cleartext entry for that IP only) →
    direct cloud (plan §10.3) → "I can't reach my big brain right now".
  - Connect timeout 3 s; first-token timeout 8 s.
  - Test: a forced route switch shows each answer with its route, then a real run on a hotspot.
- **R5: safe to leave the house.**
  - The admin API answers only on the home network (home SSID/BSSID and a 192.168.1.0/24 peer).
  - A join-Wi-Fi screen (a list plus a password, or a Wi-Fi QR code via the camera).
  - Away from home, HA actions go through Hermes, so no HA token is used off the LAN.
  - Test: on a hotspot, :8370 refuses another device.
- **R6 (WiseOwl): the "Phone Nyx" dashboard tab.**
  - A plugin whose source lives in owlhouse and is installed by copy.
  - `plugin_api.py` reads `profiles/nyx-phone/state.db` read-only (`mode=ro`, `query_only`, paginated, short
    connections). It merges the phone's turn log, pulled from `/admin/voice/turns` while she's home, so her local and
    cloud turns show too.
  - Shows: time, tier (reflex/local/Hermes/cloud/offline), the reason for escalating, end-to-end and first-token
    latency, model, tokens, and the transcript with tool calls folded.
  - Reached only through `chat.schumannmedia.net` (SecureApps) plus the dashboard's own login.
- **R7: a day away.** Measure battery per hour, tunnel vs LAN latency (20 injected turns), and data per turn.

## Open decisions

- **The direct cloud fallback key on the phone:** an Ollama Cloud key (the same DeepSeek model), a DeepSeek API key,
  or none. Either way, with a spending cap.
- **How she gets online away from home:** your phone's hotspot or other Wi-Fi (both need R5), or an eSIM plan.
