#!/usr/bin/env python3
"""
Renames the symbol version of an ONNX Runtime shared library (e.g. VERS_1.32.0 -> VERS_1.28.2), so binaries linked
against one release (sherpa-onnx 2.0.4 imports OrtGetApiBase@VERS_1.28.2) load a newer one. ONNX Runtime's C API is
versioned inside OrtGetApiBase()->GetApi(N): a newer runtime serves older API versions, so only the tag is in the way.

    tools/ort-retag.py IN.so OUT.so OLD_VERSION NEW_VERSION      (the two names must be the same length)

Writes a copy: the name in .dynstr and its ELF hash in .gnu.version_d are changed, nothing else.
"""
import struct
import sys


def elf_hash(name: bytes) -> int:
    h = 0
    for c in name:
        h = ((h << 4) + c) & 0xFFFFFFFF
        g = h & 0xF0000000
        if g:
            h ^= g >> 24
        h &= ~g & 0xFFFFFFFF
    return h


def main():
    inp, out, old, new = sys.argv[1], sys.argv[2], sys.argv[3].encode(), sys.argv[4].encode()
    assert len(old) == len(new), "the version names must be the same length"
    b = bytearray(open(inp, "rb").read())
    assert b[:4] == b"\x7fELF" and b[4] == 2 and b[5] == 1, "64-bit little-endian ELF only"
    shoff, = struct.unpack_from("<Q", b, 0x28)
    shentsize, shnum, shstrndx = struct.unpack_from("<HHH", b, 0x3A)
    secs = [struct.unpack_from("<IIQQQQIIQQ", b, shoff + i * shentsize) for i in range(shnum)]
    names_off = secs[shstrndx][4]
    name = lambda s: bytes(b[names_off + s[0]:b.index(b"\0", names_off + s[0])]).decode()
    by = {name(s): s for s in secs}

    dynstr = by[".dynstr"]
    lo, hi = dynstr[4], dynstr[4] + dynstr[5]
    at = b.find(b"\0" + old + b"\0", lo, hi)
    assert at >= 0, f"{old.decode()} isn't in .dynstr"
    assert b.find(b"\0" + old + b"\0", at + 1, hi) < 0, "more than one copy in .dynstr"
    b[at + 1:at + 1 + len(old)] = new

    vd = by[".gnu.version_d"]
    p, changed = vd[4], 0
    while True:
        version, flags, ndx, cnt, vhash, aux, nxt = struct.unpack_from("<HHHHIII", b, p)
        if vhash == elf_hash(old):
            struct.pack_into("<I", b, p + 8, elf_hash(new))
            changed += 1
        if not nxt:
            break
        p += nxt
    assert changed == 1, f"found {changed} version definitions for {old.decode()}"
    open(out, "wb").write(b)
    print(f"{out}: {old.decode()} -> {new.decode()}")


if __name__ == "__main__":
    main()
