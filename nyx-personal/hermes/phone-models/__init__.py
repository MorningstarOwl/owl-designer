"""Which models Hermes offers, for the phone's picker: "[[models]]" is answered here, before any model, with what
GET /api/model/options says, cut down to names, and a warning for each one that doesn't fit this computer's graphics memory.
The phone asks that address first; behind a tunnel that only lets questions through it isn't there. No keys, no prices, no words."""
import glob, json, logging, os, re, urllib.request

log = logging.getLogger(__name__)
ASK = re.compile(r"\s*(?:\[phone:[^\]\n]*\]\s*)?\[\[models\]\]\s*")
LEFT_OUT = {"nous", "openrouter"}                          # set up in Hermes, but not approved for the phone
ROOM = 4e9                                                   # what a conversation needs beside the model itself


def home():
    here = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))      # <profile>/plugins/phone-models
    return here if os.path.exists(os.path.join(here, "config.yaml")) else None


def options():
    from hermes_constants import reset_hermes_home_override, set_hermes_home_override
    from hermes_cli.inventory import build_model_options_payload, load_picker_context
    token = set_hermes_home_override(home())
    try:
        return build_model_options_payload(load_picker_context(), include_unconfigured=False)
    finally:
        reset_hermes_home_override(token)


def memory():
    """The graphics memory of an AMD card, or None: then nothing is said about size."""
    sizes = []
    for p in glob.glob("/sys/class/drm/card*/device/mem_info_vram_total"):
        with open(p) as f:
            sizes.append(int(f.read()))
    return max(sizes, default=None)


def big(url):
    """The names of Ollama's models here that have to spill into ordinary memory."""
    room = memory()
    if not room or not re.match(r"http://(?:127\.0\.0\.1|localhost):\d+/", url or ""):
        return []
    try:
        with urllib.request.urlopen(url.split("/v1")[0] + "/api/tags", timeout=5) as r:
            return [m["name"] for m in json.load(r)["models"] if m.get("size", 0) + ROOM > room]
    except (OSError, ValueError, KeyError):
        return []


def answer():
    p, out = options(), []
    for r in p.get("providers", []):
        if r["slug"] in LEFT_OUT:
            continue
        ids = [m.get("id") if isinstance(m, dict) else m for m in r.get("models", [])]
        ids = [i for i in ids if isinstance(i, str)][:200]
        url = r.get("api_url")
        large = set(big(url)) if any(not i.endswith(":cloud") for i in ids) else set()
        out.append({"slug": r["slug"], "name": r.get("name") or r["slug"], "api_url": url, "models": ids,
                    "big": [i for i in ids if (i if ":" in i else i + ":latest") in large]})
    return {"providers": out, "model": p.get("model"), "provider": p.get("provider")}


def on_message(user_message="", **_):
    text = user_message
    if isinstance(text, list):
        text = next((p.get("text") for p in text if isinstance(p, dict) and p.get("text")), "")
    if not isinstance(text, str) or not ASK.fullmatch(text):
        return None
    try:
        out = answer()
    except Exception as e:
        log.warning("phone-models: %s", type(e).__name__)
        out = {"error": "failed"}
    return {"action": "block", "message": json.dumps(out)}


def register(ctx):
    ctx.register_hook("pre_llm_call", on_message)
