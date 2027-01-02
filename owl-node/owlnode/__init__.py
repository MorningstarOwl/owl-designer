"""owl-node: an AES67 audio + H.264/HEVC-over-SRT + JPEG XS (RFC 9134) video endpoint with an AMWA NMOS IS-04/IS-05 agent
(the design notes, steps N2, N3 and N4), and on the hub the DSP designer's controller and engine (D1)."""
VERSION = "0.15.0"


def build_id():
    """Eight characters that are the same on two machines exactly when they run the same code: a hash of this package and
    of the block types next to it. Two builds can carry one version (a fix tried in one room); this tells them apart."""
    global _build
    if _build is None:
        import hashlib, os
        here = os.path.dirname(os.path.abspath(__file__))
        h = hashlib.sha256()
        for top in (here, os.path.join(os.path.dirname(here), "dsp")):
            for d, dirs, files in os.walk(top):
                dirs[:] = sorted(x for x in dirs if x != "__pycache__")
                for name in sorted(files):
                    p = os.path.join(d, name)
                    with open(p, "rb") as f:
                        h.update(os.path.relpath(p, os.path.dirname(here)).encode() + b"\0" + hashlib.sha256(f.read()).digest())
        _build = h.hexdigest()[:8]
    return _build


_build = None
