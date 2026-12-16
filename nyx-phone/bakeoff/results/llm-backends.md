## Qwen3.5-2B-Q4_0.gguf
temps cpu=52 gpu=41 battery=35
cpu t=5
| model                          |       size |     params | backend    | threads |            test |                  t/s |
| ------------------------------ | ---------: | ---------: | ---------- | ------: | --------------: | -------------------: |
| qwen35 2B Q4_0                 |   1.12 GiB |     1.88 B | CPU        |       5 |           pp512 |        130.06 ± 1.84 |
| qwen35 2B Q4_0                 |   1.12 GiB |     1.88 B | CPU        |       5 |            tg64 |         23.97 ± 0.79 |
Failed to write while dumping service battery: Broken pipe
temps cpu=72 gpu=53 battery=36
gpu opencl
| model                          |       size |     params | backend    | ngl | threads | dev          |            test |                  t/s |
| ------------------------------ | ---------: | ---------: | ---------- | --: | ------: | ------------ | --------------: | -------------------: |
| qwen35 2B Q4_0                 |   1.12 GiB |     1.88 B | OpenCL,HTP |  99 |       5 | GPUOpenCL    |           pp512 |         84.99 ± 9.69 |
| qwen35 2B Q4_0                 |   1.12 GiB |     1.88 B | OpenCL,HTP |  99 |       5 | GPUOpenCL    |            tg64 |          5.43 ± 0.00 |
temps cpu=52 gpu=47 battery=37
npu hexagon
| model                          |       size |     params | backend    | ngl | threads | dev          |            test |                  t/s |
| ------------------------------ | ---------: | ---------: | ---------- | --: | ------: | ------------ | --------------: | -------------------: |
| qwen35 2B Q4_0                 |   1.12 GiB |     1.88 B | OpenCL,HTP |  99 |       5 | HTP0         |           pp512 |       3022.66 ± 9.66 |
| qwen35 2B Q4_0                 |   1.12 GiB |     1.88 B | OpenCL,HTP |  99 |       5 | HTP0         |            tg64 |         34.46 ± 0.08 |
Failed to write while dumping service battery: Broken pipe
temps cpu=62 gpu=51 battery=36
## Qwen3.5-4B-Q4_0.gguf
Failed to write while dumping service battery: Broken pipe
Failed to write while dumping service battery: Broken pipe
temps cpu=45 gpu=41 battery=36
cpu t=5
| model                          |       size |     params | backend    | threads |            test |                  t/s |
| ------------------------------ | ---------: | ---------: | ---------- | ------: | --------------: | -------------------: |
| qwen35 4B Q4_0                 |   2.40 GiB |     4.21 B | CPU        |       5 |           pp512 |         41.74 ± 6.03 |
| qwen35 4B Q4_0                 |   2.40 GiB |     4.21 B | CPU        |       5 |            tg64 |         10.55 ± 0.60 |
Failed to write while dumping service battery: Broken pipe
temps cpu=68 gpu=57 battery=38
Failed to write while dumping service battery: Broken pipe
gpu opencl
| model                          |       size |     params | backend    | ngl | threads | dev          |            test |                  t/s |
| ------------------------------ | ---------: | ---------: | ---------- | --: | ------: | ------------ | --------------: | -------------------: |
| qwen35 4B Q4_0                 |   2.40 GiB |     4.21 B | OpenCL,HTP |  99 |       5 | GPUOpenCL    |           pp512 |         28.21 ± 2.51 |
| qwen35 4B Q4_0                 |   2.40 GiB |     4.21 B | OpenCL,HTP |  99 |       5 | GPUOpenCL    |            tg64 |          3.19 ± 0.24 |
temps cpu=51 gpu=46 battery=37
Failed to write while dumping service battery: Broken pipe
npu hexagon
| model                          |       size |     params | backend    | ngl | threads | dev          |            test |                  t/s |
| ------------------------------ | ---------: | ---------: | ---------- | --: | ------: | ------------ | --------------: | -------------------: |
/__w/llama.cpp/llama.cpp/ggml/src/ggml-hexagon/ggml-hexagon.cpp:1892: ggml-hex: dspqueue_read failed: 0x0000002e
Aborted 
temps cpu=55 gpu=46 battery=36
## gemma-4-E2B-it-Q4_0.gguf
temps cpu=45 gpu=41 battery=36
cpu t=5
| model                          |       size |     params | backend    | threads |            test |                  t/s |
| ------------------------------ | ---------: | ---------: | ---------- | ------: | --------------: | -------------------: |
| gemma4 E2B Q4_0                |   2.63 GiB |     4.63 B | CPU        |       5 |           pp512 |        185.48 ± 4.70 |
| gemma4 E2B Q4_0                |   2.63 GiB |     4.63 B | CPU        |       5 |            tg64 |         21.06 ± 0.66 |
temps cpu=70 gpu=53 battery=37
Failed to write while dumping service battery: Broken pipe
gpu opencl
| model                          |       size |     params | backend    | ngl | threads | dev          |            test |                  t/s |
| ------------------------------ | ---------: | ---------: | ---------- | --: | ------: | ------------ | --------------: | -------------------: |
| gemma4 E2B Q4_0                |   2.63 GiB |     4.63 B | OpenCL,HTP |  99 |       5 | GPUOpenCL    |           pp512 |        41.26 ± 10.68 |
| gemma4 E2B Q4_0                |   2.63 GiB |     4.63 B | OpenCL,HTP |  99 |       5 | GPUOpenCL    |            tg64 |          3.58 ± 0.40 |
temps cpu=48 gpu=45 battery=37
npu hexagon
| model                          |       size |     params | backend    | ngl | threads | dev          |            test |                  t/s |
| ------------------------------ | ---------: | ---------: | ---------- | --: | ------: | ------------ | --------------: | -------------------: |
/__w/llama.cpp/llama.cpp/ggml/src/ggml-hexagon/ggml-hexagon.cpp:1892: ggml-hex: dspqueue_read failed: 0x0000002e
Aborted 
temps cpu=56 gpu=47 battery=37
## gemma-4-E4B-it-Q4_0.gguf
Failed to write while dumping service battery: Broken pipe
Failed to write while dumping service battery: Broken pipe
temps cpu=46 gpu=41 battery=36
cpu t=5
| model                          |       size |     params | backend    | threads |            test |                  t/s |
| ------------------------------ | ---------: | ---------: | ---------- | ------: | --------------: | -------------------: |
| gemma4 E4B Q4_0                |   4.26 GiB |     7.46 B | CPU        |       5 |           pp512 |         32.23 ± 2.80 |
| gemma4 E4B Q4_0                |   4.26 GiB |     7.46 B | CPU        |       5 |            tg64 |          0.14 ± 0.01 |
Failed to write while dumping service battery: Broken pipe
temps cpu=60 gpu=49 battery=41
Failed to write while dumping service battery: Broken pipe
Failed to write while dumping service battery: Broken pipe
Failed to write while dumping service battery: Broken pipe
Failed to write while dumping service battery: Broken pipe
gpu opencl
