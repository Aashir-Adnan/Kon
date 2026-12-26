package app.companion

import app.companion.scenery.Comp
import app.companion.scenery.SceneData
import app.companion.scenery.imagesFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Guards the drop-in scene folders (assets/scenes/<id>): every manifest parses, its files exist, every control the pages place has an anchor in frame. */
class SceneDataTest {
    private val root = File("src/main/assets/scenes")
    private fun scene(id: String): Comp = SceneData.parse("scenes/$id", File(root, "$id/scene.txt").readText())
    private val needs = mapOf(
        "soundboard" to listOf("pads"),
        "spotify" to listOf("screen", "volume"),
        "clock" to listOf("focal"),
        "claude" to listOf("focal"),
        "launcher" to listOf("focal"),
        "league" to listOf("focal"),
        "garage" to listOf("board", "guide", "plate", "check", "monitor", "pair", "forget"),
    )

    @Test fun everyPageHasAScene() = assertEquals(SceneData.ids.toSet(), needs.keys)

    @Test fun controlsHaveAnchorsInsideTheFrame() {
        for ((id, keys) in needs) for (k in keys) {
            val a = scene(id).anchors[k]
            assertTrue("$id: missing $k", a != null)
            a!!
            assertTrue("$id $k out of frame: ${a.toList()}", a[0] >= 0f && a[1] >= 0f && a[2] <= 1f && a[3] <= 1f && a[0] < a[2] && a[1] < a[3])
        }
    }

    @Test fun layersStartWithAnOpaqueBackgroundAndTheirFilesExist() {
        for (id in SceneData.ids) {
            val c = scene(id)
            assertEquals("$id: 2:1 frame", 2f, c.w / c.h.toFloat(), .001f)
            assertTrue("$id: first layer is a full-frame bg", c.layers.first().name == "bg" && c.layers.first().rect.toList() == listOf(0f, 0f, 1f, 1f))
            for (l in c.layers) {
                assertTrue("$id ${l.name}: empty rect", l.rect[0] < l.rect[2] && l.rect[1] < l.rect[3])
                assertTrue("$id ${l.name}: missing ${l.file}", File(root, "$id/${l.file}").isFile)
            }
        }
    }

    @Test fun manifestFormat() {
        val c = SceneData.parse("x", "# note\nsize 1800 900\nlayer bg bg.webp 0 0 1 1\nlayer glow glow.webp .1 .2 .9 .8 add  # light\nanchor focal .3 .3 .7 .7\nfuture stuff\n")
        assertEquals(listOf("bg", "glow"), c.layers.map { it.name })
        assertEquals(listOf(false, true), c.layers.map { it.additive })
        assertEquals(listOf(.3f, .3f, .7f, .7f), c.anchors.getValue("focal").toList())
        assertTrue(runCatching { SceneData.parse("x", "anchor a 0 0 1 1") }.isFailure) // no size, no layers
    }

    /** Regression: rotating drew the previous comp's bitmaps against the new comp's layers (IndexOutOfBounds). */
    @Test fun staleLayersAreNeverDrawn() {
        val a = scene("soundboard"); val b = scene("spotify")
        assertEquals(null, imagesFor(a, b to List(b.layers.size) { it }))           // decoded for another comp
        assertEquals(null, imagesFor(a, a to List(a.layers.size - 1) { it }))       // wrong count
        assertEquals(null, imagesFor<Int>(a, null))                                  // still decoding
        assertEquals(a.layers.size, imagesFor(a, a to List(a.layers.size) { it })!!.size)
    }
}
