#!/usr/bin/env bash
# A newcomer's install, for real, on a machine that never had owl-node: this checkout's install.sh --hub, the same command
# again, --remove; then a node from the hub's kit; then the last release (OLD below) updated to this one. CI runs it on clean amd64 and arm64 machines before a release is published
# (.github/workflows/owl-node.yml). It changes the machine it runs on (/etc, /opt, systemd), so it wants to be told:
#   OWL_FRESH_INSTALL=yes tests/fresh-install.sh
# The image owl-node:<VERSION> is used when it is loaded; else install.sh gets it, as it does for anyone.
set -Eeuo pipefail
[ "${OWL_FRESH_INSTALL:-}" = yes ] || { echo "this installs owl-node on this machine and removes it again: OWL_FRESH_INSTALL=yes $0" >&2; exit 2; }
for d in /etc/owl-node /opt/owl-node /var/lib/owl-node; do
  [ ! -e "$d" ] || { echo "$d exists: this machine already has owl-node, not touching it" >&2; exit 2; }
done
cd "$(dirname "$0")/.."
V=$(sed -n 's/^VERSION = "\(.*\)"/\1/p' owlnode/__init__.py)
BUILD=$(python3 -c 'import owlnode; print(owlnode.build_id())')

why() { # a failure shows what someone helping would ask for
  echo "::group::containers and logs"
  docker ps -a --format '{{.Names}}\t{{.Status}}\t{{.Image}}' || true
  for c in $(docker ps -a --format '{{.Names}}' | grep '^owl-node-' || true); do echo "== $c"; docker logs --tail 40 "$c" 2>&1 || true; done
  echo "::endgroup::"
}
AT=""
trap 'AT="line $LINENO: $BASH_COMMAND"' ERR
trap 's=$?; [ $s = 0 ] || { echo "fresh install: FAILED ($AT)" >&2; why; }' EXIT

gone() { # after --remove
  local left d
  left=$(docker ps -a --format '{{.Names}}' | grep '^owl-node-' || true)
  for d in /etc/owl-node /opt/owl-node /etc/systemd/system/owl-node.service /etc/systemd/system/owl-ptp4l.service; do [ ! -e "$d" ] || left="$left $d"; done
  [ -z "$left" ] || { echo "left behind: $left" >&2; return 1; }
  sudo sh -c 'ls /var/lib/owl-node.removed-*/etc/node.yaml /var/lib/owl-node.removed-*/opt/.env' >/dev/null || { echo "the settings were not kept" >&2; return 1; }
}

up() { # the hub answers everywhere, runs this code, and its containers stay up
  python3 - "$V" "$BUILD" <<'PY'
import json, sys, time, urllib.request
V, BUILD = sys.argv[1:]


def get(url):
    with urllib.request.urlopen(url, timeout=5) as r:
        body = r.read()
    return json.loads(body) if "json" in (r.headers.get("Content-Type") or "") else body.decode()


def engine():
    h = get("http://127.0.0.1:8362/healthz")
    assert (h["version"], h["build"]) == (V, BUILD), f"the engine runs {h}, this checkout is {V} build {BUILD}"


def page():
    assert "<html" in get("http://127.0.0.1:8361/").lower(), "the designer's page is not there"
    assert get("http://127.0.0.1:8361/api/info")["version"] == V


def house():
    inv = get("http://127.0.0.1:8361/api/dsp/inventory")      # through the page's own server, as the browser asks
    me = [b for b in inv["blocks"] if b.get("source") == "nmos" and b.get("is_hub")]
    assert me, "the hub is not in its own designer"
    st = me[0]["status"]
    assert st["registered"], "the hub is not registered"
    assert st["build"] == BUILD, f"the agent runs build {st['build']}, not {BUILD}"
    assert get("http://127.0.0.1:8362/api/dsp/health") is not None


for name, check in (("engine", engine), ("page", page), ("house", house)):
    t = time.time()
    while True:
        try:
            check()
            print(f"  {name}: ok after {time.time() - t:.0f} s", flush=True)
            break
        except Exception as e:
            if time.time() - t > 120:
                sys.exit(f"{name}: {type(e).__name__}: {e}")
            time.sleep(2)
PY
  local n bad
  sleep 20
  n=$(docker ps --format '{{.Names}}' | grep -c '^owl-node-')
  [ "$n" -ge 6 ] || { echo "only $n containers run (agent, audio, controller, dsp, registry, mediamtx)" >&2; return 1; }
  bad=$(docker ps -a --format '{{.Names}} {{.Status}}' | grep '^owl-node-' | grep -vE ' Up ' || true)
  [ -z "$bad" ] || { echo "not running: $bad" >&2; return 1; }
  for c in $(docker ps --format '{{.Names}}' | grep '^owl-node-'); do
    [ "$(docker inspect -f '{{.RestartCount}}' "$c")" = 0 ] || { echo "$c keeps restarting" >&2; return 1; }
  done
}

echo "== install (a newcomer's command, answers left at their defaults)"
./install.sh --hub --yes </dev/null
up
echo "== the line for a second machine"
pass=$(curl -fsS -X POST -H 'Content-Type: application/json' -d '{}' http://127.0.0.1:8361/api/dsp/join)
line=$(printf '%s' "$pass" | python3 -c 'import json, re, sys; print(re.search(r"https?://[^ \"|]+/join/[A-Za-z0-9_-]+", sys.stdin.read()).group(0))')
T=$(mktemp -d)
curl -fsS "$line" > "$T/join.sh"
bash -n "$T/join.sh"
grep -q "VERSION=\"$V\"" "$T/join.sh"
curl -fsS "http://127.0.0.1:8361/api/dsp/join/${line##*/}/kit" | tar -xz -C "$T"
bash -n "$T/install.sh"
echo "== the same command again: an update keeps the machine as it was"
before=$(sudo cat /etc/owl-node/node.yaml)
./install.sh --hub --yes </dev/null
up
[ "$before" = "$(sudo cat /etc/owl-node/node.yaml)" ] || { echo "node.yaml changed on a re-run" >&2; exit 1; }
echo "== remove"
./install.sh --remove </dev/null
gone
echo "== a node, from the hub's kit (what the line on a second machine runs)"
bash "$T/install.sh" --node --no-build --yes --name second </dev/null
sudo systemctl stop owl-node-netwatch.service      # it would restart this machine's network when the router ignores pings
python3 - "$V" "$BUILD" <<'PY'
import json, sys, time, urllib.request
for n in range(60):
    try:
        h = json.load(urllib.request.urlopen("http://127.0.0.1:8362/healthz", timeout=3))
        s = json.load(urllib.request.urlopen("http://127.0.0.1:8362/api/dsp/status", timeout=3))
        break
    except OSError as e:
        why = e
        time.sleep(2)
else:
    sys.exit(f"the node does not answer: {why}")
assert (h["version"], h["build"], s["mode"], s["host"], s["auth"]) == (sys.argv[1], sys.argv[2], "satellite", "second", "unpaired"), (h, s)
PY
./install.sh --pairing-code | grep -qE ': [2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}$'
bash "$T/install.sh" --remove </dev/null
gone

OLD=0.12.1     # the newest release before this one: what most people update from
echo "== $OLD, then the update to $V"
R=$(git rev-parse --show-toplevel)
git -C "$R" rev-parse -q --verify "v$OLD^{commit}" >/dev/null || git -C "$R" fetch -q --depth 1 origin "refs/tags/v$OLD:refs/tags/v$OLD"
mkdir "$T/old"; git -C "$R" archive "v$OLD" owl-node aes67 | tar -x -C "$T/old"
"$T/old/owl-node/install.sh" --hub --yes --name house --label "The house" </dev/null
for _ in $(seq 60); do curl -fsS -m 3 http://127.0.0.1:8362/healthz 2>/dev/null | grep -q "$OLD" && break; sleep 2; done
curl -fsS http://127.0.0.1:8362/healthz | grep -q "$OLD"
was() { sudo cat /etc/owl-node/node.yaml | grep -E '^(name|label|roles|interfaces|clock):|[{ ]id:'; }
before=$(was)
./install.sh --hub --yes </dev/null
up
[ "$before" = "$(was)" ] || { echo "the update changed the machine's name, roles or streams: $(was)" >&2; exit 1; }
grep -q "owl-node:$OLD" /opt/owl-node/.env.old
./install.sh --remove </dev/null
gone
echo "fresh install: ok (owl-node $V, build $BUILD)"
