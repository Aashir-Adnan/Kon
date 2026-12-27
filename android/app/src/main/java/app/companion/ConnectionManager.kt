package app.companion

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import app.companion.transport.BtErrors
import app.companion.proto.AuthFailed
import app.companion.proto.CmdFail
import app.companion.proto.CmdLog
import app.companion.transport.Connection
import app.companion.proto.Outbox
import app.companion.proto.Module
import app.companion.proto.Ready
import app.companion.proto.Session
import app.companion.claude.ClaudeModule
import app.companion.claude.ClaudeNotifier
import app.companion.launch.LaunchModule
import app.companion.match.MatchAlerts
import app.companion.match.MatchModule
import app.companion.media.MediaModule
import app.companion.sounddeck.SoundDeckModule
import app.companion.transport.AndroidLan
import app.companion.transport.BluetoothTransport
import app.companion.transport.LanConnection
import app.companion.transport.LanEnv
import app.companion.transport.NetFail
import app.companion.transport.WifiTransport
import app.companion.transport.TcpTransport
import app.companion.transport.Transport
import app.companion.transport.UsbAccessoryTransport
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

sealed interface LinkState {
    data object NotPaired : LinkState
    data class Connecting(val via: String, val stage: Stage = Stage.Computer) : LinkState
    data class Connected(val via: String, val ready: Ready) : LinkState
    /** [wifi]: why the Wi-Fi path failed when that is the failure shown; [note]: the Wi-Fi reason when a Bluetooth failure is shown. */
    data class Failed(val reason: String, val detail: String? = null, val stage: Stage = Stage.Computer, val repair: Boolean = false,
                      val wifi: NetFail.Kind? = null, val note: String? = null) : LinkState
}

/**
 * Keeps one authenticated session alive. Order: dev TCP (if the pairing has one), USB when attached, Wi-Fi, Bluetooth.
 * Over Bluetooth it keeps probing Wi-Fi and hands over once Wi-Fi authenticates (failback); when a link drops it tries
 * the others at once (failover). Module state and queued commands survive a switch: modules only hear
 * onDisconnected once no link came back within [graceMs], and commands go through [outbox] (acked, replayed, deduped).
 */
class ConnectionManager(private val ctx: Context, private val store: PairingStore,
                        private val lan: LanEnv = AndroidLan(ctx),
                        private val graceMs: Long = 4000, private val failbackMs: Long = 8000) {
    private val _fails = MutableSharedFlow<CmdFail>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Commands that had no effect (refused, unanswered, no link): the UI shows each as a short notice. */
    val fails: SharedFlow<CmdFail> = _fails
    val soundDeck = SoundDeckModule { _fails.tryEmit(it) }
    val media = MediaModule(onFail = { _fails.tryEmit(it) })
    /** The last 10 commands and how far each got (diagnostics screen). */
    val cmdLog = CmdLog()
    /** Bytes over the current and earlier links, and the latest failure per transport (diagnostics screen). */
    val bytesIn = java.util.concurrent.atomic.AtomicLong(); val bytesOut = java.util.concurrent.atomic.AtomicLong()
    private val _lastErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val lastErrors: StateFlow<Map<String, String>> = _lastErrors
    private fun noteError(transport: String, why: String) { _lastErrors.value = _lastErrors.value + (transport to why) }
    val claudeNotifier = ClaudeNotifier(ctx)
    val claude = ClaudeModule(onAlert = { claudeNotifier.show(it) })
    val launch = LaunchModule(app.companion.launch.IconCache(java.io.File(ctx.cacheDir, "launch-icons")))
    private val alerts = MatchAlerts(ctx)
    val match = MatchModule(alerts::found, alerts::over)
    private val modules: Map<String, Module> = listOf<Module>(soundDeck, media, claude, launch, match).associateBy { it.name } // module registry
    private val _state = MutableStateFlow<LinkState>(if (store.load() == null) LinkState.NotPaired else LinkState.Connecting("..."))
    val state: StateFlow<LinkState> = _state
    private val _reconnecting = MutableStateFlow(false)
    /** The link dropped and the [graceMs] retry is running: [state] still says Connected, but nothing reaches the PC. */
    val reconnecting: StateFlow<Boolean> = _reconnecting
    private val usb by lazy { UsbAccessoryTransport(ctx) }
    @Volatile private var session: Session? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val outbox = Outbox().also { o ->
        soundDeck.tracker.log = cmdLog; media.tracker.log = cmdLog
        o.onStep = { m, id, step -> when (m) { "sounddeck" -> soundDeck.tracker.step(id, step); "media" -> media.tracker.step(id, step) } }
    }
    /** Test hook: replaces [candidates]. */
    internal var transportsFor: ((Pairing) -> List<Transport>)? = null
    @Volatile private var grace: Job? = null
    @Volatile private var deferred: LinkState? = null
    @Volatile private var linkUp = false

    private val runner = RestartableJob(scope) { loop() }

    fun start() { runner.startIfIdle(); sweeper.startIfIdle() }

    /** Command timeouts count only while a link is live: a command queued during a reconnect is replayed, not "unanswered". */
    private val sweeper = RestartableJob(scope) {
        while (true) {
            delay(500)
            val live = _state.value is LinkState.Connected && !_reconnecting.value
            for (t in listOf(soundDeck.tracker, media.tracker)) if (live) t.sweep() else t.hold()
        }
    }

    /** Call after saving a new pairing (or clearing it). */
    fun restart() { runner.restart(); session?.close(); endLink(); _state.value = if (store.load() == null) LinkState.NotPaired else LinkState.Connecting("...") }

    private fun btAllowed() = Build.VERSION.SDK_INT < 31 || ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    internal fun candidates(p: Pairing): List<Transport> = transportsFor?.invoke(p) ?: buildList {
        p.tcp?.let { t -> t.substringBefore(':').let { h -> t.substringAfter(':', "").toIntOrNull()?.let { add(TcpTransport(h, it)) } } }
        if (usb.attached() != null) add(usb)
        if (p.tcp == null) add(WifiTransport(lan, p.name, { store.lanLast }, { store.lanLast = it }))
        if (p.bt.isNotBlank() && btAllowed()) add(BluetoothTransport(ctx, p.bt))
    }

    private fun noTransportDetail(p: Pairing) = when {
        p.bt.isBlank() -> "no Bluetooth address in pairing"
        !btAllowed() -> "no Bluetooth permission"
        else -> "no transport available"
    }

    private val lk = Any() // orders grace expiry against a new connection

    /** Publish, except that while a dropped link is in its grace period only a new connection is shown. */
    private fun show(s: LinkState) = synchronized(lk) { if (s !is LinkState.Connected && grace != null) deferred = s else _state.value = s }

    private fun connected(via: String, r: Ready) = synchronized(lk) { grace?.cancel(); grace = null; deferred = null; linkUp = true; _reconnecting.value = false; _state.value = LinkState.Connected(via, r) }

    /** The link is really gone: modules reset, queued commands are given up on. */
    private fun endLink() {
        synchronized(lk) { grace?.cancel(); grace = null }
        _reconnecting.value = false
        if (!linkUp) return
        linkUp = false
        val n = outbox.clear()
        if (n > 0) Log.w("KonLink", "link lost: dropped $n unsent command(s)")
        modules.values.forEach { runCatching { it.onDisconnected() } }
    }

    /** A link dropped: keep showing it (and keep module state) for [graceMs] while the loop tries every transport. */
    private fun startGrace(via: String) = synchronized(lk) {
        deferred = null; _reconnecting.value = true
        val g = scope.launch(start = CoroutineStart.LAZY) {
            delay(graceMs)
            val d = synchronized(lk) {
                if (grace !== coroutineContext[Job]) return@launch // a new link won the race
                grace = null; deferred ?: LinkState.Connecting(via)
            }
            endLink(); show(d)
        }
        grace = g; g.start()
    }

    private class Fail(val reason: String, val detail: String?, val stage: Stage, val repair: Boolean, val wifi: NetFail.Kind?)

    private suspend fun loop() {
        var backoff = 1000L
        while (currentCoroutineContext().isActive) {
            val p = store.load()
            if (p == null) { endLink(); _state.value = LinkState.NotPaired; delay(1000); continue }
            val ts = candidates(p)
            var best: Fail? = if (ts.isEmpty()) Fail("No USB, Bluetooth permission or address", noTransportDetail(p), Stage.Computer, false, null) else null
            var wifiFail: Fail? = null
            var lastVia: String? = null
            for (t in ts) {
                val first = if (t.name == "wifi") Stage.Network else Stage.Computer
                if (_state.value !is LinkState.Failed) show(LinkState.Connecting(t.name, first)) // a silent retry must not flip the checklist to "in progress" and back (blink)
                var reached = first
                var fail: Fail? = null
                try {
                    val raw = t.open(); val c = counted(raw)
                    reached = Stage.SecureLink; if (_state.value !is LinkState.Failed) show(LinkState.Connecting(t.name, reached))
                    if (!currentCoroutineContext().isActive) { c.close(); throw CancellationException() }
                    val ss = Session(c, modules, outbox, notifyDisconnect = false)
                    session = ss
                    try { ss.handshake(p.secret, t.requireSecure) }
                    catch (e: AuthFailed) {
                        // the remembered Wi-Fi address now belongs to someone else: not a pairing problem
                        if (raw is LanConnection && raw.viaLast) { store.lanLast = null; throw NetFail(NetFail.Kind.PcNotFound, "last address is another device") }
                        throw e
                    }
                    ss.probe(PROBE_MS) // authenticated is not enough: a ping must come back, else try the next transport now
                    Log.i("KonLink", "link up via ${t.name}")
                    serve(t, ss, p)
                    lastVia = t.name
                } catch (e: CancellationException) { throw e }
                catch (e: AuthFailed) { fail = Fail("Pairing rejected. Pair again.", "${t.name}: auth failed", Stage.SecureLink, true, null); Log.w("KonLink", fail.detail, e) }
                catch (e: NetFail) {
                    val st = if (e.kind == NetFail.Kind.NotOnNetwork || e.kind == NetFail.Kind.PcNotFound) Stage.Network else Stage.Computer
                    fail = Fail("Can't reach the PC", "wifi: ${e.message}", st, false, e.kind); Log.w("KonLink", fail.detail!!)
                }
                catch (e: Exception) { fail = Fail("Can't reach the PC", "${t.name}: ${BtErrors.describe(e)}", reached, false, null); Log.w("KonLink", "${fail.detail} ($e)") } // try next transport
                finally { session = null }
                fail?.detail?.let { noteError(t.name, it.substringAfter(": ")) }
                if (lastVia != null) break
                fail?.let { f -> if (t.name == "wifi") wifiFail = f; if (best == null || f.stage.ordinal > best!!.stage.ordinal) best = f } // furthest stage wins; ties keep the preferred transport
            }
            currentCoroutineContext().ensureActive() // a restart() during a blocking connect must not overwrite its fresh state
            if (lastVia != null) { backoff = 1000L; startGrace(lastVia); continue } // dropped: try every transport again right away
            val f = best!!
            val note = wifiFail?.takeIf { it !== f }?.let { w -> when (w.wifi) {
                NetFail.Kind.NotOnNetwork -> "Not on Wi-Fi"; NetFail.Kind.PcNotFound -> "Not found on Wi-Fi"
                NetFail.Kind.Refused -> "Wi-Fi blocked by firewall"; else -> "No answer on Wi-Fi" } }
            show(LinkState.Failed(f.reason, f.detail, f.stage, f.repair, f.wifi, note))
            // a dropped link is retried quickly until its grace runs out (queued taps are waiting on it), then with backoff
            if (_reconnecting.value) delay(500) else { delay(backoff); backoff = (backoff * 2).coerceAtMost(8000) }
        }
    }

    /** Pump [s0] until its link ends, swapping to Wi-Fi when it comes back while on Bluetooth. */
    private suspend fun serve(t0: Transport, s0: Session, p: Pairing) = coroutineScope {
        var t = t0; var s = s0
        while (true) {
            val handover = java.util.concurrent.atomic.AtomicReference<Pair<Transport, Session>?>(null)
            val watcher = if (t.name == "bluetooth") launch { failback(p, s, handover) } else null
            val keepalive = launch { keepalive(t.name, s) }
            try {
                s.pump { r -> connected(t.name, r) }
            } catch (e: Exception) { Log.i("KonLink", "${t.name} link ended: $e"); noteError(t.name, "link ended: ${e.message ?: e.javaClass.simpleName}") }
            keepalive.cancelAndJoin()
            watcher?.cancelAndJoin()
            val h = handover.get() ?: return@coroutineScope
            t = h.first; s = h.second; session = s
            Log.i("KonLink", "handed over to ${t.name}")
        }
    }

    /**
     * A link that stops carrying frames (half-open TCP after the phone changed network, a PC that went to sleep)
     * looks up forever: ping every 4 s, and close it after [QUIET_MS] without any frame so the loop fails over.
     */
    private suspend fun keepalive(via: String, s: Session) {
        while (currentCoroutineContext().isActive) {
            delay(4000)
            if (s.ready?.ack != true) return // v0.4.x desktops: unknown if they answer pings
            if (System.currentTimeMillis() - s.lastRx > QUIET_MS) { Log.w("KonLink", "$via silent for ${QUIET_MS / 1000} s: closing it"); noteError(via, "went silent (no reply to pings)"); s.close(); return }
            s.ping()
        }
    }

    private fun counted(c: Connection): Connection = object : Connection {
        override val input = object : java.io.FilterInputStream(c.input) {
            override fun read(): Int = super.read().also { if (it >= 0) bytesIn.incrementAndGet() }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) bytesIn.addAndGet(it.toLong()) }
        }
        override val output = object : java.io.FilterOutputStream(c.output) {
            override fun write(b: Int) { c.output.write(b); bytesOut.incrementAndGet() }
            override fun write(b: ByteArray, off: Int, len: Int) { c.output.write(b, off, len); bytesOut.addAndGet(len.toLong()) }
        }
        override fun close() = c.close()
    }

    /** While on Bluetooth: every [failbackMs] try Wi-Fi; once it authenticates, close Bluetooth so [serve] moves over. */
    private suspend fun failback(p: Pairing, current: Session, out: java.util.concurrent.atomic.AtomicReference<Pair<Transport, Session>?>) {
        while (currentCoroutineContext().isActive) {
            delay(failbackMs)
            val w = candidates(p).firstOrNull { it.name == "wifi" } ?: return
            val c = runCatching { counted(w.open()) }.getOrNull() ?: continue
            val ns = Session(c, modules, outbox, notifyDisconnect = false)
            if (runCatching { ns.handshake(p.secret, true); ns.probe(PROBE_MS) }.isFailure) { ns.close(); continue } // authenticated but nothing comes back: stay on Bluetooth
            if (!currentCoroutineContext().isActive) { ns.close(); return }
            out.set(w to ns); current.close(); return
        }
    }
}

private const val PROBE_MS = 3000L
private const val QUIET_MS = 12_000L

/** Cancel-and-relaunch. Always launches on restart: a cancelled-but-still-unwinding job must not block the new one. */
class RestartableJob(private val scope: CoroutineScope, private val body: suspend () -> Unit) {
    private var job: Job? = null
    @Synchronized fun startIfIdle() { if (job?.isActive != true) job = scope.launch { body() } }
    @Synchronized fun restart() { job?.cancel(); job = scope.launch { body() } }
}
