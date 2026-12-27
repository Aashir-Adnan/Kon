package app.companion

import app.companion.match.MatchModule
import app.companion.proto.Ready
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MatchModuleTest {
    private fun st(running: Boolean, phase: String, ready: String? = null) =
        JSONObject("""{"type":"state","running":$running,"phase":"$phase","ready":${ready ?: "null"}}""")

    @Test fun alertsOnceWhenReadyCheckStartsAndClearsWhenItEnds() {
        var found = 0; var over = 0
        val m = MatchModule({ found++ }, { over++ })
        m.onReady(Ready(listOf("match"), null, "t", 1, JSONObject().put("match", JSONObject().put("status", "connected")))) {}
        assertTrue(m.state.value.supported)
        m.onMessage(st(true, "Matchmaking")); assertEquals(0, found)
        m.onMessage(st(true, "ReadyCheck", """{"state":"InProgress","timer":7.2,"response":"None"}"""))
        assertEquals(1, found); assertTrue(m.state.value.matchFound); assertEquals(8, m.state.value.timer)
        m.onMessage(st(true, "ReadyCheck", """{"state":"InProgress","timer":6.0,"response":"Accepted"}"""))
        assertEquals(1, found); assertEquals("Accepted", m.state.value.response); assertEquals(0, over)
        m.onMessage(st(true, "ChampSelect")); assertEquals(1, over); assertNull(m.state.value.timer)
    }

    /** Regression (0.5.8: no Accept during a match found): the desktop's JSON at the very start of a ready check, timer 0.0 (it counts up). */
    @Test fun acceptIsLiveForARealReadyCheckStartingAtTimerZero() {
        val sent = mutableListOf<JSONObject>()
        val m = MatchModule()
        m.onReady(Ready(listOf("match"), null, "t", 1, JSONObject().put("match", JSONObject().put("status", "connected")))) { sent += it }
        m.onMessage(JSONObject("""{"type":"state","running":true,"phase":"ReadyCheck","ready":{"state":"InProgress","timer":0.0,"response":"None"}}"""))
        assertTrue(m.state.value.canAnswer)
        m.onMessage(JSONObject("""{"type":"state","running":true,"phase":"ReadyCheck","ready":{"state":"InProgress","timer":3.0,"response":"None"}}"""))
        assertTrue(m.state.value.canAnswer)
        m.accept(); assertEquals(listOf("match.accept"), sent.map { it.getString("command") })
        // phase arrived but the ready check not yet: not answerable, nothing is faked
        m.onMessage(JSONObject("""{"type":"state","running":true,"phase":"ReadyCheck","ready":null}"""))
        assertFalse(m.state.value.canAnswer)
    }

    @Test fun findMatchOnlyInTheLobbyAndOnlyOnTap() {
        val sent = mutableListOf<JSONObject>()
        val m = MatchModule()
        m.onReady(Ready(listOf("match"), null, "t", 1, JSONObject().put("match", JSONObject().put("status", "connected")))) { sent += it }
        m.onMessage(st(true, "Lobby"))
        assertTrue(m.state.value.canFind); assertTrue(sent.isEmpty())   // offered, never sent by itself
        m.find(); assertEquals(listOf("match.find"), sent.map { it.getString("command") })
        for (ph in listOf("None", "Matchmaking", "ReadyCheck", "InProgress")) { m.onMessage(st(true, ph)); assertFalse(ph, m.state.value.canFind); m.find() }
        assertEquals(1, sent.size)
        m.onMessage(st(false, "Lobby")); assertFalse(m.state.value.canFind)  // League closed
        m.onMessage(JSONObject("""{"type":"result","command":"match.find","ok":false,"code":"refused"}"""))
        assertEquals("refused", m.state.value.answerError); assertNull(m.state.value.answerReason)
        m.onMessage(JSONObject("""{"type":"result","command":"match.find","ok":false,"code":"refused","reason":"Pick a queue first"}"""))
        assertEquals("Pick a queue first", m.state.value.answerReason) // the client's own words
    }

    @Test fun championSelectDraftAndAramParseFromTheDesktopJson() {
        val m = MatchModule()
        m.onMessage(JSONObject("""{"type":"champs","names":{"103":"Ahri","238":"Zed"}}"""))
        m.onMessage(JSONObject("""{"type":"state","running":true,"phase":"ChampSelect","ready":null,"champ":{"mode":"draft","phase":"ban_pick","timer":27,"me":103,
            "turn":{"action":1,"kind":"ban","champion":0},"mine":[[0,0],[2,103]],"theirs":[],"bansMine":[238],"bansTheirs":[],"bench":[],"rerolls":0,"avail":[1,103,238]}}"""))
        val c = m.state.value.champ!!
        assertTrue(c.myTurn); assertEquals("ban", c.turnKind); assertEquals(1, c.turnAction); assertEquals(listOf(1, 103, 238), c.avail)
        assertEquals(listOf(0 to 0, 2 to 103), c.mine); assertEquals(listOf(238), c.bansMine); assertEquals(27, c.timer)
        assertEquals("Ahri", m.state.value.names[103])                       // names survive state messages
        m.onMessage(JSONObject("""{"type":"state","running":true,"phase":"ChampSelect","ready":null,"champ":{"mode":"aram","phase":"ban_pick","timer":14,"me":103,
            "turn":null,"mine":[[1,103]],"theirs":[],"bansMine":[],"bansTheirs":[],"bench":[11,22],"rerolls":2,"avail":[]}}"""))
        val a = m.state.value.champ!!
        assertTrue(a.aram); assertFalse(a.myTurn); assertEquals(listOf(11, 22), a.bench); assertEquals(2, a.rerolls)
        m.onMessage(st(true, "InProgress")); assertNull(m.state.value.champ)  // gone when champ select ends
        assertEquals("Ahri", m.state.value.names[103])
    }

    private val png = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==") // 1x1

    private fun champModule(sent: MutableList<JSONObject>): MatchModule {
        val m = MatchModule()
        m.onReady(Ready(listOf("match"), null, "t", 1, JSONObject().put("match", JSONObject().put("status", "connected")))) { sent += it }
        return m
    }

    @Test fun portraitsAreAskedForOnceAcceptedOnlyWhenSmallAndKeptWithinTheCap() {
        val sent = mutableListOf<JSONObject>()
        val m = champModule(sent)
        val s = """{"type":"state","running":true,"phase":"ChampSelect","ready":null,"champ":{"mode":"aram","phase":"ban_pick","timer":14,"me":103,"turn":null,"mine":[[0,103],[1,51]],
            "theirs":[],"bansMine":[],"bansTheirs":[],"bench":[11,22],"rerolls":1,"trades":[[7,1,"available"],[8,2,"received"]],"avail":[]}}"""
        m.onMessage(JSONObject(s)); m.onMessage(JSONObject(s))
        val asks = sent.filter { it.getString("command") == "match.portrait" }
        assertEquals(1, asks.size)                                                 // once per id, bench first
        assertEquals(listOf(11, 22, 103, 51), List(4) { asks[0].getJSONArray("ids").getInt(it) })
        assertEquals(listOf("available", "received"), m.state.value.champ!!.trades.map { it.state })
        val b64 = java.util.Base64.getEncoder().encodeToString(png)
        m.onMessage(JSONObject("""{"type":"portrait","id":11,"hash":"0123456789abcdef","w":1,"h":1,"png":"$b64"}"""))
        assertEquals(1, m.state.value.portraits.size)
        m.onMessage(JSONObject("""{"type":"portrait","id":22,"hash":"zz","w":1,"h":1,"png":"$b64"}"""))              // bad hash
        m.onMessage(JSONObject("""{"type":"portrait","id":23,"hash":"0123456789abcdef","png":"bm90IGEgcG5n"}"""))     // not a PNG
        m.onMessage(JSONObject("""{"type":"portrait","id":24,"hash":"0123456789abcdef","png":"${java.util.Base64.getEncoder().encodeToString(ByteArray(30_000) { 1 })}"}""")) // too big
        m.onMessage(JSONObject("""{"type":"portrait","id":25,"missing":true}"""))
        assertEquals(setOf(11), m.state.value.portraits.keys)
        for (i in 1..250) m.onMessage(JSONObject("""{"type":"portrait","id":${1000 + i},"hash":"0123456789abcdef","png":"$b64"}"""))
        assertEquals(200, m.state.value.portraits.size)                            // least recently used dropped
        assertNull(m.state.value.portraits[11])
        m.onMessage(st(true, "InProgress")); assertTrue(m.state.value.portraits.isNotEmpty()) // pictures outlive the screen
    }

    @Test fun championSelectTapsSendOneCommandEachAndNothingOutsideChampSelect() {
        val sent = mutableListOf<JSONObject>()
        val m = champModule(sent)
        m.hover(103); m.lock(); m.swap(22); m.reroll(); m.trade(7, "request")
        assertTrue(sent.isEmpty())                                                  // lobby: nothing goes out
        m.onMessage(JSONObject("""{"type":"state","running":true,"phase":"ChampSelect","ready":null,"champ":{"mode":"draft","phase":"ban_pick","timer":9,"me":0,"turn":{"action":3,"kind":"pick","champion":0},"mine":[],"theirs":[],"bansMine":[],"bansTheirs":[],"bench":[],"rerolls":0,"trades":[],"avail":[]}}"""))
        sent.clear()
        m.hover(103); m.lock(); m.swap(22); m.reroll(); m.trade(7, "request")
        assertEquals(listOf("match.champ.hover", "match.champ.lock", "match.champ.swap", "match.champ.reroll", "match.trade"), sent.map { it.getString("command") })
        assertEquals(103, sent[0].getInt("champion")); assertEquals(22, sent[2].getInt("champion"))
        assertEquals(7, sent[4].getInt("id")); assertEquals("request", sent[4].getString("op"))
        m.onMessage(JSONObject("""{"type":"result","command":"match.trade","ok":false,"code":"refused","reason":"Trade is not available"}"""))
        assertEquals("Trade is not available", m.state.value.answerReason)         // the client's reason reaches the phone
    }

    @Test fun queueClockStartsWhenTheQueueStartsAndStopsWhenItEnds() {
        val m = MatchModule()
        m.onMessage(st(true, "Lobby")); assertNull(m.state.value.queuedAt)
        m.onMessage(st(true, "Matchmaking")); val t0 = m.state.value.queuedAt
        assertNotNull(t0)
        m.onMessage(st(true, "Matchmaking")); assertEquals(t0, m.state.value.queuedAt) // same queue: the clock keeps running
        m.onMessage(st(true, "ReadyCheck")); assertNull(m.state.value.queuedAt)
    }

    @Test fun leagueClosedAndLinkLossAreStatesNotErrors() {
        var over = 0
        val m = MatchModule({}, { over++ })
        m.onMessage(st(true, "ReadyCheck"))
        m.onMessage(st(false, "None"))
        assertFalse(m.state.value.running); assertEquals(1, over)
        m.onMessage(st(true, "ReadyCheck")); m.onDisconnected()
        assertFalse(m.state.value.matchFound); assertEquals(2, over)
    }

    @Test fun oldPcWithoutTheModuleIsUnsupported() {
        val m = MatchModule()
        m.onReady(Ready(listOf("sounddeck"), null, "t", 1, JSONObject())) {}
        assertFalse(m.state.value.supported)
    }

    @Test fun answersOnlyOnTapAndOnlyWhilePending() {
        val sent = mutableListOf<JSONObject>()
        val m = MatchModule()
        m.onReady(Ready(listOf("match"), null, "t", 1, JSONObject().put("match", JSONObject().put("status", "connected")))) { sent += it }
        m.accept(); m.decline()                       // no ready check: nothing sent
        m.onMessage(st(true, "Matchmaking")); m.accept()
        assertTrue(sent.isEmpty())
        m.onMessage(st(true, "ReadyCheck", """{"state":"InProgress","timer":7.0,"response":"None"}"""))
        assertTrue(sent.isEmpty())                    // a match found never answers by itself
        m.accept()
        assertEquals(listOf("match.accept"), sent.map { it.getString("command") })
        m.onMessage(st(true, "ReadyCheck", """{"state":"InProgress","timer":6.0,"response":"Accepted"}"""))
        m.accept(); m.decline()                       // already answered
        assertEquals(1, sent.size)
        m.onMessage(JSONObject("""{"type":"result","command":"match.accept","ok":false,"code":"not-pending"}"""))
        assertEquals("not-pending", m.state.value.answerError)
        m.onMessage(st(true, "ReadyCheck", """{"state":"Invalid","timer":9.0,"response":"None"}"""))
        m.decline(); assertEquals(1, sent.size)       // the client says the check is over
    }
}

class LeagueViewTest {
    private fun v(running: Boolean, phase: String, resp: String? = null, timer: Int? = null, supported: Boolean = true) =
        app.companion.ui.leagueView(app.companion.match.MatchState(supported, running, phase, timer, resp))

    @Test fun honestStatesNotErrors() {
        assertEquals(app.companion.R.string.lg_closed_t, v(false, "None").title)
        assertEquals(app.companion.R.string.lg_update_t, v(false, "None", supported = false).title)
        assertEquals(app.companion.R.string.lg_queue_t, v(true, "Matchmaking").title)
        assertEquals(app.companion.R.string.lg_found_t, v(true, "ReadyCheck", "None", 8).title)
        assertEquals(app.companion.R.string.lg_accepted_t, v(true, "ReadyCheck", "Accepted", 6).title)
        assertEquals(app.companion.R.string.lg_game_t, v(true, "InProgress").title)
        assertEquals(app.companion.R.string.lg_over_t, v(true, "EndOfGame").title)
        assertEquals(app.companion.R.string.lg_idle_t, v(true, "None").title)
    }

    @Test fun pageIsRegisteredBeforeGarageAndFakeableWithDefaults() {
        val ids = app.companion.ui.HomePages.map { it.id }
        assertEquals(ids.size - 2, ids.indexOf("league"))
        assertEquals("league", app.companion.ui.HomePages.first { it.id == "league" }.id)
    }
}
