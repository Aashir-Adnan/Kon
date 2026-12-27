# Phone page scenes (drop-in)

Every home page draws a scene behind its controls. A scene is one folder:

```
android/app/src/main/assets/scenes/<id>/
    scene.txt        the manifest (below)
    bg.webp          layer images (any names; WebP or PNG)
    ...
```

Page ids: `soundboard`, `spotify`, `clock`, `claude`, `launcher`, `league`, `garage`. To restyle a page, replace its
folder (keep the anchor names the page uses, table below) and rebuild. No code changes.

## scene.txt

One statement per line; `#` starts a comment; unknown statements are ignored.

```
size 1800 900                                 # frame in px, landscape 2:1
layer bg bg.webp 0 0 1 1                      # name, file, rect l t r b (fractions of the frame)
layer beams beams.webp .0456 0 .9611 .9156 add   # "add" = drawn additively (lights, glows)
anchor pads .1996 .3686 .8004 .8012           # where a page control sits, fractions of the frame
```

- Layers draw in file order, back to front. The first must be `bg` covering `0 0 1 1` (opaque).
- A layer image may be trimmed to its content: the rect says where it sits; it is scaled to fill the rect.
- The frame is drawn like `ContentScale.Crop`: on a 20:9 phone about 2.5% is cut top and bottom, on 16:9 about 5.5% each side.
  Keep anchors and anything important inside that.
- `SceneDataTest` checks every folder: the manifest parses, files exist, `bg` comes first, the anchors below are present and in frame.

## Anchors each page needs

| scene | anchors | what sits there |
|---|---|---|
| soundboard | `pads` | the pad grid (and the Sound Deck idle notice) |
| spotify | `screen`, `volume` | now playing + transport; the PC volume bar |
| clock | `focal`, `day`, `date` | the clock face, centred on the frame (square); the weekday plaque; the date calendar |
| claude | `focal` | session cards; the bottom edge is the floor the mascot walks |
| launcher | `focal` | the app tile carousel |
| league | `focal` | match state, Accept, countdown |
| garage | `board`, `guide`, `plate`, `check`, `monitor`, `pair`, `forget` | page on/off board, guide, version, update check, paired PC, pair, hold-to-forget |

## Layer names with motion

Pages animate some layers by name (transform/opacity only, paused off-screen and under reduced motion). Other names are static.

| scene | layer names |
|---|---|
| soundboard | `crowd*` bob (the digit at the end sets the phase), `beams` hue cycle |
| league | `crowd*` bob, `beams` and `glow` tinted by match state |
| spotify, launcher, clock | `glow` tinted (cover colour / accent), `plant` sways |
| garage | `gear` turns |
| claude | every `add` layer takes the centre session's state colour |

## Current scenes

Every page has its own room, all in the v0.4.1 look (procedural Blender, same camera and lighting kit):

| page | room |
|---|---|
| soundboard | club (v0.4.1) |
| spotify | living room (v0.4.1) |
| garage | garage (v0.4.1) |
| clock | study: brass wall clock over a sideboard, bookshelf, floor lamp |
| claude | desk: session board over a desk, a monitor either side |
| launcher | arcade: neon niche between two arcade cabinets |
| league | gaming room: big screen over a gaming desk, foam panels |

`python3 design/scenery/scenes.py` builds them: the v0.4.1 rooms from that git tag, the newer rooms from
`design/scenery/out-pages` (written by `design/scenery/render.py`, see its header; not committed).
