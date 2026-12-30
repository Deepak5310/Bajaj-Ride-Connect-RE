"""Exercise both APKs on the disposable Android 11 emulator."""
import os
import re
import subprocess
import time
from pathlib import Path

NAMESPACE = "com.bajaj.rideconnect.re"
FRAME = re.compile(r"mFrame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]")


def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, timeout=30).strip()


def wait_for(description, sample, timeout=25):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        result = sample()
        if result:
            return result
        time.sleep(0.25)
    raise TimeoutError(f"Timed out waiting for {description}")


def hud_target(app, *, expanded):
    windows = adb("shell", "dumpsys", "window", "windows")
    tab = None
    for window in windows.split("Window #"):
        if app + "}" not in window.partition("\n")[0] or "isVisible=true" not in window:
            continue
        bounds = FRAME.search(window)
        if not bounds:
            continue
        left, top, right, bottom = map(int, bounds.groups())
        width, height = right - left, bottom - top
        if min(width, height) <= 0:
            continue
        x = (left + right) // 2
        # The expanded dock can cover a separate, still-visible strip window.
        if "xfill)" in window:
            return (x, (top + bottom) // 2) if expanded else None
        # Tap the upper strip, clear of the camera gap in the middle.
        y = min(width, height // 4) if height > width else height // 2
        tab = x, top + y
    return None if expanded else tab


def check_hud(app):
    adb("shell", "appops", "set", app, "SYSTEM_ALERT_WINDOW", "allow")
    adb("shell", "am", "start", "-W", "-n", f"{app}/{NAMESPACE}.MainActivity")
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    wait_for("startup", lambda: hud_target(app, expanded=True))
    pid = adb("shell", "pidof", app)

    # Wait for the capsule or edge section to settle before tapping.
    previous = None

    def stable_tab():
        nonlocal previous
        current = hud_target(app, expanded=False)
        stable = current == previous
        previous = current
        return current if stable else None

    x, y = wait_for("auto-collapse", stable_tab)
    # Time the second collapse to exclude cold start and first composition.
    started = time.monotonic()
    adb("shell", "input", "tap", str(x), str(y))
    wait_for("tap to reopen the dock", lambda: hud_target(app, expanded=True), timeout=5)
    wait_for("second collapse", lambda: hud_target(app, expanded=False), timeout=16)
    elapsed = time.monotonic() - started
    if not 11.5 <= elapsed <= 15:
        raise AssertionError(f"Expected a 12s collapse, observed {elapsed:.2f}s")
    if adb("shell", "pidof", app) != pid:
        raise AssertionError("HUD process restarted")
    return elapsed


def collect_failure():
    folder = Path("hud-failure")
    folder.mkdir(exist_ok=True)
    for name, command in {
        "screen.png": ["exec-out", "screencap", "-p"],
        "logcat.txt": ["logcat", "-d", "-t", "1000"],
        "windows.txt": ["shell", "dumpsys", "window", "windows"],
    }.items():
        try:
            (folder / name).write_bytes(subprocess.check_output(["adb", *command], timeout=8))
        except subprocess.SubprocessError as error:
            print(f"::warning::Could not capture {name}: {error}")


def main():
    if not adb("get-serialno").startswith("emulator-"):
        raise RuntimeError("HUD checks require an emulator")

    started = time.monotonic()
    stage = "emulator setup"
    try:
        adb("shell", "svc", "power", "stayon", "true")
        adb("shell", "settings", "put", "system", "screen_off_timeout", "600000")
        adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        adb("shell", "wm", "dismiss-keyguard")
        for scale in ("window_animation_scale", "transition_animation_scale", "animator_duration_scale"):
            adb("shell", "settings", "put", "global", scale, "0")
        adb("shell", "wm", "set-fix-to-user-rotation", "enabled")
        adb("shell", "wm", "set-user-rotation", "lock", "1")
        wait_for("landscape", lambda: "-land-" in adb("shell", "am", "get-config"), timeout=15)

        stage = "side-by-side install"
        adb("install", "-g", Path(os.environ["RUNNER_TEMP"]) / "release-test.apk")
        adb("install", "-g", "app/build/outputs/apk/debug/app-debug.apk")
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
            print("### HUD checks on Android 11\n", file=summary)
            for stage, app in (("Debug", NAMESPACE + ".debug"), ("Optimized release", NAMESPACE)):
                print(f"Checking {stage} HUD", flush=True)
                elapsed = check_hud(app)
                adb("uninstall", app)
                result = f"- {stage} passed. Auto-collapse after {elapsed:.2f}s."
                print(result, flush=True)
                print(result, file=summary)
            print(f"\nHUD checks took {time.monotonic() - started:.1f}s.", file=summary)
    except Exception as error:
        print(f"::error::{stage}: {error}")
        collect_failure()
        raise


if __name__ == "__main__":
    main()
