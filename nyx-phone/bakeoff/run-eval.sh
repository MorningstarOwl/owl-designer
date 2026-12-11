#!/bin/bash
# Score one model on the phone: start llama-server there (adb), forward its port, run eval.py, stop it.
#   run-eval.sh MODEL.gguf NAME [cpu|npu|gpu] [eval.py args...]
set -euo pipefail
cd "$(dirname "$0")"
ADB=${ADB:-$HOME/Android/Sdk/platform-tools/adb}
m=$1; name=$2; dev=${3:-cpu}; shift 3 || shift $#
case $dev in
    cpu) dir=llama; extra="" ;;
    npu) dir=llama-sd; extra="-ngl 99 -dev HTP0 -ub 128 -ot token_embd.weight=CPU,per_layer_token_embd.weight=CPU" ;;
    gpu) dir=llama-sd; extra="-ngl 99 -dev GPUOpenCL" ;;
esac
$ADB shell "pkill llama-server; true"
# adb on this phone waits for every child to exit, so the shell that runs the server stays in the background here
$ADB shell "cd /data/local/tmp/nyx/$dir && LD_LIBRARY_PATH=. ADSP_LIBRARY_PATH=. exec ./llama-server -m ../models/$m --jinja \
    -c ${CTX:-4096} -t ${THREADS:-5} --port 8080 --host 127.0.0.1 $extra ${EXTRA:-} > /data/local/tmp/nyx/server-$name.log 2>&1" < /dev/null &
SERVER_SHELL=$!
trap 'kill $SERVER_SHELL 2>/dev/null; $ADB shell "pkill llama-server" </dev/null >/dev/null 2>&1' EXIT
$ADB forward tcp:8080 tcp:8080 >/dev/null
for i in $(seq 1 120); do
    curl -sf http://127.0.0.1:8080/health >/dev/null 2>&1 && break
    sleep 2
done
mem=$(timeout 20 $ADB shell "grep VmRSS /proc/\$(pidof llama-server)/status" < /dev/null || true)
echo "server up ($mem)"
python3 eval.py --url http://127.0.0.1:8080 --name "$name" "$@" || true
$ADB shell "grep -E 'model size|memory|buffer size|offload' /data/local/tmp/nyx/server-$name.log | head -12; pkill llama-server; true"
