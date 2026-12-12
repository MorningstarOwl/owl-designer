// Nyx 3D lab: a test of a rigged anime character on her screen. A sample VRM (pixiv's VRM1_Constraint_Twist_Sample)
// plays motion capture (Bandai Namco Research's BVH: two dances and a feminine walk) retargeted onto her skeleton,
// in front of her painted room, with spring-bone hair and clothes, blinks, a twirl and headphones.
//
// Commands (window.lab(cmd), from the app: `nyx face lab CMD`): demo, idle, dance, dance-long, soft, walk, twirl,
// headphones [on|off], hud [on|off]. Query: ?ui=1 shows buttons, ?hud=1 the stats, ?dpr=N the pixel ratio.
import * as THREE from 'three';
import { GLTFLoader } from './vendor/jsm/loaders/GLTFLoader.js';
import { BVHLoader } from './vendor/jsm/loaders/BVHLoader.js';
import { VRMLoaderPlugin, VRMUtils } from './vendor/three-vrm.module.min.js';

const Q = new URLSearchParams(location.search);
const V3 = THREE.Vector3, QT = THREE.Quaternion;
const now = () => performance.now() / 1000;
const log = (...a) => console.log('[lab]', ...a);

// ------------------------------------------------------------------ the stage
const renderer = new THREE.WebGLRenderer({ antialias: true, alpha: true, powerPreference: 'high-performance' });
const DPR = parseFloat(Q.get('dpr') || Math.min(3, window.devicePixelRatio || 1));
renderer.setPixelRatio(DPR);
renderer.setClearColor(0x000000, 0);
document.body.appendChild(renderer.domElement);
const scene = new THREE.Scene();
const camera = new THREE.PerspectiveCamera(22, 1, 0.1, 50);
scene.add(new THREE.HemisphereLight(0xffffff, 0x8888aa, 1.2));
const sun = new THREE.DirectionalLight(0xffffff, 2.2);
sun.position.set(0.6, 1.5, 1.2);
scene.add(sun);

// where she stands: the painted floor's y = 0; a level camera; her feet near the bottom, her head under the ribbon
const FEET_AT = 0.93, VISIBLE_H = 2.5;
function frame() {
    const w = window.innerWidth, h = window.innerHeight;
    renderer.setSize(w, h, false);
    camera.aspect = w / h;
    const cy = (FEET_AT - 0.5) * VISIBLE_H;
    const dist = VISIBLE_H / 2 / Math.tan(THREE.MathUtils.degToRad(camera.fov / 2));
    camera.position.set(0, cy, dist);
    camera.lookAt(0, cy, 0);
    camera.updateProjectionMatrix();
}
window.addEventListener('resize', frame);
frame();

// a soft shadow under her
const shadowTex = (() => {
    const c = document.createElement('canvas');
    c.width = c.height = 128;
    const g = c.getContext('2d'), r = g.createRadialGradient(64, 64, 0, 64, 64, 64);
    r.addColorStop(0, 'rgba(20,10,30,0.55)');
    r.addColorStop(0.6, 'rgba(20,10,30,0.25)');
    r.addColorStop(1, 'rgba(20,10,30,0)');
    g.fillStyle = r;
    g.fillRect(0, 0, 128, 128);
    return new THREE.CanvasTexture(c);
})();
const shadow = new THREE.Mesh(new THREE.PlaneGeometry(0.75, 0.75),
    new THREE.MeshBasicMaterial({ map: shadowTex, transparent: true, depthWrite: false }));
shadow.rotation.x = -Math.PI / 2;
shadow.position.y = 0.002;
scene.add(shadow);

// ------------------------------------------------------------------ her
const gltf = await new GLTFLoader().register(p => new VRMLoaderPlugin(p))
    .loadAsync('assets/VRM1_Constraint_Twist_Sample.vrm');
const vrm = gltf.userData.vrm;
VRMUtils.removeUnnecessaryVertices(gltf.scene);
VRMUtils.combineSkeletons(gltf.scene);
vrm.scene.traverse(o => { o.frustumCulled = false; });
scene.add(vrm.scene);
vrm.scene.updateMatrixWorld(true);
const H = vrm.humanoid;
const node = n => H.getNormalizedBoneNode(n);
const REST = {};
for (const n of Object.keys(H.humanBones)) {
    const b = node(n);
    if (b) REST[n] = b.getWorldPosition(new V3());
}
const restDir = (a, b) => REST[b].clone().sub(REST[a]).normalize();
const vrmLeg = REST.leftUpperLeg.distanceTo(REST.leftLowerLeg) + REST.leftLowerLeg.distanceTo(REST.leftFoot);
log('model', vrm.meta?.name, 'height', REST.head.y.toFixed(2), 'leg', vrmLeg.toFixed(2));
const lookTarget = new THREE.Object3D();
camera.add(lookTarget);
scene.add(camera);
if (vrm.lookAt) vrm.lookAt.target = lookTarget;

// headphones (a prop on her head bone): a band over her head and two cups over her ears
const phones = (() => {
    const g = new THREE.Group();
    const eyes = REST.leftEye && REST.rightEye ? REST.leftEye.distanceTo(REST.rightEye) : 0.06;
    const half = Math.max(0.1, eyes * 2.0);           // over her hair, not her ears
    const pink = new THREE.MeshToonMaterial({ color: 0xff8fbf }), white = new THREE.MeshToonMaterial({ color: 0xfff4fa });
    const band = new THREE.Mesh(new THREE.TorusGeometry(half + 0.028, 0.014, 10, 40, Math.PI), pink);
    g.add(band);
    for (const s of [-1, 1]) {
        const cup = new THREE.Mesh(new THREE.CylinderGeometry(0.05, 0.05, 0.036, 28), white);
        cup.rotation.z = Math.PI / 2;
        cup.position.set(s * (half + 0.022), -0.01, 0);
        const pad = new THREE.Mesh(new THREE.TorusGeometry(0.04, 0.011, 8, 24), pink);
        pad.rotation.y = Math.PI / 2;
        pad.position.set(s * (half + 0.002), -0.01, 0);
        g.add(cup, pad);
    }
    const eyeY = REST.leftEye ? REST.leftEye.y : REST.head.y + 0.07;
    g.position.set(0, eyeY - REST.head.y + 0.01, -0.012);
    g.visible = false;
    node('head').add(g);
    return g;
})();

// ------------------------------------------------------------------ motion capture
const BVH_NAMES = ['Hips', 'Spine', 'Chest', 'Neck', 'Head', 'Shoulder_L', 'UpperArm_L', 'LowerArm_L', 'Hand_L',
    'Shoulder_R', 'UpperArm_R', 'LowerArm_R', 'Hand_R', 'UpperLeg_L', 'LowerLeg_L', 'Foot_L', 'Toes_L',
    'UpperLeg_R', 'LowerLeg_R', 'Foot_R', 'Toes_R'];

class Motion {
    /** A BVH take: its joints' world positions at any time, normalized: facing +Z, in place, in metres. */
    constructor(name, text, { inPlace = false } = {}) {
        this.name = name;
        const bvh = new BVHLoader().parse(text);
        this.root = bvh.skeleton.bones[0];
        new THREE.Group().add(this.root);
        this.mixer = new THREE.AnimationMixer(this.root);
        this.mixer.clipAction(bvh.clip).play();
        this.dur = bvh.clip.duration;
        this.bones = {};
        for (const b of bvh.skeleton.bones) this.bones[b.name] = b;
        this.P = {};
        for (const n of BVH_NAMES) this.P[n] = new V3();
        this.raw(0);
        const legL = this.P.UpperLeg_L.distanceTo(this.P.LowerLeg_L) + this.P.LowerLeg_L.distanceTo(this.P.Foot_L);
        this.s = vrmLeg / legL;
        this.a = 0;
        this.b = this.dur;
        if (inPlace) this.findLoop();
        // facing: at the loop's start (a dance) or along the way it walks (a walk)
        this.raw(this.a);
        const h0 = this.P.Hips.clone();
        const side = this.P.UpperLeg_L.clone().sub(this.P.UpperLeg_R), up = this.P.Spine.clone().sub(this.P.Hips);
        const fwd = new V3().crossVectors(side, up);
        this.raw(this.b - 1e-3);
        const h1 = this.P.Hips.clone();
        this.inPlace = inPlace;
        const dir = inPlace ? h1.clone().sub(h0) : fwd;
        this.yaw = Math.atan2(dir.x, dir.z);           // rotate by -yaw: that way is +Z
        this.h0 = h0;
        this.vel = inPlace ? h1.clone().sub(h0).divideScalar(this.b - this.a) : new V3();
        this.vel.y = 0;
        this.speed = this.vel.length() * this.s;
        // the floor: the lowest a foot gets
        let low = Infinity;
        for (let t = this.a; t < this.b; t += 0.1) {
            this.raw(t);
            low = Math.min(low, this.P.Foot_L.y, this.P.Foot_R.y);
        }
        this.lift = REST.leftFoot.y - low * this.s;
        this.rot = new QT().setFromAxisAngle(new V3(0, 1, 0), -this.yaw);
        log('motion', name, this.dur.toFixed(1) + ' s', 'loop', this.a.toFixed(2), this.b.toFixed(2),
            'scale', this.s.toFixed(4), 'speed', this.speed.toFixed(2));
    }

    raw(t) {
        this.mixer.setTime(t);
        this.root.updateMatrixWorld(true);
        for (const n of BVH_NAMES) this.bones[n].getWorldPosition(this.P[n]);
    }

    /** A walk: the stretch of at least 1.6 s whose two ends look most alike (so it loops without a stumble). */
    findLoop() {
        const fps = 30, n = Math.floor(this.dur * fps), desc = [];
        for (let i = 0; i < n; i++) {
            this.raw(i / fps);
            const h = this.P.Hips;
            const side = this.P.UpperLeg_L.clone().sub(this.P.UpperLeg_R).setY(0).normalize();
            const d = [];
            for (const k of ['Foot_L', 'Foot_R', 'Hand_L', 'Hand_R']) {
                const v = this.P[k].clone().sub(h);
                d.push(v.dot(side), v.y, v.x * -side.z + v.z * side.x);
            }
            desc.push(d);
        }
        let best = Infinity;
        for (let i = 5; i < n; i++) {
            for (let j = i + Math.round(1.6 * fps); j < n - 2; j++) {
                let e = 0;
                for (let k = 0; k < desc[i].length; k++) {
                    const p = desc[i][k] - desc[j][k], v = (desc[i + 1][k] - desc[i][k]) - (desc[j + 1][k] - desc[j][k]);
                    e += p * p + 9 * v * v;
                }
                e -= 0.5 * (j - i) / fps;                    // a little in favour of longer loops
                if (e < best) {
                    best = e;
                    this.a = i / fps;
                    this.b = j / fps;
                }
            }
        }
    }

    /** The joints at time t into the loop, normalized into out (metres, facing +Z, hips over the origin). */
    at(t, out) {
        const span = this.b - this.a;
        const u = ((t % span) + span) % span;
        this.raw(this.a + u);
        const o = this.h0.clone().addScaledVector(this.vel, u);
        for (const n of BVH_NAMES) {
            const p = (out[n] ||= new V3()).copy(this.P[n]).sub(o);
            p.y = this.P[n].y;
            p.multiplyScalar(this.s).applyQuaternion(this.rot);
            p.y += this.lift;
        }
        return out;
    }
}

const text = async f => (await fetch('assets/' + f)).text();
const motions = {
    dance: new Motion('dance', await text('dataset-1_dance-short_normal_001.bvh')),
    'dance-long': new Motion('dance-long', await text('dataset-1_dance-long_normal_001.bvh')),
    walk: new Motion('walk', await text('dataset-1_walk_feminine_001.bvh'), { inPlace: true }),
};

// ------------------------------------------------------------------ retargeting: joint positions -> her bones
const tmpM = new THREE.Matrix4(), tq = new QT(), tv = new V3(), tv2 = new V3();
const W = {};                                          // the bones' world rotations this frame

function basisQ(x, y, out) {                           // y exact, x orthogonalized: rest is identity (left +X, up +Y)
    const Y = y.clone().normalize();
    const X = x.clone().addScaledVector(Y, -x.dot(Y)).normalize();
    const Z = new V3().crossVectors(X, Y);
    return out.setFromRotationMatrix(tmpM.makeBasis(X, Y, Z));
}

function setWorld(name, parent, qw) {
    W[name] = qw.clone();
    const b = node(name);
    if (b) b.quaternion.copy(W[parent].clone().invert().multiply(qw));
}

function keepLocal(name, parent) {                    // no motion of its own: as its parent
    W[name] = W[parent].clone();
    const b = node(name);
    if (b) b.quaternion.identity();
}

function swing(name, parent, restA, restB, a, b) {    // aim the bone from a to b, no twist of its own
    const d = b.clone().sub(a).normalize();
    const r = restDir(restA, restB).applyQuaternion(W[parent]);
    setWorld(name, parent, new QT().setFromUnitVectors(r, d).multiply(W[parent]));
}

// a limb's root with its twist: aim it, and turn it so its joint bends the way the next segment goes
function limb(name, parent, restA, restB, fRest, a, b, c, hint) {
    const d = b.clone().sub(a).normalize();
    const perp = v => v.clone().addScaledVector(d, -v.dot(d));
    const f = perp(c.clone().sub(b).normalize()).add(perp(hint).multiplyScalar(0.12)).normalize();
    const dr = restDir(restA, restB);
    const fr = fRest.clone().addScaledVector(dr, -fRest.dot(dr)).normalize();
    const Br = new THREE.Matrix4().makeBasis(dr, fr, new V3().crossVectors(dr, fr));
    const Bt = new THREE.Matrix4().makeBasis(d, f, new V3().crossVectors(d, f));
    setWorld(name, parent, new QT().setFromRotationMatrix(Bt.multiply(Br.transpose())));
}

const P = {};
function pose(m, t) {
    m.at(t, P);
    W.root = new QT();
    const hipsQ = basisQ(P.UpperLeg_L.clone().sub(P.UpperLeg_R), P.Spine.clone().sub(P.Hips), new QT());
    setWorld('hips', 'root', hipsQ);
    node('hips').position.copy(P.Hips);
    setWorld('spine', 'hips', basisQ(P.UpperLeg_L.clone().sub(P.UpperLeg_R), P.Chest.clone().sub(P.Spine), new QT()));
    setWorld('chest', 'spine', basisQ(P.Shoulder_L.clone().sub(P.Shoulder_R), P.Neck.clone().sub(P.Chest), new QT()));
    keepLocal('upperChest', 'chest');
    swing('neck', 'upperChest', 'neck', 'head', P.Neck, P.Head);
    keepLocal('head', 'neck');
    const chestFwd = new V3(0, 0, 1).applyQuaternion(W.chest), hipsFwd = new V3(0, 0, 1).applyQuaternion(W.hips);
    for (const [s, S] of [['left', 'L'], ['right', 'R']]) {
        const j = k => P[k + '_' + S], B = k => s + k;
        swing(B('Shoulder'), 'upperChest', B('Shoulder'), B('UpperArm'), j('Shoulder'), j('UpperArm'));
        limb(B('UpperArm'), B('Shoulder'), B('UpperArm'), B('LowerArm'), new V3(0, 0, 1),
            j('UpperArm'), j('LowerArm'), j('Hand'), chestFwd);
        swing(B('LowerArm'), B('UpperArm'), B('LowerArm'), B('Hand'), j('LowerArm'), j('Hand'));
        keepLocal(B('Hand'), B('LowerArm'));
        limb(B('UpperLeg'), 'hips', B('UpperLeg'), B('LowerLeg'), new V3(0, 0, -1),
            j('UpperLeg'), j('LowerLeg'), j('Foot'), hipsFwd.clone().negate());
        swing(B('LowerLeg'), B('UpperLeg'), B('LowerLeg'), B('Foot'), j('LowerLeg'), j('Foot'));
        swing(B('Foot'), B('LowerLeg'), B('Foot'), B('Toes'), j('Foot'), j('Toes'));
    }
}

// standing, arms down, breathing (between the takes)
function idlePose(t) {
    for (const n of Object.keys(REST)) node(n).quaternion.identity();
    node('hips').position.copy(REST.hips);
    const e = (n, x, y, z) => node(n).quaternion.setFromEuler(new THREE.Euler(x, y, z));
    const br = Math.sin(t * 2 * Math.PI / 4.2);
    e('spine', 0.02 * br, 0.03 * Math.sin(t * 0.8), 0);
    e('chest', 0.015 * br, 0, 0);
    e('leftUpperArm', 0, 0, -1.2 - 0.02 * br);
    e('rightUpperArm', 0, 0, 1.2 + 0.02 * br);
    e('leftLowerArm', 0, -0.25, 0);
    e('rightLowerArm', 0, 0.25, 0);
    e('head', 0.03 * Math.sin(t * 0.6), 0.06 * Math.sin(t * 0.37), 0);
    e('leftUpperLeg', 0, 0, 0.03);
    e('rightUpperLeg', 0, 0, -0.03);
}

// ------------------------------------------------------------------ what she's doing
let mode = 'idle', modeT0 = now(), speed = 1, demoOn = true, demoT0 = now();
let twirlT0 = -1e9;
const TWIRL_S = 1.25;
const blend = { from: null, t0: -1e9, len: 0.5 };
// the walk: up and down the room, diagonally (the screen is narrow): from the back left to the front right
const PACE_A = new V3(-0.32, 0, -1.3), PACE_B = new V3(0.32, 0, 0.15), TURN_S = 1.1;
const pace = { u: 0, dir: 1, turning: -1e9, facing: 0 };

function snapshot() {
    const s = { hips: node('hips').position.clone(), q: {} };
    for (const n of Object.keys(REST)) s.q[n] = node(n).quaternion.clone();
    return s;
}

function setMode(m, opts = {}) {
    blend.from = snapshot();
    blend.t0 = now();
    mode = m;
    modeT0 = now();
    speed = opts.speed || 1;
    if ('phones' in opts) phones.visible = opts.phones;
    if (m !== 'walk') {
        vrm.scene.position.set(0, 0, 0);
    } else {
        pace.u = 0;
        pace.dir = 1;
        pace.turning = -1e9;
    }
    log('mode', m, 'speed', speed, 'phones', phones.visible);
}

const DEMO = [
    [6, () => setMode('idle', { phones: false })],
    [24, () => setMode('dance', { phones: false }), [12]],
    [22, () => setMode('walk', { phones: false })],
    [34, () => setMode('soft', { phones: true, speed: 0.75 }), [9, 22]],
];
let demoStep = -1, demoTwirls = [];
function demo(t) {
    const total = DEMO.reduce((a, d) => a + d[0], 0);
    let u = (t - demoT0) % total, i = 0;
    while (u >= DEMO[i][0]) u -= DEMO[i++][0];
    if (i !== demoStep) {
        demoStep = i;
        DEMO[i][1]();
        demoTwirls = (DEMO[i][2] || []).slice();
    }
    if (demoTwirls.length && u >= demoTwirls[0]) {
        demoTwirls.shift();
        twirl();
    }
}

function twirl() {
    if (now() - twirlT0 > TWIRL_S) twirlT0 = now();
}

const ease = x => x < 0.5 ? 4 * x * x * x : 1 - Math.pow(-2 * x + 2, 3) / 2;
let blinkAt = 0, nextBlink = 2;

function update(t, dt) {
    if (demoOn) demo(t);
    const mt = (t - modeT0) * speed;
    let yaw = 0;
    if (mode === 'idle') {
        idlePose(t);
    } else if (mode === 'walk') {
        pose(motions.walk, mt);
        const len = PACE_B.clone().sub(PACE_A).length(), heading = Math.atan2(PACE_B.x - PACE_A.x, PACE_B.z - PACE_A.z);
        const along = heading + (pace.dir > 0 ? 0 : Math.PI);
        if (pace.turning > 0) {                         // turning round at an end, stepping on the spot
            const k = (t - pace.turning) / TURN_S;
            if (k < 1) {
                pace.facing = along + Math.PI * ease(k);
            } else {
                pace.dir = -pace.dir;
                pace.turning = -1e9;
            }
        }
        if (pace.turning < 0) {
            pace.facing = heading + (pace.dir > 0 ? 0 : Math.PI);
            pace.u += pace.dir * motions.walk.speed * dt / len;
            if (pace.u >= 1 || pace.u <= 0) {
                pace.u = Math.max(0, Math.min(1, pace.u));
                pace.turning = t;
            }
        }
        vrm.scene.position.lerpVectors(PACE_A, PACE_B, pace.u);
        yaw = pace.facing;
    } else {
        const m = mode === 'soft' ? motions['dance-long'] : motions[mode];
        pose(m, mt);
        if (mode === 'soft') {                          // softer: her moves halfway back to standing
            const rest = snapshot();
            idlePose(t);
            const calm = snapshot();
            for (const n of Object.keys(REST)) node(n).quaternion.copy(calm.q[n]).slerp(rest.q[n], 0.5);
            node('hips').position.copy(calm.hips).lerp(rest.hips, 0.5);
        }
    }
    // the twirl: her whole body round once, eased; the springs feel it
    const tw = (t - twirlT0) / TWIRL_S;
    if (tw >= 0 && tw < 1) yaw += 2 * Math.PI * ease(tw);
    vrm.scene.rotation.y = yaw;
    // from the last mode, eased
    const bk = (t - blend.t0) / blend.len;
    if (blend.from && bk < 1) {
        const w = ease(Math.max(0, bk));
        for (const n of Object.keys(REST)) node(n).quaternion.copy(blend.from.q[n].clone().slerp(node(n).quaternion, w));
        node('hips').position.copy(blend.from.hips.clone().lerp(node('hips').position, w));
    }
    // her face: blinks, a small smile while she moves
    const em = vrm.expressionManager;
    if (em) {
        if (t >= nextBlink) {
            blinkAt = t;
            nextBlink = t + 2.5 + Math.random() * 3.5;
        }
        const bt = (t - blinkAt) / 0.16;
        em.setValue('blink', bt >= 0 && bt < 1 ? Math.sin(Math.PI * bt) : 0);
        em.setValue('relaxed', mode === 'idle' ? 0.15 : 0.45);
    }
    const hp = node('hips').getWorldPosition(tv);
    shadow.position.x = hp.x;
    shadow.position.z = hp.z;
    const sc = 1 - Math.min(0.5, Math.max(0, hp.y - REST.hips.y) * 2);
    shadow.scale.setScalar(sc);
    vrm.update(dt);
}

// ------------------------------------------------------------------ the loop, stats, commands
const hud = document.getElementById('hud');
let frames = 0, cpu = 0, statT = now(), last = now(), statsJson = '{}';
function loop() {
    requestAnimationFrame(loop);
    const t = now(), dt = Math.min(0.1, t - last);
    last = t;
    const c0 = performance.now();
    update(t, dt);
    renderer.render(scene, camera);
    cpu += performance.now() - c0;
    frames++;
    if (t - statT >= 1) {
        const ri = renderer.info.render;
        const st = {
            fps: Math.round(frames / (t - statT)), cpu_ms: +(cpu / frames).toFixed(2), mode,
            calls: ri.calls, tris: ri.triangles, dpr: DPR, w: renderer.domElement.width, h: renderer.domElement.height,
            heap_mb: performance.memory ? Math.round(performance.memory.usedJSHeapSize / 1048576) : null,
        };
        statsJson = JSON.stringify(st);
        if (window.NyxLab) window.NyxLab.stats(statsJson);
        hud.textContent = `${st.fps} fps  ${st.cpu_ms} ms js\n${st.w}x${st.h} @${DPR}  ${st.calls} calls  ${st.tris} tris\n${mode}`;
        frames = 0;
        cpu = 0;
        statT = t;
    }
}

window.lab = cmd => {
    const [c, a] = String(cmd).trim().split(/\s+/);
    switch (c) {
        case 'demo': demoOn = true; demoT0 = now(); demoStep = -1; break;
        case 'idle': case 'dance': case 'dance-long': case 'walk':
            demoOn = false; setMode(c); break;
        case 'soft': demoOn = false; setMode('soft', { phones: true, speed: 0.75 }); break;
        case 'twirl': twirl(); break;
        case 'headphones': phones.visible = a ? a === 'on' : !phones.visible; break;
        case 'hud': hud.style.display = (a ? a === 'on' : hud.style.display !== 'block') ? 'block' : 'none'; break;
        case 'at': modeT0 = now() - parseFloat(a || '0') / speed; blend.from = null; break;   // seek (tests)
        case 'stats': break;
        default: return JSON.stringify({ error: 'demo, idle, dance, dance-long, soft, walk, twirl, headphones, hud' });
    }
    return statsJson;
};

if (Q.get('hud')) hud.style.display = 'block';
if (Q.get('ui')) {
    const ui = document.getElementById('ui');
    ui.style.display = 'flex';
    for (const c of ['demo', 'idle', 'dance', 'dance-long', 'soft', 'walk', 'twirl', 'headphones', 'hud']) {
        const b = document.createElement('button');
        b.textContent = c;
        b.onclick = () => window.lab(c);
        ui.appendChild(b);
    }
}
log('ready');
loop();
