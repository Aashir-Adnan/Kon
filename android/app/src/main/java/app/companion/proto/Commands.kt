package app.companion.proto

import org.json.JSONObject

/** Why a command the user gave had no effect. [code] is the PC's error code for [Why.Refused]. */
data class CmdFail(val module: String, val command: String, val why: Why, val code: String? = null) {
    enum class Why { NoLink, NoAnswer, Refused }
}

/**
 * The open commands of one module: each waits for its `result` (by `id`). A result with ok=false, no
 * result within [timeoutMs] ([sweep], only while [timeouts]), or no link at all is reported to [fail],
 * so a press is never silently lost. [quiet] commands (image fetches, releases) are tracked but not reported.
 */
class Tracker(private val module: String, private val fail: (CmdFail) -> Unit,
              private val timeoutMs: Long = 3000, private val now: () -> Long = System::currentTimeMillis) {
    private class Open(val command: String, val at: Long, val quiet: Boolean, val onResult: ((JSONObject) -> Unit)?)
    private val open = LinkedHashMap<String, Open>()
    /** False for PCs that do not answer this module's commands (older desktops' media): no timeouts then. */
    @Volatile var timeouts = true

    @Synchronized fun sent(id: String, command: String, quiet: Boolean = false, onResult: ((JSONObject) -> Unit)? = null) {
        open[id] = Open(command, now(), quiet, onResult)
    }

    fun noLink(command: String, quiet: Boolean = false) { if (!quiet) fail(CmdFail(module, command, CmdFail.Why.NoLink)) }

    /** A `result` message. */
    fun result(msg: JSONObject) {
        val o = synchronized(this) { open.remove(msg.optString("id")) } ?: return
        o.onResult?.invoke(msg)
        if (!msg.optBoolean("ok", true) && !o.quiet) fail(CmdFail(module, o.command, CmdFail.Why.Refused, msg.optString("code").ifEmpty { null }))
    }

    /** Report commands that got no answer in time (one notice per sweep is enough). */
    fun sweep() {
        if (!timeouts) return
        val t = now()
        val late = synchronized(this) { open.entries.filter { t - it.value.at > timeoutMs }.onEach { open.remove(it.key) }.map { it.value } }
        late.firstOrNull { !it.quiet }?.let { fail(CmdFail(module, it.command, CmdFail.Why.NoAnswer)) }
    }

    @Synchronized fun clear() = open.clear()
}
