package app.companion.claude

import app.companion.proto.Module
import app.companion.proto.Ready
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

enum class ClaudeKind { Idle, Working, Waiting, Finished, Error;
    companion object { fun parse(s: String) = entries.firstOrNull { it.name.equals(s, true) } ?: Idle }
}

/** [since] is phone wall-clock ms: the PC sends an age, so the two clocks never need to agree. */
data class ClaudeSession(val id: String, val name: String, val kind: ClaudeKind, val tool: String?, val since: Long)

data class ClaudeState(
    val supported: Boolean = true,
    /** snapshot of the sessions on the PC; empty = no Claude Code running (or not connected) */
    val sessions: List<ClaudeSession> = emptyList(),
    /** bumped when a session newly finishes / needs the user: the page celebrates / re-centres on these */
    val finishedTick: Int = 0,
    val urgentTick: Int = 0,
    /** "installed" | "outdated" | "not-installed"; null until the PC says (older companions never do) */
    val hooks: String? = null,
)

/** Something the user should hear about. */
data class ClaudeAlert(val sessionId: String, val name: String, val kind: ClaudeKind)

/** What Claude Code is doing on the PC (protocol module "claude", docs/protocol.md). Read-only. */
class ClaudeModule(
    private val clock: () -> Long = System::currentTimeMillis,
    private val onAlert: (ClaudeAlert) -> Unit = {},
) : Module {
    override val name = "claude"
    private val _state = MutableStateFlow(ClaudeState())
    val state: StateFlow<ClaudeState> = _state
    @Volatile private var send: ((JSONObject) -> Unit)? = null
    private var baseline = false // the first snapshot of a connection is history, not news

    override fun onReady(ready: Ready, send: (JSONObject) -> Unit) {
        baseline = false
        this.send = send
        val st = ready.raw.optJSONObject("claude")?.optString("status")
        _state.update { it.copy(supported = st == null || st == "listening") }
    }

    override fun onDisconnected() {
        baseline = false
        send = null
        _state.update { it.copy(sessions = emptyList()) }
    }

    /** Only asks: the PC shows its own confirm panel and installs nothing until the user presses Install there. */
    fun requestInstallHooks() { send?.invoke(JSONObject().put("type", "install-hooks")) }

    override fun onMessage(msg: JSONObject) {
        if (msg.optString("type") != "state") return
        val next = parseSessions(msg, clock())
        val prev = _state.value.sessions
        val news = if (baseline) alerts(prev, next) else emptyList()
        _state.update { it.copy(sessions = next, hooks = msg.optString("hooks").ifEmpty { null }, finishedTick = it.finishedTick + news.count { a -> a.kind == ClaudeKind.Finished },
            urgentTick = it.urgentTick + news.count { a -> a.kind != ClaudeKind.Finished }) }
        news.forEach(onAlert)
        baseline = true
    }
}

fun parseSessions(msg: JSONObject, now: Long): List<ClaudeSession> {
    val a = msg.optJSONArray("sessions") ?: return emptyList()
    return (0 until a.length()).mapNotNull { i ->
        val o = a.optJSONObject(i) ?: return@mapNotNull null
        val id = o.optString("id").ifEmpty { return@mapNotNull null }
        ClaudeSession(id, o.optString("name").ifEmpty { "Claude Code" }, ClaudeKind.parse(o.optString("state")),
            o.optString("tool").takeIf { !o.isNull("tool") && it.isNotEmpty() }, now - o.optLong("ageMs", 0).coerceAtLeast(0))
    }
}

/** A session that moved into finished / waiting / error since [prev]. Staying in a state, or moving to working/idle, is silent. */
fun alerts(prev: List<ClaudeSession>, next: List<ClaudeSession>): List<ClaudeAlert> {
    val old = prev.associateBy { it.id }
    return next.filter { it.kind in setOf(ClaudeKind.Finished, ClaudeKind.Waiting, ClaudeKind.Error) && old[it.id]?.kind != it.kind }
        .map { ClaudeAlert(it.id, it.name, it.kind) }
}
