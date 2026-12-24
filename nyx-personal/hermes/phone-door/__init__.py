"""The front door lock, for the phone and no one else. No model is involved: a message that starts with "[[door" is answered here
and never goes further (pre_llm_call "block": Hermes then makes no model call at all).

    [[door ask]]                        -> {"door": state, "nonce": n}
    [[door lock|unlock <nonce> <sig>]]  -> {"door": state, "ok": true|false} or {"error": why}

sig is ECDSA P-256/SHA-256 over MESSAGE by a key that lives in the phone's secure chip and signs once per fingerprint. Its
public half is PUB, copied there over USB (hermes/README part "The front door"); there is no way to add one over the network.
A nonce works once, for TTL seconds, and only one is open at a time.
"""
import base64
import json
import logging
import os
import re
import secrets
import threading
import time
import urllib.request

log = logging.getLogger(__name__)
LOCK, TTL = "lock.front_door_lock", 90
SETTLE = 20                                                           # Hermes gives a plugin 30 s, then lets the message pass
PUB = os.path.expanduser("~/.config/nyx-phone/door-s25.pub")          # base64 of the key's SubjectPublicKeyInfo
MESSAGE = "nyx-door/1\n{action}\n" + LOCK + "\n{nonce}"
START = re.compile(r"\A(?:\[phone:[^\]\n]*\]\s*)?\[\[door\b")
ASK = re.compile(r"\A\[\[door ask\]\]\Z")
DO = re.compile(r"\A\[\[door (lock|unlock) ([A-Za-z0-9_-]{20,64}) ([A-Za-z0-9+/=]{60,200})\]\]\Z")
_open, _mutex = {}, threading.Lock()                                  # the one open nonce -> when it was given


def _ha(path, body=None, wait=8.0):
    try:
        from agent.secret_scope import get_secret
    except ImportError:
        get_secret = os.environ.get
    url, token = (get_secret("HASS_URL") or "").rstrip("/"), get_secret("HASS_TOKEN") or ""
    r = urllib.request.Request(url + "/api/" + path, None if body is None else json.dumps(body).encode(),
                               {"Authorization": "Bearer " + token, "Content-Type": "application/json"})
    with urllib.request.urlopen(r, timeout=wait) as f:
        return json.load(f)


def _state(wait=8.0):
    return str(_ha("states/" + LOCK, wait=wait)["state"])


def signed(action, nonce, sig):
    from cryptography.exceptions import InvalidSignature
    from cryptography.hazmat.primitives import hashes, serialization
    from cryptography.hazmat.primitives.asymmetric import ec
    with open(PUB) as f:
        key = serialization.load_der_public_key(base64.b64decode(f.read().strip(), validate=True))
    if not isinstance(key, ec.EllipticCurvePublicKey):
        return False
    try:
        key.verify(base64.b64decode(sig, validate=True), MESSAGE.format(action=action, nonce=nonce).encode(), ec.ECDSA(hashes.SHA256()))
        return True
    except (InvalidSignature, ValueError):
        return False


def answer(text):
    """The reply to a door message, as a dict."""
    if ASK.match(text):
        state, nonce = _state(), secrets.token_urlsafe(24)
        with _mutex:
            _open.clear()
            _open[nonce] = time.monotonic()
        return {"door": state, "nonce": nonce}
    m = DO.match(text)
    if not m:
        return {"error": "not understood"}
    action, nonce, sig = m.groups()
    with _mutex:
        given = _open.pop(nonce, None)                                # used up, whatever happens next
    if given is None or time.monotonic() - given > TTL:
        return {"error": "too late"}
    if not signed(action, nonce, sig):
        log.warning("phone-door: refused a wrong signature")
        return {"error": "not signed"}
    want = action + "ed"
    log.info("phone-door: %s, signed on the phone", action)
    end, state = time.monotonic() + SETTLE, ""
    _ha("services/lock/" + action, {"entity_id": LOCK}, 12)
    while (left := end - time.monotonic()) > 0:
        state = _state(max(1.0, min(5.0, left)))
        if state in (want, "jammed"):
            break
        time.sleep(0.5)
    return {"door": state, "ok": state == want}


def _text(m):
    if isinstance(m, list):
        m = next((p.get("text") for p in m if isinstance(p, dict) and p.get("text")), "")
    return m if isinstance(m, str) else ""


def on_message(user_message="", **_):
    text = _text(user_message)
    if not START.match(text):
        return None
    try:
        out = answer(text.strip())
    except FileNotFoundError:
        out = {"error": "no key"}
    except Exception as e:                                            # a doubt is a refusal, and still never a model's business
        log.warning("phone-door: %s", type(e).__name__)
        out = {"error": "house"}
    return {"action": "block", "message": json.dumps(out)}


def register(ctx):
    ctx.register_hook("pre_llm_call", on_message)
