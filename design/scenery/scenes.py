"""Builds the phone's page scenes from the v0.4.1 renders (python3 design/scenery/scenes.py).

Writes android/app/src/main/assets/scenes/<id>/scene.txt + its layer images (format: docs/scenes.md). The source layers are the
landscape Blender renders released in v0.4.1 (club, living room, garage), read straight from that git tag, so nothing is
re-rendered: soundboard = club, spotify = living room, garage = garage (as released).
Pages that did not exist in v0.4.1 get their own rooms, built in the same style by render.py into design/scenery/out-pages
(python3 scenes.py packs them when that folder exists, else leaves their scene folders as they are):
  clock    = study (wall clock over a sideboard)      claude = desk (session board over a desk, monitors either side)
  launcher = arcade (neon niche between two cabinets) league = gaming room (big screen over a gaming desk)
Replacing a scene later needs no code: drop a new folder with its own scene.txt (see docs/scenes.md).
"""
import io, json, os, re, subprocess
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


PAGES = os.path.join(ROOT, "design/scenery/out-pages")


def rendered(name):
    """Layers of a page room render.py wrote (full-frame webps), each cut to its visible box; and its anchors."""
    meta = json.load(open(os.path.join(PAGES, "anchors.json")))[name]["landscape"]
    out = []
    for n in meta["layers"]:
        add = n in meta["additive"]
        im = Image.open(os.path.join(PAGES, f"scn_{name}_l_{n}.webp"))
        bb = (im.convert("L").point(lambda v: 255 if v > 3 else 0) if add else im.getchannel("A")).getbbox() if n != "bg" else (0, 0, im.width, im.height)
        im = im.crop(bb)
        buf = io.BytesIO(); im.save(buf, "WEBP", quality=82, method=6)
        out.append((n, buf.getvalue(), [bb[0] / W, bb[1] / H, bb[2] / W, bb[3] / H], add))
    return out, meta["anchors"]


if __name__ == "__main__":
    club, club_a = plain("club")
    write("soundboard", club, club_a, "Soundboard: the club (v0.4.1). Pads sit on anchor pads.")
    living, living_a = plain("living")
    write("spotify", living, living_a, "Spotify: the living room (v0.4.1). TV = anchor screen, soundbar = anchor volume.")
    garage, garage_a = plain("garage")
    garage_a.pop("keep", None); garage_a.pop("gear", None)
    garage_a["board"] = [0.620, 0.270, 0.940, 0.740]  # the dark wall right of the pegboard (inside the 16:9 crop): the page board
    garage_a["plate"], garage_a["check"] = [0.500, 0.120, 0.625, 0.231], [0.625, 0.120, 0.673, 0.231]  # version + check share the white plate
    write("garage", garage, garage_a, "Garage (settings): the garage (v0.4.1). Page board on the right wall, settings on the bench objects.")
    if os.path.isdir(PAGES):
        notes = {"clock": ("study", "Clock: the study; the clock face is anchor focal."),
                 "claude": ("desk", "Claude: the desk; session cards on the board, focal's bottom edge is the desk top the mascot walks on."),
                 "launcher": ("arcade", "Launcher: the arcade; app tiles slide in the neon niche (focal)."),
                 "league": ("gaming", "League: the gaming room; the ready check sits on the big screen (focal).")}
        for sid, (room_, note) in notes.items():
            write(sid, *rendered(room_), note)
