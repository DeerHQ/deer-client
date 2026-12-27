"""Impacchetta dei PNG quadrati in un file .ico (le voci restano PNG).

Uso: python3 -I scripts/png-to-ico.py <uscita.ico> <png>...
"""
import struct
import sys


def size_of(data):
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise SystemExit("non è un PNG")
    width, height = struct.unpack(">II", data[16:24])
    return width, height


def main(out, files):
    images = [open(f, "rb").read() for f in files]
    header = struct.pack("<HHH", 0, 1, len(images))
    offset = 6 + 16 * len(images)
    entries = b""
    for data in images:
        w, h = size_of(data)
        entries += struct.pack("<BBBBHHII", w % 256, h % 256, 0, 0, 1, 32, len(data), offset)
        offset += len(data)
    with open(out, "wb") as f:
        f.write(header + entries + b"".join(images))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2:])
