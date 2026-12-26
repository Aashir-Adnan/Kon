#!/usr/bin/env python3
"""Instrumented input check: taps and swipes reach the content of every home page.

Runs the debug DemoActivity on a device or emulator (debug APK installed), then for each page in swipe order:
  1. the page (its id is a resource-id, see DemoActivity) is on screen,
  2. a tap on a known control reaches it (DemoActivity logs `KonProbe: hit <page>`),
  3. a swipe that starts in the middle of the page, over its focal stage, moves on to the next page.
Guards the 0.5.0 regression where the Claude stage kept every horizontal drag, so the pager could not leave it.

Usage: python3 android/tools/input_check.py [-s emulator-5554]    exit code 0 = every page passed
"""
import re, subprocess, sys, time, xml.etree.ElementTree as ET

SERIAL = sys.argv[sys.argv.index("-s") + 1] if "-s" in sys.argv else None
PAGES = ["club", "living", "clock", "claude", "launch", "league", "garage"]
# page -> (attribute, value) of a control whose action logs a hit; pages without a logged action only check swipes
TAPS = {"club": ("text", "Airhorn"), "living": ("content-desc", "Pause"), "launch": ("content-desc", "Discord"),
        "league": ("text", "Accept"), "garage": ("content-desc", "Guide")}


def adb(*a, check=True):
    return subprocess.run(["adb", *(["-s", SERIAL] if SERIAL else []), *a], capture_output=True, text=True, check=check).stdout


def dump():
    for _ in range(5):
        out = adb("exec-out", "uiautomator", "dump", "/dev/tty", check=False)
        if "<hierarchy" in out:
            return ET.fromstring(out[out.index("<?xml"):out.rindex(">") + 1])
        time.sleep(1)
    raise SystemExit("uiautomator dump failed")


def box(n):
    x0, y0, x1, y1 = map(int, re.findall(r"\d+", n.get("bounds")))
    return x0, y0, x1, y1


def on_screen(root, page, w):
    n = next((n for n in root.iter("node") if n.get("resource-id") == page), None)
    if n is None: return False
    x0, _, x1, _ = box(n)
    return x0 >= -2 and x1 <= w + 2  # settled: the page fills the screen


def main():
    w, h = map(int, re.search(r"(\d+)x(\d+)", adb("shell", "wm", "size")).groups())
    adb("shell", "am", "start", "-S", "-n", "app.companion/.DemoActivity", "--ei", "page", "0")
    time.sleep(12)  # cold start: scenes decode
    root = dump()
    if root.get("rotation") in ("1", "3"): w, h = max(w, h), min(w, h)
    else: w, h = min(w, h), max(w, h)
    fails = []
    for i, page in enumerate(PAGES):
        root = dump()
        if not on_screen(root, page, w):
            fails.append(f"{page}: not on screen"); break
        if page in TAPS:
            attr, val = TAPS[page]
            n = next((n for n in root.iter("node") if n.get(attr, "").lower() == val.lower()), None)
            if n is None: fails.append(f"{page}: no {attr}={val!r}")
            else:
                x0, y0, x1, y1 = box(n)
                adb("logcat", "-c")
                adb("shell", "input", "tap", str((x0 + x1) // 2), str((y0 + y1) // 2))
                time.sleep(1.5)
                if f"hit {page}" not in adb("logcat", "-d", "-s", "KonProbe:I"): fails.append(f"{page}: tap did not reach the control")
        if i == len(PAGES) - 1: break
        moved = False
        for _ in range(4):  # the Claude stage may use the first swipes to move its carousel; the page must still be left
            # from the middle, past half a page: a loaded emulator reports little fling velocity, so a short drag snaps back
            adb("shell", "input", "swipe", str(int(w * .62)), str(h // 2), str(int(w * .02)), str(h // 2), "600")
            time.sleep(2.5)
            if on_screen(dump(), PAGES[i + 1], w): moved = True; break
        if not moved: fails.append(f"{page}: swipe from the middle did not reach {PAGES[i + 1]}"); break
        print(f"ok  {page}")
    print(f"ok  {PAGES[-1]}" if not fails else "\n".join("FAIL " + f for f in fails))
    sys.exit(1 if fails else 0)


if __name__ == "__main__":
    main()
