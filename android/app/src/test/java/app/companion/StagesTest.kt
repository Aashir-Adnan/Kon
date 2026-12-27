package app.companion

import app.companion.proto.Ready
import org.junit.Assert.*
import org.junit.Test

class StagesTest {
    private val conn get() = LinkState.Connected("bluetooth", Ready(emptyList(), null, null, null, org.json.JSONObject()))
    private fun rows(link: LinkState, bt: Boolean = true, perm: Boolean = true, btRequired: Boolean = true) =
        buildChecklist("Studio-PC", btRequired, bt, perm, link)
    private fun List<StageRow>.statuses() = map { it.status }
    private val OK = StageStatus.Ok; private val NOW = StageStatus.Now; private val BAD = StageStatus.Bad; private val DIM = StageStatus.Dim

    @Test fun connectingAtComputer() = assertEquals(listOf(OK, OK, NOW, DIM), rows(LinkState.Connecting("bluetooth")).statuses())
    @Test fun connectingAtHandshake() = assertEquals(listOf(OK, OK, OK, NOW), rows(LinkState.Connecting("bluetooth", Stage.SecureLink)).statuses())
    @Test fun allPassWhenConnected() = assertTrue(rows(conn).all { it.status == OK })

    @Test fun bluetoothOffWinsOverEverything() {
        val r = rows(conn, bt = false, perm = false)
        assertEquals(listOf(BAD, DIM, DIM, DIM), r.statuses()); assertEquals(Fix.TurnOnBluetooth, r[0].fix)
    }
    @Test fun missingPermission() {
        val r = rows(LinkState.Connecting("bluetooth"), perm = false)
        assertEquals(listOf(OK, BAD, DIM, DIM), r.statuses()); assertEquals(Fix.GrantPermission, r[1].fix)
    }
    @Test fun computerNotFoundKeepsDetail() {
        val r = rows(LinkState.Failed("Can't reach the PC", "bluetooth: connect timed out"))
        assertEquals(listOf(OK, OK, BAD, DIM), r.statuses())
        assertEquals("Studio-PC not found", r[2].reason); assertEquals(Fix.Retry, r[2].fix); assertEquals("bluetooth: connect timed out", r[2].detail)
    }
    @Test fun rejectedPairingOffersPairAgain() {
        val r = rows(LinkState.Failed("Pairing rejected. Pair again.", "bluetooth: auth failed", Stage.SecureLink, true))
        assertEquals(listOf(OK, OK, OK, BAD), r.statuses()); assertEquals(Fix.PairAgain, r[3].fix)
    }
    @Test fun handshakeErrorWithoutRejectionIsRetry() {
        val r = rows(LinkState.Failed("Can't reach the PC", null, Stage.SecureLink, false))
        assertEquals(Fix.Retry, r[3].fix); assertEquals("Secure link failed", r[3].reason)
    }
    @Test fun soundDeckNeverGatesTheLink() = assertTrue(rows(conn).none { it.status == BAD }) // Sound Deck Studio is optional
    @Test fun usbSkipsBluetoothChecks() = assertEquals(listOf(OK, OK, NOW, DIM),
        rows(LinkState.Connecting("usb"), bt = false, perm = false, btRequired = false).statuses())

    // Wi-Fi path: Network row replaces Bluetooth + Permission, so the list still fits landscape
    private fun stages(r: List<StageRow>) = r.map { it.stage }
    @Test fun wifiPathRows() {
        val r = rows(LinkState.Connecting("wifi", Stage.Network), bt = false, btRequired = false)
        assertEquals(listOf(Stage.Network, Stage.Computer, Stage.SecureLink), stages(r))
        assertEquals(listOf(NOW, DIM, DIM), r.statuses())
        assertEquals(listOf(Stage.Bluetooth, Stage.Permission, Stage.Computer, Stage.SecureLink), stages(rows(LinkState.Connecting("bluetooth"))))
    }
    @Test fun wifiFailureReasons() {
        fun f(k: app.companion.transport.NetFail.Kind, st: Stage) = rows(LinkState.Failed("Can't reach the PC", "wifi: x", st, wifi = k), btRequired = false)
        val notOn = f(app.companion.transport.NetFail.Kind.NotOnNetwork, Stage.Network)
        assertEquals("Not on Wi-Fi", notOn[0].reason); assertEquals(BAD, notOn[0].status)
        assertEquals("Studio-PC not on this Wi-Fi", f(app.companion.transport.NetFail.Kind.PcNotFound, Stage.Network)[0].reason)
        val fw = f(app.companion.transport.NetFail.Kind.Refused, Stage.Computer)
        assertEquals(listOf(OK, BAD, DIM), fw.statuses()); assertEquals("Blocked by Studio-PC's firewall", fw[1].reason)
        val auth = rows(LinkState.Failed("Pairing rejected. Pair again.", "wifi: auth failed", Stage.SecureLink, true, wifi = null), btRequired = false)
        assertEquals(Fix.PairAgain, auth.first { it.stage == Stage.SecureLink }.fix)
    }
    @Test fun connectedOverWifiPassesWithBluetoothOff() {
        val c = LinkState.Connected("wifi", Ready(emptyList(), null, null, null, org.json.JSONObject()))
        assertTrue(rows(c, bt = false, perm = false, btRequired = false).all { it.status == OK })
    }

    @Test fun wifiFailureShowsEvenWithBluetoothOff() {
        val r = buildChecklist("PC", true, false, true, LinkState.Failed("x", "wifi: refused", Stage.Computer, wifi = app.companion.transport.NetFail.Kind.Refused))
        val bad = r.single { it.status == StageStatus.Bad }
        assertEquals(Stage.Computer, bad.stage); assertTrue(bad.reason!!.contains("firewall"))
    }
}
