package app.companion

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import app.companion.transport.BtErrors
import app.companion.proto.AuthFailed
import app.companion.proto.CmdFail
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
import app.companion.transport.BluetoothTransport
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
    data class Failed(val reason: String, val detail: String? = null, val stage: Stage = Stage.Computer, val repair: Boolean = false) : LinkState
}

/**
 * Keeps one authenticated session alive. Order: dev TCP (if the pairing has one), USB when attached, Bluetooth.
 * When a link drops it tries again at once, then with backoff. Module state and queued commands survive a quick
 * reconnect: modules only hear onDisconnected once no link came back within [graceMs], and commands go through
 * [outbox] (acked, replayed, deduped).
 */
class ConnectionManager(private val ctx: Context, private val store: PairingStore, private val graceMs: Long = 6000) {
    private val _fails = MutableSharedFlow<CmdFail>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** Commands that had no effect (refused, unanswered, no link): the UI shows each as a short notice. */
    val fails: SharedFlow<CmdFail> = _fails
    val soundDeck = SoundDeckModule { _fails.tryEmit(it) }
    val media = MediaModule(onFail = { _fails.tryEmit(it) })
    val claudeNotifier = ClaudeNotifier(ctx)
    val claude = ClaudeModule(onAlert = { claudeNotifier.show(it) })
    val launch = LaunchModule()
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
    internal val outbox = Outbox()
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

    private class Fail(val reason: String, val detail: String?, val stage: Stage, val repair: Boolean)

    private suspend fun loop() {
        var backoff = 1000L
        while (currentCoroutineContext().isActive) {
            val p = store.load()
            if (p == null) { endLink(); _state.value = LinkState.NotPaired; delay(1000); continue }
            val ts = candidates(p)
            var best: Fail? = if (ts.isEmpty()) Fail("No USB, Bluetooth permission or address", noTransportDetail(p), Stage.Computer, false) else null
            var lastVia: String? = null
            for (t in ts) {
                if (_state.value !is LinkState.Failed) show(LinkState.Connecting(t.name)) // a silent retry must not flip the checklist to "in progress" and back (blink)
                var reached = Stage.Computer
                var fail: Fail? = null
                try {
                    val c = t.open()
                    reached = Stage.SecureLink; if (_state.value !is LinkState.Failed) show(LinkState.Connecting(t.name, reached))
                    if (!currentCoroutineContext().isActive) { c.close(); throw CancellationException() }
                    val ss = Session(c, modules, outbox, notifyDisconnect = false)
                    session = ss
                    ss.handshake(p.secret, t.requireSecure)
                    try { ss.pump { r -> connected(t.name, r) } } catch (e: Exception) { Log.i("KonLink", "${t.name} link ended: $e") }
                    lastVia = t.name
                } catch (e: CancellationException) { throw e }
                catch (e: AuthFailed) { fail = Fail("Pairing rejected. Pair again.", "${t.name}: auth failed", Stage.SecureLink, true); Log.w("KonLink", fail.detail, e) }
                catch (e: Exception) { fail = Fail("Can't reach the PC", "${t.name}: ${BtErrors.describe(e)}", reached, false); Log.w("KonLink", "${fail.detail} ($e)") } // try next transport
                finally { session = null }
                if (lastVia != null) break
                fail?.let { f -> if (best == null || f.stage.ordinal > best!!.stage.ordinal) best = f } // furthest stage wins; ties keep the preferred transport
            }
            currentCoroutineContext().ensureActive() // a restart() during a blocking connect must not overwrite its fresh state
            if (lastVia != null) { backoff = 1000L; startGrace(lastVia); continue } // dropped: try again right away
            val f = best!!
            show(LinkState.Failed(f.reason, f.detail, f.stage, f.repair))
            // a dropped link is retried quickly until its grace runs out (queued taps are waiting on it), then with backoff
            if (_reconnecting.value) delay(500) else { delay(backoff); backoff = (backoff * 2).coerceAtMost(8000) }
        }
    }
}

/** Cancel-and-relaunch. Always launches on restart: a cancelled-but-still-unwinding job must not block the new one. */
class RestartableJob(private val scope: CoroutineScope, private val body: suspend () -> Unit) {
    private var job: Job? = null
    @Synchronized fun startIfIdle() { if (job?.isActive != true) job = scope.launch { body() } }
    @Synchronized fun restart() { job?.cancel(); job = scope.launch { body() } }
}
