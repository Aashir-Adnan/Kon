package app.companion

import app.companion.launch.IconCache
import app.companion.launch.IconLimits
import app.companion.launch.iconAcceptable
import app.companion.launch.pngSize
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LaunchIconTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A header-only PNG with the given dimensions (enough for the cap checks, which never decode). */
    private fun png(w: Int, h: Int, pad: Int = 0): ByteArray {
        fun be(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        return byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + be(13) + "IHDR".toByteArray() + be(w) + be(h) + ByteArray(5 + pad)
    }
    private val hash = "0123456789abcdef"

    @Test fun readsPngSizeAndRejectsNonPng() {
        assertEquals(64 to 48, pngSize(png(64, 48)))
        assertNull(pngSize(ByteArray(40) { 1 })); assertNull(pngSize(ByteArray(3)))
    }

    @Test fun capsDimensionsAndBytes() {
        assertTrue(iconAcceptable(png(128, 128)))
        assertFalse("129 px", iconAcceptable(png(129, 64)))
        assertFalse("zero", iconAcceptable(png(0, 64)))
        assertFalse("decompression bomb header", iconAcceptable(png(100_000, 100_000)))
        assertFalse("over 32 KB", iconAcceptable(png(64, 64, IconLimits.MAX_BYTES)))
        assertTrue(iconAcceptable(png(64, 64, IconLimits.MAX_BYTES - 40)))
    }

    @Test fun cacheStoresOnlyValidNamesAndImages() {
        val c = IconCache(File(tmp.root, "i"))
        assertTrue(c.put("spotify", hash, png(64, 64)))
        assertNotNull(c.get("spotify", hash))
        assertFalse(c.put("../evil", hash, png(64, 64)))
        assertFalse(c.put("spotify", "../../x", png(64, 64)))
        assertFalse(c.put("big", hash, png(500, 500)))
        assertNull(c.get("../spotify", hash))
        assertEquals(mapOf("spotify" to hash), c.index())
    }

    @Test fun newHashReplacesTheOldOne() {
        val c = IconCache(File(tmp.root, "i"))
        c.put("a", hash, png(32, 32)); c.put("a", "fedcba9876543210", png(32, 32))
        assertNull(c.get("a", hash)); assertNotNull(c.get("a", "fedcba9876543210"))
    }

    @Test fun leastRecentlyUsedGoFirstWhenOverTheCap() {
        val dir = File(tmp.root, "i")
        val c = IconCache(dir, cap = 2500)
        val one = png(32, 32, 1000) // ~1 KB each: two fit, three do not
        c.put("one", hash, one); c.put("two", hash, one)
        File(dir, "one.$hash.png").setLastModified(1_000); File(dir, "two.$hash.png").setLastModified(2_000)
        c.get("one", hash) // touching one makes two the oldest
        c.put("three", hash, one)
        assertNotNull(c.get("one", hash)); assertNotNull(c.get("three", hash)); assertNull(c.get("two", hash))
    }
}
