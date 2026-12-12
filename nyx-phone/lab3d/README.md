# 3D lab (a test, 2026-12-12)

Would a rigged 3D Nyx work on her screen? A sample VRM character plays motion capture in a web view over her
face: dances, a walk up and down the room with turns, a twirl, soft dancing with headphones, in front of her painted
room. three.js 0.187 + three-vrm 3.6.1 (MIT) do the toon shading, spring-bone hair and clothes, and face expressions;
`lab.js` retargets the BVH joint positions onto the VRM skeleton (torso frames from the hips and shoulders, limbs
aimed joint to joint, knees and elbows turned to bend the way the next segment goes).

Not in git (`stage.sh` says where each comes from, in `~/.cache/nyx-lab3d`):
- `VRM1_Constraint_Twist_Sample.vrm`: (c) 2022 pixiv Inc., VRM Public License 1.0 (no credit needed, any use).
- `dataset-1_*.bvh`: Bandai Namco Research Motiondataset-1, CC BY-NC 4.0 (non-commercial, with credit).

Use:
- WiseOwl: `nyx-phone/lab3d/stage.sh ~/.cache/nyx-lab3d/site`, then the `nyx-lab3d` preview (`.claude/launch.json`).
  The app's own browser pane has no WebGL; headless Chrome with SwiftShader works. Add `?ui=1&hud=1`.
- Phone: `LAB3D=1 nyx-phone/app/build.sh`, install, then `nyx face lab on [hud=1 dpr=2 ...]`, `nyx face lab CMD`
  (demo, idle, dance, dance-long, soft, walk, twirl, headphones, hud, at SECS), `nyx face lab stats`, `nyx face lab off`.

Measured on the S23+ (v0.8.21-lab): 120 fps at full 1080x2340 resolution, about 2 ms of JS a frame, 21 draw calls,
70k triangles; about 450 MB more memory in use (available 1.71 GB -> 1.25 GB); battery 30.1 °C unchanged over a few
minutes, plugged in.
