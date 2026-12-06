"""Czytnik tabel z plików EDIABAS (.prg / .grp), format jak w EdiabasLib (XOR 0xF7)."""
import struct, sys


def _x(b):
    return bytes(c ^ 0xF7 for c in b)


def tables(path):
    d = open(path, "rb").read()
    toff = struct.unpack_from("<i", d, 0x84)[0]
    if toff <= 0:
        return {}
    cnt = struct.unpack("<i", _x(d[toff:toff + 4]))[0]
    out = {}
    p = toff + 4
    for _ in range(cnt):
        h = _x(d[p:p + 0x50])
        p += 0x50
        name = h[:0x40].split(b"\0")[0].decode("latin-1")
        off, _, cols, rows = struct.unpack_from("<iiii", h, 0x40)
        q = off
        cells = []
        for _ in range((rows + 1) * cols):
            e = q
            while d[e] ^ 0xF7:
                e += 1
            cells.append(_x(d[q:e]).decode("latin-1"))
            q = e + 1
        out[name] = [cells[i * cols:(i + 1) * cols] for i in range(rows + 1)]
    return out


def info(path):
    """Nagłówek: nazwa wariantu / opis z tabeli INFO jeśli jest, plus lista jobów."""
    d = open(path, "rb").read()
    joff = struct.unpack_from("<i", d, 0x88)[0]
    jobs = []
    if joff > 0:
        cnt = struct.unpack("<i", _x(d[joff:joff + 4]))[0]
        p = joff + 4
        for _ in range(cnt):
            h = _x(d[p:p + 0x44])
            p += 0x44
            jobs.append(h[4:].split(b"\0")[0].decode("latin-1"))
    return jobs


if __name__ == "__main__":
    t = tables(sys.argv[1])
    want = sys.argv[2:] or None
    for k, v in t.items():
        if want and k not in want:
            print(k, len(v) - 1)
            continue
        print("==", k, len(v) - 1)
        for r in v[:400]:
            print(" | ".join(r))
