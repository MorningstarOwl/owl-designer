#!/system/bin/sh
# Run on the phone: does the Hexagon NPU give the same answer as the CPU, and how fast really?
#   sh phone-npu-check.sh MODEL [extra llama args...]
# Greedy decoding (temp 0) of one fixed prompt on CPU and on HTP0; prints both answers and llama's own timings.
cd /data/local/tmp/nyx/llama-sd || exit 1
export LD_LIBRARY_PATH=. ADSP_LIBRARY_PATH=.
m=$1; shift
P="You are Nyx, a playful voice assistant. In one sentence, why do owls hoot at night?"
run() {
    ./llama-completion -m ../models/$m -p "$P" -n 48 --temp 0 --seed 1 -c 1024 -t 5 -no-cnv "$@" 2>&1 \
        | grep -vE "^(llama_|load|print_info|ggml_|build|main:|system_info|sampler|generate|common_|\.|graph_|clip|srv|init|  )" | tr -s '\n' | tail -14
}
echo "=== CPU"; run -ngl 0 -dev none
echo "=== HTP0"; run -ngl 99 -dev HTP0 "$@"
