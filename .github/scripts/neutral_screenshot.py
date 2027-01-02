"""Fail-closed RGB regression for actual signed-emulator dark app surfaces.

Reads Android screencap's 8-bit RGB/RGBA PNG without extra test dependencies.
Only broad fills are measured; small semantic status/brand colors, text,
system bars and user-selected progress previews are not globally forbidden.
"""
from collections import Counter
import struct
import zlib
import re
import subprocess
import json
import shlex
import time


DARK_ROLES = {16, 23, 28, 32, 37, 45, 54}
GROUP_ROLES = {28, 32, 37, 45}
# Android may composite a neutral system-navigation contrast scrim over the app.
SYSTEM_CHROME_ROLES = {0, 41}
def paeth(a, b, c):
    p = a + b - c
    da, db, dc = abs(p-a), abs(p-b), abs(p-c)
    return a if da <= db and da <= dc else b if db <= dc else c


def sample_png(data, region=None, horizontal_run=None):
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
    if region is not None:
        x1,y1,x2,y2=region
        x1=max(0,x1);y1=max(0,y1);x2=min(width,x2);y2=min(height,y2)
        assert x1<x2 and y1<y2, "No visible screenshot region"
        samples={"region":Counter()}
        step=1
    longest = 0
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
        if region is not None:
            if y1 <= y < y2:
                pixels=(tuple(row[x:x+3]) for x in range(x1*bpp,x2*bpp,bpp))
                if horizontal_run is None:
                    samples["region"].update(pixels)
                else:
                    run=0
                    for color in pixels:
                        run=run+1 if color==horizontal_run else 0
                        longest=max(longest,run)
            if y>=y2: break
            continue
        if y % step:
            continue
        pos = y/height
        band = ("header" if .035 <= pos < .12 else "body" if .12 <= pos < .85
                else "navigation" if .86 <= pos < .97 else None)
        if band:
            samples[band].update(tuple(row[x:x+3]) for x in range(0,stride,bpp*step))
    return longest if horizontal_run is not None else samples


def validate_palette_samples(samples, require_group=True, platform=None):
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
        # A system-control fill may occupy more than 5% of a band (selected
        # navigation pill or a filled button). Permit only the actual resolved
        # shared role RGB, never arbitrary chroma or a dominant tinted surface.
        allowed_controls = ({platform["primary"], platform["selected"]} if platform else set())
        large_chroma = [(rgb,n/total) for rgb,n in colors.items()
                        if max(rgb)-min(rgb)>16 and n/total>.05 and rgb not in allowed_controls]
        tinted_control_fraction = sum(n for rgb,n in colors.items()
            if rgb in allowed_controls and max(rgb)-min(rgb)>16)/total
        control_cap = {"header":.10, "body":.20, "navigation":.22}[band]
        if neutral < .58 or large_chroma or tinted_control_fraction > control_cap:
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


def parse_overlay_color(text):
    # Android 34 OverlayManagerShellCommand.runLookup prints a TypedValue
    # directly or "@<decimal-reference> -> <resolved-value>" for aliases.
    # Accept only that exact single-line form and an opaque resolved color.
    match = re.fullmatch(r"(?:@[0-9]{1,10} -> )?(?:#|0x)([0-9a-fA-F]{6}|[0-9a-fA-F]{8})", text.strip())
    if not match:
        raise AssertionError(f"System palette lookup did not return a resolved color: {text[:180]!r}")
    raw = match.group(1)
    if len(raw)==8:
        if raw[:2].lower()!="ff":
            raise AssertionError("System role color not opaque")
        raw = raw[2:]
    return tuple(int(raw[i:i+2],16) for i in (0,2,4))


def platform_roles(package):
    # Test-only, disposable emulator. Resolve the exact app's shared-library
    # aliases with Android's own current resource configuration. No wallpaper
    # or private user data; no production diagnostic code.
    aliases = {"primary":"n2k02_control_accent", "selected":"n2k02_selected_container",
               "on_selected":"n2k02_on_selected_container", "background":"n2k02_window_background",
               "surface":"n2k02_surface_container", "on_surface":"n2k02_on_surface",
               "on_surface_variant":"n2k02_on_surface_variant"}
    result={}
    for key,name in aliases.items():
        output=subprocess.run(["adb","shell","cmd","overlay","lookup", package,
            package+":color/"+name], capture_output=True,text=True, timeout=20,check=True)
        result[key]=parse_overlay_color(output.stdout)
    return result


def assert_system_selected(path, platform):
    # The chosen navigation control must actually use Android's resolved
    # shared selection role; a tiny isolated anti-aliased pixel is insufficient.
    samples=sample_png(path.read_bytes())
    nav=samples["navigation"]
    if nav[platform["selected"]] < max(4, int(sum(nav.values())*.003)):
        raise AssertionError(f"{path.name}: no visible expected system selection fill {platform['selected']}")
    print(f"Verified actual selected control {path.name}: {platform['selected']}",flush=True)


def assert_neutral_dark(path, require_group=True, platform=None, require_selected=False):
    stats=validate_palette_samples(sample_png(path.read_bytes()),require_group,platform)
    if require_selected:
        if platform is None: raise AssertionError("Selection check requires resolved system roles")
        assert_system_selected(path,platform)
    print(f"Verified neutral dark RGB {path.name}: {stats}",flush=True)
    return stats

def assert_region_color(path, region, expected, minimum_pixels=20, minimum_fraction=0):
    samples=sample_png(path.read_bytes(),region=region)["region"]
    hits=sum(samples[color] for color in set(expected))
    required=max(minimum_pixels, int(sum(samples.values())*minimum_fraction))
    if hits < required:
        raise AssertionError(f"{path.name}: actual overlay/widget region has {hits} expected-role pixels, require {required}")
    print(f"Verified actual role in {path.name}: {hits} pixels",flush=True)

def assert_actual_progress_role(path, expected):
    raw=path.read_bytes()
    width,height=struct.unpack(">II",raw[16:24])
    run=sample_png(raw,region=(0,0,width,max(1,height//12)),horizontal_run=expected)
    if run < int(width*.12):
        raise AssertionError(f"{path.name}: no actual horizontal system-color progress fill ({run}px)")
    print(f"Verified actual progress overlay role: {run}px",flush=True)

def two_system_palettes(package, capture):
    """Apply two synthetic AOSP Monet seeds on a disposable emulator only.
    The callback returns an actual owned app screenshot path after navigation.
    Restore the exact previous setting even on failure, never touch real devices.
    """
    def shell(*args):
        return subprocess.run(["adb","shell",*args],capture_output=True,text=True,
                              timeout=30,check=True).stdout.strip()
    if shell("getprop","ro.kernel.qemu")!="1":
        raise AssertionError("System palette fixture is emulator-only")
    key="theme_customization_overlay_packages"
    original=shell("settings","get","secure",key)
    before=None
    try:
        for index,seed in enumerate(("006E3C","B3261E"),start=1):
            body=json.dumps({"android.theme.customization.system_palette":seed,
                             "android.theme.customization.theme_style":"TONAL_SPOT"},
                            separators=(",",":"))
            shell("settings put secure "+key+" "+shlex.quote(body))
            # Theme overlay services are asynchronous. Require both exact
            # control roles to differ on the second seed; no fake success.
            latest=None
            for _ in range(22):
                time.sleep(2)
                roles=platform_roles(package)
                signature=(roles["primary"],roles["selected"])
                if before is not None and (signature[0]==before[0] or signature[1]==before[1]):
                    continue
                if latest==signature: break
                latest=signature
            else:
                raise AssertionError("System control roles did not settle/change")
            before=signature
            path=capture(index)
            assert_system_selected(path,roles)
        print("Verified two actual Android system control palettes",flush=True)
    finally:
        if original=="null":
            shell("settings","delete","secure",key)
        else:
            shell("settings put secure "+key+" "+shlex.quote(original))
        time.sleep(4)
