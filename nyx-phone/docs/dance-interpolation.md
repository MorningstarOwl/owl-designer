# Smoother BESTie dance: frame-interpolation tools on WiseOwl's GPU (report, test and the hybrid, 2026-12-14)

The question: can an AI in-betweening tool smooth Nyx's dance if WiseOwl's GPU is given to it for a while? Four
candidates were offered: Flowframes, Video2X, Topaz Video, TensorPix / Neural.love.

**Answer, after a test:** only RIFE (Video2X's engine) runs on WiseOwl, and it's fast (68 full-size in-betweens in
47 s). It makes clean in-betweens for her small moves and smears her legs and arms on the big ones. **Built (app
0.8.29):** 167 in-betweens on 91 of the dance's 165 moves, the rest still a quick cut. See "The hybrid" below.

## What the dance is today

- 166 Gemini pictures, one per pose of the video's dancer (on the beats and halfway between), each **held** 0.16,
  0.33 or 0.5 s (`owl-avatar/owl_avatar/scenes.py` `BESTIE`, 46.5 s). Between poses the Rig nearly cuts
  (`STEP_FADE_S`) and jolts her hair/chest by the head's jump (`Physics.jolt`). So it reads as stop-motion at ~3.6 poses/s.
- The pictures are 1080x2400 RGBA cutouts (480 px of room on top) drawn over her painted rooms, all at the same
  place. (`full-scenes/manifest.json` `shift` moves only her effects with her head, not the picture.)
- How far she moves between two poses (head, from `heads`): median **41 px**, 90th percentile **151 px**, max
  **241 px** on the 1080 px canvas. Hands and feet move more.
- Every picture is a fresh drawing: hair strands, jean folds, earrings and hoops are not quite the same from one to
  the next.

## WiseOwl's GPU

- Radeon 8060S (Strix Halo, gfx1151), 32 GB carved out for the GPU, **AMD: no CUDA**. RADV Vulkan is installed.
  ROCm 6.4.2 is installed; PyTorch is not.
- Right now **33.3 of 34.4 GB of GPU memory is taken by Ollama's Qwen4** (llama-server), RAM has ~2 GB free and swap
  is full. "Dedicating the GPU" means stopping `ollama.service` for the run: Nyx's brain (Hermes on WiseOwl, the
  phone's remote brain included) is offline until it's started again. Running a second GPU job next to Qwen4 is how
  WiseOwl froze twice before.

## The four tools

| Tool | On WiseOwl? | Verdict |
|---|---|---|
| **Video2X** (6.x, C++) | Yes: Linux AppImage, RIFE through ncnn + Vulkan, works on AMD | **Viable engine, wrong wrapper.** It takes and writes video: the alpha is lost and every gap gets the same number of in-betweens (ours are 0.16 to 0.5 s). Use its engine directly instead: **rife-ncnn-vulkan** (Linux build, folder of PNGs in and out, RIFE 4.x models take any time step). |
| **Flowframes** | No: Windows-only GUI (the table's "Linux" is wrong) | **Not viable here.** Its useful features (transparency is interpolated, frame dedup can be turned off) are things a small script around rife-ncnn-vulkan does too. |
| **Topaz Video** | No: the last Linux build was a 2024 beta (5.0.3); under Wine it runs on the CPU only (it uses DirectML) | **Not viable locally.** Subscription. Topaz also sells its interpolation models (Chronos, Apollo) through a cloud API, which needs no GPU at all, but it means paying per job and uploading her art. |
| **TensorPix / Neural.love** | Doesn't use the GPU: web upload | **Only good for a quick look.** Video in and out (alpha lost, so an MP4 on a flat backdrop), fixed 2x/4x/8x, and her pictures go to a third party. |

So the one that runs on this machine is **RIFE via rife-ncnn-vulkan** (the engine inside Video2X and inside
Flowframes's AMD mode). Measured: 68 full-size in-betweens in 47 s, so
the whole dance in ~5 min.

## The real catch: these are video interpolators, and our gaps are big

All four tools (Topaz's Chronos and Apollo too) estimate optical flow between two **neighbouring video frames** and
warp along it. Two problems for our dance:

1. **Big moves.** Flow models are fine with a 41 px step. With 150 to 240 px steps, and arms swinging past her body,
   they tend to smear: arms melt or show twice, hands blur. That's roughly 1 in 10 of our 165 transitions.
2. **Pictures that don't match.** Flow only moves pixels; it can't explain a hoop that changed shape or a jean fold
   that moved. Those details cross-fade in the middle, so they shimmer.

Likely result: the small steps look much smoother, the big ones look worse than the cut we have now. **The test
confirmed it.** A fallback: in-betweens only on the gaps under ~100 px and keep the cut on the big ones.

## The test (run 2026-12-14)

The hardest 8 s of the dance (35.2 to 43.3 s, poses 124 to 153: the most head travel of any 8 s, ~2,090 px), each
pose drawn over her living room. (By mistake each was also moved by its `shift`, which the phone doesn't do: that
made her moves in the test somewhat bigger than they are. The hybrid below has it right.) The room doesn't move, so
the finished picture was interpolated, like real video (for the phone, alpha would be a second run). RIFE **v4.26**
through TNTwise's rife-ncnn-vulkan 20250112 build, 12 fps, in-betweens per gap in proportion to its hold: 68 new frames.
Scripts, frames and videos are in `~/.cache/nyx-rife` on WiseOwl (not in git): `scripts/prep.py`, `run.sh`
(unloads Qwen4 with `ollama stop`, loads it again on exit, also on failure), `render.sh`; results
`work/compare-rife-v4.26.mp4` (now | RIFE, side by side) and `work/compare-rife-v4.26-slow.mp4` (3 fps).

- **A WiseOwl gotcha:** the first try ran on **llvmpipe** (Mesa's CPU Vulkan), not the Radeon. ROCm's older
  `/opt/amdgpu/.../libdrm_amdgpu.so.1` (2.4.124) is first in the loader's path, and Mesa 26.2's RADV fails with it
  (`amdgpu_query_sw_info(... prt_wa_control_bit) failed`), so Vulkan quietly falls back to the CPU. Any Vulkan
  program on WiseOwl hits this (Video2X too). Fix for one process, no sudo:
  `LD_PRELOAD=/usr/lib/x86_64-linux-gnu/libdrm_amdgpu.so.1 VK_DRIVER_FILES=/usr/share/vulkan/icd.d/radeon_icd.json`.
  `run.sh` sets both and stops if it still sees llvmpipe.
- **Speed:** 68 in-betweens at 1080x2340 in **47 s** on the 8060S, most of it loading the model again for each
  frame. The whole dance (392 in-betweens) would be ~5 min. Qwen4 was off for about a minute and came back by itself.
- **Small moves (head moves under ~60 to 80 px): good.** In-betweens look drawn: arms and legs partway between the
  two poses, no doubles.
- **Head, hair and body on big moves: fine.** They glide. Where Gemini drew her hair's blue and pink on different
  sides, it cross-fades in the middle frames (mild).
- **Arms and legs on big moves: bad.** A leg kicked up (and down again) turns into a dark smear with a ghost of the
  red shoe; an arm going from raised to a fist fades out and in again instead of swinging; a hand passing her body
  leaves a ghost. That's exactly the moves a dance is about, and RIFE v4.26 is one of its best models for big
  motion, so a different RIFE model isn't likely to change it much (v4.25-heavy and v4.26-large are in the build,
  untried, ~1 min each).

How many moves are small, whole dance, by head travel: **107 of 165 under 60 px, 131 under 80 px, 135 under
100 px**. Head travel misses a leg kicked with the head still, so the cutoff should be checked by eye on the
in-betweens, not only by number.

**So:** RIFE as an all-over smoother, no. RIFE on the small moves only (in-betweens where they look right, today's
quick cut on the big ones) is cheap and would make most of the dance flow. The big moves need drawn in-betweens:
Gemini, the way her poses were made (a stick figure halfway between two poses), or a generative tool (below).

## The hybrid (built 2026-12-14, app 0.8.29)

`owl-avatar/art/inbetween.py`: `candidates` makes in-betweens for every move of the dance into
`~/.cache/nyx-full/inbetween/` (389 in 10 min on the 8060S, Qwen4 unloaded meanwhile and loaded again after) with a
ghost score and a review sheet each; `build` / `install` put the chosen ones into `full-scenes` (`build_full.py
scenes` runs `install` too, since it rebuilds that folder). scenes.py: `INBETWEEN` (the chosen moves),
`INBETWEEN_FPS = 12`, `smoothed()` (each pose's hold shared out among it and its in-betweens: the dance still lasts
46.5 s, now 333 steps).

- **Her transparency: triangulation matting.** Both poses go over a dark green and over a bright green, RIFE makes
  each in-between on both, and where the two differ is how clear she is. Exact: the drawn poses come back with no
  alpha or colour error. (One green backdrop wasn't: blue and pink hair edges hide the green in them and came back
  solid.) Then alpha within 10 of 0 or 255 is snapped (RIFE's noise, else each picture is 60% bigger) and green is
  kept under red and blue (where RIFE's two pictures disagree on a smeared limb, green leaks in; she wears none).
- **The ghost score:** how much of her an in-between draws half-clear beyond the two poses, as a share of her; a
  move's score is its worst in-between. By eye: under ~0.016 clean; 0.02 to 0.03 a hand or arm now and then
  half-clear for one frame (reads as motion blur at 12 fps); 0.033 and up raised hands dissolve; over ~0.07 legs
  smear into dark blobs. **Chosen: under 0.03**, 91 moves, 167 in-betweens.
- **The phone:** +19 MB of WebP (~111 KB each, like the poses). Her hair and chest are pushed once per real pose, by
  the whole move from the last one (`Rig.lastPose`), so they bounce as before. On the S23+, through two whole dances:
  drawing a frame took a median 1 ms, at most 16 ms (at 30 fps), all 333 steps shown, no skipped-frame warnings. The
  read-ahead (5 pictures) keeps up.
- **Not done:** the 74 big moves are still a cut. They'd need drawn in-betweens (Gemini, from a stick figure halfway
  between two poses) or a generative tool (below). The bop loop before the dance has none either.

## The headphones loop (2026-12-14, app 0.8.30): ease frames

The tool now works on any scene in `scenes.SMOOTHABLE`: the dance, and the headphones loop with its wrap from
phones-4 back to phones-1. A move is named after both of its pictures, `phones-3-5-i1`, because phones-3 moves to
both phones-5 and phones-4. The dance's 167 in-betweens were renamed to match (same pictures). `candidates
headphones` made its 6 moves, 47 in-betweens, in 72 s.

**None of the 6 moves came out clean whole.** Every one is a big move by the dance's measure:
- 1→2: a hand from her hip to her headphones.
- 2→3 and 5→3: both hands swing down, or up into the air.
- 3→5: both hands up to her headphones, with her hair flipping to the other side.
- 3→4 and 4→1: a leg kicks up and comes back down.

The middle in-betweens dissolve her hands and blur her kicking leg into a dark smear. The ghost scores don't help
here: they run 0.02 to 0.09 even on in-betweens that look clean by eye. (Every dance move taken scored under 0.03.)

**Taken: ease frames.** For each move, only the clean in-betweens by its two ends, picked by eye (`scenes.EASE`). So
she eases out of one picture, cuts, and eases into the next. Each ease frame is held for one in-between's share of
the hold (about 1/12 s), and the picture itself for the rest. The loop still lasts 4.4 s, now 22 steps.

| move | frames (k of n) |
|---|---|
| 1→2 | 1, 8, 9 of 9 |
| 2→3 | 1, 9 of 9 |
| 3→5 | 1, 2, 6, 7 of 7 |
| 5→3 | 1, 2, 8, 9 of 9 |
| 3→4 | 7 of 7 (her hand fades on 1) |
| 4→1 | 1, 6 of 6 |

**On the phone:**
- The manifest's `inbetween` maps each in-between to its two pictures. The Rig treats an in-between like the picture
  it moves from: soft hair and chest, and that picture's lists.
- An in-between doesn't start a new move or hop in `Physics.frame`. Her sway target stays the from picture's until
  the next real picture.
- On the S23+ over 14 s: all 16 ease frames shown in order, hair swinging through them. Drawing a frame took a median
  of 1 ms and at most 41 ms. No errors or skipped-frame warnings.

**Found on the way:** phones-4's cutout had her kicked leg half see-through. The jeans' shading is close enough to the
backdrop that the edge flood ate into it. That's 54 k half-clear pixels, against about 13 k for any other picture.
`build_full.py` now cuts the phones pictures with the same silhouette guard as the dance (`KEEP`), which brings it to
14 k with the leg solid. `build_full.py scenes --pictures phones-` remakes only those pictures.

## Bigger option, not on the list

Generative in-betweening (ToonCrafter, or Wan 2.2's first-and-last-frame video in ComfyUI) is built for big moves and
draws new detail instead of smearing it. On WiseOwl it means nightly ROCm builds for gfx1151 (TheRock; the installed
6.4.2 isn't enough), PyTorch, tens of GB of models, and minutes per transition × 165, and it can drift away from her
drawings. Going further, Wan 2.2's pose-driven video could make the whole dance from the video's pose plus her
picture. Either one is a project of its own, not a tool to drop in. The RIFE test shows the big moves are the problem.

## Sources

- Flowframes: https://github.com/n00mkrad/flowframes, https://nmkd.itch.io/flowframes
- Video2X: https://github.com/k4yt3x/video2x
- rife-ncnn-vulkan: https://github.com/nihui/rife-ncnn-vulkan, the build used: https://github.com/TNTwise/rife-ncnn-vulkan
- Topaz on Linux: https://community.topazlabs.com/t/any-plans-to-bring-back-the-linux-builds/98983,
  https://community.topazlabs.com/t/topaz-video-ai-linux-beta-v5-0-3-0-b/68739; API:
  https://developer.topazlabs.com/video-models/frame-interpolation
- TensorPix: https://tensorpix.ai/pricing
- Strix Halo ComfyUI: https://github.com/kyuz0/amd-strix-halo-comfyui-toolboxes
- ToonCrafter: https://arxiv.org/abs/2405.17933; flow artifacts in large motion: https://arxiv.org/html/2501.03699v2
