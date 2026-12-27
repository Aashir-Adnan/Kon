package app.companion.launch

import java.io.File

/** Icons come from the PC but are still untrusted images: hard caps before anything is decoded. */
object IconLimits {
    const val MAX_BYTES = 32 * 1024
    const val MAX_PX = 128
    const val MAX_B64 = MAX_BYTES / 3 * 4 + 8
    val ID = Regex("[a-z0-9-]{1,32}")
    val HASH = Regex("[0-9a-f]{16}")
}

/** Width and height from a PNG's IHDR, or null when the bytes are not a PNG header. No decoding. */
fun pngSize(b: ByteArray): Pair<Int, Int>? {
    if (b.size < 24 || !PNG_SIG.indices.all { b[it] == PNG_SIG[it] } || String(b, 12, 4, Charsets.ISO_8859_1) != "IHDR") return null
    fun i(o: Int) = ((b[o].toInt() and 255) shl 24) or ((b[o + 1].toInt() and 255) shl 16) or ((b[o + 2].toInt() and 255) shl 8) or (b[o + 3].toInt() and 255)
    return i(16) to i(20)
}
private val PNG_SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

/** Is this safe to hand to the decoder? Size and dimension caps only. */
fun iconAcceptable(b: ByteArray): Boolean {
    if (b.isEmpty() || b.size > IconLimits.MAX_BYTES) return false
    val (w, h) = pngSize(b) ?: return false
    return w in 1..IconLimits.MAX_PX && h in 1..IconLimits.MAX_PX
}

/**
 * Disk cache of icon PNGs by (launcher id, hash) in [dir], capped at [cap] bytes in total; the least recently used go first.
 * Names are built only from validated id and hash, so nothing from the PC can pick a path.
 */
class IconCache(private val dir: File, private val cap: Long = 512 * 1024) {
    private fun file(id: String, hash: String) = File(dir, "$id.$hash.png")
    private fun ok(id: String, hash: String) = IconLimits.ID.matches(id) && IconLimits.HASH.matches(hash)

    /** Stores [png] when it passes the caps. Returns whether it is now cached. */
    @Synchronized fun put(id: String, hash: String, png: ByteArray): Boolean {
        if (!ok(id, hash) || !iconAcceptable(png)) return false
        dir.mkdirs()
        val f = file(id, hash)
        // an id keeps one icon: older hashes of it are dead weight
        dir.listFiles()?.filter { it.name.startsWith("$id.") && it != f }?.forEach { it.delete() }
        if (!f.exists() || f.length() != png.size.toLong()) f.writeBytes(png) else f.setLastModified(System.currentTimeMillis())
        trim()
        return f.exists()
    }

    /** The cached file (marked recently used), or null. */
    @Synchronized fun get(id: String, hash: String): File? = file(id, hash).takeIf { ok(id, hash) && it.isFile }?.also { it.setLastModified(System.currentTimeMillis()) }

    /** id -> hash of what is on disk, so tiles can show before the PC resends. */
    @Synchronized fun index(): Map<String, String> = dir.listFiles().orEmpty().mapNotNull { f ->
        val p = f.name.removeSuffix(".png").split('.')
        if (p.size == 2 && ok(p[0], p[1])) p[0] to p[1] else null
    }.toMap()

    @Synchronized fun drop(id: String, hash: String) { file(id, hash).delete() }

    private fun trim() {
        var fs = dir.listFiles().orEmpty().sortedBy { it.lastModified() }
        var total = fs.sumOf { it.length() }
        for (f in fs) { if (total <= cap) break; total -= f.length(); f.delete() }
    }
}
