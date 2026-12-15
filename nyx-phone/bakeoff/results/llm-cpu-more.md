temps cpu=49 gpu=44 battery=40
## LFM2.5-1.2B-Thinking-Q4_0.gguf
| model                          |       size |     params | backend    | threads |            test |                  t/s |
| ------------------------------ | ---------: | ---------: | ---------- | ------: | --------------: | -------------------: |
| lfm2 1.2B Q4_0                 | 661.25 MiB |     1.17 B | CPU        |       5 |           pp512 |        224.19 ± 4.26 |
| lfm2 1.2B Q4_0                 | 661.25 MiB |     1.17 B | CPU        |       5 |            tg64 |         50.04 ± 2.33 |
temps cpu=73 gpu=55 battery=39
## LFM2.5-1.2B-Thinking-BF16.gguf
| model                          |       size |     params | backend    | threads |            test |                  t/s |
| ------------------------------ | ---------: | ---------: | ---------- | ------: | --------------: | -------------------: |
| lfm2 1.2B BF16                 |   2.18 GiB |     1.17 B | CPU        |       5 |           pp512 |          4.41 ± 0.03 |
| lfm2 1.2B BF16                 |   2.18 GiB |     1.17 B | CPU        |       5 |            tg64 |          3.48 ± 0.02 |
temps cpu=58 gpu=51 battery=40
## NVIDIA-Nemotron3-Nano-4B-Q4_K_M.gguf
| model                          |       size |     params | backend    | threads |            test |                  t/s |
| ------------------------------ | ---------: | ---------: | ---------- | ------: | --------------: | -------------------: |
| nemotron_h ?B Q4_K - Medium    |   2.63 GiB |     3.97 B | CPU        |       5 |           pp512 |         15.50 ± 0.13 |
| nemotron_h ?B Q4_K - Medium    |   2.63 GiB |     3.97 B | CPU        |       5 |            tg64 |          9.03 ± 0.24 |
temps cpu=66 gpu=56 battery=41

[exited with code 0]
