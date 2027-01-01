"""Fail-closed RGB regression for actual signed-emulator dark app surfaces.

Reads Android screencap's 8-bit RGB/RGBA PNG without extra test dependencies.
Only broad fills are measured; small semantic status/brand colors, text,
system bars and user-selected progress previews are not globally forbidden.
"""
from collections import Counter
import struct
import zlib


DARK_ROLES = {16, 23, 28, 32, 37, 45, 54}
GROUP_ROLES = {28, 32, 37, 45}
# Android may composite a neutral system-navigation contrast scrim over the app.
SYSTEM_CHROME_ROLES = {0, 41}
def paeth(a, b, c):
    p = a + b - c
    da, db, dc = abs(p-a), abs(p-b), abs(p-c)
    return a if da <= db and da <= dc else b if db <= dc else c


def sample_png(data):
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise AssertionError("Expected Android PNG screenshot")
    i = 8
    payload = []
    width = height = bpp = 0
    while i + 12 <= len(data):
        length, kind = struct.unpack_from(">I4s", data, i)
        start, end = i + 8, i + 8 + length
        if end + 4 > len(data):
            raise AssertionError("Truncated PNG chunk")
        body = data[start:end]
        i = end + 4
        if kind == b"IHDR":
            width, height, depth, color, compression, filt, interlace = struct.unpack(">IIBBBBB", body)
            if (depth, compression, filt, interlace) != (8, 0, 0, 0) or color not in (2, 6):
                raise AssertionError("Unsupported Android PNG format")
            if not (0 < width <= 5000 and 0 < height <= 5000 and width*height <= 12_000_000):
                raise AssertionError("Oversize or invalid screenshot")
            bpp = 3 if color == 2 else 4
        elif kind == b"IDAT":
            payload.append(body)
        elif kind == b"IEND":
            break
    if not payload or not bpp:
        raise AssertionError("PNG lacks pixels")
    raw = zlib.decompress(b"".join(payload))
    stride = width * bpp
    if len(raw) != height*(stride+1):
        raise AssertionError("PNG has invalid row size")
    samples = {name: Counter() for name in ("header", "body", "navigation")}
    previous = bytes(stride)
    step = max(1, min(width, height)//180)
    for y in range(height):
        offset = y*(stride+1)
        filter_type = raw[offset]
        row = bytearray(raw[offset+1:offset+1+stride])
        if filter_type == 1:
            for x in range(bpp, stride):
                row[x] = (row[x]+row[x-bpp]) & 255
        elif filter_type == 2:
            row = bytearray((a+b)&255 for a,b in zip(row,previous))
        elif filter_type in (3,4):
            for x in range(stride):
                a = row[x-bpp] if x >= bpp else 0
                b = previous[x]
                c = previous[x-bpp] if x >= bpp else 0
                prediction = (a+b)//2 if filter_type == 3 else paeth(a,b,c)
                row[x] = (row[x]+prediction)&255
        elif filter_type != 0:
            raise AssertionError("Unknown PNG filter")
        previous = row
        if y % step:
            continue
        pos = y/height
        band = ("header" if .035 <= pos < .12 else "body" if .12 <= pos < .85
                else "navigation" if .86 <= pos < .97 else None)
        if band:
            samples[band].update(tuple(row[x:x+3]) for x in range(0,stride,bpp*step))
    return samples


def validate_palette_samples(samples, require_group=True):
    """Broad chrome must be neutral, and actual body has the shared root/card roles."""
    def role(rgb, roles):
        return rgb[0] == rgb[1] == rgb[2] and rgb[0] in roles
    stats = {}
    for band, colors in samples.items():
        total = sum(colors.values())
        if not total:
            raise AssertionError(f"No RGB sample in {band}")
        dominant, count = colors.most_common(1)[0]
        # System-generated black or gray contrast scrims are legal at the edges only.
        roles = DARK_ROLES | SYSTEM_CHROME_ROLES if band != "body" else DARK_ROLES
        if not role(dominant, roles):
            raise AssertionError(f"{band}: non-neutral dominant fill {dominant} ({count/total:.1%})")
        neutral = sum(n for rgb,n in colors.items() if role(rgb,roles))/total
        # Count broad saturated fills, not anti-aliased icons or muted semantic badges.
        large_chroma = [(rgb,n/total) for rgb,n in colors.items()
                        if max(rgb)-min(rgb)>16 and n/total>.05]
        if neutral < .58 or large_chroma:
            raise AssertionError(f"{band}: insufficient neutral surface coverage {neutral:.1%}; broad tint {large_chroma}")
        stats[band] = {"dominant": dominant, "neutral_fraction": round(neutral,4)}
    body = samples["body"]
    total = sum(body.values())
    root = body[(16,16,16)]/total
    groups = sum(body[(v,v,v)] for v in GROUP_ROLES)/total
    if root < .025:
        raise AssertionError(f"Expected shared #101010 root, got {root:.1%} of body")
    if require_group and groups < .05:
        raise AssertionError(f"Expected visible neutral grouped surfaces, got {groups:.1%} of body")
    stats.update(root_fraction=round(root,4),group_fraction=round(groups,4))
    return stats


def assert_neutral_dark(path, require_group=True):
    stats=validate_palette_samples(sample_png(path.read_bytes()),require_group)
    print(f"Verified neutral dark RGB {path.name}: {stats}",flush=True)
    return stats
