package app.companion.proto

import app.companion.transport.Connection
import org.json.JSONObject

/** A feature module (SoundDeck now; Claude status, Spotify... later). Register in [Session.modules]. */
interface Module {
    val name: String
    fun onReady(ready: Ready, send: (JSONObject) -> Unit) {}
    fun onMessage(msg: JSONObject) {}
    fun onDisconnected() {}
}

/**
 * One authenticated connection. Blocking: [run] (or [handshake] then [pump]) reads frames until the stream ends.
 * Messages for unknown modules are ignored (protocol: future modules).
 * With an [outbox], module sends go through it (acked, replayed on the next link). With
 * [notifyDisconnect] false the owner decides when modules hear onDisconnected (a quick transport
 * switch keeps their state and sends instead of resetting them).
 */
class Session(private val conn: Connection, private val modules: Map<String, Module>,
              private val outbox: Outbox? = null, private val notifyDisconnect: Boolean = true) {
    private val lock = Any()
    @Volatile private var seal: Sealer? = null
    private var open: Opener? = null
    @Volatile var ready: Ready? = null; private set
    /** When the last frame arrived (ms): the keepalive closes a link that went quiet (half-open TCP after a network change). */
    @Volatile var lastRx = System.currentTimeMillis(); private set
    private val early = ArrayList<JSONObject>() // frames read by [probe] before the modules had the link

    fun send(module: String, payload: JSONObject) {
        payload.put("v", if (seal != null) 2 else 1).put("module", module)
        synchronized(lock) { Framing.write(conn.output, payload, seal) }
    }

    fun close() = conn.close()

    /** Authenticate. [requireSecure]: refuse a PC without the v2 encrypted channel (every transport but Bluetooth). */
    fun handshake(secret: ByteArray, requireSecure: Boolean): Ready {
        val h = try { Handshake.connect(conn.input, conn.output, secret, requireSecure) } catch (e: Exception) { conn.close(); throw e }
        seal = h.seal; open = h.open; ready = h.ready
        return h.ready
    }

    /**
     * After [handshake]: prove frames go both ways before the link counts as up: a `core` ping must get its pong
     * within [ms]. A link that authenticated but carries nothing (wrong host, a firewall that drops after the
     * handshake, half-open socket) fails here, so the caller tries the next transport instead of showing a home
     * whose every tap goes unanswered. Skipped for PCs without acks (v0.4.x; unknown if they answer pings).
     */
    fun probe(ms: Long) {
        if (!checkNotNull(ready) { "handshake first" }.ack) return
        val kill = Watchdog.after(ms) { conn.close() }
        try {
            send("core", JSONObject().put("type", "ping"))
            while (true) {
                val m = Framing.read(conn.input, open)
                lastRx = System.currentTimeMillis()
                if (m.optString("module") == "core" && m.optString("type") == "pong") break
                early += m
            }
        } catch (e: Exception) { conn.close(); throw ProbeFailed("no answer to a ping in $ms ms (${e.javaClass.simpleName})") }
        finally { kill.cancel(false) }
    }

    /** Send a ping (keepalive); the reply only refreshes [lastRx]. */
    fun ping() = runCatching { send("core", JSONObject().put("type", "ping")) }

    /** After [handshake]: hand modules the link, then dispatch until the stream ends (always via exception). */
    fun pump(onReady: (Ready) -> Unit) {
        val ready = checkNotNull(ready) { "handshake first" }
        try {
            onReady(ready)
            outbox?.attach(this, ready.ack)
            for ((n, m) in modules) if (n in ready.modules) m.onReady(ready) { p -> outbox?.send(n, p) ?: send(n, p) }
            early.forEach(::dispatch); early.clear()
            while (true) { val m = Framing.read(conn.input, open); lastRx = System.currentTimeMillis(); dispatch(m) }
        } finally {
            conn.close()
            outbox?.detach(this)
            if (notifyDisconnect) modules.values.forEach { runCatching { it.onDisconnected() } }
        }
    }

    /** Handshake then pump. [onReady] runs after verification. Always returns via exception on end. */
    fun run(secret: ByteArray, requireSecure: Boolean = false, onReady: (Ready) -> Unit) {
        try { handshake(secret, requireSecure) } catch (e: Exception) {
            if (notifyDisconnect) modules.values.forEach { runCatching { it.onDisconnected() } }
            throw e
        }
        pump(onReady)
    }

    internal fun dispatch(msg: JSONObject) {
        val name = msg.optString("module")
        if (name == "core") {
            when (msg.optString("type")) {
                "ack" -> outbox?.acked(msg.optString("mid"))
                "pong" -> {}
                // {"type":"status","sounddeck":{"status":"disabled"}}: a module's status changed (Studio closed, External control off)
                "status" -> for (k in msg.keys()) msg.optJSONObject(k)?.optString("status")?.takeIf { it.isNotEmpty() }?.let { st ->
                    modules[k]?.onMessage(JSONObject().put("module", k).put("type", "status").put("status", st)) }
            }
            return
        }
        modules[name]?.onMessage(msg)
    }
}

/** The transport authenticated but a ping got no pong: treat it as unusable, not as a dropped link. */
class ProbeFailed(msg: String) : java.io.IOException(msg)

internal object Watchdog {
    private val timer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "kon-watchdog").apply { isDaemon = true } }
    fun after(ms: Long, f: () -> Unit): java.util.concurrent.ScheduledFuture<*> = timer.schedule({ runCatching(f) }, ms, java.util.concurrent.TimeUnit.MILLISECONDS)
}
