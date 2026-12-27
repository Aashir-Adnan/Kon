package app.companion.proto

import org.json.JSONObject

/**
 * Why a command the user gave had no effect. [code] is the PC's error code for [Why.Refused]. [step] is how far
 * an unanswered one got: null = never left the phone, Sent = written to the link, Acked = the PC confirmed receipt.
 */
data class CmdFail(val module: String, val command: String, val why: Why, val code: String? = null, val step: Outbox.Step? = null) {
    enum class Why { NoLink, NoAnswer, Refused }
}

/** One line of the diagnostics list: a command and how far it got. [endAt] 0 = still open. */
data class CmdEntry(val id: String, val module: String, val command: String, val at: Long, val step: String, val endAt: Long = 0)

/** The last [max] commands of every module, newest first (diagnostics screen). */
class CmdLog(private val max: Int = 10) {
    private val _list = kotlinx.coroutines.flow.MutableStateFlow<List<CmdEntry>>(emptyList())
    val list: kotlinx.coroutines.flow.StateFlow<List<CmdEntry>> = _list
    @Synchronized fun put(e: CmdEntry) { _list.value = (listOf(e) + _list.value.filterNot { it.module == e.module && it.id == e.id }).take(max) }
    @Synchronized fun update(module: String, id: String, step: String, end: Boolean, now: Long) {
        _list.value = _list.value.map { if (it.module == module && it.id == id && it.endAt == 0L) it.copy(step = step, endAt = if (end) now else 0) else it }
    }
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
    private class Open(val command: String, var at: Long, val quiet: Boolean, val onResult: ((JSONObject) -> Unit)?, var step: Outbox.Step? = null)
    /** Set by the owner to keep the diagnostics list (not for quiet commands). */
    @Volatile var log: CmdLog? = null
    private val open = LinkedHashMap<String, Open>()
    private var held: Long? = null
    /** False for PCs that do not answer this module's commands (older desktops' media): no timeouts then. */
    @Volatile var timeouts = true

    @Synchronized fun sent(id: String, command: String, quiet: Boolean = false, onResult: ((JSONObject) -> Unit)? = null) {
        open[id] = Open(command, held ?: now(), quiet, onResult)
        if (!quiet) log?.put(CmdEntry(id, module, command, now(), "queued"))
    }

    /** The outbox wrote it / the PC acked it. */
    fun step(id: String, step: Outbox.Step) {
        val o = synchronized(this) { open[id]?.also { if (it.step.let { s -> s == null || step > s }) it.step = step } } ?: return
        if (!o.quiet) log?.update(module, id, step.name.lowercase(), false, now())
    }

    fun noLink(command: String, quiet: Boolean = false) {
        if (quiet) return
        log?.put(CmdEntry("-", module, command, now(), "no link", now()))
        fail(CmdFail(module, command, CmdFail.Why.NoLink))
    }

    /** A `result` message. */
    fun result(msg: JSONObject) {
        val o = synchronized(this) { open.remove(msg.optString("id")) } ?: return
        o.onResult?.invoke(msg)
        val ok = msg.optBoolean("ok", true)
        if (!o.quiet) log?.update(module, msg.optString("id"), if (ok) "ok" else "refused: ${msg.optString("code")}", true, now())
        if (!ok && !o.quiet) fail(CmdFail(module, o.command, CmdFail.Why.Refused, msg.optString("code").ifEmpty { null }))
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
            open.entries.filter { t - it.value.at > timeoutMs }.onEach { open.remove(it.key) }.map { it.key to it.value }
        }
        late.forEach { (id, o) -> o.onResult?.invoke(NO_RESULT); if (!o.quiet) log?.update(module, id, "no answer (${o.step?.name?.lowercase() ?: "not sent"})", true, t) }
        late.firstOrNull { !it.second.quiet }?.let { (_, o) -> fail(CmdFail(module, o.command, CmdFail.Why.NoAnswer, step = o.step)) }
    }

    /** The link is gone for good: what was still open never got an answer, so say so once (not for quiet ones). */
    fun clear() {
        val gone = synchronized(this) { open.entries.map { it.key to it.value }.also { open.clear(); held = null } }
        gone.forEach { (id, o) -> if (!o.quiet) log?.update(module, id, "link lost (${o.step?.name?.lowercase() ?: "not sent"})", true, now()) }
        gone.firstOrNull { !it.second.quiet }?.let { (_, o) -> fail(CmdFail(module, o.command, CmdFail.Why.NoLink, step = o.step)) }
    }

    private companion object { val NO_RESULT: JSONObject get() = JSONObject().put("ok", false).put("code", "no-result") }
}
