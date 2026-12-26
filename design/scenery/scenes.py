"""Builds the phone's page scenes from the v0.4.1 renders (python3 design/scenery/scenes.py).

Writes android/app/src/main/assets/scenes/<id>/scene.txt + its layer images (format: docs/scenes.md). The source layers are the
landscape Blender renders released in v0.4.1 (club, living room, garage), read straight from that git tag, so nothing is
re-rendered. Pages that did not exist in v0.4.1 reuse those rooms:
  soundboard = club, spotify = living room, garage = garage (as released)
  league     = club (the page tints the beams per match state)
  launcher   = living room (the TV shows the app tiles)
  clock      = living room without the TV and soundbar (a wall clock hangs where the TV was)
  claude     = garage, zoomed on the desk (the mascot walks the desk top, sessions hang on the wall)
Replacing a scene later needs no code: drop a new folder with its own scene.txt (see docs/scenes.md).
"""
import io, os, re, subprocess
from PIL import Image

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../..")
OUT = os.path.join(ROOT, "android/app/src/main/assets/scenes")
TAG = "v0.4.1"
W, H = 1800, 900


def git(path):
    return subprocess.run(["git", "-C", ROOT, "show", f"{TAG}:{path}"], check=True, capture_output=True).stdout


SRC = git("android/app/src/main/java/app/companion/scenery/SceneData.kt").decode()


def room(name):
    """[(layer, resname, rect, additive)] and anchors of the landscape comp of v0.4.1's SceneData.<name>."""
    blk = SRC[SRC.index(f"val {name} ="):]
    blk = blk[blk.index("Comp(1800, 900"):]
    blk = blk[:blk.index("))))") + 4]
    layers = [(m[0], m[1], [float(v.strip().rstrip("f")) for v in m[2].split(",")], m[3] == "true")
              for m in re.findall(r'Layer\("(\w+)", R\.drawable\.(\w+), floatArrayOf\(([^)]*)\), (true|false)\)', blk)]
    anchors = {m[0]: [float(v.strip().rstrip("f")) for v in m[1].split(",")] for m in re.findall(r'"(\w+)" to floatArrayOf\(([^)]*)\)', blk)}
    return layers, anchors


def img(res):
    return git(f"android/app/src/main/res/drawable-nodpi/{res}.webp")


def write(sid, layers, anchors, note):
    d = os.path.join(OUT, sid)
    os.makedirs(d, exist_ok=True)
    for f in os.listdir(d): os.remove(os.path.join(d, f))
    lines = [f"# {note}", f"size {W} {H}"]
    for name, data, rect, add in layers:
        open(os.path.join(d, name + ".webp"), "wb").write(data)
        lines.append(f"layer {name} {name}.webp " + " ".join(f"{v:.4f}" for v in rect) + (" add" if add else ""))
    for k, r in sorted(anchors.items()):
        lines.append(f"anchor {k} " + " ".join(f"{v:.4f}" for v in r))
    open(os.path.join(d, "scene.txt"), "w").write("\n".join(lines) + "\n")
    print(sid, len(layers), "layers", sorted(anchors))


def plain(name, keep=None):
    layers, anchors = room(name)
    return [(n, img(r), rect, add) for n, r, rect, add in layers if keep is None or n in keep], anchors


def zoom(name, box):
    """The room seen through [box] (l, t, r, b fractions of the frame, same 2:1 aspect): every layer is cut to what shows and re-placed."""
    layers, anchors = room(name)
    bl, bt, br, bb = box
    out = []
    for n, r, rect, add in layers:
        l, t, rr, b = max(rect[0], bl), max(rect[1], bt), min(rect[2], br), min(rect[3], bb)
        if l >= rr or t >= b: continue
        im = Image.open(io.BytesIO(img(r)))
        sx, sy = im.width / (rect[2] - rect[0]), im.height / (rect[3] - rect[1])
        im = im.crop((round((l - rect[0]) * sx), round((t - rect[1]) * sy), round((rr - rect[0]) * sx), round((b - rect[1]) * sy)))
        buf = io.BytesIO(); im.save(buf, "WEBP", quality=90, method=6)
        out.append((n, buf.getvalue(), [(l - bl) / (br - bl), (t - bt) / (bb - bt), (rr - bl) / (br - bl), (b - bt) / (bb - bt)], add))
    return out


if __name__ == "__main__":
    club, club_a = plain("club")
    write("soundboard", club, club_a, "Soundboard: the club (v0.4.1). Pads sit on anchor pads.")
    write("league", club, {"focal": club_a["pads"]}, "League: the club (v0.4.1); the ready check sits on the DJ desk screen (focal).")
    living, living_a = plain("living")
    write("spotify", living, living_a, "Spotify: the living room (v0.4.1). TV = anchor screen, soundbar = anchor volume.")
    write("launcher", living, {"focal": living_a["screen"]}, "Launcher: the living room (v0.4.1); app tiles on the TV (focal).")
    wall, _ = plain("living", keep={"bg", "glow", "plant"})
    s = living_a["screen"]; cx, cy = (s[0] + s[2]) / 2, (s[1] + s[3]) / 2; half = .23  # square face, frame-height fraction
    write("clock", wall, {"focal": [cx - half * H / W, cy - half, cx + half * H / W, cy + half]},
          "Clock: the living room wall without the TV (v0.4.1 layers); the clock face hangs on focal.")
    garage, garage_a = plain("garage")
    garage_a.pop("keep", None); garage_a.pop("gear", None)
    garage_a["board"] = [0.620, 0.270, 0.940, 0.740]  # the dark wall right of the pegboard (inside the 16:9 crop): the page board
    garage_a["plate"], garage_a["check"] = [0.500, 0.120, 0.625, 0.231], [0.625, 0.120, 0.673, 0.231]  # version + check share the white plate
    write("garage", garage, garage_a, "Garage (settings): the garage (v0.4.1). Page board on the right wall, settings on the bench objects.")
    box = (700 / W, 200 / H, 1800 / W, 750 / H)  # the desk corner: lamp, box, wall
    write("claude", zoom("garage", box), {"focal": [0.03, 0.04, 0.97, 0.915]},
          "Claude: the garage desk, zoomed (v0.4.1 layers). focal's bottom edge is the desk top the mascot walks on.")
