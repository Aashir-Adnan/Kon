package app.companion

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.companion.proto.Framing
import app.companion.proto.Outbox
import app.companion.proto.Session
import app.companion.transport.StreamConnection
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * "PC did not answer" while the PC's state still arrives: a tap reaches the socket write on the UI thread, and
 * Android refuses java.net I/O there. A Wi-Fi (or dev TCP) link is a java.net socket; Bluetooth's is not.
 * Runs on a device: the thread policy that throws only exists in a real app process.
 */
@RunWith(AndroidJUnit4::class)
class MainThreadWriteTest {
    private fun link(): Pair<Socket, LinkedBlockingQueue<JSONObject>> {
        val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        val got = LinkedBlockingQueue<JSONObject>()
        thread(isDaemon = true) { server.accept().use { s -> runCatching { while (true) got += Framing.read(s.getInputStream()) } } }
        return Socket(server.inetAddress, server.localPort) to got
    }
    private fun onMain(f: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(f)
    private fun cmd() = JSONObject().put("type", "command").put("id", "m1").put("command", "media.next")

    /** What v0.5.5 did (Outbox wrote on the caller's thread): the write is refused, so the command never leaves the phone. */
    @Test fun aSocketWriteOnTheUiThreadIsRefused() {
        val (sock, got) = link()
        val s = Session(StreamConnection(sock.getInputStream(), sock.getOutputStream()), emptyMap())
        var err: Throwable? = null
        onMain { err = runCatching { s.send("media", cmd()) }.exceptionOrNull() }
        assertTrue("expected NetworkOnMainThreadException, got $err", err is android.os.NetworkOnMainThreadException)
        assertNull("nothing reached the PC", got.poll(500, TimeUnit.MILLISECONDS))
    }

    /** Now: the outbox writes on its own thread, so a tap from the UI thread reaches the PC. */
    @Test fun theOutboxDeliversATapMadeOnTheUiThread() {
        val (sock, got) = link()
        val ob = Outbox()
        val s = Session(StreamConnection(sock.getInputStream(), sock.getOutputStream()), emptyMap(), ob)
        ob.attach(s, acks = true)
        onMain { ob.send("media", cmd()) }
        val m = got.poll(3, TimeUnit.SECONDS)
        assertNotNull("command never reached the PC", m)
        assertEquals("media.next", m!!.getString("command"))
    }
}
