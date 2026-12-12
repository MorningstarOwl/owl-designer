#!/bin/bash
# Assemble the 3D lab page (a test: a sample VRM dancing in a web view) into DEST.
#
#   lab3d/stage.sh DEST
#
# The page is lab3d/index.html + lab.js. three.js, three-vrm, the sample model and the motion capture aren't in git:
# they live in $LAB3D_CACHE (default ~/.cache/nyx-lab3d, on disk), fetched once:
#   npm/   npm install --ignore-scripts three@0.187.0 @pixiv/three-vrm@3.6.1      (MIT)
#   assets/VRM1_Constraint_Twist_Sample.vrm   pixiv three-vrm examples, VRM Public License 1.0, (c) 2022 pixiv Inc.
#   assets/dataset-1_*.bvh                    Bandai Namco Research Motiondataset-1, CC BY-NC 4.0
set -euo pipefail
DEST=${1:?usage: stage.sh DEST}
HERE=$(cd "$(dirname "$0")" && pwd)
C=${LAB3D_CACHE:-$HOME/.cache/nyx-lab3d}
N=$C/npm/node_modules
[ -d "$N/three" ] && [ -d "$N/@pixiv/three-vrm" ] || { echo "no three / three-vrm in $N" >&2; exit 1; }
mkdir -p "$DEST/vendor/jsm/loaders" "$DEST/vendor/jsm/utils" "$DEST/assets"
cp "$HERE/index.html" "$HERE/lab.js" "$DEST/"
cp "$N/three/build/three.module.js" "$N/three/build/three.core.js" "$DEST/vendor/"
cp "$N/three/examples/jsm/loaders/GLTFLoader.js" "$N/three/examples/jsm/loaders/BVHLoader.js" "$DEST/vendor/jsm/loaders/"
cp "$N/three/examples/jsm/utils/BufferGeometryUtils.js" "$N/three/examples/jsm/utils/SkeletonUtils.js" "$DEST/vendor/jsm/utils/"
cp "$N/@pixiv/three-vrm/lib/three-vrm.module.min.js" "$DEST/vendor/"
cp "$C"/assets/*.vrm "$C"/assets/*.bvh "$DEST/assets/"
# her room, painted (the same picture the face uses), behind her
cp "$HERE/../app/art-full/settings/room.webp" "$DEST/assets/"
