package app.companion.scenery

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** One scene layer: [file] inside the scene's folder; [rect] = where the (trimmed) bitmap sits, as fractions (l, t, r, b) of the frame. */
class Layer(val name: String, val file: String, val rect: FloatArray, val additive: Boolean)
/** One scene: [dir] = its asset folder, frame size, layers back to front, control anchors as fractions (l, t, r, b) of the frame. */
class Comp(val dir: String, val w: Int, val h: Int, val layers: List<Layer>, val anchors: Map<String, FloatArray>)

/**
 * Page scenes are drop-in folders: `assets/scenes/<id>/scene.txt` plus its layer images (format in docs/scenes.md,
 * builder design/scenery/scenes.py). Swap a folder to restyle a page; no code changes.
 */
object SceneData {
    /** Page id -> scene folder. */
    val ids = listOf("soundboard", "spotify", "clock", "claude", "launcher", "league", "garage")

    /** Parses a scene.txt manifest. Unknown lines are ignored so the format can grow; a missing size or layer fails loudly. */
    fun parse(dir: String, text: String): Comp {
        var w = 0; var h = 0
        val layers = mutableListOf<Layer>(); val anchors = mutableMapOf<String, FloatArray>()
        for (raw in text.lineSequence()) {
            val p = raw.substringBefore('#').trim().split(Regex("\\s+"))
            when (p[0]) {
                "size" -> { w = p[1].toInt(); h = p[2].toInt() }
                "layer" -> layers += Layer(p[1], p[2], FloatArray(4) { p[3 + it].toFloat() }, p.getOrNull(7) == "add")
                "anchor" -> anchors[p[1]] = FloatArray(4) { p[2 + it].toFloat() }
            }
        }
        require(w > 0 && h > 0 && layers.isNotEmpty()) { "scene $dir: needs a size and at least one layer" }
        return Comp(dir, w, h, layers, anchors)
    }

    fun load(ctx: Context, id: String): Comp = "scenes/$id".let { d -> parse(d, ctx.assets.open("$d/scene.txt").bufferedReader().use { it.readText() }) }
}

/** The scene [id] from assets (parsed once per composition; tiny text file). */
@Composable
fun rememberScene(id: String): Comp {
    val ctx = LocalContext.current
    return remember(id) { SceneData.load(ctx, id) }
}
