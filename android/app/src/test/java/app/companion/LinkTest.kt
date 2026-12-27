package app.companion

import app.companion.media.MediaModule
import app.companion.proto.*
import app.companion.transport.StreamConnection
import app.companion.transport.TcpTransport
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.*
import java.util.Collections
import kotlin.concurrent.thread

private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
private fun unhex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
private fun await(ms: Long = 8000, what: String, cond: () -> Boolean) {
    val end = System.currentTimeMillis() + ms
    while (!cond()) { if (System.currentTimeMillis() > end) fail("timed out: $what"); Thread.sleep(20) }
}

class CryptoTest {
    @Test fun hkdfMatchesRfc5869Case1() {
        val okm = Crypto.hkdf(ByteArray(22) { 0x0b }, unhex("000102030405060708090a0b0c"), unhex("f0f1f2f3f4f5f6f7f8f9"), 42)
        assertEquals("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865", hex(okm))
    }

    /** Same vector as the desktop's protocol crate (interop_vector): both sides produce identical bytes. */
    @Test fun interopWithDesktop() {
        val cn = "A".repeat(22); val pn = "B".repeat(22)
        val s = Sealer(Crypto.keys(ByteArray(32) { 1 }, cn, pn).first)
        s.seal("x".toByteArray())
        assertEquals("0000001741fb9991f0cc208524a995b05c77af9e45c52f2b8a7e5a", hex(s.seal("""{"a":1}""".toByteArray())))
        assertEquals("L47f5Pr3Ojl4KK9yc4AtfZSezxZETbgW2a6TpTBj-AQ", Handshake.hmac(ByteArray(32) { 1 }, Crypto.authMsg(cn, pn)))
    }

    private fun pair(): Pair<Sealer, () -> Opener> { val (k, _) = Crypto.keys(ByteArray(32) { 5 }, "c", "p"); return Sealer(k) to { Opener(k) } }
    private fun Opener.open(f: ByteArray) = open(f.copyOfRange(0, 4), f.copyOfRange(4, f.size))

    @Test fun tamperedReplayedReorderedRejected() {
        val (seal, opener) = pair()
        val f0 = seal.seal("zero".toByteArray()); val f1 = seal.seal("one".toByteArray())
        assertFalse(String(f0, Charsets.ISO_8859_1).contains("zero"))
        assertThrows(IntegrityFailed::class.java) { opener().open(f0.clone().also { it[6] = (it[6].toInt() xor 1).toByte() }) } // tampered body
        assertThrows(IntegrityFailed::class.java) { opener().open(f0.clone().also { it[3] = (it[3].toInt() xor 1).toByte() }) } // tampered length (AAD)
        assertThrows(IntegrityFailed::class.java) { opener().open(f1) } // reordered
        val o = opener()
        assertEquals("zero", String(o.open(f0))); assertEquals("one", String(o.open(f1)))
        assertThrows(IntegrityFailed::class.java) { o.open(f0) } // replayed
        // the other direction's key does not open it (no reflection)
        assertThrows(IntegrityFailed::class.java) { Opener(Crypto.keys(ByteArray(32) { 5 }, "c", "p").second).open(f0) }
    }

    private val secret = ByteArray(32) { 9 }

    @Test fun v2HandshakeEncryptsAndWrongSecretFails() {
        val d = FakeDesktop(secret); val l = d.Listener("tcp")
        val c = l.transport().open()
        val h = Handshake.connect(c.input, c.output, secret, requireSecure = true)
        assertTrue(h.ready.encrypted && h.ready.ack); assertNotNull(h.seal)
        assertEquals("state", Framing.read(c.input, h.open).getString("type")) // later frames come through the channel
        val c2 = l.transport().open()
        assertThrows(IOException::class.java) { Handshake.connect(c2.input, c2.output, ByteArray(32) { 1 }, requireSecure = true) }
        d.close()
    }

    /** A PC that offers no encryption (a v0.4.x desktop, or someone in the middle stripping the offer). */
    private fun legacyPc(): StreamConnection {
        val toPhone = PipedOutputStream(); val phoneIn = PipedInputStream(toPhone, 1 shl 16)
        val toPc = PipedOutputStream(); val pcIn = PipedInputStream(toPc, 1 shl 16)
        thread(isDaemon = true) { runCatching {
            Framing.write(toPhone, JSONObject().put("module", "core").put("type", "challenge").put("nonce", "AAAA"))
            val a = Framing.read(pcIn)
            Framing.write(toPhone, JSONObject().put("module", "core").put("type", "ready").put("mac", Handshake.hmac(secret, a.getString("nonce"))))
        } }
        return StreamConnection(phoneIn, toPc)
    }

    @Test fun legacyHandshakeRefusedWhenSecureRequiredAllowedOnBluetooth() {
        val c = legacyPc()
        assertThrows(AuthFailed::class.java) { Handshake.connect(c.input, c.output, secret, requireSecure = true) }
        val b = legacyPc()
        assertFalse(Handshake.connect(b.input, b.output, secret, requireSecure = false).ready.encrypted)
    }
}

class PairingTest {
    @Test fun pairingQrWithAndWithoutTheOldWifiField() {
        val sec = B64.enc(ByteArray(32))
        assertEquals("AA:BB:CC:DD:EE:FF", Pairing.parse("""{"v":1,"name":"PC","bt":"AA:BB:CC:DD:EE:FF","secret":"$sec","lan":41731}""")!!.bt) // a 0.5.x QR still pairs
        assertEquals("PC", Pairing.parse("""{"v":1,"name":"PC","bt":"AA:BB:CC:DD:EE:FF","secret":"$sec"}""")!!.name)
        val st = PairingStore(fakePrefs())
        st.save(Pairing("PC", "AA:BB:CC:DD:EE:FF", ByteArray(32)))
        assertEquals("AA:BB:CC:DD:EE:FF", st.load()!!.bt)
        st.clear(); assertNull(st.load())
    }
}

class OutboxTest {
    private class Wire { val frames = Collections.synchronizedList(ArrayList<JSONObject>()); var broken = false }
    private fun session(w: Wire, ob: Outbox): Session {
        val out = object : OutputStream() {
            val buf = ByteArrayOutputStream()
            override fun write(b: Int) { if (w.broken) throw IOException("gone"); buf.write(b) }
            override fun write(b: ByteArray, off: Int, len: Int) { if (w.broken) throw IOException("gone"); buf.write(b, off, len) }
            override fun flush() { val b = buf.toByteArray(); buf.reset(); if (b.isNotEmpty()) w.frames += Framing.read(ByteArrayInputStream(b)) }
        }
        return Session(StreamConnection(ByteArrayInputStream(ByteArray(0)), out), emptyMap(), ob)
    }
    private fun cmd(n: Int) = JSONObject().put("type", "command").put("command", "c$n")

    @Test fun unackedCommandsReplayOnTheNextLinkWithTheSameMid() {
        var t = 0L
        val ob = Outbox(ttlMs = 10_000, exec = Direct) { t }
        val w1 = Wire(); val s1 = session(w1, ob)
        ob.attach(s1, acks = true)
        ob.send("media", cmd(1)); ob.send("media", cmd(2))
        val mids = w1.frames.map { it.getString("mid") }
        assertEquals(2, mids.toSet().size)
        ob.acked(mids[0]); ob.detach(s1)
        ob.send("media", cmd(3)) // no link: waits
        val w2 = Wire(); ob.attach(session(w2, ob), acks = true)
        assertEquals(listOf("c2", "c3"), w2.frames.map { it.getString("command") }) // in order, acked one not resent
        assertEquals(mids[1], w2.frames[0].getString("mid")) // same mid: the PC drops it if c2 already ran
        assertEquals(2, ob.pending())
    }

    @Test fun writeFailureKeepsTheCommandAndStaleOnesExpire() {
        var t = 0L
        val ob = Outbox(ttlMs = 1000, exec = Direct) { t }
        val w = Wire().apply { broken = true }; val s = session(w, ob)
        ob.attach(s, acks = true)
        ob.send("media", cmd(1)) // link dying: not lost
        assertEquals(1, ob.pending())
        t = 2000; ob.detach(s)
        ob.attach(session(Wire(), ob), acks = true) // too late: dropped, not fired seconds later
        assertEquals(0, ob.pending()); assertEquals(1, ob.dropped)
    }

    @Test fun oldDesktopWithoutAcksGetsPlainCommandsOnce() {
        val ob = Outbox(exec = Direct)
        val w = Wire(); ob.attach(session(w, ob), acks = false)
        ob.send("media", cmd(1))
        assertFalse(w.frames[0].has("mid")) // v0.4 desktops would pass an unknown field upstream
        assertEquals(0, ob.pending())
    }

    /** Taps call send on the UI thread; Android refuses a java.net write there (NetworkOnMainThreadException), so it must never happen on the caller. */
    @Test fun sendWritesOffTheCallersThread() {
        val writer = java.util.concurrent.atomic.AtomicReference<Thread>()
        val out = object : OutputStream() {
            override fun write(b: Int) { writer.compareAndSet(null, Thread.currentThread()) }
            override fun write(b: ByteArray, off: Int, len: Int) { writer.compareAndSet(null, Thread.currentThread()) }
        }
        val ob = Outbox()
        ob.attach(Session(StreamConnection(ByteArrayInputStream(ByteArray(0)), out), emptyMap(), ob), acks = true)
        ob.send("media", cmd(1))
        await(what = "written") { writer.get() != null }
        assertNotSame(Thread.currentThread(), writer.get())
    }

    private object Direct : java.util.concurrent.Executor { override fun execute(r: Runnable) = r.run() }
}

class FailoverTest {
    private val secret = ByteArray(32) { 3 }
    private val ctx = object : android.content.ContextWrapper(null) {}

    private fun manager(vararg ls: FakeDesktop.Listener): Pair<ConnectionManager, MutableList<LinkState>> {
        val st = PairingStore(fakePrefs()); st.save(Pairing("Studio-PC", "AA:BB:CC:DD:EE:FF", secret))
        val cm = ConnectionManager(ctx, st, graceMs = 3000)
        cm.transportsFor = { ls.map { it.transport() } }
        val seen = Collections.synchronizedList(ArrayList<LinkState>())
        thread(isDaemon = true) { var last: LinkState? = null; while (true) { val s = cm.state.value; if (s !== last) { seen += s; last = s }; Thread.sleep(2) } }
        cm.start()
        return cm to seen
    }
    private fun ConnectionManager.via() = (state.value as? LinkState.Connected)?.via
    private fun ConnectionManager.failsSeen(): MutableList<CmdFail> = Collections.synchronizedList(ArrayList<CmdFail>()).also { l ->
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { fails.collect { l += it } }
    }
    /** Cut the Bluetooth link now and let it come back after [ms] (the phone walked out of range and back). */
    private fun FakeDesktop.Listener.blip(ms: Long = 400) { down(); thread(isDaemon = true) { Thread.sleep(ms); up() } }

    @Test fun bluetoothDropsMidCommandReconnectsAndRunsOnce() {
        val d = FakeDesktop(secret); val bt = d.Listener("bluetooth")
        val (cm, seen) = manager(bt)
        await(what = "bluetooth") { cm.via() == "bluetooth" }
        await(what = "media state") { cm.media.state.value.available }
        var first = true
        d.cut = { _, _ -> if (first) { first = false; bt.blip(); FakeDesktop.Cut.BeforeRun } else FakeDesktop.Cut.None } // lost in flight: never ran
        val from = seen.size
        cm.media.next()
        await(what = "command ran") { d.executed.size == 1 }
        Thread.sleep(300)
        assertEquals("ran once", 1, d.executed.size)
        await(what = "acked") { cm.outbox.pending() == 0 }
        assertTrue("checklist must not flash during a quick reconnect", seen.drop(from).all { it is LinkState.Connected })
        assertTrue("module state kept across the reconnect", cm.media.state.value.title.isNotEmpty())
        d.close()
    }

    @Test fun ackLostAfterTheCommandRanIsNotRunTwice() {
        val d = FakeDesktop(secret); val bt = d.Listener("bluetooth")
        val (cm, _) = manager(bt)
        await(what = "bluetooth") { cm.via() == "bluetooth" }
        var first = true
        d.cut = { _, _ -> if (first) { first = false; bt.blip(); FakeDesktop.Cut.AfterRunBeforeAck } else FakeDesktop.Cut.None }
        cm.media.next()
        await(what = "replay acked") { cm.outbox.pending() == 0 } // replayed after the reconnect, PC acked the duplicate
        assertEquals(1, d.executed.size)
        d.close()
    }

    /** A tap while the link is reconnecting is queued, delivered once it is back, and not reported as unanswered. */
    @Test fun aCommandGivenWhileReconnectingIsDeliveredWithoutANotice() {
        val d = FakeDesktop(secret); val bt = d.Listener("bluetooth")
        val (cm, _) = manager(bt)
        await(what = "bluetooth") { cm.via() == "bluetooth" }
        await(what = "media state") { cm.media.state.value.available }
        val fails = cm.failsSeen()
        bt.blip(1500)
        await(what = "reconnecting") { cm.reconnecting.value }
        cm.media.next()
        await(what = "delivered after the reconnect") { d.executed.size == 1 }
        assertFalse(cm.reconnecting.value)
        Thread.sleep(600)
        assertTrue("no notice: $fails", fails.isEmpty())
        d.close()
    }

    /** Out of range for good: the queued tap is given up on and the user is told it did not reach the PC. */
    @Test fun aCommandQueuedWhenTheLinkIsGivenUpIsReportedAsNotSent() {
        val d = FakeDesktop(secret); val bt = d.Listener("bluetooth")
        val (cm, _) = manager(bt)
        await(what = "bluetooth") { cm.via() == "bluetooth" }
        await(what = "media state") { cm.media.state.value.available }
        val fails = cm.failsSeen()
        bt.down()
        await(what = "reconnecting") { cm.reconnecting.value }
        cm.media.next()
        await(what = "given up") { cm.state.value !is LinkState.Connected }
        await(what = "reported") { fails.any { it.why == CmdFail.Why.NoLink && it.command == "media.next" } }
        assertEquals(0, d.executed.size)
        d.close()
    }

    @Test fun afterAFailureBluetoothIsRetriedUntilItComesBack() {
        val d = FakeDesktop(secret); val bt = d.Listener("bluetooth").apply { down() }
        val (cm, _) = manager(bt)
        await(what = "failed") { cm.state.value is LinkState.Failed }
        val f = cm.state.value as LinkState.Failed
        assertEquals(Stage.Computer, f.stage); assertEquals(PcWhy.OutOfRange, pcWhy(f.detail))
        bt.up() // back in range: the retry loop finds it on its own
        await(what = "bluetooth") { cm.via() == "bluetooth" }
        assertFalse(cm.reconnecting.value)
        d.close()
    }

    /** While a dropped link is retried the state still says Connected; [ConnectionManager.reconnecting] tells the UI it is not live. */
    @Test fun aDroppedLinkIsFlaggedAsReconnectingUntilItIsBackOrGivenUp() {
        val d = FakeDesktop(secret); val bt = d.Listener("bluetooth")
        val (cm, _) = manager(bt)
        await(what = "bluetooth") { cm.state.value is LinkState.Connected }
        bt.down()
        await(what = "reconnecting") { cm.reconnecting.value }
        assertTrue(cm.state.value is LinkState.Connected) // grace: modules keep their state
        await(what = "given up") { cm.state.value !is LinkState.Connected }
        assertFalse(cm.reconnecting.value)
        d.close()
    }
}

/**
 * End to end against the real desktop core (companiond --mock) over loopback TCP. Run:
 *   desktop/target/debug/companiond --mock --dev-tcp 41800   (prints DEV PAIRING json)
 *   KON_E2E_PAIRING='<that json + "tcp":"127.0.0.1:41800">' ./gradlew --offline testDebugUnitTest --tests '*MockDesktopE2eTest*'
 * Skipped when KON_E2E_PAIRING is not set.
 */
class MockDesktopE2eTest {
    @Test fun encryptedSessionAckedCommandsAndMedia() {
        val json = System.getenv("KON_E2E_PAIRING"); assumeTrue("KON_E2E_PAIRING not set", json != null)
        val p = Pairing.parse(json!!)!!
        val media = MediaModule(); val ob = Outbox()
        val (h, port) = p.tcp!!.split(":")
        val s = Session(TcpTransport(h, port.toInt()).open(), mapOf("media" to media), ob)
        val r = s.handshake(p.secret, requireSecure = true)
        assertTrue(r.encrypted); assertTrue(r.ack); assertEquals(2, r.protocol)
        thread(isDaemon = true) { runCatching { s.pump {} } }
        await(what = "media state") { media.state.value.title == "Neon Tides" }
        media.next()
        await(what = "next track") { media.state.value.title == "Paper Lanterns" }
        await(what = "acked") { ob.pending() == 0 }
        s.close()
        // the legacy handshake is refused over TCP by the real desktop
        val c = TcpTransport(h, port.toInt()).open()
        assertThrows(IOException::class.java) {
            val ch = Framing.read(c.input)
            Framing.write(c.output, JSONObject().put("module", "core").put("type", "auth").put("nonce", B64.enc(ByteArray(16))).put("mac", Handshake.hmac(p.secret, ch.getString("nonce"))))
            Framing.read(c.input)
        }
    }
}
