"""Release emulator reliability evidence; measurements are observational, not battery estimates."""
import argparse
import json
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET
from neutral_screenshot import assert_neutral_dark, assert_system_selected, platform_roles, two_system_palettes


def adb(*args, binary=False):
    out = subprocess.check_output(["adb", *args], timeout=90)
    return out if binary else out.decode(errors="replace").strip()


def shell(command):
    return adb("shell", command)


def screenshot(out, name):
    out.mkdir(parents=True, exist_ok=True)
    (out / (name + ".png")).write_bytes(adb("exec-out", "screencap", "-p", binary=True))


def wait(probe, label, seconds=30):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if probe():
            return
        time.sleep(1)
    raise AssertionError(label)


def pss(pkg):
    info = shell("dumpsys meminfo " + pkg)
    match = re.search(r"TOTAL PSS:\s*(\d+)", info) or re.search(r"^\s*TOTAL\s+(\d+)", info, re.M)
    return int(match.group(1)) if match else None


def baseline(pkg, component, out, action=None):
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    samples = []
    for _ in range(3):
        shell("am force-stop " + pkg)
        assert not shell("pidof " + pkg + " || true"), "process still running before cold start"
        launch = shell("am start -W -n " + component + (" -a " + action if action else ""))
        assert "Status: ok" in launch, launch
        assert "LaunchState:" not in launch or "LaunchState: COLD" in launch, launch
        total = re.search(r"^TotalTime:\s*(\d+)", launch, re.M)
        assert total and int(total.group(1)) > 0, launch
        time.sleep(5)
        value = pss(pkg)
        assert value is not None and value > 0, "no valid PSS reading"
        samples.append({"startup_total_ms": int(total.group(1)), "pss_kib_at_5s": value})
    metadata = {k: shell("getprop " + k) for k in ("ro.build.fingerprint", "ro.build.version.sdk", "ro.product.cpu.abi")}
    (out / "startup-baseline.json").write_text(json.dumps({
        "package": pkg, "component": component, "device": metadata,
        "display": shell("wm size; wm density"), "font_scale": shell("settings get system font_scale"),
        "samples": samples, "scope": "cold launches of the installed release build; no performance threshold"
    }, indent=2) + "\n")


def active_package(text, field):
    """Use only the explicitly current/resumed component, never history or substring matches."""
    records = re.findall(r"^\s*" + re.escape(field) + r"\s*[:=]\s*(.+)$", text, re.M)
    packages = set()
    for record in records:
        match = re.search(r"(?:^|\s)([A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)*)/[^\s}]+", record)
        if match:
            packages.add(match.group(1))
    return (next(iter(packages)) if len(packages) == 1 else None), bool(records)


def focus():
    # 'dumpsys window windows' can omit the global current focus record on newer APIs.
    # Null or ambiguous current focus is transitional, never proof of successful Quit.
    package, found = active_package(shell("dumpsys window"), "mCurrentFocus")
    if found:
        return package
    return active_package(shell("dumpsys activity activities"), "topResumedActivity")[0]


def service(pkg, name):
    text = shell("dumpsys activity services " + pkg)
    return any("ServiceRecord{" in line and (pkg + "/." + name in line or pkg + "/" + pkg + "." + name in line)
               for line in text.splitlines())


def job(pkg, name):
    text = shell("dumpsys jobscheduler")
    return any(re.match(r"\s*JOB #", line) and pkg + "/" in line and name in line for line in text.splitlines())


def tap_target(pkg, label, scroll=False):
    deadline = time.monotonic() + 40
    while time.monotonic() < deadline:
        try:
            shell("rm -f /sdcard/reliability.xml; uiautomator dump /sdcard/reliability.xml")
            root = ET.fromstring(shell("cat /sdcard/reliability.xml"))
            hits = [n for n in root.iter("node") if n.get("package") == pkg
                    and any((value or "").split("\n", 1)[0] == label
                            for value in (n.get("text"), n.get("content-desc")))]
            if hits:
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", hits[-1].get("bounds")))
                assert x2 > x1 and y2 > y1, "empty control"
                return ((x1 + x2) // 2, (y1 + y2) // 2)
        except (subprocess.CalledProcessError, ET.ParseError):
            pass
        if scroll:
            width, height = map(int, re.findall(r"(\d+)x(\d+)", shell("wm size"))[-1])
            shell(f"input swipe {width // 2} {height * 3 // 4} {width // 2} {height // 3} 300")
        time.sleep(1)
    raise AssertionError("missing control " + label)


def ui_variant(pkg, out, labels):
    """Actual dark/large-font screenshot and accessible named control, then restore settings."""
    out = Path(out)
    old_scale = shell("settings get system font_scale")
    try:
        shell("cmd uimode night no")
        time.sleep(4)
        wait(lambda: focus() == pkg, "activity left foreground in light mode", 45)
        for label in labels:
            tap_target(pkg, label)
        screenshot(out, "light-home")
        assert_system_selected(out / "light-home.png", platform_roles(pkg))
        def palette_capture(index):
            shell(f"am start -W -n {pkg}/.SettingsActivity -a com.bcam.app.OPEN_HOME")
            wait(lambda: focus()==pkg, "palette recreation lost BCam", 30)
            tap_target(pkg,"Ready to record")
            name=f"system-palette-{index}"
            screenshot(out,name)
            return out/(name+".png")
        two_system_palettes(pkg,palette_capture)
        shell("cmd uimode night yes")
        shell("settings put system font_scale 1.3")
        time.sleep(5)
        wait(lambda: focus() == pkg, "activity left foreground after configuration change", 45)
        for label in labels:
            tap_target(pkg, label)  # Find, do not activate.
        screenshot(out, "dark-large-font")
        assert_neutral_dark(out / "dark-large-font.png", platform=platform_roles(pkg), require_selected=True)
    finally:
        shell("settings " + ("delete system font_scale" if old_scale == "null" else "put system font_scale " + old_scale))
        shell("cmd uimode night no")
        time.sleep(4)
        wait(lambda: focus() == pkg, "activity did not return after restoring settings", 45)


def settings_tour(pkg, out):
    """Use named controls on the real release, retaining both system theme variants."""
    out = Path(out)
    old_scale = shell("settings get system font_scale")
    def tap(label, scroll=False):
        x, y = tap_target(pkg, label, scroll=scroll)
        shell(f"input tap {x} {y}")
        time.sleep(1.5)
    def tour(prefix):
        tap("Settings")
        tap_target(pkg, "General")
        tap_target(pkg, "Recording")
        screenshot(out, prefix + "-settings")
        tap("Recording")
        tap_target(pkg, "Resolution", scroll=True)
        screenshot(out, prefix + "-recording")
        # Verify the real Back route and the other settings group.
        shell("input keyevent BACK")
        time.sleep(1.5)
        tap("Audio & files", scroll=True)
        tap_target(pkg, "Sound")
        screenshot(out, prefix + "-audio-files")
        tap("Sound")
        tap_target(pkg, "On")
        tap_target(pkg, "Off")
        shell("input keyevent BACK")  # dismiss the unchanged choice
        time.sleep(1)
        tap_target(pkg, "New file every", scroll=True)
        shell("input keyevent BACK")
        time.sleep(1.5)
        tap("About & updates", scroll=True)
        tap_target(pkg, "Experimental updates", scroll=True)
        screenshot(out, prefix + "-updates")
        roles = platform_roles(pkg)
        if prefix.startswith("dark"):
            for page in ("settings", "recording", "audio-files"):
                assert_neutral_dark(out / (prefix + "-" + page + ".png"), platform=roles,
                                    require_selected=True)
            assert_neutral_dark(out / (prefix + "-updates.png"), require_group=False, platform=roles)
        else:
            assert_system_selected(out / (prefix + "-settings.png"), roles)
        tap("Home")
        tap_target(pkg, "Ready to record")

    try:
        shell("cmd uimode night no")
        time.sleep(4)
        tour("light")
        shell("cmd uimode night yes")
        shell("settings put system font_scale 1.3")
        time.sleep(5)
        tour("dark-large")
    finally:
        shell("settings " + ("delete system font_scale" if old_scale == "null" else "put system font_scale " + old_scale))
        shell("cmd uimode night no")
        time.sleep(4)

def quit_app(pkg, out, services=(), jobs=(), point=None, wake_check=False):
    """Tap the actual Quit affordance. Never force-stop to fake successful cleanup."""
    out = Path(out)
    wait(lambda: focus() == pkg, "app not in foreground before Quit", 30)
    for name in services:
        assert service(pkg, name), "missing service before Quit: " + name
    x, y = point or tap_target(pkg, "Quit")
    screenshot(out, "before-quit")
    before = pss(pkg)
    shell(f"input tap {x} {y}")
    def stopped():
        current = focus()
        return bool(current) and current != pkg and not any(
            service(pkg, name) for name in services) and not any(job(pkg, name) for name in jobs)
    try:
        wait(stopped, "Quit did not leave app and stop owned resources", 45)
    except AssertionError:
        screenshot(out, "quit-failure")
        print("Quit failure: focused package =", focus(), "running services =",
              [name for name in services if service(pkg, name)], flush=True)
        raise
    if wake_check:
        assert "KEEP_SCREEN_ON" not in shell("dumpsys window windows"), "test left screen-on flag"
    for _ in range(10):
        assert stopped(), "app resources restarted after Quit"
        time.sleep(1)
    crash = adb("logcat", "-b", "crash", "-d")
    assert "Process: " + pkg not in crash, "crash during scenario"
    screenshot(out, "after-quit")
    (out / "quit-baseline.json").write_text(json.dumps({
        "package": pkg, "pre_quit_pss_kib": before, "post_quit_pss_kib": pss(pkg),
        "process_cached": bool(shell("pidof " + pkg + " || true")),
        "stopped_services": list(services), "absent_jobs": list(jobs), "observed_no_restart_seconds": 10
    }, indent=2) + "\n")
    print("PASS: actual Quit and ten-second cleanup observation", flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=("baseline", "quit", "ui", "settings"))
    parser.add_argument("package")
    parser.add_argument("output", type=Path)
    parser.add_argument("--component")
    parser.add_argument("--action")
    parser.add_argument("--service", action="append", default=[])
    parser.add_argument("--job", action="append", default=[])
    parser.add_argument("--label", action="append", default=[])
    args = parser.parse_args()
    if args.mode == "baseline":
        baseline(args.package, args.component, args.output, args.action)
    elif args.mode == "ui":
        ui_variant(args.package, args.output, args.label or ["Quit"])
    elif args.mode == "settings":
        settings_tour(args.package, args.output)
    else:
        quit_app(args.package, args.output, args.service, args.job)
