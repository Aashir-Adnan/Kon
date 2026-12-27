package app.companion.proto

import org.json.JSONObject

/** Why a command the user gave had no effect. [code] is the PC's error code for [Why.Refused]. */
data class CmdFail(val module: String, val command: String, val why: Why, val code: String? = null) {
    enum class Why { NoLink, NoAnswer, Refused }
}

/**
 * The open commands of one module: each waits for its `result` (by `id`). A result with ok=false, no
 * result within [timeoutMs] of live link time ([sweep], only while [timeouts]; [hold] pauses the clock
 * while the link is reconnecting), or no link at all is reported to [fail], so a press is never silently
 * lost. [quiet] commands (image fetches, releases) are tracked but not reported; their [Open.onResult]
 * still hears a timeout (ok=false, code "no-result") so a caller waiting on it can move on.
 */
class Tracker(private val module: String, private val fail: (CmdFail) -> Unit,
              private val timeoutMs: Long = 5000, private val now: () -> Long = System::currentTimeMillis) {
    private class Open(val command: String, var at: Long, val quiet: Boolean, val onResult: ((JSONObject) -> Unit)?)
    private val open = LinkedHashMap<String, Open>()
    private var held: Long? = null
    /** False for PCs that do not answer this module's commands (older desktops' media): no timeouts then. */
    @Volatile var timeouts = true

    @Synchronized fun sent(id: String, command: String, quiet: Boolean = false, onResult: ((JSONObject) -> Unit)? = null) {
        open[id] = Open(command, held ?: now(), quiet, onResult)
    }

    fun noLink(command: String, quiet: Boolean = false) { if (!quiet) fail(CmdFail(module, command, CmdFail.Why.NoLink)) }

    /** A `result` message. */
    fun result(msg: JSONObject) {
        val o = synchronized(this) { open.remove(msg.optString("id")) } ?: return
        o.onResult?.invoke(msg)
        if (!msg.optBoolean("ok", true) && !o.quiet) fail(CmdFail(module, o.command, CmdFail.Why.Refused, msg.optString("code").ifEmpty { null }))
    }

    /** The link is not live (reconnecting): the time from now until the next [sweep] does not count. */
    @Synchronized fun hold() { if (held == null) held = now() }

    /** Report commands that got no answer in time (one notice per sweep is enough). */
    fun sweep() {
        val t = now()
        val late = synchronized(this) {
            held?.let { h -> open.values.forEach { it.at += t - maxOf(h, it.at) } } // the held span did not count
            held = null
            if (!timeouts) return
            open.entries.filter { t - it.value.at > timeoutMs }.onEach { open.remove(it.key) }.map { it.value }
        }
        late.forEach { it.onResult?.invoke(NO_RESULT) }
        late.firstOrNull { !it.quiet }?.let { fail(CmdFail(module, it.command, CmdFail.Why.NoAnswer)) }
    }

    /** The link is gone for good: what was still open never got an answer, so say so once (not for quiet ones). */
    fun clear() {
        val gone = synchronized(this) { open.values.toList().also { open.clear(); held = null } }
        gone.firstOrNull { !it.quiet }?.let { fail(CmdFail(module, it.command, CmdFail.Why.NoLink)) }
    }

    private companion object { val NO_RESULT: JSONObject get() = JSONObject().put("ok", false).put("code", "no-result") }
}
