#!/usr/bin/env bash
# Owl: this machine joins the hub at @HUB@. The hub's designer made this script for one machine, and for half an hour.
# It installs owl-node with the hub's own copy of the installer and tells the hub when it runs; there is nothing to type
# there. Options for the installer go at the end of the line:  ... | bash -s -- --name kitchen --label "Kitchen"
# Everything is in functions and runs from the last line, so a download that breaks off runs nothing.
set -euo pipefail
HUB="@HUB@" PASS="@PASS@" VERSION="@VERSION@"
API="$HUB/api/dsp/join/$PASS"
KIT="$HOME/.local/share/owl-node/kit"
STEP="starting"

say() { printf '\033[1mowl:\033[0m %s\n' "$*"; }
json() { python3 -c 'import json, sys; a = sys.argv[1:]; print(json.dumps(dict(zip(a[::2], a[1::2]))))' "$@"; }
post() { # post WHAT JSON -> the hub's answer; its error as a message and 1
  local out code
  out=$(curl -sS -m 60 -w '\n%{http_code}' -H 'Content-Type: application/json' -d "$2" "$API/$1") || return 1
  code=${out##*$'\n'}; out=${out%$'\n'*}
  if [ "$code" = 200 ]; then printf '%s' "$out"; return 0; fi
  printf '%s' "$out" | field error >&2; return 1
}
field() { python3 -c 'import json, sys
try: print(json.load(sys.stdin).get(sys.argv[1]) or "")
except ValueError: print("")' "$1"; }
step() { STEP="$1"; say "$1"; post step "$(json step "$1")" >/dev/null 2>&1 || true; }
stop() { trap - EXIT; post failed "$(json error "$1")" >/dev/null 2>&1 || true; say "$1" >&2; exit 1; }
yes_no() { # the keyboard, although this script comes in on stdin; without one: no
  local a; { : </dev/tty; } 2>/dev/null || return 1
  read -r -p "owl: $1 [Y/n] " a </dev/tty || return 1
  [[ "${a:-y}" =~ ^[Yy] ]]
}
candidate() { apt-cache policy "$1" 2>/dev/null | sed -n 's/^ *Candidate: *//p' | grep -v '^(none)$' | head -1; }

docker_ready() { command -v docker >/dev/null && { docker compose version >/dev/null 2>&1 || sudo docker compose version >/dev/null 2>&1; }; }
need_docker() {
  docker_ready && return
  local pkgs=() c v more="https://docs.docker.com/engine/install/"
  command -v apt-get >/dev/null || stop "Docker with its compose plugin is needed here first: $more"
  sudo apt-get update -qq || true
  command -v docker >/dev/null || pkgs+=(docker.io)
  for c in docker-compose-v2 docker-compose-plugin docker-compose; do
    v=$(candidate "$c"); v=${v#*:}
    if [ -n "$v" ] && [ "${v%%.*}" -ge 2 ] 2>/dev/null; then pkgs+=("$c"); break; fi
    c=""
  done
  [ -n "$c" ] || stop "this system has no packaged Docker that is new enough: install it from $more and paste the line again"
  yes_no "Owl runs in Docker, which is not complete here. Install ${pkgs[*]} from your system's own packages?" \
    || stop "Docker with its compose plugin is needed here first: $more"
  step "installing Docker"
  sudo DEBIAN_FRONTEND=noninteractive apt-get install -y -q "${pkgs[@]}" >/dev/null || stop "installing ${pkgs[*]} failed"
  docker_ready || stop "Docker is installed but does not answer: restart this machine and paste the line again"
}

address() { ip -4 route get "$1" 2>/dev/null | sed -n 's/.* src \([0-9.]*\).*/\1/p' | head -1; }      # as the hub sees this machine
route_if() { ip -4 route get "$1" 2>/dev/null | sed -n 's/.* dev \([^ ]*\).*/\1/p' | head -1; }
node_runs() { curl -fsS -m 3 http://127.0.0.1:8362/healthz 2>/dev/null | field mode | grep -qx satellite; }

tell_hub() { # the hub pairs this machine with the code its installer made
  local code out
  step "waiting for Owl to start"
  for _ in $(seq 60); do node_runs && break; sleep 2; done
  node_runs || stop "Owl did not start here. Look at: docker logs owl-node-dsp-1"
  code=$(cat /var/lib/owl-node/pairing-code 2>/dev/null || sudo cat /var/lib/owl-node/pairing-code)
  trap - EXIT
  out=$(post done "$(json address "$ME" code "$code")") || { say "the hub did not take this machine (see above)" >&2; exit 1; }
  say "done. \"$(printf '%s' "$out" | field label)\" is in the designer now: $HUB/"
}

main() {
  local host_ip wifi=() name=() roles out c
  [ "$(uname -s)" = Linux ] || { say "Owl runs on Linux only" >&2; exit 1; }
  for c in python3 curl tar ip systemctl sudo; do command -v "$c" >/dev/null || stop "'$c' is missing here: install it and paste the line again"; done
  [ "$(id -u)" != 0 ] || stop "paste the line as the user whose desktop or music runs here, not as root (it asks for sudo itself)"
  host_ip=${HUB#*://}; host_ip=${host_ip%%:*}
  ME=$(address "$host_ip"); [ -n "$ME" ] || stop "no way to reach the hub at $host_ip from here"
  trap 'stop "stopped while $STEP"' EXIT
  out=$(post hello "$(json name "$(hostname -s)" address "$ME")") || { trap - EXIT; exit 1; }
  roles=$(sed -n 's/^roles: *\[\(.*\)\].*/\1/p' /etc/owl-node/node.yaml 2>/dev/null | tr -d ' ' || true)
  case ",$roles," in *,hub,*) stop "this machine is an Owl hub itself: paste the line on another one";; esac
  if [ -n "$roles" ] && node_runs; then
    say "Owl is installed and running here already: only joining it to the hub"
    tell_hub; return
  fi
  [ -S "/run/user/$(id -u)/pipewire-0" ] || stop "no PipeWire (the sound server) for $(id -un) here: log in to this machine's desktop, or install pipewire, and paste the line again"
  if [ -d "/sys/class/net/$(route_if "$host_ip")/wireless" ] && [[ " $* " != *" --wifi "* ]]; then
    yes_no "This machine is on Wi-Fi. Fine for a microphone or a TV, but music will not stay in step with other rooms. Go on?" \
      || stop "plug in a network cable and paste the line again"
    wifi=(--wifi)
  fi
  # a machine that has a name here keeps it (install.sh); a new one gets its own, or the next free one
  if [ -z "$roles" ] && [[ " $* " != *" --name "* ]]; then name=(--name "$(printf '%s' "$out" | field name)"); fi
  need_docker
  step "downloading Owl from the hub"
  rm -rf "${KIT:?}"; mkdir -p "$KIT"
  curl -fsS -m 120 "$API/kit" | tar -xz -C "$KIT" || stop "the download from the hub failed"
  step "preparing Owl (a few minutes, once)"
  local d=docker base; docker info >/dev/null 2>&1 || d="sudo docker"
  base="${OWL_NODE_BASE:-ghcr.io/morningstarowl/owl-node:main}"
  $d build -q --build-arg "BASE=$base" -t "owl-node:$VERSION" "$KIT" >/dev/null || stop "preparing the program failed (is the internet reachable here?)"
  step "installing"
  if { : </dev/tty; } 2>/dev/null; then OWL_JOIN=1 OWL_HUB_IP="$host_ip" bash "$KIT/install.sh" --node --no-build ${name[@]+"${name[@]}"} ${wifi[@]+"${wifi[@]}"} "$@" </dev/tty
  else OWL_JOIN=1 OWL_HUB_IP="$host_ip" bash "$KIT/install.sh" --node --no-build ${name[@]+"${name[@]}"} ${wifi[@]+"${wifi[@]}"} "$@" </dev/null; fi
  tell_hub
}
main "$@"
