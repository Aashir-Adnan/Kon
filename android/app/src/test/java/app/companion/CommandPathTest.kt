package app.companion

import app.companion.media.MediaModule
import app.companion.proto.CmdFail
import app.companion.proto.Ready
import app.companion.proto.Session
import app.companion.proto.Tracker
import app.companion.sounddeck.SoundDeckModule
import app.companion.transport.StreamConnection
import app.companion.ui.failText
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Phone side of the command path: what goes on the wire, and that a command with no effect is never silent. */
class CommandPathTest {
    private fun ready(raw: JSONObject = JSONObject()) = Ready(listOf("sounddeck", "media"), "connected", "t", 2, raw, ack = true, encrypted = true)

    @Test fun padAndMediaPayloadsMatchWhatTheDesktopParses() {
        val sent = mutableListOf<JSONObject>()
        val sd = SoundDeckModule(); sd.onReady(ready()) { sent += it }
        sd.press("sound-1", "b1"); sd.release("sound-1"); sd.activateBoard("b2")
        val (p, r, b) = sent
        assertEquals("command", p.getString("type")); assertEquals("sound.press", p.getString("command"))
        assertEquals("sound-1", p.getJSONObject("args").getString("soundId")); assertEquals("b1", p.getJSONObject("args").getString("boardId"))
        assertEquals(p.getJSONObject("args").getString("pressId"), r.getJSONObject("args").getString("pressId"))
        assertEquals("board.activate", b.getString("command")); assertEquals("b2", b.getJSONObject("args").getString("boardId"))
        assertEquals(3, sent.map { it.getString("id") }.toSet().size)

        sent.clear()
        val m = MediaModule(decode = { null }); m.onReady(ready()) { sent += it }
        m.toggle(); m.next(); m.setVolume(.25f)
        assertEquals(listOf("media.toggle", "media.next", "media.volume"), sent.map { it.getString("command") })
        assertTrue("media commands carry an id so the PC can answer", sent.all { it.optString("id").isNotEmpty() && it.getString("type") == "command" })
        assertEquals(.25, sent.last().getDouble("value"), 1e-6)
    }

    /** The PC reports `{"module":"core","type":"status","sounddeck":{"status":...}}`; the pad page must follow it. */
    @Test fun coreStatusReachesTheModules() {
        val sd = SoundDeckModule(); val m = MediaModule(decode = { null })
        val s = Session(StreamConnection(java.io.ByteArrayInputStream(ByteArray(0)), java.io.ByteArrayOutputStream()) {}, mapOf("sounddeck" to sd, "media" to m))
        s.dispatch(JSONObject("""{"module":"core","type":"status","sounddeck":{"status":"disabled"}}"""))
        assertEquals("disabled", sd.state.value.status)
        s.dispatch(JSONObject("""{"module":"core","type":"status","media":{"status":"unavailable"}}"""))
        assertFalse(m.state.value.supported)
    }

    @Test fun refusedUnansweredAndUnlinkedCommandsAreReported() {
        val fails = mutableListOf<CmdFail>()
        var t = 0L
        val sd = SoundDeckModule { fails += it }
        sd.press("x", null) // no link yet
        assertEquals(CmdFail.Why.NoLink, fails.single().why)

        val sent = mutableListOf<JSONObject>()
        sd.onReady(ready()) { sent += it }
        sd.press("x", null)
        sd.onMessage(JSONObject().put("type", "result").put("id", sent.last().getString("id")).put("ok", false).put("code", "unavailable"))
        assertEquals(CmdFail("sounddeck", "sound.press", CmdFail.Why.Refused, "unavailable"), fails.last())
        assertEquals(app.companion.R.string.cmd_sd_off, failText(fails.last(), "disabled"))
        assertEquals(app.companion.R.string.cmd_sd_down, failText(fails.last(), "not-running"))

        // quiet commands (release) are not reported; ok results are not either
        sd.release("x"); sd.onMessage(JSONObject().put("type", "result").put("id", sent.last().getString("id")).put("ok", false).put("code", "x"))
        sd.press("y", null); sd.onMessage(JSONObject().put("type", "result").put("id", sent.last().getString("id")).put("ok", true))
        assertEquals(2, fails.size)

        // no answer within 3 s
        val tr = Tracker("media", { fails += it }, now = { t })
        tr.sent("m1", "media.next"); t = 2000; tr.sweep(); assertEquals(2, fails.size)
        t = 3500; tr.sweep(); assertEquals(CmdFail("media", "media.next", CmdFail.Why.NoAnswer), fails.last())
        tr.sweep(); assertEquals(3, fails.size) // reported once
        assertEquals(app.companion.R.string.cmd_no_answer, failText(fails.last(), "connected"))
    }

    /** A v0.5.3 desktop never answers media commands: no false "PC did not answer" for it. */
    @Test fun mediaTimeoutsOnlyWithADesktopThatAnswers() {
        val fails = mutableListOf<CmdFail>()
        val old = MediaModule(decode = { null }, onFail = { fails += it }); old.onReady(ready()) {}
        assertFalse(old.tracker.timeouts)
        val new = MediaModule(decode = { null }, onFail = { fails += it }); new.onReady(ready(JSONObject().put("results", true))) {}
        assertTrue(new.tracker.timeouts)
        val sent = mutableListOf<JSONObject>()
        new.onReady(ready(JSONObject().put("results", true))) { sent += it }
        new.next(); new.onMessage(JSONObject().put("type", "result").put("id", sent.last().getString("id")).put("ok", false).put("code", "no-media-session"))
        assertEquals(app.companion.R.string.cmd_no_media, failText(fails.single(), "connected"))
    }
}
