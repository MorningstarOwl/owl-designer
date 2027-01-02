"""The avatar on the Whisplay HAT+ screen: pygame, full screen, 480x640 portrait.

  python3 -m owl_avatar                    run (the hub's engine on 127.0.0.1:8362)
  python3 -m owl_avatar --demo             cycle through the moods without an engine
  python3 -m owl_avatar --shots DIR        write a PNG of each mood (no display needed)

Options (or the environment): --engine host:port (OWL_AVATAR_ENGINE), --satellite BLOCK (OWL_AVATAR_SATELLITE; empty =
the primary, the living room's), --night 22:00-07:00 (OWL_AVATAR_NIGHT; "off" disables), --windowed.

Art: --art anime | pixel | layers (OWL_AVATAR_ART; see Rig). A tap asks the engine for a command run (voice.ptt), as if
she heard the wake word. At night the frame is darkened,
and if the panel has a backlight (/sys/class/backlight, the Whisplay overlay's pwm_backlight option) it is dimmed too.

Idle scenes (docs/idle-scenes.md): OWL_AVATAR_PLACEHOLDERS=1 plays scenes whose pictures aren't drawn yet with
today's frames standing in. The ribbon at the top (OWL_AVATAR_RIBBON=0 hides it) shows the weather, the time
(OWL_AVATAR_CLOCK=24h for 24-hour) and her mood; the weather comes from Home Assistant (weather.py).

Animated scenes: the clips' frames (art/clip_frames.py) in OWL_AVATAR_CLIPS (default ~/.local/share/owl-avatar/clips,
outside this folder, which install.sh replaces; owl-avatar/tools/clips-to-parliament.sh puts them there). A scene with
clips plays them instead of its pictures; OWL_AVATAR_CLIPS=0 turns them off. Her conversation moves (moves.py;
art/living_frames.py) are in its moves/.

Her look (look.py): colorful or gothic, from the menu, by voice or by `look goth|nyx|other` in the command file.

Alarm clock mode (clock_face.py): the time in big pink digits in place of her, from the menu, by voice or by itself.
"""
import argparse, glob, json, os, random, sys, time
from collections import OrderedDict

os.environ.setdefault("PYGAME_HIDE_SUPPORT_PROMPT", "1")
import pygame

from .director import OWN_FX, Director, night_hours
from .feed import VoiceFeed
from .link import DesignLink, apply
from .fx import FX, RIBBON_H, Ribbon, draw_bubble, draw_twirl, twirl_stars
from .moves import ROOT as MOVES, Moves, is_move
from .neon import NeonBorder
from . import clock_words, cron, look, skin, soft
from .scenes import BY_NAME, PLACEHOLDERS, is_clip
from .weather import HomeAssistant
from .alarms import AlarmBook
from .clock_face import ClockMode
from .clock_screen import ClockScreen
from .menu import TAB, Menu, MusicFeed
from .timers import TimerCards, demo as demo_timers, fmt_left, frame_interval, order, remaining, title
from .timer_panel import LIVING_ROOM_SATELLITE, TimerControl
from .tone import ABOUT, SWEET, Tones
from .voices import Voices

HERE = os.path.dirname(os.path.abspath(__file__))
ASSETS = os.path.join(HERE, "assets")
TAP_GAP_S = 1.5
TIMER_BOTTOM = 80                                 # the timer cards sit above the alarm button (alarms.py, bottom left)
SETTINGS = os.path.join(ASSETS, "settings")     # the painted places behind her (art/build_full.py, as on the phone)
SCENE_SETTING = {"rain": "rain", "snow": "snow", "sunny": "beach", "sleep": "bedroom",
                 "coffee": "kitchen", "snack": "kitchen", "celery": "kitchen",
                 "reading": "living", "sketching": "living", "dozing": "living", "workout": "gym", "jumping": "gym",
                 "goth-sleep": "bedroom", "goth-coffee": "kitchen", "goth-reading": "living", "goth-wine": "living",
                 "goth-tarot": "living", "goth-journal": "living", "goth-cat": "living", "goth-rain": "rain", "goth-snow": "snow"}
INDOOR = {"room", "kitchen", "living", "gym"}     # in the evening and at night: their <name>-night, else the night room
OUTFIT_SETTING = {"nightgown": "bedroom", "bikini": "beach", "snowcoat": "snow"}
SETTING_FADE_S = 1.0
CLIPS = os.path.expanduser(os.environ.get("OWL_AVATAR_CLIPS", "~/.local/share/owl-avatar/clips"))
CLIP_CACHE = 6                         # a clip's frames decoded (5 ms each on the hub), the last few kept


def log(*a):
    print(time.strftime("%H:%M:%S"), *a, flush=True)


FADE_S = 0.16          # frame mode: the cross-fade between two expressions
STEP_FADE_S = 0.05                     # between two pictures of a scene (the phone does the same)
CLIP_FADE_S = 0.15                     # from one video to another
FX_NUDGE = {"fx-listen": (0, -170)}   # frame mode: the arcs go above her head (her hair fills the sides)


class Rig:
    """The art and how to compose it: draw(pose) paints one screen. Two kinds of art:

    layers   assets/<layer>.png + manifest.json: a face in parts (art/LAYERS.md), swapped and moved separately
    frames   assets/frames-<set>/: whole pictures cut from an expression sheet (art/slice_sheets.py), one per pose,
             JPEGs that share one soft-edge mask, over the set's own background; cross-faded between expressions.
             A set with "cutout" (art/cutout_frames.py) is WebPs of her alone: she stands in a painted setting
             (assets/settings/, the phone's places), picked by her scene, else her outfit, else her room

    The effect overlays (fx-*: zzz, thought dots, sound arcs...) come from the layer art in both."""

    def __init__(self, art="auto"):
        with open(os.path.join(ASSETS, "manifest.json")) as f:
            m = json.load(f)
        self.size = tuple(m["size"])
        self.pos = {k: tuple(v) for k, v in m["layers"].items()}
        self.img = {}
        for lid in self.pos:
            s = pygame.image.load(os.path.join(ASSETS, f"{lid}.png"))
            self.img[lid] = s.convert() if lid.startswith("bg") else s.convert_alpha()
        if art in (None, "", "auto"):            # the best art there is: her with her body, her face, the parts
            art = next((a for a in ("body", "anime") if os.path.isdir(os.path.join(ASSETS, f"frames-{a}"))), "layers")
        self.art, self.frames = art, None
        self.fx_shift, self.fx_nudge, self.set_fx = (0, 0), {}, {}
        self.prev, self.cur, self.fade_t0, self.fade_len = None, None, -1e9, FADE_S
        self.fx, self.stars, self.outfit, self.cut = FX(), None, "everyday", {}
        self.scene_frames = {}
        self.heads = {}                          # frame -> her face's centre on its picture (the soft parts hang off it)
        self.phys, self.twirling = soft.Physics(), False
        self.cutouts = False                     # the set's pictures are her alone: a setting goes behind her
        self._mix = None                         # the dissolve's second screen
        self.places, self.place, self.place_prev, self.place_t0 = {}, None, None, -1e9
        self.grounds = {}                        # place -> (what its ground is, its far edge's y), for the weather
        if os.path.isfile(os.path.join(SETTINGS, "manifest.json")):
            with open(os.path.join(SETTINGS, "manifest.json")) as f:
                m = json.load(f)
            self.places = {k: v["file"] for k, v in m.items()}
            self.grounds = {k: (v.get("ground"), v.get("far")) for k, v in m.items()}
        self.clips, self._clip_cache = {}, OrderedDict()   # scene -> kind -> clip (scenes.with_clips); frames
        self.moves = {}                          # her conversation moves (moves.Moves)
        self.mouths, self.chest, self.earring = {}, True, True     # the set's: her mouths alone; what is soft on it
        if art != "layers":
            self._load_frames(os.path.join(ASSETS, f"frames-{art}"))
            sd = os.path.join(ASSETS, "frames-scenes")       # the scenes' pictures, whatever she wears
            if os.path.isfile(os.path.join(sd, "manifest.json")):
                self._load_frames(sd, extra=True)
            self._load_clips()

    def _load_clips(self, root=CLIPS):
        """The animated scenes this hub has: each clip whose frames are all there (a short copy would stop her)."""
        mp = os.path.join(root, "manifest.json")
        if os.environ.get("OWL_AVATAR_CLIPS") == "0" or not os.path.isfile(mp):
            return
        if not self.cutouts:
            log("clips: not with this art (they need a setting behind her)")
            return
        with open(mp) as f:
            m = json.load(f)
        for scene, kinds in m.get("scenes", {}).items():
            ok = {}
            for kind, c in kinds.items():
                d = os.path.join(root, scene, kind)
                have = len([n for n in os.listdir(d) if n.endswith(".webp")]) if os.path.isdir(d) else 0
                if have == c["frames"]:
                    ok[kind] = c
                else:
                    log(f"clips: {scene}/{kind} has {have} of {c['frames']} frames, not played")
            if "loop" in ok:
                self.clips[scene] = ok
        self.clip_root = root
        log(f"clips: {len(self.clips)} scenes animated ({', '.join(sorted(self.clips))})")
        self._load_moves(root)

    def _load_moves(self, root):
        """Her moves in a conversation and in and out of the scenes (moves.py), those whose frames are all there."""
        mp = os.path.join(root, MOVES, "manifest.json")
        if not os.path.isfile(mp):
            return
        with open(mp) as f:
            m = json.load(f)
        for key, c in m.items():
            d = os.path.join(root, MOVES, key)
            have = len([n for n in os.listdir(d) if n.endswith(".webp")]) if os.path.isdir(d) else 0
            if have != c["frames"]:
                log(f"moves: {key} has {have} of {c['frames']} frames, not played")
                continue
            self.moves[key] = c
            where, kind = (MOVES + key).rsplit("/", 1)
            self.clips.setdefault(where, {})[kind] = c
        log(f"moves: {len(self.moves)}")

    def _clip(self, fid):
        """A clip's frame (clip:<scene>:<kind>:<n>), decoded when first wanted."""
        pic = self._clip_cache.get(fid)
        if pic is None:
            _, scene, kind, n = fid.split(":")
            pic = pygame.image.load(os.path.join(self.clip_root, scene, kind, f"{int(n):04d}.webp")).convert_alpha()
            self._clip_cache[fid] = pic
            while len(self._clip_cache) > CLIP_CACHE:
                self._clip_cache.popitem(last=False)
        else:
            self._clip_cache.move_to_end(fid)
        return pic

    def _known_clip(self, fid):
        if not is_clip(fid):
            return False
        parts = fid.split(":")
        c = self.clips.get(parts[1], {}).get(parts[2]) if len(parts) == 4 else None
        return c is not None and 1 <= int(parts[3]) <= c["frames"]

    def has_outfit(self, outfit):
        return outfit == "everyday" or (self.frames is not None and
                                        os.path.isfile(os.path.join(ASSETS, f"frames-{self.art}-{outfit}",
                                                                    "manifest.json")))

    def use_outfit(self, outfit):
        """Her conversation frames in outfit (frames-<art>-<outfit>), loaded in place of the ones she wore."""
        if outfit == self.outfit or self.frames is None:
            return
        d = os.path.join(ASSETS, f"frames-{self.art}" + ("" if outfit == "everyday" else f"-{outfit}"))
        if not os.path.isfile(os.path.join(d, "manifest.json")):
            return
        self.outfit = outfit
        self.prev = self.cur = None
        self._load_frames(d)

    def has_frames(self, names):
        return self.frames is not None and all(n in self.frames or self._known_clip(n) for n in names)

    def _cutout(self, pic, bg):
        """Her pixels in the ribbon's strip of a picture (the backdrop keyed out), to lay over the ribbon; None when
        she doesn't reach that high."""
        h = RIBBON_H + 2
        strip = pic.subsurface((0, 0, pic.get_width(), h)).copy()
        m = pygame.mask.from_threshold(strip, bg, (26, 26, 26, 255))
        m.invert()
        if m.count() < 12:
            return None
        a = m.to_surface(setcolor=(255, 255, 255, 255), unsetcolor=(255, 255, 255, 0)).convert_alpha()
        w = strip.get_width()                                # soften the edge: down and back up
        a = pygame.transform.smoothscale(pygame.transform.smoothscale(a, (w // 3, max(1, h // 3))), (w, h))
        out = strip.convert_alpha()
        out.blit(a, (0, 0), special_flags=pygame.BLEND_RGBA_MULT)
        return out

    def _load_frames(self, d, extra=False):
        with open(os.path.join(d, "manifest.json")) as f:
            m = json.load(f)
        opaque = m.get("opaque", False)       # full-screen pictures: no soft edge to apply
        cutout = m.get("cutout", False)       # her alone (a WebP with alpha), for a setting behind her
        mask = None if opaque or cutout else pygame.image.load(os.path.join(d, m["alpha"])).convert_alpha()
        files = m.get("files", {})              # frame -> picture, when frames share pictures (loaded once)
        heads = m.get("heads", {})
        loaded = {}
        if not extra:
            self.frames, self.fpos = dict(self.scene_frames), {k: (0, 0) for k in self.scene_frames}
            self.cut = {id(v): self.cut.get(id(v)) for v in self.scene_frames.values()}
        bg = None
        for fid, pos in m["frames"].items():
            fn = files.get(fid, f"{fid}.{m.get('format', 'png')}")
            if fn not in loaded:
                pic = pygame.image.load(os.path.join(d, fn))
                if cutout:
                    s = pic.convert_alpha()
                elif opaque:
                    s = pic.convert()
                else:
                    s = pygame.Surface(pic.get_size(), pygame.SRCALPHA)
                    s.blit(pic, (0, 0))
                    s.blit(mask, (0, 0), special_flags=pygame.BLEND_RGBA_MULT)     # the shared soft edge
                loaded[fn] = s
                if opaque:
                    bg = bg or s.get_at((4, 4))
                    self.cut[id(s)] = self._cutout(s, bg)
            self.frames[fid], self.fpos[fid] = loaded[fn], tuple(pos)
            if fn in heads:
                self.heads[fid] = tuple(heads[fn])
            if extra:
                self.scene_frames[fid] = loaded[fn]
        if extra:
            log(f"art: {len(m['frames'])} scene frames from {d}")
            return
        self.cutouts = cutout and bool(self.places)
        self.fx_nudge = {k: tuple(v) for k, v in m.get("fx_nudge", FX_NUDGE).items()}
        self.mouths = {k: (pygame.image.load(os.path.join(d, v["file"])).convert_alpha(), tuple(v["pos"]))
                       for k, v in m.get("mouths", {}).items()}
        self.chest, self.earring = m.get("chest", True), m.get("earring", self.outfit != "snowcoat")
        self.set_fx = {k: (pygame.image.load(os.path.join(d, v["file"])).convert_alpha(), tuple(v["pos"]))
                       for k, v in m.get("fx", {}).items()}       # effects the set draws itself, at fixed places
        self.frame_bg = pygame.image.load(os.path.join(d, "bg.png")).convert()
        hx, hy = m.get("head", (240, 270))
        self.fx_shift = (hx - 240, hy - 270)        # the layer art's effects sit around a face at (240, 270)
        log(f"art: frames-{m['set']} ({len(self.frames)} frames, {len(loaded)} pictures, from {m.get('source')})")

    def resolve_frame(self, fid):
        """The nearest frame the set has: talking-3.closed -> talking-3 -> talking-1 -> neutral-1. A scene's picture
        not drawn yet -> its stand-in (scenes.PLACEHOLDERS), with the same blink."""
        base, dot, mod = fid.partition(".") if fid else ("", "", "")
        if self._known_clip(base):
            return base
        if fid not in self.frames and base not in self.frames and base in PLACEHOLDERS:
            fid = PLACEHOLDERS[base] + dot + mod
        while fid and fid not in self.frames:
            if "." in fid:
                fid = fid.rsplit(".", 1)[0]
            elif fid.rsplit("-", 1)[-1] != "1" and "-" in fid:
                fid = fid.rsplit("-", 1)[0] + "-1"
            else:
                fid = "neutral-1"
                break
        return fid if fid in self.frames else next(iter(self.frames))

    @property
    def fading(self):
        return time.monotonic() - self.fade_t0 < self.fade_len

    def busy(self, pose):
        """Something on screen moves by itself (particles, the bubble, the twirl, a fade): keep redrawing."""
        return (self.fading or self.fx.live or bool(pose.effects)
                or (self.cutouts and (time.monotonic() - self.place_t0 < SETTING_FADE_S
                                      or self._place_for(pose) != self.place)) or pose.bubble is not None or pose.twirl is not None
                or self.moving())

    def moving(self):
        """Her hair, chest or earring still moving (or she is, in a scene's move)."""
        return self.phys.moving(time.monotonic())

    def _place_for(self, pose):
        name = SCENE_SETTING.get(pose.place) or OUTFIT_SETTING.get(self.outfit) or "room"
        if name in INDOOR and pose.dark:                 # the evening and the night: the lamps on
            name = name + "-night" if name + "-night" in self.places else "bedroom"
        return name if name in self.places else next(iter(self.places))

    def _place(self, name):
        """A setting's picture (480x640), loaded when first wanted."""
        v = self.places[name]
        if isinstance(v, str):
            v = self.places[name] = pygame.image.load(os.path.join(SETTINGS, v)).convert()
        return v

    def _draw_place(self, dst, pose, mono):
        """The setting behind her, cross-fading from the last one over SETTING_FADE_S."""
        want = self._place_for(pose)
        if want != self.place:
            self.place_prev, self.place, self.place_t0 = self.place, want, mono
            self.fx.ground(*self.grounds.get(want, (None, None)))
        k = (mono - self.place_t0) / SETTING_FADE_S
        if self.place_prev is not None and k < 1:
            dst.blit(self._place(self.place_prev), (0, 0))
            cur = self._place(self.place)
            cur.set_alpha(int(255 * k))
            dst.blit(cur, (0, 0))
            cur.set_alpha(None)
        else:
            dst.blit(self._place(self.place), (0, 0))

    def _soft(self, fid):
        """The frame's picture with her soft parts where the physics has them."""
        if is_clip(fid):
            return self._clip(fid)                   # a clip moves her hair itself
        pic = self.frames[fid]
        base = fid.split(".")[0]
        scene = fid in self.scene_frames or base in self.scene_frames
        if scene and base not in soft.MOVES:
            return pic
        return soft.bend(pic, self.heads.get(fid, (238, 235)), self.phys, chest=base not in soft.NO_CHEST and (scene or self.chest),
                         earring=scene or self.earring, hair=base not in soft.NO_HAIR,
                         pin=base in soft.PIN_ALWAYS)

    FALLBACK = {"bg-night": "bg", "eyes-wide": "eyes-open-c", "eyes-half": "eyes-closed", "eyes-happy": "eyes-closed",
                "blush-strong": "blush-soft", "mouth-grin": "mouth-mid", "mouth-wide": "mouth-mid", "mouth-small": "mouth-mid",
                "mouth-o": "mouth-mid", "mouth-sleep": "mouth-smile", "mouth-cat": "mouth-smile", "mouth-wavy": "mouth-smile",
                "fx-think-4": "fx-think-3", "fx-think-5": "fx-think-3", "fx-think-6": "fx-think-3"}

    def resolve(self, lid):
        """The layer to draw for lid: itself, or its stand-in when the art has no such layer (art/LAYERS.md)."""
        seen = set()
        while lid and lid not in self.img and lid not in seen:
            seen.add(lid)
            if lid in self.FALLBACK:
                lid = self.FALLBACK[lid]
            elif lid.startswith("eyes-open-"):
                lid = "eyes-open-c"
            elif lid.startswith("brows-"):
                lid = "brows-neutral"
            else:
                return None                     # fx-*, blush, hair-back, body, hair-front, brows: optional
        return lid if lid in self.img else None

    def _blit(self, dst, lid, off, alpha=255):
        lid = self.resolve(lid)
        if not lid:
            return
        s = self.img[lid]
        if alpha < 255:
            s = s.copy()
            s.set_alpha(alpha)
        x, y = self.pos[lid]
        dst.blit(s, (x + off[0], y + off[1]))

    def draw(self, dst, pose, now=None, ribbon=None):
        """Paint one screen: her, then the ribbon (behind her: her pixels in its strip go back on top), the
        effects, the twirl, and the night's dimming."""
        now = time.time() if now is None else now
        self.fx.update(now, pose.effects, pose.bursts)
        if self.frames is not None:
            return self._draw_frames(dst, pose, now, ribbon)
        L = pose.layers
        dst.blit(self.img[self.resolve(L.get("bg")) or "bg"], (0, 0))
        self._blit(dst, "hair-back", pose.hair)
        self._blit(dst, "body", pose.body)
        for lid in ("head", L.get("blush"), L.get("mouth"), L.get("eyes"), L.get("brows"), "hair-front"):
            self._blit(dst, lid, pose.head)
        if ribbon is not None:
            dst.blit(ribbon, (0, 0))
        self._blit(dst, L.get("fx"), pose.fx, pose.fx_alpha)
        self._extras(dst, pose, now)
        self._dim(dst, pose)

    def _extras(self, dst, pose, now):
        if pose.bubble:
            draw_bubble(dst, pose.bubble[1], pose.bubble[0], (pose.head[0], pose.body[1]))
        self.fx.draw(dst, now)
        if pose.twirl is not None:
            self.stars = self.stars or twirl_stars(self.fx)
            draw_twirl(dst, pose.twirl, stars=self.stars)

    def _draw_frames(self, dst, pose, now, ribbon=None):
        fid = self.resolve_frame(pose.frame or "neutral-1")
        mono = time.monotonic()
        base = fid.split(".")[0]                     # blinks and mouths are the same picture: no fade for those
        clips = self.cur is not None and is_clip(base) and is_clip(self.cur[0])
        if self.cur is not None and self.cur[0].split(".")[0] != base and not (
                clips and base.rsplit(":", 1)[0] == self.cur[0].rsplit(":", 1)[0]):
            # (from one frame of a clip to the next: a cut, it's a video; from one video to another she is dissolved)
            # between two scene pictures (a dance step) nearly a cut: her whole body moves, a cross-fade shows two
            steps = base in self.scene_frames and self.cur[0].split(".")[0] in self.scene_frames
            self.prev, self.fade_t0, self.fade_len = self.cur, mono, pose.fade or (
                STEP_FADE_S if steps else CLIP_FADE_S if clips else FADE_S)
        self.phys.frame(base, mono)
        if pose.twirl is None and self.twirling:
            self.phys.spun()
        self.twirling = pose.twirl is not None
        self.phys.update(mono, *pose.at)
        mx, my = self.phys.offset(mono)
        at = (round(pose.at[0] + mx), round(pose.at[1] + my))
        self.cur = (fid, at)
        k = (mono - self.fade_t0) / self.fade_len
        if self.cutouts:
            self._draw_cutout(dst, pose, fid, at, k, mono, ribbon, now)
        else:
            self._draw_opaque(dst, fid, at, k, ribbon)
        own_fx = pose.mood in OWN_FX or base.startswith(("wink", "excited"))
        if not own_fx:
            fx = pose.layers.get("fx")
            if fx in self.set_fx:
                pic, (x, y) = self.set_fx[fx]
                if pose.fx_alpha < 255:
                    pic = pic.copy()
                    pic.set_alpha(pose.fx_alpha)
                dst.blit(pic, (x + pose.head[0], y + pose.body[1]))
                fx = None
            nx, ny = self.fx_nudge.get(fx, (0, 0))
            fxo = (pose.fx[0] + self.fx_shift[0] + nx, pose.fx[1] + self.fx_shift[1] + ny)
            self._blit(dst, fx, fxo, pose.fx_alpha)
        self._extras(dst, pose, now)
        self._dim(dst, pose)

    def _draw_cutout(self, dst, pose, fid, at, k, mono, ribbon, now):
        """Her alone in her setting, over the ribbon (her raised hands go over it)."""
        self._draw_place(dst, pose, mono)
        self.fx.draw(dst, now, back=True)      # the weather landing behind her
        if ribbon is not None:
            dst.blit(ribbon, (0, 0))
        x, y = self.fpos.get(fid, (0, 0))
        here = (x + at[0], y + at[1])
        if self.prev is not None and k < 1:
            # a true dissolve: the setting with the last picture, and with this one, mixed (laying one picture over
            # the other would show the setting through her halfway)
            if self._mix is None or self._mix.get_size() != dst.get_size():
                self._mix = pygame.Surface(dst.get_size()).convert()
            self._mix.set_alpha(None)
            self._mix.blit(dst, (0, 0))
            pid, poff = self.prev
            px, py = self.fpos.get(pid, (0, 0))
            self._put(dst, self._soft(pid), (px + poff[0], py + poff[1]))
            self._put(self._mix, self._soft(fid), here)
            self._lips(self._mix, pose, here)
            self._mix.set_alpha(int(255 * k))
            dst.blit(self._mix, (0, 0))
        else:
            self._put(dst, self._soft(fid), here)
            self._lips(dst, pose, here)

    def _lips(self, dst, pose, at):
        """In a talking move: her mouth, riding on her head."""
        if pose.lips in self.mouths:
            pic, (x, y) = self.mouths[pose.lips]
            dst.blit(pic, (round(x + at[0] + pose.lips_at[0]), round(y + at[1] + pose.lips_at[1])))

    @staticmethod
    def _put(dst, pic, pos):
        """Her picture at pos, carried on to the screen's edges where a move has lifted it off them (a hop, a step
        up or aside): its edge rows (columns) stretched over the gap, so her legs reach the bottom (no strip of the
        setting under her, as if she floated) and an arm out to the side isn't cut short."""
        dst.blit(pic, pos)
        W, H = dst.get_size()
        w, h = pic.get_size()
        x, y = round(pos[0]), round(pos[1])
        gap = H - (y + h)
        if gap > 0:
            dst.blit(pygame.transform.scale(pic.subsurface((0, h - 2, w, 2)), (w, gap)), (x, y + h))
        if x > 0:
            dst.blit(pygame.transform.scale(pic.subsurface((0, 0, 2, h)), (x, h)), (0, y))
        if x + w < W:
            dst.blit(pygame.transform.scale(pic.subsurface((w - 2, 0, 2, h)), (W - x - w, h)), (x + w, y))

    def _draw_opaque(self, dst, fid, at, k, ribbon):
        """Her pictures with their backdrop, then the ribbon, then her pixels in its strip back on top."""
        dst.blit(self.frame_bg, (0, 0))
        shown = []                                   # (picture, where, alpha): for the cutouts over the ribbon
        if self.prev is not None and k < 1:
            pid, poff = self.prev
            x, y = self.fpos[pid]
            dst.blit(self._soft(pid), (x + poff[0], y + poff[1]))
            shown.append((self.frames[pid], (x + poff[0], y + poff[1]), 255))
            pic = self._soft(fid)
            pic = pic.copy() if pic is self.frames[fid] else pic
            pic.set_alpha(int(255 * k))
            alpha = int(255 * k)
        else:
            pic, alpha = self._soft(fid), 255
        x, y = self.fpos[fid]
        dst.blit(pic, (x + at[0], y + at[1]))
        shown.append((self.frames[fid], (x + at[0], y + at[1]), alpha))
        if ribbon is not None:
            dst.blit(ribbon, (0, 0))
            for src, (px, py), al in shown:
                c = self.cut.get(id(src))
                if c is not None:
                    if al < 255:
                        c = c.copy()
                        c.set_alpha(al)
                    dst.blit(c, (px, py))

    def _dim(self, dst, pose):
        if pose.dim > 0.01:
            # night: multiply towards a deep blue (at full dim about a quarter of the light)
            k = pose.dim
            c = (int(255 - k * 195), int(255 - k * 192), int(255 - k * 160))
            dst.fill(c, special_flags=pygame.BLEND_MULT)


class Backlight:
    """The panel's backlight when the kernel exposes one and we may write it (a udev rule gives the video group
    write access); otherwise does nothing."""

    def __init__(self):
        self.path, self.max, self.cur = None, 0, None
        for d in sorted(glob.glob("/sys/class/backlight/*")):
            p = os.path.join(d, "brightness")
            if os.access(p, os.W_OK):
                try:
                    self.max = int(open(os.path.join(d, "max_brightness")).read())
                    self.path = p
                    log(f"backlight: {d} (max {self.max})")
                    break
                except (OSError, ValueError):
                    pass

    def set(self, frac):
        if not self.path:
            return
        v = max(1, round(self.max * frac))
        if v == self.cur:
            return
        try:
            with open(self.path, "w") as f:
                f.write(str(v))
            self.cur = v
        except OSError as e:
            log(f"backlight: {e}")
            self.path = None


def args():
    ap = argparse.ArgumentParser(prog="owl_avatar")
    ap.add_argument("--engine", default=os.environ.get("OWL_AVATAR_ENGINE", "127.0.0.1:8362"))
    ap.add_argument("--satellite", default=os.environ.get("OWL_AVATAR_SATELLITE", ""))
    ap.add_argument("--block", default=os.environ.get("OWL_AVATAR_BLOCK", ""),
                    help="the id of this screen's block in the design (the hub then says which Nyx it follows, "
                         "which alarm block rings and which entity carries her mood)")
    ap.add_argument("--night", default=os.environ.get("OWL_AVATAR_NIGHT", "22:00-07:00"))
    ap.add_argument("--day-brightness", type=float, default=float(os.environ.get("OWL_AVATAR_DAY_BRIGHTNESS", "1.0")))
    ap.add_argument("--night-brightness", type=float, default=float(os.environ.get("OWL_AVATAR_NIGHT_BRIGHTNESS", "0.04")))
    ap.add_argument("--art", default=os.environ.get("OWL_AVATAR_ART", "auto"),
                    help="anime | pixel (the expression sheets' frames) | layers (the face in parts); auto: anime if built")
    ap.add_argument("--placeholders", action="store_true",
                    default=os.environ.get("OWL_AVATAR_PLACEHOLDERS", "0") not in ("", "0", "off", "no"),
                    help="play idle scenes whose pictures aren't drawn yet, with today's frames standing in")
    ap.add_argument("--windowed", action="store_true")
    ap.add_argument("--demo", action="store_true")
    ap.add_argument("--shots", metavar="DIR")
    return ap.parse_args()


DEMO = [("wake", 6), ("listening", 3), ("processing", 3), ("responding", 5), ("wake", 4), ("idle", 4),
        ("error", 1), ("wake", 4), ("night", 6), ("offline", 5)]


class DemoFeed:
    """A pretend engine that walks through the states (--demo, --shots)."""

    def __init__(self, t0):
        self.t0 = t0
        self.ptt_key = "voice.ptt"

    def at(self, now):
        t = (now - self.t0) % sum(d for _, d in DEMO)
        for name, d in DEMO:
            if t < d:
                return name
            t -= d

    def snapshot(self, now=None):
        name = self.at(now or time.time())
        if name == "offline":
            return {}, False
        if name == "error":
            return {"state": "wake", "ha": "connected", "last_error": f"stt-no-text-recognized: {int(self.t0)}"}, True
        st = "wake" if name == "night" else name
        return {"state": st, "ha": "connected", "last_error": ""}, True

    def send_ptt(self):
        return True

    def send_cancel(self):
        return True


def make_director(rig, night=None, weather=None, placeholders=False, rng=None):
    return Director(night=night, rng=rng, weather=weather, outfit_ok=rig.has_outfit, clips=rig.clips, moves=Moves(rig.moves, rng),
                    scene_ok=lambda sc: placeholders or rig.has_frames(sc.frames))


def home_assistant(mood_entity=None):
    hot = os.environ.get("OWL_AVATAR_HOT", "")
    return HomeAssistant(os.environ.get("OWL_AVATAR_HA_URL", ""), os.environ.get("OWL_AVATAR_HA_TOKEN", ""),
                         weather=os.environ.get("OWL_AVATAR_WEATHER", ""), hot=float(hot) if hot else None,
                         mood_entity=(os.environ.get("OWL_AVATAR_MOOD_ENTITY", "") if mood_entity is None else mood_entity),
                         log=log)


def make_ribbon():
    if os.environ.get("OWL_AVATAR_RIBBON", "1") in ("0", "off", "no"):
        return None
    return Ribbon(clock24=os.environ.get("OWL_AVATAR_CLOCK", "12h").lower() in ("24", "24h"))


OFF = ("0", "off", "no")


def make_menu(alarm_ui, director, face=None, hub="127.0.0.1:8362"):
    """The corner menu (menu.py), or None with OWL_AVATAR_MENU=0 (the frame is then as it was before the menu).

    OWL_AVATAR_MENU_MUSIC=0, OWL_AVATAR_MENU_CHAT=0 leave out a tile; OWL_AVATAR_MEDIA_ENTITY names the room's
    Music Assistant player the Music page follows (default media_player.living_room_speaker).
    """
    if os.environ.get("OWL_AVATAR_MENU", "1") in OFF:
        return None
    media = None
    if os.environ.get("OWL_AVATAR_MENU_MUSIC", "1") not in OFF:
        feed = MusicFeed(os.environ.get("OWL_AVATAR_HA_URL", ""), os.environ.get("OWL_AVATAR_HA_TOKEN", ""),
                         os.environ.get("OWL_AVATAR_MEDIA_ENTITY", "media_player.living_room_speaker"), log=log)
        if feed.available():
            feed.start()
            media = feed
        else:
            log("menu: no Home Assistant token, so no Music tile")
    voices = None
    if os.environ.get("OWL_AVATAR_MENU_VOICE", "1") not in OFF:
        voices = Voices(os.environ.get("OWL_AVATAR_HA_URL", ""), os.environ.get("OWL_AVATAR_HA_TOKEN", ""), os.environ.get("OWL_AVATAR_TTS", "tts.nyx"),
                        hub, os.environ.get("OWL_AVATAR_TIMER_DEVICE", LIVING_ROOM_SATELLITE), log=log)
        if not voices.available():
            voices = None
    tones = None
    if os.environ.get("OWL_AVATAR_MENU_PERSONALITY", "1") not in OFF:
        tones = Tones(os.environ.get("OWL_AVATAR_HA_URL", ""), os.environ.get("OWL_AVATAR_HA_TOKEN", ""),
                      os.environ.get("OWL_AVATAR_PERSONALITY", "input_select.nyx_living_room_personality"),
                      os.environ.get("OWL_AVATAR_TIMER_DEVICE", LIVING_ROOM_SATELLITE), log=log)
        if tones.available():
            tones.start()
        else:
            tones = None
    return Menu(alarm_ui, director, media=media, voices=voices, tones=tones, chat=os.environ.get("OWL_AVATAR_MENU_CHAT", "1") not in OFF,
                clock24=os.environ.get("OWL_AVATAR_CLOCK", "12h").lower() in ("24", "24h"), face=face)


def clock_lines(now, alarm, timers, clock24=False):
    """The clock's quiet lines: the date, the next alarm (or the snooze), and the timer that ends first."""
    out = [time.strftime("%a, %b ", time.localtime(now)) + str(time.localtime(now).tm_mday)]
    if alarm:
        t = time.localtime(alarm["at"])
        at = cron.say_minute(t.tm_hour * 60 + t.tm_min, clock24)
        day = "" if alarm["at"] - now < 20 * 3600 else " " + cron.day_name(alarm["at"], now).split(" ")[0]
        out.append(f"Snoozing until {at}" if alarm.get("snooze") else f"Alarm {at}{day.replace(' Tomorrow', ' tomorrow')}")
    live = [t for t in order(timers, now) if not t.get("ringing")]
    if live:
        out.append(f"{title(live[0])} {fmt_left(remaining(live[0], now))}" + (f" +{len(live) - 1}" if live[1:] else ""))
    return out


def take_commands():
    """Lines from ~/.cache/owl-avatar/command, for driving the screen from the shell (the hub has no admin API):
    `menu open|close|grid|emotes|music|chat|auto|voice`, `clock on|off|split`, `emote NAME|stop`, `look goth|nyx|other`, `tap X Y`, `shot PATH`."""
    try:
        with open(COMMAND_FILE) as f:
            lines = [ln.strip() for ln in f.read().splitlines() if ln.strip()]
        os.remove(COMMAND_FILE)
        return lines
    except OSError:
        return []


def init_pygame():
    """The screen and the fonts only, not pygame.init(): that also opens the sound card, and she plays no sound here,
    so it only kept a silent stream running on the Whisplay speaker."""
    pygame.display.init()
    pygame.font.init()


def shots(out, art="auto"):
    os.environ["SDL_VIDEODRIVER"] = "dummy"
    init_pygame()
    pygame.display.set_mode((480, 640))
    rig = Rig(art)
    ribbon = make_ribbon() or Ribbon()
    wx = {"condition": "partlycloudy", "temperature": 36.4, "unit": "°F"}
    os.makedirs(out, exist_ok=True)
    surf = pygame.Surface(rig.size)
    up = {"ha": "connected"}
    # name, states fed in turn (the last one is held), night hours, tapped, seconds held
    cases = [("calm", ["wake"], False, False, 0.6), ("drowsy", ["idle"], False, False, 0.6),
             ("perk", ["wake"], False, True, 0.6), ("listening", ["listening"], False, False, 0.6),
             ("processing", ["processing"], False, False, 1.2), ("responding", ["responding"], False, False, 0.6),
             ("happy", ["responding", "wake"], False, False, 0.6), ("cheer", ["responding", "wake"], False, False, 1.0), ("oops", ["processing", "error"], False, False, 0.6),
             ("offline", [None], False, False, 0.6), ("night-awake", ["listening"], True, False, 4),
             ("asleep", ["wake"], True, False, 40)]
    held = {}
    for name, states, night, tap, hold in cases:
        d = Director(night=(lambda now: True) if night else None, rng=random.Random(3 if name == "cheer" else 4))   # the same stills every run (3: an excited ending)
        t = 1000.0
        d.last_activity = t - (100 if name == "asleep" else 0)
        p = None
        for st in states:
            v = {} if st is None else dict(up, state="wake" if st == "error" else st,
                                           last_error="stt-no-text-recognized" if st == "error" else "")
            if tap:
                d.tapped(t)
            steps = max(1, int(hold / 0.1)) if st == states[-1] else 1
            for _ in range(steps):
                t += 0.1
                d.next_blink = 1e12                   # eyes open in the shots
                p = d.pose(t, v, st is not None)
        rig.cur = rig.place = None                    # no cross-fade in a still
        rig.fx.clear()
        rig.draw(surf, p, t, ribbon.surface(t, wx, None, night))
        if states[-1] == "listening":                 # her neon border (neon.py), settled into its glow
            neon = NeonBorder(random.Random(4))
            neon.draw(surf, t - hold)                 # (lays it out, so the burst knows the edge's length)
            neon.start(t - hold)
            neon.draw(surf, t, p.dim)
        pygame.image.save(surf, os.path.join(out, f"{name}.png"))
        log(f"{name}: mood {p.mood}, dim {p.dim:.2f}, frame {p.frame}, fx {p.layers.get('fx')}")
        held[name] = (p, t)
    # the idle scenes (with stand-ins where no picture is drawn yet): name, scene, seconds in, extra
    scenes = [("scene-coffee", "coffee", 4, None), ("scene-coffee-sip", "coffee", 1.0, "action"),
              ("scene-music", "music", 6, None), ("scene-dance", "dance", 6, None),
              ("scene-gum-bubble", "gum", 2.2, "action"), ("scene-dozing", "dozing", 8, None),
              ("scene-rain", "rain", 5, None), ("scene-snow", "snow", 14, None), ("scene-sunny", "sunny", 5, None),
              ("scene-snack-bite", "snack", 0.6, "action"), ("twirl", "coffee", 0.6, "twirl"),
              ("wake-coffee", "coffee", 3, "wake")]
    moods = [None, "cozy", None, "playful", None, "sleepy", None, None, "happy", None, None, None]
    # the neon border's flash, the moment she hears "Hey Nyx"
    p, t = held["calm"]
    for name, secs in (("neon-flash", 0.12), ("neon-glow", 1.5)):
        rig.cur = rig.place = None
        rig.fx.clear()
        rig.draw(surf, p, t, ribbon.surface(t, wx, None, False))
        neon = NeonBorder(random.Random(4))
        neon.draw(surf, t)
        neon.start(t)
        tt = t
        while tt < t + secs:                          # step it, so the steady sparkles spawn as they would live
            tt += 1 / 30
            neon.draw(surf.copy(), tt)
        neon.draw(surf, tt)
        pygame.image.save(surf, os.path.join(out, f"{name}.png"))
        log(f"{name}: {len(neon.sparks)} sparkles")
    for (name, scene, secs, extra), mood in zip(scenes, moods):
        d = make_director(rig, placeholders=True, rng=random.Random(5))
        t = 1000.0
        v = dict(up, state="wake", last_error="")
        d.pose(t, v, True)
        d.start_scene(scene, t)
        if extra == "action":
            d.next_action = t
        if extra == "twirl":
            d.twirl(t, "everyday")
        rig.fx.clear()
        rig.cur = rig.place = None
        tt, p = t, None
        while tt < t + secs:
            tt += 0.05
            d.next_blink = 1e12
            if extra == "wake" and tt >= t + secs - 0.3 and d.scene:
                d.tapped(tt)
            p = d.pose(tt, v, True)
            rig.fx.update(tt, p.effects, p.bursts)
        rig.cur = rig.place = None
        rig.draw(surf, p, tt, ribbon.surface(tt, wx, mood, False))
        pygame.image.save(surf, os.path.join(out, f"{name}.png"))
        log(f"{name}: scene {p.scene}, frame {p.frame}, effects {[e[0] for e in p.effects]}, "
            f"bubble {p.bubble and round(p.bubble[0], 2)}, twirl {p.twirl and round(p.twirl, 2)}")
    # the voice timers (timers.py) over a calm frame, above the alarm button: counting (one paused), a finished one
    # ringing the chime, and one the engine rings the alarm block for (the Stop card says Time's up)
    class _Book:
        def __init__(self, ringing):
            self.ringing = ringing

        def snapshot(self):
            def one(i, h, m, days, on=True):
                at = time.mktime((2026, 12, 24, h, m, 0, 0, 0, -1))
                return {"id": i, "at": at, "kind": "cron" if days else "once", "on": on, "days": days, "hour": h,
                        "minute": m, "odd": False, "snooze": False}
            return [one(1, 6, 30, 31), one(2, 9, 15, 0), one(3, 9, 0, 96, False)], self.ringing, True

        def next(self):
            return self.snapshot()[0][0]

        def ringing_alarm(self):
            return self.ringing
    d = make_director(rig, placeholders=True, rng=random.Random(4))
    t = 1000.0
    v = dict(up, state="wake", last_error="")
    for _ in range(6):
        t += 0.1
        d.next_blink = 1e12
        p = d.pose(t, v, True)
    done = {"id": "c", "name": "cookies", "total_s": 720, "ringing": True, "active": False}
    for name, ts, ringing in (("timers", demo_timers(t), False), ("timer-done", [done] + demo_timers(t)[:1], False),
                              ("timer-alarm", [done] + demo_timers(t)[:1], True)):
        rig.cur = rig.place = None
        rig.fx.clear()
        rig.draw(surf, p, t, ribbon.surface(t, wx, None, False))
        ui = ClockScreen(_Book(ringing), TimerControl("", ""))
        ui.timer = "cookies" if ringing else None
        cs = TimerCards(surf.get_size(), bottom=TIMER_BOTTOM).surface(t, [x for x in ts if not (ringing and x.get("ringing"))])
        if cs is not None:
            surf.blit(cs, (0, 0))
        ui.draw(surf, t)
        pygame.image.save(surf, os.path.join(out, f"{name}.png"))
        log(f"{name}: {len(ts)} timers")
    # the clock screen's tabs (clock_screen.py): alarms, timers (and the new-timer picker), the stopwatch
    ui = ClockScreen(_Book(False), TimerControl("http://ha.invalid", "x", log=lambda *_: None),
                     get_timers=lambda: demo_timers(t))
    w = ui.watch
    w.start(t - 95.3)
    for back in (61.0, 28.4):
        w.laps.append(95.3 - back)
    for name, tab, sub in (("clock-alarms", "alarms", None), ("clock-timers", "timers", None),
                           ("clock-timer-new", "timers", "new"), ("clock-stopwatch", "stopwatch", None)):
        rig.cur = rig.place = None
        rig.draw(surf, p, t, ribbon.surface(t, wx, None, False))
        ui.show(tab, t)
        ui.tabs[tab].reset()
        if sub:
            ui.tabs[tab].tap(sub, t)
        ui.draw(surf, t)
        pygame.image.save(surf, os.path.join(out, f"{name}.png"))
        log(f"{name}: drawn")
    # the menu (menu.py): its grid, the Emotes page (with one playing), Chat, and Music with a made-up player
    class _Player:
        entity, cover_id = "media_player.living_room_speaker", ""

        def snapshot(self, now=None):
            return {"ok": True, "state": "playing", "title": "Alastor's Game",
                    "artist": "The Living Tombstone", "album": "Hazbin Hotel: Fan Songs", "volume": 0.74,
                    "duration": 187.0, "position": 65.0, "friendly": "Living Room Speaker", "id": "cover",
                    "fetched_at": t}

        def cover(self):
            return None

        def act(self, what):
            pass

    menu = Menu(ui, d, media=_Player(), clock24=False, log=lambda *a: None,
                emotes=lambda: [("dance", "Groove"), ("posing", "Strike a pose"),
                                ("jumping", "Jumping jacks"), ("gum", "Bubble gum")])
    menu.voices = Voices("", "", log=lambda *a: None)
    menu.voices.refresh = lambda: None
    menu.voices.data.update(ok=True, chosen="nyx-cute", voices=[("nyx", "Her own", "as on the phones"), ("nyx-cute", "Cute", "soft and lively"),
                                                                ("nyx-dark", "Dark", "low, velvety and slow"), ("nyx-executive", "Executive", "smooth and deliberate"),
                                                                ("f-witty", "Witty", "quick, dry and amused"), ("f-cozy", "Cozy", "warm fireside storyteller"),
                                                                ("f-mysterious", "Mysterious", "hushed, soft and smoky")])
    menu.tones = Tones("", "", path=os.path.join(out, "no-personality"), log=lambda *a: None)
    menu.tones.refresh = lambda: None
    menu.tones.data.update(ok=True, chosen=SWEET, all=list(ABOUT))
    menu.status = {"last_text": "what's the weather like?", "last_reply": "36 and partly cloudy, love."}
    menu.played = ("dance", t + 10)
    for name, page in (("menu-button", None), ("menu", "grid"), ("menu-emotes", "emotes"),
                       ("menu-chat", "chat"), ("menu-music", "music"), ("menu-voice", "voice"), ("menu-personality", "personality")):
        rig.cur = rig.place = None
        rig.draw(surf, p, t, ribbon.surface(t, wx, None, False))
        menu.open = page is not None               # menu-button: just the corner button on her
        if page is not None:
            menu.show(page, t)
            menu.fade_t0 = t - 1.0                 # no fade in a still
        menu.draw(surf, t)
        pygame.image.save(surf, os.path.join(out, f"{name}.png"))
        log(f"{name}: drawn ({len(menu.hits)} hits)")
    # the alarm clock (clock_face.py): by day, at night, talking, split, and the pages and the ringing card on it
    menu.open = False
    skin.use(True)
    at = time.mktime((2026, 12, 23, 22, 48, 0, 0, 0, -1))
    face = ClockMode(path=os.path.join(out, "no-settings"), log=lambda *a: None)
    face.on, menu.face, ui.corner = True, face, False
    lines = clock_lines(at, _Book(False).next(), demo_timers(at))
    for name, dark, state, split in (("alarm-clock", False, None, False), ("alarm-clock-night", True, None, False),
                                     ("alarm-clock-talking", True, "responding", False),
                                     ("alarm-clock-split", False, None, True)):
        face.said, face.said_until, face.awake = ("", ""), 0.0, -1e9
        if split:
            face.open_split(at)
        face.tick(at, dark, state, "wake me every weekday at 6:30",
                  "Six thirty, Monday to Friday. I'll be gentle, promise.", lines=lines[:2] if dark else lines)
        face.blink_until = 0.0
        face.draw(surf, at)
        pygame.image.save(surf, os.path.join(out, f"{name}.png"))
        log(f"{name}: level {face.level}, {len(face.hits)} hits")
    face.schedule.on = True
    ui.book, ui.timer, ui.open = _Book(True), None, False
    face.split = False
    face.draw(surf, at)
    ui.draw(surf, at)
    pygame.image.save(surf, os.path.join(out, "alarm-clock-ringing.png"))
    ui.book = ui.tabs["alarms"].book = _Book(False)
    for name, action in (("alarm-clock-alarms", None), ("alarm-clock-edit", ("edit", 1))):
        face.draw(surf, at)
        ui.show("alarms", at)
        if action:
            ui.tabs["alarms"].tap(action, at)
        ui.draw(surf, at)
        pygame.image.save(surf, os.path.join(out, f"{name}.png"))
    for page in ("auto", "music"):
        menu.show(page, at)
        menu.fade_t0 = at - 1
        menu.draw(surf, at)
        pygame.image.save(surf, os.path.join(out, f"alarm-clock-{page}.png"))
    skin.use(False)
    face.on = False
    menu.draw(surf, at)
    menu.show("grid", at)
    menu.draw(surf, at)
    pygame.image.save(surf, os.path.join(out, "menu.png"))
    pygame.quit()


PLAY_FILE = os.path.expanduser("~/.cache/owl-avatar/play")
COMMAND_FILE = os.path.expanduser("~/.cache/owl-avatar/command")


def take_play_request():
    """A scene name (or "twirl") written to PLAY_FILE, to play now: `echo dance > ~/.cache/owl-avatar/play`."""
    try:
        with open(PLAY_FILE) as f:
            want = f.read().strip()
        os.remove(PLAY_FILE)
        return want
    except OSError:
        return None


def main():
    a = args()
    if a.shots:
        return shots(a.shots, a.art)
    if not a.windowed and not os.environ.get("SDL_VIDEODRIVER") and os.environ.get("WAYLAND_DISPLAY"):
        os.environ["SDL_VIDEODRIVER"] = "wayland"
    init_pygame()
    flags = 0 if a.windowed else pygame.FULLSCREEN
    screen = pygame.display.set_mode((480, 640), flags)
    pygame.display.set_caption("Owl avatar")
    pygame.mouse.set_visible(False)
    rig = Rig(a.art)
    host, _, port = a.engine.rpartition(":")
    # The design owns the face. If this screen has a block, ask the hub who she is for — and keep asking: the same call
    # is the heartbeat, so the designer shows the screen as present. No answer, no block: the env file, as before.
    link = None
    satellite = a.satellite
    alarm_block = os.environ.get("OWL_AVATAR_ALARM_BLOCK", "alarm1")
    mood_entity = os.environ.get("OWL_AVATAR_MOOD_ENTITY", "")
    if a.block and not a.demo:
        link = DesignLink(f"{host or '127.0.0.1'}:{port or 8362}", a.block, log=log)
        view = link.wait()
        if view:
            satellite, alarm_block, mood_entity = apply(view, satellite, alarm_block, mood_entity)
            log(f"design: {a.block} is Nyx {view.get('nyx')} in {view.get('area') or 'no room'} "
                f"(voice port {view.get('voice_port')}), alarm block {alarm_block!r}")
        else:
            log(f"design: no answer for {a.block} ({link.error}); using the env file")
        link.start()
    if a.demo:
        feed = DemoFeed(time.time())
    else:
        feed = VoiceFeed(host or "127.0.0.1", int(port or 8362), satellite=satellite or None, log=log)
        feed.start()
    night = night_hours(a.night)
    ha = home_assistant(mood_entity)
    ha.start()
    book = AlarmBook(os.environ.get("OWL_AVATAR_TIMERS", "http://192.168.1.212:8654"),
                     f"{host or '127.0.0.1'}:{port or 8362}", alarm_block, log=log)
    book.start()
    control = TimerControl(os.environ.get("OWL_AVATAR_HA_URL", ""), os.environ.get("OWL_AVATAR_HA_TOKEN", ""),
                           os.environ.get("OWL_AVATAR_TIMER_DEVICE", LIVING_ROOM_SATELLITE), log=log)
    alarm_ui = ClockScreen(book, control, clock24=os.environ.get("OWL_AVATAR_CLOCK", "12h").lower() in ("24", "24h"))
    director = make_director(rig, night, weather=ha.kind, placeholders=a.placeholders)
    face = ClockMode(clock24=alarm_ui.tabs["alarms"].clock24, log=log)      # the alarm clock in her place (clock_face.py)
    if look.load() == look.GOTH and not director.look(True, time.time(), at_once=True):
        log("look: no pictures of her gothic look here")
    rig.use_outfit(director.outfit)
    menu = make_menu(alarm_ui, director, face, f"{host or '127.0.0.1'}:{port or 8362}")         # the corner menu (menu.py); None with OWL_AVATAR_MENU=0
    face.offer(music=menu is not None and menu.media is not None, chat=menu is not None and menu.chat,
               auto=menu is not None)
    ribbon = make_ribbon()
    cards = TimerCards(screen.get_size(), bottom=TIMER_BOTTOM)
    backlight = Backlight()
    neon = NeonBorder()                               # the sparkling pink edge while she listens (as on the phone)
    clock = pygame.time.Clock()
    last_key, last_tap, last_refusal, last_mood, last_scene, last_ribbon = None, 0.0, time.time(), None, None, None
    last_play_check, last_cards, last_timers = 0.0, None, ()
    last_cmd_check, last_state = 0.0, None
    last_heard, answer_until, last_press = None, 0.0, 0.0
    log(f"owl avatar: engine {a.engine}, satellite {a.satellite or 'primary'}, night {a.night}, "
        f"display {pygame.display.get_driver()} {screen.get_size()}"
        + ("; menu on" if menu is not None else "") + ("; showing the clock" if face.on else ""))

    def change_look(which, now):
        """Her other look (look.py), and remember it."""
        goth = not director.goth if which == look.OTHER else which == look.GOTH
        if not director.look(goth, now):
            log("look: no pictures of it here")
            return
        log(f"look: {look.GOTH if goth else look.USUAL}")
        try:
            look.save(look.GOTH if goth else look.USUAL)
        except OSError as e:
            log(f"look: not remembered ({e})")

    if menu is not None:
        menu.change_look = lambda now: change_look(look.OTHER, now)

    def heard(text, now):
        """What the screen does itself with a sentence (clock_words.py); her brain hears it too, and only answers."""
        nonlocal answer_until
        word = clock_words.alarm_word(text)
        snoozing = any(a.get("snooze") for a in book.snapshot()[0])
        if word == "snooze" and (snoozing or now < answer_until):
            mins = clock_words.minutes(text)
            log(f"heard: snooze ({mins or 'as it is'})")
            if mins:
                book.snooze(mins)
        elif (word == "up" and (snoozing or now < answer_until)) or (word == "stop" and now < answer_until):
            log(f"heard: {word}, the alarm is done")
            answer_until = 0.0
            book.end()
        else:
            want = clock_words.clock_mode(text)
            if want is not None:
                face.set(want, now, "asked for")
            elif clock_words.good_night(text):
                log("heard: good night")
                face.night_run = True
            elif menu is not None and menu.tones is not None and menu.tones.say(text):
                log("heard: another personality")
            else:
                which = look.asked(text)
                if which:
                    change_look(which, now)

    def press(pos, now):
        """A press at pos (None: the space bar), given to each surface in priority order: the clock button and
        its screen (the ringing Stop card first of all), then the menu, then a countdown card, then her."""
        nonlocal last_key, last_tap, last_press
        if face.on and now - last_press < 0.25:        # one press per press (SDL may deliver a finger and a mouse)
            return
        last_press = now
        face.awake = now
        if pos is not None:
            if alarm_ui.ringing():                     # the Stop card outranks every panel, the menu included
                alarm_ui.tap(pos, now)
                last_key = None
                return
            if menu is not None and (menu.open or (not face.on and menu.button(pos, screen.get_size()))):
                menu.tap(pos, now)                     # the page covers everything; the button is live over the card
                last_key = None
                return
            was_open = alarm_ui.open
            if alarm_ui.tap(pos, now):                 # the clock button or its screen
                if face.on and was_open and not alarm_ui.open:
                    face.open_split(now)               # opened from the split: back to it
                last_key = None
                return
            v, connected = feed.snapshot()
            if face.on and v.get("state") != "listening" and not TimerCards.ringing(v.get("timers")):
                what = face.tap(pos, now)              # the clock: it splits, or a tile of its menu
                if what == "nyx":
                    face.set(False, now, "tapped")
                elif what in TAB:
                    alarm_ui.show(TAB[what], now)
                elif what and menu is not None:
                    menu.source = "clock"
                    menu.show(what, now)
                last_key = None
                return
            hit = cards.hit(pos) if not face.on else None
            if hit is not None and not hit[1]:         # a counting card: the clock screen's Timers tab
                alarm_ui.show("timers", now)
                last_key = None
                log("tap: timers tab")
                return
        v, connected = feed.snapshot()
        if v.get("state") == "listening":
            # a tap while she listens cancels the run (the phone does the same): the engine ends it and drops the
            # answer, so a half-heard sentence is never spoken back. Before TAP_GAP_S: a quick second tap is the
            # natural way to cancel, and cancelling twice costs nothing.
            if connected and feed.send_cancel():
                log("tap: cancelled her listening")
            else:
                log("tap: couldn't cancel her listening (engine unreachable)")
            return
        if now - last_tap < TAP_GAP_S:
            return
        last_tap = now
        if v.get("state") in ("processing", "responding"):
            return
        director.tapped(now)
        # sent also while Home Assistant is away: the engine then says aloud that she can't answer
        if not (connected and feed.send_ptt() and v.get("ha") == "connected"):
            director.oops(now)
        log(f"tap: asked to silence the timer ({feed.ptt_key})" if TimerCards.ringing(v.get("timers"))
            else f"tap: asked for a run ({feed.ptt_key})")

    running = True
    while running:
        now = time.time()
        for ev in pygame.event.get():
            if ev.type == pygame.QUIT:
                running = False
            elif ev.type == pygame.KEYDOWN and ev.key in (pygame.K_ESCAPE, pygame.K_q):
                running = False
            elif ev.type == pygame.KEYDOWN and ev.key == pygame.K_t:
                director.twirl(now)                          # try the sparkle twirl
            elif ev.type == pygame.KEYDOWN and ev.key == pygame.K_n:
                director._end_scene(now, after=(0, 0))       # the next scene, now
            elif (ev.type == pygame.FINGERDOWN
                  or (ev.type == pygame.MOUSEBUTTONDOWN and not getattr(ev, "touch", False))
                  or (ev.type == pygame.KEYDOWN and ev.key == pygame.K_SPACE)):
                if ev.type == pygame.KEYDOWN:
                    press(None, now)
                else:
                    W, H = screen.get_size()
                    press((ev.x * W, ev.y * H) if ev.type == pygame.FINGERDOWN else ev.pos, now)
        if now - last_play_check > 1.0:                     # a scene asked for from the shell (PLAY_FILE)
            last_play_check = now
            want = take_play_request()
            if want == "twirl":
                director.twirl(now)
            elif want in BY_NAME:
                director.start_scene(want, now)
                log(f"play: {want} (asked for)")
            elif want:
                log(f"play: no scene {want!r}")
        if now - last_cmd_check > 0.5:                     # the shell's command file (take_commands)
            last_cmd_check = now
            for line in take_commands():
                word, _, rest = line.partition(" ")
                rest = rest.strip()
                if word == "menu" and menu is not None:
                    if rest in ("close", "hide"):
                        menu.close(now, "command")
                    elif rest in ("grid", "open", "emotes", "music", "chat", "auto") or (rest == "voice" and menu.voices is not None) \
                            or (rest == "personality" and menu.tones is not None):
                        menu.source = "command"
                        menu.show("grid" if rest == "open" else rest, now)
                    else:
                        log(f"command: no menu page {rest!r}")
                    last_key = None
                elif word == "emote" and menu is not None:
                    if rest in ("", "stop"):
                        director.stop_emote(now)
                        menu.played = (None, 0.0)
                        log("emote: stopped (asked for)")
                    elif director.emote(rest, now):
                        menu.played = (rest, now + 15.0)
                        log(f"emote: {rest} (asked for)")
                    else:
                        log(f"emote: {rest} has no art on this screen")
                    last_key = None
                elif word == "clock" and rest in ("on", "off", "split"):
                    face.set(rest != "off", now, "command")
                    if rest == "split":
                        face.open_split(now)
                    last_key = None
                elif word == "look" and rest in (look.GOTH, look.USUAL, look.OTHER):
                    change_look(rest, now)
                    last_key = None
                elif word == "tap":
                    try:
                        x, y = (float(v) for v in rest.split()[:2])
                    except ValueError:
                        log(f"command: tap wants X Y, got {rest!r}")
                    else:
                        log(f"command: tap {x:g} {y:g}")
                        press((x, y), now)
                elif word == "shot" and rest:
                    pygame.image.save(screen, rest)
                    log(f"command: shot {rest}")
                else:
                    log(f"command: {line!r} is not one")
        v, connected = feed.snapshot()
        st = v.get("state") if connected else None
        if connected:                                      # a new sentence heard (not the one from before we started)
            said = (v.get("run_started"), v.get("last_text") or "")
            if last_heard is not None and said != last_heard and said[1]:
                heard(said[1], now)
            last_heard = said
        if st == "listening" and last_state != "listening" and alarm_ui.snoozable():
            log("alarm: snoozed, she's listening")          # "Hey Nyx" to a ringing alarm: quiet, so she can hear why
            book.snooze()
            answer_until = now + 40
        if face.on and alarm_ui.open and st in ("listening", "processing", "responding"):
            alarm_ui.close()                               # her words are on the clock behind it
        if menu is not None:                               # the menu's own life: idle close, a ring, her talking
            menu.status = v
            director.formal = menu.tones is not None and menu.tones.formal()
            if menu.open and alarm_ui.ringing():
                menu.close(now, "ringing")
                last_key = None
            elif menu.open and st in ("listening", "processing", "responding") and st != last_state:
                menu.close(now, "she is talking")     # any phase change of a run: she is behind the page
                last_key = None
            menu.tick(now)
        last_state = st
        if getattr(feed, "refused_at", 0) > last_refusal:
            last_refusal = feed.refused_at
            director.oops(now)
        pose = director.pose(now, v, connected)
        neon.follow(connected and v.get("state") == "listening", now)   # the engine's state: at once, before her face
        alarm_ui.tick(now)
        # the voice timers (the engine's voice status): their countdown cards; a finished one the engine rings the alarm
        # block for is shown by the alarm's Stop card ("Time's up!") instead of its own card
        timers = (v.get("timers") or []) if connected else []
        done = next((t for t in timers if t.get("ringing")), None)
        alarm_ui.timer = (done.get("name") or "") if done is not None and alarm_ui.ringing() else None
        cs = cards.surface(now, [t for t in timers if not t.get("ringing")] if alarm_ui.timer is not None else timers)
        alarm_ui.timers = timers
        is_night = bool(night and night(now))
        paged = alarm_ui.open or (menu is not None and menu.open)
        face.tick(now, is_night, st, v.get("last_text"), v.get("last_reply"),
                  busy=alarm_ui.ringing() or done is not None or paged,
                  lines=clock_lines(now, book.next(), timers, face.clock24) if face.on else ())
        level = (a.day_brightness if alarm_ui.ringing() or done is not None else
                 max(a.night_brightness, a.day_brightness * (1.0, 0.3, 0.1)[face.level]) if face.on and not paged else
                 max(a.night_brightness, a.day_brightness * 0.5)
                 if paged else
                 a.night_brightness if pose.asleep else
                 max(a.night_brightness, a.day_brightness * (1 - 0.7 * pose.dim)))
        if timers:
            level = max(level, a.day_brightness * 0.3)       # the countdown stays readable at night
        backlight.set(level)
        tkey = tuple((t.get("id"), t.get("ringing"), t.get("active")) for t in timers)
        if tkey != last_timers:
            names = ", ".join(str(t.get("name") or t.get("id")) for t in timers)
            log(f"timers: {names or 'none'}" + (" (ringing)" if done is not None else ""))
            last_timers = tkey
        if pose.mood != last_mood:
            log(f"mood {pose.mood} (assistant {v.get('state') if connected else 'unreachable'})")
            last_mood = pose.mood
        if pose.scene != last_scene:
            log(f"scene {pose.scene or 'none'} (outfit {pose.outfit})")
            last_scene = pose.scene
        rig.use_outfit(pose.outfit)
        rs = ribbon.surface(now, ha.snapshot(now), ha.get_mood(), is_night) if ribbon and not face.on else None
        # an opaque page covers every one of these, so nothing behind it has to be redrawn (nor she rendered):
        # on 480x640 her own redraw costs more than the page's cached blit, and a still spell re-anchors her physics
        covered = face.on or (menu is not None and menu.open and not menu.busy(now))
        k = (None if covered else pose.key(), None if covered and not face.on else alarm_ui.key(now),
             menu.key(now) if menu is not None else None, face.key(now) if face.on else None)
        busy = (menu is not None and menu.busy(now)) or (not covered and rig.busy(pose)) or (
            (face.on or not covered) and (alarm_ui.busy(now) or neon.active(now)))
        if k != last_key or busy or rs is not last_ribbon or cs is not last_cards:
            skin.use(face.on)
            alarm_ui.corner = not face.on
            if face.on:
                face.draw(screen, now)
            else:
                rig.draw(screen, pose, now, rs)
            if cs is not None and (not face.on or TimerCards.ringing(timers)):
                screen.blit(cs, (0, 0))                     # over her (and the night's dimming), under the alarm UI
            alarm_ui.draw(screen, now, night=is_night)
            if menu is not None and (menu.open or not face.on):
                menu.draw(screen, now, night=is_night)      # the page covers the clock button
            neon.draw(screen, now, 0.3 * face.level if face.on else pose.dim)      # last, over everything
            pygame.display.flip()
            last_key, last_ribbon, last_cards = k, rs, cs
        fps = 30 if rig.fading or pose.twirl is not None or rig.moving() or neon.active(now) else 20 if busy else pose.fps
        if face.on:                             # nothing moves, but the listening border must come at once
            fps = 30 if neon.active(now) else 15
        elif is_clip(pose.frame):
            # a clip's next frame on time (drawn only when it changes); her moves have 24 a second
            fps = 48 if is_move(pose.frame) and not busy else max(fps, 24)
        step = frame_interval([t for t in timers if alarm_ui.timer is None or not t.get("ringing")])
        clock.tick(max(fps, 1 / step) if step else fps)
    ha.stop()
    book.stop()
    if menu is not None and menu.media is not None:
        menu.media.stop()
    if not a.demo:
        feed.stop()
    backlight.set(a.day_brightness)
    pygame.quit()
    return 0


if __name__ == "__main__":
    sys.exit(main() or 0)
