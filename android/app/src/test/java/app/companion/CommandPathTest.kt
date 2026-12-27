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

        // no answer within 5 s
        val tr = Tracker("media", { fails += it }, now = { t })
        tr.sent("m1", "media.next"); t = 4000; tr.sweep(); assertEquals(2, fails.size)
        t = 5500; tr.sweep(); assertEquals(CmdFail("media", "media.next", CmdFail.Why.NoAnswer), fails.last())
        tr.sweep(); assertEquals(3, fails.size) // reported once
        assertEquals("never left the phone", app.companion.R.string.cmd_not_sent, failText(fails.last(), "connected"))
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

    /** Reconnect time is not answer time: a command waits through a dropped link without a "PC did not answer". */
    @Test fun theTimeoutClockStopsWhileTheLinkIsReconnecting() {
        val fails = mutableListOf<CmdFail>(); var t = 0L
        val tr = Tracker("sounddeck", { fails += it }, now = { t })
        tr.sent("c1", "sound.press")
        t = 3000; tr.hold()                       // link dropped after 3 s
        t = 9000; tr.hold(); tr.sent("c2", "sound.play") // still down; a tap queued meanwhile
        t = 10_000; tr.sweep()                    // back: c1 has 3 s, c2 0 s of live time
        assertTrue(fails.isEmpty())
        t = 12_500; tr.sweep()                    // c1: 5.5 s live
        assertEquals(CmdFail("sounddeck", "sound.press", CmdFail.Why.NoAnswer), fails.single())
        t = 15_500; tr.sweep()                    // c2: 5.5 s live
        assertEquals("sound.play", fails.last().command)
        tr.sent("c3", "sound.press"); tr.clear()  // the link is given up with c3 open
        assertEquals(CmdFail("sounddeck", "sound.press", CmdFail.Why.NoLink), fails.last())
    }

    /** A board of pictures must not queue ahead of a press: at most two are fetched at once. */
    @Test fun picturesAreFetchedTwoAtATime() {
        val sent = mutableListOf<JSONObject>()
        val sd = SoundDeckModule(); sd.onReady(ready()) { synchronized(sent) { sent += it } }
        val sounds = org.json.JSONArray((1..8).map { JSONObject().put("id", "s$it").put("title", "t").put("hasImage", true) })
        sd.onMessage(JSONObject().put("type", "welcome").put("state", JSONObject().put("library", JSONObject().put("activeBoardId", "b").put("boards",
            org.json.JSONArray().put(JSONObject().put("id", "b").put("name", "B").put("sounds", sounds))))))
        fun images() = synchronized(sent) { sent.filter { it.getString("command") == "sound.image" } }
        assertEquals(2, images().size)
        sd.press("s1", null)
        assertEquals("a press goes out at once", "sound.press", sent.last().getString("command"))
        sd.onMessage(JSONObject().put("type", "result").put("id", images()[0].getString("id")).put("ok", true).put("data", JSONObject().put("image", JSONObject.NULL)))
        assertEquals(3, images().size)
        assertEquals((1..3).map { "s$it" }, images().map { it.getJSONObject("args").getString("soundId") })
    }

    /** The notice and the diagnostics list say how far a command got: not sent, sent but not acked, acked but no result. */
    @Test fun unansweredCommandsSayWhichStepFailed() {
        val fails = mutableListOf<CmdFail>(); var t = 0L
        val log = app.companion.proto.CmdLog()
        val tr = Tracker("media", { fails += it }, now = { t }).also { it.log = log }
        tr.sent("a", "media.next"); tr.sent("b", "media.prev"); tr.sent("c", "media.toggle")
        tr.step("b", app.companion.proto.Outbox.Step.Sent)
        tr.step("c", app.companion.proto.Outbox.Step.Sent); tr.step("c", app.companion.proto.Outbox.Step.Acked)
        t = 6000; tr.sweep()
        assertEquals(app.companion.R.string.cmd_not_sent, failText(fails.single(), "connected")) // one notice per sweep: the oldest
        assertEquals(listOf("no answer (acked)", "no answer (sent)", "no answer (not sent)"), log.list.value.map { it.step })
        assertEquals(app.companion.R.string.cmd_not_acked, failText(CmdFail("media", "x", CmdFail.Why.NoAnswer, step = app.companion.proto.Outbox.Step.Sent), "connected"))
        assertEquals(app.companion.R.string.cmd_no_answer, failText(CmdFail("media", "x", CmdFail.Why.NoAnswer, step = app.companion.proto.Outbox.Step.Acked), "connected"))
        assertEquals(app.companion.R.string.cmd_link_lost, failText(CmdFail("media", "x", CmdFail.Why.NoLink, step = app.companion.proto.Outbox.Step.Sent), "connected"))
    }

    @Test fun diagnosticsTextNamesTheLinkAndEveryCommandStep() {
        val ready = Ready(listOf("media"), null, "0.5.6", 2, JSONObject(), ack = true, encrypted = true)
        val l = app.companion.ui.diagLines(app.companion.LinkState.Connected("wifi", ready), false, 120, 80, mapOf("bluetooth" to "connect timed out"),
            listOf(app.companion.proto.CmdEntry("m1", "media", "media.next", 1000, "ok", 1042)))
        assertEquals("Link: wifi (up, ping answered) · encrypted · PC 0.5.6", l[0])
        assertTrue(l.contains("Bytes: sent 80, received 120")); assertTrue(l.contains("Last bluetooth problem: connect timed out"))
        assertTrue(l.contains("  media.next: ok in 42 ms"))
    }
}
