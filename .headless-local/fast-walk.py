#!/usr/bin/env python3
"""Writes a sped-up copy of an emulator camera macro: fast-walk.py IN OUT FACTOR

The macro (emulator/resources/macros/Walk_to_image_room) is a recording of the virtual camera being walked to the
room with the poster: a stream of [4-byte length][protobuf] records, each a delay in ns (field 1) and a physical-model
event (field 50: type, then floats). The walk is steered by velocity (type 8) and rotation (type 1) events, so
dividing every delay by FACTOR and multiplying every velocity by FACTOR follows the same path in 1/FACTOR the time.
"""
import struct, sys

VELOCITY = 8


def varint(b, i):
    r = s = 0
    while True:
        c = b[i]; i += 1; r |= (c & 0x7f) << s; s += 7
        if not c & 0x80:
            return r, i


def enc(v):
    out = bytearray()
    while True:
        c = v & 0x7f; v >>= 7
        out.append(c | (0x80 if v else 0))
        if not v:
            return bytes(out)


def fields(b):
    i = 0
    while i < len(b):
        k, i = varint(b, i)
        if k & 7 == 0:
            v, i = varint(b, i)
        elif k & 7 == 2:
            n, i = varint(b, i); v = b[i:i + n]; i += n
        else:
            sys.exit('unexpected wire type in macro')
        yield k >> 3, k & 7, v


def build(fs):
    return b''.join(enc(f << 3 | w) + (enc(v) if w == 0 else enc(len(v)) + v) for f, w, v in fs)


src, dst, k = sys.argv[1], sys.argv[2], float(sys.argv[3])
d = open(src, 'rb').read()
out = bytearray()
i = n = 0
while i < len(d):
    size = struct.unpack('>I', d[i:i + 4])[0]; rec = d[i + 4:i + 4 + size]; i += 4 + size
    if n:  # the first record is the header
        fs = list(fields(rec))
        ev = dict((f, v) for f, w, v in fs).get(50)
        kind = dict((f, v) for f, w, v in fields(ev))[1] if ev else None
        new = []
        for f, w, v in fs:
            if f == 1:
                v = int(v / k)
            elif f == 50 and kind == VELOCITY:
                inner = []
                for f2, w2, v2 in fields(v):
                    if f2 == 3:  # the value: one packed list of floats
                        (f3, w3, floats), = fields(v2)
                        scaled = struct.pack('<%df' % (len(floats) // 4), *(x * k for x in struct.unpack('<%df' % (len(floats) // 4), floats)))
                        v2 = build([(f3, w3, scaled)])
                    inner.append((f2, w2, v2))
                v = build(inner)
            new.append((f, w, v))
        rec = build(new)
    out += struct.pack('>I', len(rec)) + rec
    n += 1
open(dst, 'wb').write(out)
