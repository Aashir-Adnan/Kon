package app.companion.match

import app.companion.proto.Module
import app.companion.proto.Ready
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/** A swap with a teammate as the client lists it: [state] is "available" (I may ask), "sent" (I asked), "received" (they asked me), "busy" or "invalid". [cell] is the other player. */
data class Trade(val id: Int, val cell: Int, val state: String)

/** Champion select as the PC reports it (docs/protocol.md `champ`). Ids are champion ids; 0 = none. */
data class Champ(
    val aram: Boolean = false,
    val phase: String = "",
    val timer: Int = 0,
    val me: Int = 0,
    /** My open ban/pick: action id, "ban" | "pick", the champion hovered on it (0 = none). */
    val turnAction: Int? = null, val turnKind: String? = null, val turnChampion: Int = 0,
    val mine: List<Pair<Int, Int>> = emptyList(), val theirs: List<Int> = emptyList(),
    val bansMine: List<Int> = emptyList(), val bansTheirs: List<Int> = emptyList(),
    val bench: List<Int> = emptyList(), val rerolls: Int = 0, val trades: List<Trade> = emptyList(),
    /** What I may choose in the open action (pickable / bannable). */
    val avail: List<Int> = emptyList(),
) {
    val myTurn get() = turnAction != null
    companion object {
        private fun ints(a: org.json.JSONArray?) = List(a?.length() ?: 0) { a!!.optInt(it) }
        fun parse(o: JSONObject): Champ {
            val t = o.optJSONObject("turn")
            val mine = o.optJSONArray("mine")
            return Champ(o.optString("mode") == "aram", o.optString("phase"), o.optInt("timer"), o.optInt("me"),
                t?.optInt("action"), t?.optString("kind"), t?.optInt("champion") ?: 0,
                List(mine?.length() ?: 0) { mine!!.getJSONArray(it).let { p -> p.optInt(0) to p.optInt(1) } },
                ints(o.optJSONArray("theirs")), ints(o.optJSONArray("bansMine")), ints(o.optJSONArray("bansTheirs")),
                ints(o.optJSONArray("bench")), o.optInt("rerolls"),
                o.optJSONArray("trades").let { a -> List(a?.length() ?: 0) { a!!.getJSONArray(it).let { t -> Trade(t.optInt(0), t.optInt(1), t.optString(2)) } } },
                ints(o.optJSONArray("avail")))
        }
    }
}

object Portraits {
    const val KEEP = 200
    const val MAX_BYTES = 24 * 1024
    const val MAX_PX = 96
    const val CHUNK = 40
    private val HASH = Regex("[0-9a-f]{16}")
    private val SIG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** Is this safe to hand to the decoder? Size and header dimensions only; nothing is decoded here. */
    fun acceptable(b: ByteArray): Boolean {
        if (b.isEmpty() || b.size > MAX_BYTES || b.size < 24 || !SIG.indices.all { b[it] == SIG[it] } || String(b, 12, 4, Charsets.ISO_8859_1) != "IHDR") return false
        fun i(o: Int) = ((b[o].toInt() and 255) shl 24) or ((b[o + 1].toInt() and 255) shl 16) or ((b[o + 2].toInt() and 255) shl 8) or (b[o + 3].toInt() and 255)
        return i(16) in 1..MAX_PX && i(20) in 1..MAX_PX
    }
    fun validHash(h: String) = HASH.matches(h)
}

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
    /** Champion select, while the phase is ChampSelect and the PC sent it. */
    val champ: Champ? = null,
    /** Champion id -> name, sent once per link. */
    val names: Map<Int, String> = emptyMap(),
    /** Champion id -> small PNG from the PC (untrusted, capped); at most [Portraits.KEEP] kept, least recently used first out. */
    val portraits: Map<Int, ByteArray> = emptyMap(),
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

    override fun onDisconnected() { send = null; asked.clear(); apply(MatchState(supported = _state.value.supported)) }

    override fun onMessage(msg: JSONObject) {
        if (msg.optString("type") == "result") {
            if (msg.optString("command").startsWith("match.")) _state.update { it.copy(answerError = if (msg.optBoolean("ok")) null else msg.optString("code", "failed"), answerReason = if (msg.optBoolean("ok")) null else msg.optString("reason").takeIf { r -> r.isNotBlank() && r != "null" }) }
            return
        }
        if (msg.optString("type") == "portrait") { portrait(msg); return }
        if (msg.optString("type") == "champs") {
            val n = msg.optJSONObject("names") ?: return
            _state.update { it.copy(names = n.keys().asSequence().mapNotNull { k -> k.toIntOrNull()?.let { id -> id to n.optString(k) } }.toMap()) }
            return
        }
        if (msg.optString("type") != "state") return
        val r = msg.optJSONObject("ready")
        apply(MatchState(true, msg.optBoolean("running"), msg.optString("phase", "None").ifEmpty { "None" },
            r?.let { Math.ceil(it.optDouble("timer", 0.0)).toInt() }, r?.optString("response"), readyState = r?.optString("state"),
            champ = msg.optJSONObject("champ")?.let { Champ.parse(it) }, names = _state.value.names, portraits = _state.value.portraits))
        _state.value.champ?.let { prefetch(it) }
    }

    /** Ids already asked for on this link (or answered "missing"): each picture is requested once. */
    private val asked = HashSet<Int>()

    private fun portrait(msg: JSONObject) {
        val id = msg.optInt("id").takeIf { it > 0 } ?: return
        if (msg.optBoolean("missing")) return // the tile keeps its name
        val png = runCatching { java.util.Base64.getDecoder().decode(msg.optString("png")) }.getOrNull() ?: return
        if (!Portraits.validHash(msg.optString("hash")) || !Portraits.acceptable(png)) return
        _state.update { st ->
            val m = LinkedHashMap(st.portraits); m.remove(id); m[id] = png // re-inserting makes it the most recent
            while (m.size > Portraits.KEEP) m.remove(m.keys.first())
            st.copy(portraits = m)
        }
    }

    /** Ask for the pictures this screen needs, bench and team first, then bans, then the grid; each id once per link, 40 per request. */
    private fun prefetch(c: Champ) {
        val s = send ?: return
        val want = (c.bench + c.mine.map { it.second } + c.me + c.bansMine + c.bansTheirs + c.theirs + c.avail).filter { it > 0 }.distinct().filter { it !in asked }
        want.chunked(Portraits.CHUNK).forEach { ids ->
            asked.addAll(ids)
            runCatching { s(JSONObject().put("type", "command").put("command", "match.portrait").put("ids", org.json.JSONArray(ids))) }
        }
    }

    // Champion select taps. Each is one command, sent only from a tap, and only while champion select is showing; the PC checks it again against the live session.
    fun hover(champion: Int) = champ("match.champ.hover") { put("champion", champion) }
    fun lock() = champ("match.champ.lock") {}
    fun swap(champion: Int) = champ("match.champ.swap") { put("champion", champion) }
    fun reroll() = champ("match.champ.reroll") {}
    /** op: "request" | "accept" | "decline" | "cancel" */
    fun trade(id: Int, op: String) = champ("match.trade") { put("id", id); put("op", op) }
    private fun champ(cmd: String, extra: JSONObject.() -> Unit) {
        val s = send ?: return
        if (_state.value.champ == null || _state.value.phase != "ChampSelect") return
        _state.update { it.copy(answerError = null, answerReason = null) }
        runCatching { s(JSONObject().put("type", "command").put("command", cmd).apply(extra)) }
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
