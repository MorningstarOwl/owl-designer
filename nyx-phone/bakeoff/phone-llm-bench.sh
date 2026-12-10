#!/system/bin/sh
# Run on the phone (adb shell, in /data/local/tmp/nyx): llama-bench over models x backends, with temperatures.
#   sh phone-llm-bench.sh threads|backends|soak MODEL...
# Output goes to stdout as markdown-ish lines; the host script saves it.
cd /data/local/tmp/nyx || exit 1
temps() {
    # the hottest CPU zone, the GPU and the battery, in degrees C
    cpu=0; gpu=0
    for z in /sys/class/thermal/thermal_zone*; do
        t=$(cat $z/type 2>/dev/null); v=$(cat $z/temp 2>/dev/null) || continue
        case $t in cpu*|*cpuss*|*cpu-*) [ "$v" -gt "$cpu" ] && cpu=$v ;; gpu*|*gpuss*) [ "$v" -gt "$gpu" ] && gpu=$v ;; esac
    done
    bat=$(dumpsys battery | grep temperature | head -1 | tr -dc 0-9)
    echo "temps cpu=$((cpu/1000)) gpu=$((gpu/1000)) battery=$((bat/10))"
}
cpu_bench() { (cd llama && LD_LIBRARY_PATH=. ./llama-bench -o md "$@" 2>&1 | grep -E '^\|'); }
sd_bench() { (cd llama-sd && LD_LIBRARY_PATH=. ADSP_LIBRARY_PATH=. ./llama-bench -o md "$@" 2>&1 | grep -E '^\||error|failed|not supported' | head -20); }
cool() { # wait for the CPU to come back under 45 C (at most 3 minutes) so runs start from the same place
    i=0; while [ $i -lt 36 ]; do c=$(temps | sed 's/.*cpu=\([0-9]*\).*/\1/'); [ "$c" -lt 45 ] && return; sleep 5; i=$((i+1)); done
}
mode=$1; shift
case $mode in
threads)
    for m in "$@"; do cool; temps; cpu_bench -m ../models/$m -p 256 -n 64 -r 2 -t 2,3,4,5,6,8; temps; done ;;
backends)
    T=${THREADS:-5}
    for m in "$@"; do
        echo "## $m"
        cool; temps; echo "cpu t=$T"; cpu_bench -m ../models/$m -p 512 -n 64 -r 2 -t $T; temps
        cool; echo "gpu opencl"; sd_bench -m ../models/$m -p 512 -n 64 -r 2 -t $T -ngl 99 -dev GPUOpenCL; temps
        cool; echo "npu hexagon"; sd_bench -m ../models/$m -p 512 -n 64 -r 2 -t $T -ngl 99 -dev HTP0; temps
    done ;;
soak)  # ten minutes of back-to-back generation on one backend: does it throttle?
    m=$1; dev=${2:-cpu}; T=${THREADS:-5}
    cool; temps
    end=$(( $(date +%s) + 600 ))
    while [ $(date +%s) -lt $end ]; do
        if [ "$dev" = cpu ]; then cpu_bench -m ../models/$m -p 128 -n 128 -r 1 -t $T | tail -1
        else sd_bench -m ../models/$m -p 128 -n 128 -r 1 -t $T -ngl 99 -dev $dev | tail -1; fi
        temps
    done ;;
esac
