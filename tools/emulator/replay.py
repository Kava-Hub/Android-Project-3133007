#!/usr/bin/env python3
"""Replay a timed GPS and motion fixture on a running Android emulator."""
import argparse
import math
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from datetime import datetime

HERE = Path(__file__).resolve().parent
# Each gait has its own cadence and acceleration amplitude. Strength includes rest periods.
MOTION = {"walk": (1.7, 2.8), "run": (2.5, 4.2), "cycle": (1.2, 0.9), "strength": (0.65, 4.0)}


def adb_path():
    # Android Studio may have configured the SDK without adding adb to the shell's PATH.
    candidates = [shutil.which("adb")]
    sdk_roots = [os.getenv("ANDROID_HOME"), os.getenv("ANDROID_SDK_ROOT")]
    props = HERE.parents[1] / "local.properties"
    if props.exists():
        sdk_roots.extend(line[8:] for line in props.read_text().splitlines() if line.startswith("sdk.dir="))
    for root in filter(None, sdk_roots):
        candidates.append(str(Path(root) / "platform-tools" / "adb"))
    for path in filter(None, candidates):
        if Path(path).is_file():
            return path
    raise ValueError("Set ANDROID_HOME to your Android SDK or add adb to PATH.")


def route(activity):
    # The same timestamped GPX file drives console replay and Android Studio's route importer.
    points = []
    for point in ET.parse(HERE / f"{activity}.gpx").findall(".//{*}trkpt"):
        stamp = datetime.fromisoformat(point.findtext("{*}time").replace("Z", "+00:00")).timestamp()
        points.append((stamp, float(point.attrib["lon"]), float(point.attrib["lat"]), float(point.findtext("{*}ele"))))
    start = points[0][0]
    return [(stamp - start, lon, lat, alt) for stamp, lon, lat, alt in points]


def replay(activity, serial, place=False, laps=1):
    adb = adb_path()
    devices = subprocess.check_output([adb, "devices"], text=True)
    ready = re.findall(r"^(emulator-\d+)\s+device$", devices, re.MULTILINE)
    if serial is None and len(ready) == 1:
        serial = ready[0]
    if serial not in ready:
        raise ValueError("Start an Android emulator. With multiple emulators, choose one with --serial emulator-PORT.")

    def console(*args):
        # Some emulator releases return process status zero even for a console error.
        result = subprocess.run([adb, "-s", serial, "emu", *args], capture_output=True, text=True, timeout=5)
        if result.returncode or "OK" not in result.stdout.splitlines():
            raise RuntimeError((result.stderr + result.stdout).strip() or "Emulator command failed")
        return result.stdout

    points = route(activity)
    if place:
        # Set the starting fix before the app opens GPS, avoiding a jump from its previous city.
        _, lon, lat, alt = points[0]
        console("geo", "fix", str(lon), str(lat), str(alt), "10")
        print(f"Placed {serial} at the {activity} start.")
        return
    # Alternate the direction on each lap so GPS never jumps back to the start.
    original_route = points
    duration = points[-1][0]
    points = list(original_route)
    for lap in range(1, laps):
        if lap % 2:
            points.extend((lap * duration + duration - t, lon, lat, alt)
                          for t, lon, lat, alt in reversed(original_route[:-1]))
        else:
            points.extend((lap * duration + t, lon, lat, alt) for t, lon, lat, alt in original_route[1:])
    cadence, amplitude = MOTION[activity]
    supported = console("sensor", "status").splitlines()
    original = {}
    for name in ("acceleration", "gyroscope", "pressure"):
        if f"{name}: enabled." in supported:
            reply = console("sensor", "get", name)
            original[name] = reply.split(" = ", 1)[1].splitlines()[0]
    if "acceleration" not in original:
        print("This emulator has no enabled accelerometer. Steps will be unavailable.", flush=True)
    print(f"Replaying {activity} on {serial} for {points[-1][0]:.0f} s. Keep the workout visible.", flush=True)

    start = time.monotonic()
    last_fix = -1
    try:
        while True:
            elapsed = min(time.monotonic() - start, points[-1][0])
            # Interpolate positions at one-second intervals to preserve route speed around turns.
            sec = int(elapsed)
            if sec != last_fix:
                end = next((i for i in range(1, len(points)) if points[i][0] >= sec), len(points) - 1)
                a, b = points[end - 1:end + 1]
                fraction = (sec - a[0]) / (b[0] - a[0])
                lon, lat, alt = [a[i] + fraction * (b[i] - a[i]) for i in (1, 2, 3)]
                console("geo", "fix", f"{lon:.7f}", f"{lat:.7f}", f"{alt:.2f}", "10")
                if "pressure" in original:
                    # Give the walk a short uphill section using the same elevation as its GPS trace.
                    pressure = 1013.25 * (1 - alt / 44330) ** 5.255
                    console("sensor", "set", "pressure", f"{pressure:.4f}")
                last_fix = sec
            if elapsed == points[-1][0]:
                break

            # Use gravity as a baseline and alternate peaks and troughs. Rest between lifting sets.
            resting = elapsed < 1 or (activity == "strength" and elapsed % 15 >= 10)
            wave = 0 if resting else math.sin(2 * math.pi * cadence * elapsed)
            if "acceleration" in original:
                console("sensor", "set", "acceleration", f"0:{9.81 + amplitude * wave:.3f}:0")
            if "gyroscope" in original:
                console("sensor", "set", "gyroscope", f"{0.9 * wave:.3f}:0:0")
            time.sleep(0.045)
    finally:
        # Restore sensor controls even when playback is interrupted with Ctrl-C.
        for name, value in original.items():
            console("sensor", "set", name, value)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("activity", choices=MOTION)
    parser.add_argument("--serial", help="emulator serial from adb devices")
    parser.add_argument("--place", action="store_true", help="set the starting location and exit")
    parser.add_argument("--laps", type=int, default=1, help="number of one-minute laps")
    args = parser.parse_args()
    if args.laps < 1:
        parser.error("--laps must be positive")
    try:
        replay(args.activity, args.serial, args.place, args.laps)
    except (OSError, ValueError, RuntimeError, subprocess.SubprocessError) as error:
        sys.exit(str(error))
