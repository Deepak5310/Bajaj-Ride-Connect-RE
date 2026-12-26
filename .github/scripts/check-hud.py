"""Exercise both APKs on the disposable Android 11 emulator."""
import os
import re
import subprocess
import time
from pathlib import Path

APP = "com.bajaj.rideconnect.re"
FRAME = re.compile(r"mFrame=\[(\d+),(\d+)\]\[(\d+),(\d+)\]")


def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, timeout=30).strip()


def tap(point):
    x, y = point
    adb("shell", "input", "tap", str(x), str(y))


def wait_for(description, sample, timeout=25):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        result = sample()
        if result:
            return result
        time.sleep(0.25)
    raise TimeoutError(f"Timed out waiting for {description}")


def hud_point(shape, x=0.5, y=0.5):
    windows = adb("shell", "dumpsys", "window", "windows")
    for window in windows.split("Window #"):
        if APP + "}" not in window.partition("\n")[0] or "isVisible=true" not in window:
            continue
        bounds = FRAME.search(window)
        if bounds:
            left, top, right, bottom = map(int, bounds.groups())
            width, height = right - left, bottom - top
            if min(width, height) > 0 and (height > width) == (shape == "dock"):
                return left + int(width * x), top + int(height * y)
    return None


def check_hud(apk):
    adb("install", "-g", apk)
    adb("shell", "appops", "set", APP, "SYSTEM_ALERT_WINDOW", "allow")
    adb("shell", "am", "start", "-W", "-n", f"{APP}/.MainActivity")
    adb("shell", "input", "keyevent", "KEYCODE_HOME")
    wait_for("startup", lambda: hud_point("dock"))
    pid = adb("shell", "pidof", APP)

    # Only tap after two consecutive samples agree on the visible capsule's center.
    previous = None

    def stable_capsule():
        nonlocal previous
        current = hud_point("capsule")
        stable = current == previous
        previous = current
        return current if stable else None

    capsule = wait_for("auto-collapse", stable_capsule)
    # Time the second collapse to exclude cold start and first composition.
    started = time.monotonic()
    tap(capsule)
    wait_for("tap to reopen the dock", lambda: hud_point("dock"), timeout=5)
    wait_for("second collapse", lambda: hud_point("capsule"), timeout=16)
    elapsed = time.monotonic() - started
    if not 11.5 <= elapsed <= 15:
        raise AssertionError(f"Expected a 12s collapse, observed {elapsed:.2f}s")
    if adb("shell", "pidof", APP) != pid:
        raise AssertionError("HUD process restarted")

    # Tap power at the bottom right, then the center of the confirmation bar.
    tap(wait_for("stable capsule", stable_capsule, timeout=5))
    tap(wait_for("exit button", lambda: hud_point("dock", 0.82, 0.90), timeout=5))
    tap(wait_for("exit confirmation", lambda: hud_point("dock", 0.5, 0.90), timeout=2))
    wait_for("service shutdown", lambda: "FloatingHudService" not in adb("shell", "dumpsys", "activity", "services", APP), timeout=5)
    wait_for("overlay removal", lambda: not hud_point("dock") and not hud_point("capsule"), timeout=5)
    if APP in adb("logcat", "-b", "crash", "-d"):
        raise AssertionError("App crashed during the HUD check")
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

    stage = "emulator setup"
    try:
        adb("shell", "svc", "power", "stayon", "true")
        adb("shell", "settings", "put", "system", "screen_off_timeout", "600000")
        adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
        adb("shell", "wm", "dismiss-keyguard")
        adb("shell", "wm", "set-fix-to-user-rotation", "enabled")
        adb("shell", "wm", "set-user-rotation", "lock", "1")
        wait_for("landscape", lambda: "-land-" in adb("shell", "am", "get-config"), timeout=15)

        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
            print("### HUD checks on Android 11\n", file=summary)
            for stage, apk in (
                ("Debug", "app/build/outputs/apk/debug/app-debug.apk"),
                ("Optimized release", Path(os.environ["RUNNER_TEMP"]) / "release-test.apk"),
            ):
                elapsed = check_hud(apk)
                print(f"- {stage} passed. Auto-collapse after {elapsed:.2f}s.", file=summary)
                adb("uninstall", APP)
    except Exception as error:
        print(f"::error::{stage}: {error}")
        collect_failure()
        raise


if __name__ == "__main__":
    main()
