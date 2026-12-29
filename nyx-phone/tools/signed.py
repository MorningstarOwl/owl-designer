#!/usr/bin/env python3
"""One request to the merged app's kiosk, signed (nyx-personal/app/src/house/owl/nyx/brain/Signed.java).

    signed.py BASE METHOD PATH [the few curl options tools/nyx uses]

The key is read from $NYX_KEY_FILE and never leaves this computer: what goes out is an HMAC over the method, the
address, the time, a word used once and the SHA-256 of the body.
"""
import base64
import hashlib
import hmac
import http.client
import os
import secrets
import sys
import time
import urllib.parse


def main():
    base, method, target = sys.argv[1:4]
    args, heads, fields, body, out, get, wait = sys.argv[4:], {}, [], b"", None, False, 120
    while args:
        a = args.pop(0)
        if a == "-H":
            k, v = args.pop(0).split(":", 1)
            heads[k.strip()] = v.strip()
        elif a == "-G":
            get = True
        elif a == "--data-urlencode":
            k, v = args.pop(0).split("=", 1)
            fields.append((k, v))
        elif a in ("--data-binary", "-T"):
            v = args.pop(0)
            file = v if a == "-T" else v[1:] if v.startswith("@") else None
            body = open(file, "rb") if file else v.encode()
        elif a == "-m":
            wait = int(args.pop(0))
        elif a == "-o":
            out = args.pop(0)
        else:
            sys.exit(f"signed.py doesn't know {a}")
    if fields:
        if not get:
            sys.exit("signed.py puts fields in the address only (-G)")
        target += ("&" if "?" in target else "?") + urllib.parse.urlencode(fields, quote_via=urllib.parse.quote)
    sha, size = hashlib.sha256(), 0
    if isinstance(body, bytes):
        sha.update(body)
        size = len(body)
    else:
        while piece := body.read(1 << 20):
            sha.update(piece)
            size += len(piece)
        body.seek(0)
    with open(os.environ["NYX_KEY_FILE"]) as f:
        text = f.read().strip()
    key = base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))
    now, once = str(int(time.time())), secrets.token_hex(16)
    words = "\n".join([method, target, now, once, sha.hexdigest()])
    heads["Authorization"] = "Nyx " + ".".join([now, once, sha.hexdigest(), hmac.new(key, words.encode(), "sha256").hexdigest()])
    heads["Content-Length"] = str(size)
    c = http.client.HTTPConnection(urllib.parse.urlsplit(base).netloc, timeout=wait)
    try:
        c.request(method, target, body, heads)
        r = c.getresponse()
        with (open(out, "wb") if out else open(1, "wb", closefd=False)) as to:
            while piece := r.read(1 << 16):
                to.write(piece)
    except OSError as e:
        sys.exit(f"can't reach her: {e}")
    if r.status >= 400:
        sys.exit(f"\nanswered {r.status}" + (" (the key, or the clocks are more than two minutes apart)" if r.status == 401 else ""))


if __name__ == "__main__":
    main()
