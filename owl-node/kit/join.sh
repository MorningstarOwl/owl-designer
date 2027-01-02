#!/usr/bin/env bash
# Owl: this machine joins the hub at @HUB@. The hub's designer made this script for one machine, and for half an hour.
# It installs owl-node with the hub's own copy of the installer and tells the hub when it runs; there is nothing to type
# there. On a machine that runs owl-node already it brings that up to the hub's version. Options for the installer go at the end of the line:  ... | bash -s -- --name kitchen --label "Kitchen"
# When a TV is on this machine's HDMI, it also sets up the programs that show pictures there (asked first; --no-tv: never).
# Everything is in functions and runs from the last line, so a download that breaks off runs nothing.
set -euo pipefail
HUB="@HUB@" PASS="@PASS@" VERSION="@VERSION@" BUILD="@BUILD@"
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

same_build() { curl -fsS -m 3 http://127.0.0.1:8362/healthz 2>/dev/null | python3 -c 'import json, sys
h = json.load(sys.stdin); sys.exit((h.get("version"), h.get("build")) != tuple(sys.argv[1:]))' "$VERSION" "$BUILD"; }

get_kit() {
  step "downloading Owl from the hub"
  rm -rf "${KIT:?}"; mkdir -p "$KIT"
  curl -fsS -m 120 "$API/kit" | tar -xz -C "$KIT" || stop "the download from the hub failed"
}

get_image() { # the program: the published one of the hub's version, with the hub's own code on it
  local d=docker repo=ghcr.io/morningstarowl/owl-node base="${OWL_NODE_BASE:-}" err
  docker info >/dev/null 2>&1 || d="sudo docker"
  step "downloading the program (about 400 MB, once)"
  if [ -z "$base" ]; then
    base="$repo:$VERSION"; err=$(mktemp)
    if ! $d pull "$base" 2>"$err"; then
      grep -qiE 'manifest unknown|not found|denied|unauthorized' "$err" || { cat "$err" >&2; rm -f "$err"; stop "the download failed: is the internet reachable here, and is there room on the disk?"; }
      base="$repo:main"                                    # a hub that runs an unreleased version
      $d pull "$base" || stop "the download failed: is the internet reachable here, and is there room on the disk?"
    fi
    rm -f "$err"
  fi
  step "preparing Owl"
  $d build -q --build-arg "BASE=$base" -t "owl-node:$VERSION" "$KIT" >/dev/null || stop "preparing the program failed"
}

TV_SAYS=""
tv() { # the programs for the TV on this machine's HDMI. Nothing here keeps the machine from joining
  local name d
  [ "$WANT_TV" = 1 ] && grep -qsx connected /sys/class/drm/card*-HDMI-*/status || return 0
  [ ! -e /var/lib/owl-node/screen.json ] || { TV_SAYS=ready; return 0; }
  for d in "/run/user/$(id -u)"/wayland-*; do [ -S "$d" ] && break; d=""; done
  if [ -z "$d" ]; then TV_SAYS="no desktop is running on its screen, which showing pictures needs: log in there and paste a new line"; say "TV: $TV_SAYS"; return 0; fi
  [ -e "$KIT/screen/install.sh" ] || get_kit
  name=$(python3 -I "$KIT/owlnode/dsp/hdmi.py" 2>/dev/null || echo "a TV")
  yes_no "A screen is on this machine's HDMI ($name). Show pictures from Owl on it: computers, cameras, phones?" || return 0
  step "setting up the TV"
  if bash "$KIT/screen/install.sh" --get --name "$(hostname -s) TV" && [ -e /var/lib/owl-node/screen.json ]; then TV_SAYS=ready
  else TV_SAYS="its programs could not be set up (the terminal there says why)"; say "the TV could not be set up; the machine joins without it"; fi
}

tell_hub() { # the hub pairs this machine with the code its installer made
  local code out
  step "waiting for Owl to start"
  for _ in $(seq 60); do node_runs && break; sleep 2; done
  node_runs || stop "Owl did not start here. Look at: docker logs owl-node-dsp-1"
  code=$(cat /var/lib/owl-node/pairing-code 2>/dev/null || sudo cat /var/lib/owl-node/pairing-code)
  trap - EXIT
  out=$(post done "$(json address "$ME" code "$code" tv "$TV_SAYS")") || { say "the hub did not take this machine (see above)" >&2; exit 1; }
  say "done. \"$(printf '%s' "$out" | field label)\" is in the designer now: $HUB/"
  [ "$TV_SAYS" != ready ] || say "one thing is left for the TV: the designer asks there which one it is"
}

main() {
  local host_ip wifi=() name=() roles out c a rest=()
  WANT_TV=1
  for a in "$@"; do case "$a" in --no-tv) WANT_TV=0;; *) rest+=("$a");; esac; done
  set -- ${rest[@]+"${rest[@]}"}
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
    if same_build; then say "Owl is installed and running here already: only joining it to the hub"
    else
      say "Owl runs here already, in another version than the hub's ($VERSION): updating it (its sound stops for a moment)"
      need_docker; get_kit; get_image
      step "updating"
      local net=(); [ ! -d "/sys/class/net/$(route_if "$host_ip")/wireless" ] || net=(--wifi)
      OWL_JOIN=1 OWL_HUB_IP="$host_ip" bash "$KIT/install.sh" --no-build ${net[@]+"${net[@]}"} "$@" </dev/null
    fi
    tv; tell_hub; return
  fi
  [ -S "/run/user/$(id -u)/pipewire-0" ] || stop "no PipeWire (the sound server) for $(id -un) here: log in to this machine's desktop, or install pipewire, and paste the line again"
  if [ -d "/sys/class/net/$(route_if "$host_ip")/wireless" ] && [[ " $* " != *" --wifi "* ]]; then
    yes_no "This machine is on Wi-Fi. Fine for a microphone or a TV, but music will not stay in step with other rooms. Go on?" \
      || stop "plug in a network cable and paste the line again"
    wifi=(--wifi)
  fi
  # a machine that has a name here keeps it (install.sh); a new one gets its own, or the next free one
  if [ -z "$roles" ] && [[ " $* " != *" --name "* ]]; then name=(--name "$(printf '%s' "$out" | field name)"); fi
  # one that was installed before keeps what it does, and gets what the hub needs of it
  local role=(--node)
  if [ -n "$roles" ]; then case ",$roles," in *,dsp,*) role=(--roles "$roles");; *) role=(--roles "$roles,dsp");; esac; fi
  need_docker
  get_kit
  get_image
  step "installing"
  if { : </dev/tty; } 2>/dev/null; then OWL_JOIN=1 OWL_HUB_IP="$host_ip" bash "$KIT/install.sh" "${role[@]}" --no-build ${name[@]+"${name[@]}"} ${wifi[@]+"${wifi[@]}"} "$@" </dev/tty
  else OWL_JOIN=1 OWL_HUB_IP="$host_ip" bash "$KIT/install.sh" "${role[@]}" --no-build ${name[@]+"${name[@]}"} ${wifi[@]+"${wifi[@]}"} "$@" </dev/null; fi
  tv
  tell_hub
}
main "$@"
