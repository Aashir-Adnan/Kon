#!/usr/bin/env python3
"""Instrumented input check: every control type and the page swipes reach what they should.

Runs the debug DemoActivity on ONE device or emulator (debug APK installed):
  controls  each control type is found on its page, touched the way a person would (tap, hold, slider tap), and its action
            fires: DemoActivity logs `KonProbe: hit <page>:<control>`. Controls with no action of their own (avatar quote,
            session cards, clock face) must change what is on screen.
  swipes    on every page a swipe from the middle, over its focal stage, ends with the NEXT page filling the screen, forward
            and back. A page clipped part-way off screen is a failure (0.5.2: the launcher carousel swallowed the fling and
            left the pager resting between pages; the next swipe then skipped League).

  python3 android/tools/input_check.py [-s SERIAL]                   demo: controls + swipes
  python3 android/tools/input_check.py [-s SERIAL] --pair FILE.json  real app paired with a running desktop (e.g.
        companiond --mock --dev-tcp 41800, adb reverse tcp:41800 tcp:41800; FILE = its DEV PAIRING json plus
        "tcp":"127.0.0.1:41800"): swipes only, every page both ways
Exit code 0 = everything passed.
"""
import json, re, subprocess, sys, time, xml.etree.ElementTree as ET

SERIAL = sys.argv[sys.argv.index("-s") + 1] if "-s" in sys.argv else None
PAIR = sys.argv[sys.argv.index("--pair") + 1] if "--pair" in sys.argv else None
PAGES = ["club", "living", "clock", "claude", "launch", "league", "garage"]
TAP, HOLD, UI = "tap", "hold", "ui"  # UI: no action, the screen must change
# (page index, extra DemoActivity args, attribute, value, gesture, expected log hit or UI)
CONTROLS = [
    (0, [], "text", "Airhorn", TAP, "club:pad"),
    (0, [], "text", "Memes", TAP, "club:board"),
    (1, [], "content-desc", "Pause", TAP, "living:toggle"),
    (1, [], "content-desc", "Next", TAP, "living:next"),
    (1, [], "content-desc", "Previous", TAP, "living:prev"),
    (1, [], "content-desc", "PC volume", TAP, "living:volume"),
    (2, [], "text", "SATURDAY|SUNDAY|MONDAY|TUESDAY|WEDNESDAY|THURSDAY|FRIDAY", TAP, UI),  # analog <-> digital
    (3, [], "content-desc", "Claude. Tap to hear a quote", TAP, UI),
    (3, [], "content-desc", "website: Finished", TAP, UI),  # a side card comes to the centre
    (3, ["--es", "idle", "hooks"], "text", "Install hooks", TAP, "claude:hooks"),
    (4, [], "content-desc", "Discord", TAP, "launch:run"),
    (4, [], "content-desc", "Remove Discord (hold)", HOLD, "launch:remove"),
    (4, ["--es", "idle", "launch"], "text", "Add here", TAP, "launch:add"),
    (5, [], "text", "Accept", TAP, "league:accept"),
    (5, [], "content-desc", "Decline match (hold)", HOLD, "league:decline"),
    (6, [], "content-desc", "Guide", TAP, "garage:guide"),
    (6, [], "content-desc", "Check for updates", TAP, "garage:check"),
    (6, [], "content-desc", "Pair a computer", TAP, "garage:pair"),
    (6, [], "content-desc", "Forget this computer (hold)", HOLD, "garage:forget"),
    (6, [], "text", "Credits", TAP, "garage:credits"),
    (6, [], "content-desc", "League", TAP, "garage:page"),
]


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
    return tuple(map(int, re.findall(r"-?\d+", n.get("bounds"))))


def size():
    w, h = map(int, re.search(r"(\d+)x(\d+)", adb("shell", "wm", "size")).groups())
    return max(w, h), min(w, h)  # the app is landscape only


def settled(root, w):
    """The page that fills the screen, or None while one is clipped part-way (bounds are clipped to the screen)."""
    full = [n.get("resource-id") for n in root.iter("node") if n.get("resource-id") in PAGES and box(n)[2] - box(n)[0] >= w - 2]
    return full[0] if full else None


def texts(root):
    return sorted((n.get("text"), n.get("content-desc")) for n in root.iter("node") if n.get("text") or n.get("content-desc"))


def start(page, extra):
    adb("shell", "am", "start", "-S", "-W", "-n", "app.companion/.DemoActivity", "--ei", "page", str(page), *extra)
    time.sleep(5)  # scenes decode


def check_controls(w, h):
    fails = []
    for page, extra, attr, val, gesture, want in CONTROLS:
        start(page, extra)
        root = dump()
        pat = re.compile("^(?:" + "|".join(map(re.escape, val.split("|"))) + ")$", re.I)  # "|" separates alternatives
        n = next((n for n in root.iter("node") if pat.match(n.get(attr, ""))), None)
        name = f"{PAGES[page]} {val.split('|')[0]!r}"
        if n is None: fails.append(f"{name}: not found"); continue
        x0, y0, x1, y1 = box(n); x, y = str((x0 + x1) // 2), str((y0 + y1) // 2)
        adb("logcat", "-c")
        # a person's tap lasts ~100 ms (input tap is ~0); holds go past the 600 ms confirm
        adb("shell", "input", "swipe", x, y, x, y, "1000" if gesture == HOLD else "100")
        time.sleep(1.5)
        ok = texts(dump()) != texts(root) if want == UI else f"hit {want}" in adb("logcat", "-d", "-s", "KonProbe:I")
        print(("ok  " if ok else "FAIL") + f" {name} ({gesture})")
        if not ok: fails.append(f"{name}: {gesture} did nothing")
    return fails


def swipe(w, h, d):
    x0, x1 = (int(w * .62), int(w * .02)) if d > 0 else (int(w * .38), int(w * .98))
    adb("shell", "input", "swipe", str(x0), str(h // 2), str(x1), str(h // 2), "400")
    time.sleep(2.5)


def check_swipes(w, h):
    fails = []
    for d, order in ((1, PAGES), (-1, PAGES[::-1])):
        for i, page in enumerate(order[:-1]):
            if settled(dump(), w) != page: fails.append(f"swipes: expected {page} on screen"); return fails
            nxt = None
            for _ in range(4):  # a carousel (launcher tiles, Claude cards) may take the first swipes; the page must still be left
                swipe(w, h, d)
                nxt = settled(dump(), w)
                if nxt != page: break
            ok = nxt == order[i + 1]
            print(("ok  " if ok else "FAIL") + f" swipe {'>' if d > 0 else '<'} {page} -> {nxt or 'between pages'}")
            if not ok: fails.append(f"swipe from {page}: ended on {nxt or 'no page (resting between pages)'}, not {order[i + 1]}"); return fails
    return fails


def main():
    w, h = size()
    if PAIR:
        j = json.dumps(json.load(open(PAIR)), separators=(",", ":"))
        adb("shell", "am", "force-stop", "app.companion")
        adb("shell", f"am start -n app.companion/.DemoActivity --es pair '{j}'")
        time.sleep(12)
        while settled(dump(), w) not in (None, "club"): swipe(w, h, -1)
        fails = check_swipes(w, h)
    else:
        fails = check_controls(w, h)
        start(0, [])
        fails += check_swipes(w, h)
    print("\nall passed" if not fails else "\n" + "\n".join("FAIL " + f for f in fails))
    sys.exit(1 if fails else 0)


if __name__ == "__main__":
    main()
