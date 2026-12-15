#!/bin/bash
# Build LiteRT-LM's litert_lm_main and the Qualcomm NPU dispatch library for Android arm64, on WiseOwl.
#   build-litert-lm.sh [SRC]   (SRC default ~/src/LiteRT-LM, a checkout of a release tag)
# Gentle on memory: 4 jobs, Bazel's own estimate capped, and a watchdog that stops the build if the machine
# drops under 1.5 GB available (WiseOwl's resident model leaves little room; see the owlhouse notes).
set -uo pipefail
SRC=${1:-$HOME/src/LiteRT-LM}
cd "$SRC" || exit 1
export ANDROID_NDK_HOME=${ANDROID_NDK_HOME:-$(ls -d "$HOME"/Android/Sdk/ndk/* | sort -V | tail -1)}
export ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk}
export JAVA_HOME=${JAVA_HOME:-$(ls -d "$HOME"/.local/jdk/jdk-21* | head -1)}
BAZEL="$HOME/.local/bin/bazelisk --host_jvm_args=-Xmx2g"
OPTS="--config=android_arm64 --repo_env=CC=${HOST_CC:-gcc} --action_env=CC=${HOST_CC:-gcc} --action_env=CXX=${HOST_CXX:-g++} --jobs=${JOBS:-4} --local_resources=memory=4000 --show_progress_rate_limit=30"

watchdog() {
    while sleep 3; do
        avail=$(awk '/MemAvailable/ {print int($2/1024)}' /proc/meminfo)
        if [ "$avail" -lt 1500 ]; then
            echo "WATCHDOG: only ${avail} MB available, stopping the build" >&2
            pkill -f 'clang|cc1plus|rustc' ; $BAZEL shutdown
            exit 0
        fi
    done
}
watchdog & WD=$!
trap 'kill $WD 2>/dev/null' EXIT

echo "NDK $ANDROID_NDK_HOME"
$BAZEL build $OPTS //runtime/engine:litert_lm_main && \
$BAZEL build $OPTS @litert//litert/vendors/qualcomm/dispatch:dispatch_api_so
rc=$?
ls -la bazel-bin/runtime/engine/litert_lm_main bazel-bin/external/litert/litert/vendors/qualcomm/dispatch/*.so 2>/dev/null
exit $rc
