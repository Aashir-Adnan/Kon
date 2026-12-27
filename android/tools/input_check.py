#!/usr/bin/env python3
"""Instrumented input check: every control type and the page swipes reach what they should.

Runs the debug DemoActivity on ONE device or emulator (debug APK installed):
  controls  each control type is found on its page, touched the way a person would (tap, hold, slider tap), and its action
            fires: DemoActivity logs `KonProbe: hit <page>:<control>`. Controls with no action of their own (avatar quote,
            session cards, clock face) must change what is on screen.
  settings  the real app paired to a PC that never answers stays on the connection checklist: its gear (Settings) opens the
            garage and the back gesture returns to the checklist; the garage board has no Settings card (it could not be switched off: nothing to do).
  layout    the clock face's centre is the screen centre (within 3 px), on this screen and at 16:9 (wm size override).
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
# (page index, extra DemoActivity args, attribute, value, gesture, expected log hit or UI[, content-desc tapped first])
CONTROLS = [
    (0, [], "text", "Airhorn", TAP, "club:pad"),
    (0, [], "text", "Memes", TAP, "club:board"),
    (1, [], "content-desc", "Pause", TAP, "living:toggle"),
    (1, [], "content-desc", "Next", TAP, "living:next"),
    (1, [], "content-desc", "Previous", TAP, "living:prev"),
    (1, [], "content-desc", "PC volume", TAP, "living:volume"),
    (3, [], "content-desc", "Claude. Tap to hear a quote", TAP, UI),
    (3, [], "content-desc", "website: Finished", TAP, UI),  # a side card comes to the centre
    (3, ["--es", "idle", "hooks"], "text", "Install hooks", TAP, "claude:hooks"),
    (4, [], "content-desc", "Discord", TAP, "launch:run"),
    (4, [], "content-desc", "Remove Discord (hold)", HOLD, None),  # no remove outside edit mode (checked below)
    (4, [], "content-desc", "Remove Discord (hold)|Remove Browser (hold)|Remove Spotify (hold)", HOLD, "launch:remove", "Edit"),
    (4, [], "content-desc", "Add", TAP, "launch:add", "Edit"),
    (4, [], "content-desc", "Done", TAP, UI, "Edit"),
    (4, ["--es", "idle", "launch"], "text", "Add here", TAP, UI),  # opens edit mode
    (4, ["--es", "idle", "launch"], "content-desc", "Add", TAP, "launch:add", "~Add here"),
    (5, [], "text", "ACCEPT!", TAP, "league:accept"),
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


def pick(root, ok, w):
    """The matching node nearest the screen centre. uiautomator does not clip to a scroller, so a tile that slid past the
    carousel's edge still looks on screen; the centred one is the one a person would touch."""
    ns = [n for n in root.iter("node") if ok(n) and box(n)[2] - box(n)[0] > 8 and box(n)[0] >= 0 and box(n)[2] <= w]
    return min(ns, key=lambda n: abs((box(n)[0] + box(n)[2]) / 2 - w / 2), default=None)


def seek(root, ok, w, h):
    """pick(), scrolling a carousel along when the node is past its end (end tiles sit after the last app); short drags stay on
    the page. Returns (node, the dump it was found in)."""
    for _ in range(5):
        n = pick(root, ok, w)
        if n is not None: return n, root
        adb("shell", "input", "swipe", str(int(w * .6)), str(h // 2), str(int(w * .4)), str(h // 2), "300"); time.sleep(1.5); root = dump()
    return None, root


def size():
    out = adb("shell", "wm", "size")
    w, h = map(int, (re.search(r"Override size: (\d+)x(\d+)", out) or re.search(r"(\d+)x(\d+)", out)).groups())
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
    for page, extra, attr, val, gesture, want, *first in CONTROLS:
        start(page, extra)
        root = dump()
        for f in first:  # e.g. Edit before a remove button exists; "~text" matches by text
            a_, v_ = ("text", f[1:]) if f.startswith("~") else ("content-desc", f)
            m, root = seek(root, lambda m: m.get(a_) == v_, w, h)
            if m is None: fails.append(f"{PAGES[page]} {f!r}: not found"); break
            b = box(m); adb("shell", "input", "swipe", *[str(v) for v in ((b[0] + b[2]) // 2, (b[1] + b[3]) // 2) * 2], "100")
            time.sleep(1.5); root = dump()
        else:
            first = []
        if first: continue
        pat = re.compile("^(?:" + "|".join(map(re.escape, val.split("|"))) + ")$", re.I)  # "|" separates alternatives
        n, root = (pick(root, lambda n: pat.match(n.get(attr, "")), w), root) if want is None else seek(root, lambda n: pat.match(n.get(attr, "")), w, h)
        name = f"{PAGES[page]} {val.split('|')[0]!r}"
        if want is None:  # must not be there
            print(("ok  " if n is None else "FAIL") + f" {name} absent")
            if n is not None: fails.append(f"{name}: shown but should not be")
            continue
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


def check_layout(w, h):
    fails = []
    real = adb("shell", "wm", "size")
    phys = re.search(r"Physical size: (\d+)x(\d+)", real).groups()
    short = min(map(int, phys))
    try:
        for name, size_ in (("this screen", None), ("16:9", f"{short}x{short * 16 // 9}")):
            if size_: adb("shell", "wm", "size", size_)
            sw, sh = size()
            start(2, [])
            root = dump()
            n = next((n for n in root.iter("node") if n.get("resource-id") == "clockface"), None)
            if n is None: fails.append(f"clock ({name}): face not found"); continue
            x0, y0, x1, y1 = box(n); cx, cy = (x0 + x1) / 2, (y0 + y1) / 2
            for tag in ("clockday", "clockdate"):  # separate pieces, on screen, clear of the face, with text
                m = next((m for m in root.iter("node") if m.get("resource-id") == tag), None)
                if m is None: fails.append(f"clock ({name}): {tag} not found"); continue
                a0, b0, a1, b1 = box(m)
                txt = [t.get("text") for t in m.iter("node") if t.get("text")]
                ok_ = a0 >= 0 and a1 <= sw and txt and (a1 <= x0 or a0 >= x1)
                print(("ok  " if ok_ else "FAIL") + f" {tag} ({name}): {' '.join(txt)} at {a0}-{a1}")
                if not ok_: fails.append(f"clock ({name}): {tag} off screen, empty or over the face")
            ok = abs(cx - sw / 2) <= 3 and abs(cy - sh / 2) <= 3
            print(("ok  " if ok else "FAIL") + f" clock face centred ({name} {sw}x{sh}): centre {cx:.0f},{cy:.0f}")
            if not ok: fails.append(f"clock ({name}): face centre {cx:.0f},{cy:.0f}, screen centre {sw / 2:.0f},{sh / 2:.0f}")
    finally:
        adb("shell", "wm", "size", "reset")
    return fails


def check_settings(w, h):
    """Checklist gear -> garage -> back, in the real MainActivity (a pairing whose PC is a closed port keeps the checklist up)."""
    fails = []
    dead = '{"v":1,"name":"DeadPC","secret":"AAAAAAAAAAAAAAAAAAAAAA==","tcp":"127.0.0.1:9"}'
    for perm in ("BLUETOOTH_CONNECT", "POST_NOTIFICATIONS"):  # no permission popups in front of the checklist
        adb("shell", "pm", "grant", "app.companion", "android.permission." + perm, check=False)
    adb("shell", f"am start -S -n app.companion/.DemoActivity --es pair '{dead}'")
    time.sleep(8)
    gear = lambda n: n.get("content-desc") == "Settings"
    garage = lambda r: any(n.get("content-desc") == "Guide" for n in r.iter("node"))
    root = dump()
    g = pick(root, gear, w)
    if g is None or garage(root): fails.append("checklist: no Settings gear (or not on the checklist)")
    else:
        over = [n.get("content-desc") for n in root.iter("node") if n is not g and n.get("content-desc") and not (lambda o: o[2] <= box(g)[0] or o[0] >= box(g)[2] or o[3] <= box(g)[1] or o[1] >= box(g)[3])(box(n))]
        print(("ok  " if not over else "FAIL") + " checklist Settings gear not covered")
        if over: fails.append(f"checklist Settings gear covered by {over}")
        b = box(g); x, y = str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2)
        adb("shell", "input", "swipe", x, y, x, y, "100"); time.sleep(2)
        ok = garage(dump()); print(("ok  " if ok else "FAIL") + " checklist Settings gear opens the garage")
        if not ok: fails.append("checklist Settings gear: tap did nothing")
        adb("shell", "input", "keyevent", "4"); time.sleep(1.5)
        r = dump(); ok = not garage(r) and pick(r, gear, w) is not None
        print(("ok  " if ok else "FAIL") + " back from the garage returns to the checklist")
        if not ok: fails.append("garage from checklist: back did not return to the checklist")
    adb("shell", "pm", "clear", "app.companion")  # drop the dead pairing
    start(6, [])
    r = dump()
    card = [n for n in r.iter("node") if (n.get("content-desc") or n.get("text")) == "Settings"]
    ok = not card and any(n.get("content-desc") == "League" for n in r.iter("node"))  # real toggles stay
    print(("ok  " if ok else "FAIL") + " garage board has no Settings card (nothing to switch), page toggles remain")
    if not ok: fails.append("garage board: dead Settings card shown" if card else "garage board: page toggles missing")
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
        fails = check_controls(w, h) + check_layout(w, h) + check_settings(w, h)
        start(0, [])
        fails += check_swipes(w, h)
    print("\nall passed" if not fails else "\n" + "\n".join("FAIL " + f for f in fails))
    sys.exit(1 if fails else 0)


if __name__ == "__main__":
    main()
