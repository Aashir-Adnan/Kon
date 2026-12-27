package app.companion.match

import app.companion.proto.Module
import app.companion.proto.Ready
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/**
 * League queue/match state (protocol module "match", docs/protocol.md). Read-only: the phone alerts,
 * Accept stays on the PC. [running] false = League client closed, a normal state.
 */
data class MatchState(
    val supported: Boolean = true,
    val running: Boolean = false,
    /** League gameflow phase: None, Lobby, Matchmaking, ReadyCheck, ChampSelect, InProgress, EndOfGame... */
    val phase: String = "None",
    /** Seconds left of the ready check (ReadyCheck only). */
    val timer: Int? = null,
    /** What the PC player did: None | Accepted | Declined (ReadyCheck only). */
    val response: String? = null,
    /** Last answer to Accept/Decline from the PC: null | "not-pending" | "not-running" | "failed" (ok = null). */
    val answerError: String? = null,
    /** The League client's own reason in a few words, when it refused (e.g. "Only the party leader can start"). */
    val answerReason: String? = null,
    /** The client's ready-check state: InProgress while it can still be answered (ReadyCheck only). */
    val readyState: String? = null,
    /** Wall-clock ms when the queue search began (phase went to Matchmaking on this phone); null outside the queue. */
    val queuedAt: Long? = null,
) {
    /** "Find match" is offered: League open and the player is in a lobby, not yet queued. */
    val canFind get() = running && phase == "Lobby"
    val matchFound get() = running && phase == "ReadyCheck"
    /** The buttons are live: ready check in progress and not yet answered on either side. The LCU `timer` is not used: it can read 0 at the start (it counts up), which hid Accept. */
    val canAnswer get() = matchFound && readyState == "InProgress" && response == "None"
}

class MatchModule(private val onFound: () -> Unit = {}, private val onFoundOver: () -> Unit = {}) : Module {
    @Volatile private var send: ((JSONObject) -> Unit)? = null
    override val name = "match"
    private val _state = MutableStateFlow(MatchState())
    val state: StateFlow<MatchState> = _state

    override fun onReady(ready: Ready, send: (JSONObject) -> Unit) {
        val st = ready.raw.optJSONObject("match")?.optString("status")
        this.send = send
        _state.update { it.copy(supported = st != null) } // an older PC without the module: say so, don't fake "not running"
    }

    override fun onDisconnected() { send = null; apply(MatchState(supported = _state.value.supported)) }

    override fun onMessage(msg: JSONObject) {
        if (msg.optString("type") == "result") {
            if (msg.optString("command").startsWith("match.")) _state.update { it.copy(answerError = if (msg.optBoolean("ok")) null else msg.optString("code", "failed"), answerReason = if (msg.optBoolean("ok")) null else msg.optString("reason").takeIf { r -> r.isNotBlank() && r != "null" }) }
            return
        }
        if (msg.optString("type") != "state") return
        val r = msg.optJSONObject("ready")
        apply(MatchState(true, msg.optBoolean("running"), msg.optString("phase", "None").ifEmpty { "None" },
            r?.let { Math.ceil(it.optDouble("timer", 0.0)).toInt() }, r?.optString("response"), readyState = r?.optString("state")))
    }

    /** Accept the ready check. Only ever called from the user's tap on the button; does nothing unless a ready check is pending. */
    fun accept() = answer("match.accept")
    fun decline() = answer("match.decline")
    /** Start the queue from the lobby. Only ever called from the user's tap on "Find match"; does nothing outside the Lobby phase. */
    fun find() {
        val s = send ?: return
        if (!_state.value.canFind) return
        _state.update { it.copy(answerError = null, answerReason = null) }
        runCatching { s(JSONObject().put("type", "command").put("command", "match.find")) }
    }
    private fun answer(cmd: String) {
        val s = send ?: return
        if (!_state.value.canAnswer) return
        _state.update { it.copy(answerError = null, answerReason = null) }
        runCatching { s(JSONObject().put("type", "command").put("command", cmd)) }
    }

    /** Alert once when a ready check starts, clear it when the ready check ends (any way). */
    private fun apply(n: MatchState) {
        val was = _state.value.matchFound
        val q = _state.value.queuedAt
        _state.value = if (n.phase == "Matchmaking" && n.running) n.copy(queuedAt = q ?: System.currentTimeMillis()) else n
        if (n.matchFound && !was) onFound() else if (!n.matchFound && was) onFoundOver()
    }
}
