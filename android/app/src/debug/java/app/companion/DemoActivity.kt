package app.companion

import android.graphics.Bitmap
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.Surface
import app.companion.claude.*
import app.companion.match.MatchState
import app.companion.media.MediaState
import app.companion.media.dominantColor
import app.companion.sounddeck.*
import app.companion.ui.*
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId

/**
 * Debug-only: the connected home with fake data (12 pads, 4 playing; a track on the TV) for screenshots and
 * frame-time measurement: adb shell am start -n app.companion/.DemoActivity [--ei page 0|1|2].
 * `--es s <Name>` renders one designed state instead (Name = a Pv* preview in ui/Previews.kt, e.g. PvSdDown).
 * Each page carries its id as a resource-id and every action logs `KonProbe: hit <page>:<control>`: android/tools/input_check.py reads both.
 */
@OptIn(ExperimentalComposeUiApi::class)
class DemoActivity : ComponentActivity() {
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) hideSystemBars() }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hideSystemBars()
        // Real connected path without the QR: `--es pair '<pairing json with "tcp":"127.0.0.1:41800">'` (adb reverse tcp:41800 tcp:41800).
        intent.getStringExtra("pair")?.let { j ->
            Pairing.parse(j)?.let { (application as App).store.run { save(it); onboarded = true } }
            startActivity(android.content.Intent(this, MainActivity::class.java)); finish(); return
        }
        val pv = intent.getStringExtra("s")?.let { PREVIEWS[it] }
        if (pv != null) { setContent { pv() }; return }
        val names = listOf("Airhorn", "Applause", "Rimshot", "Trombone", "Boom", "Dramatic", "Crickets", "Bruh", "Ding", "Laugh", "Drumroll", "Tada")
        val sounds = names.map { Sound(it, it, "", false) }
        val t = System.currentTimeMillis()
        val idle = intent.getStringExtra("idle")?.split(",").orEmpty().toSet() // --es idle deckdown,deckoff,media,hooks,claude,launch (league: --es match closed)
        val deck = DeckState(status = if ("deckdown" in idle) "not-running" else if ("deckoff" in idle) "disabled" else "connected", boards = listOf(Board("a", "Stream", "#F2735B", sounds), Board("b", "Memes", "#9B7BF0", sounds.take(3))), activeBoardId = "a",
            voices = sounds.take(4).mapIndexed { i, s -> Voice(s.id, t, 4000L + i * 700, i % 2 == 0) })
        val cover = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888).apply { // pink-to-violet stand-in cover
            for (y in 0 until 160) for (x in 0 until 160) setPixel(x, y, android.graphics.Color.rgb(232 - x / 3, 106 + y / 4, 168 + x / 4)) }
        val px = IntArray(160 * 160).also { cover.getPixels(it, 0, 160, 0, 0, 160, 160) }
        val media = MediaState(available = "media" !in idle, playing = true, title = "Neon Tides", artist = "Aria Vale", volume = .62f, cover = cover, glow = dominantColor(px))
        val now = System.currentTimeMillis()
        val claude = ClaudeState(sessions = listOf(ClaudeSession("1", "Companion-App", ClaudeKind.Working, "Edit", now - 71_000), ClaudeSession("2", "sound-deck-studio", ClaudeKind.Waiting, null, now - 24_000),
            ClaudeSession("3", "website", ClaudeKind.Finished, null, now - 300_000)).let { if (intent.getBooleanExtra("noclaude", false) || "hooks" in idle || "claude" in idle) emptyList() else it }, hooks = if ("hooks" in idle) "not-installed" else "installed")
        val matchDemo = when (intent.getStringExtra("match")) { // --es match closed|lobby|queue|found|accepted|game
            "closed" -> MatchState(); "lobby" -> MatchState(running = true, phase = "Lobby");
            "cban", "cpick" -> MatchState(running = true, phase = "ChampSelect", portraits = demoPortraits(), names = mapOf(1 to "Annie", 11 to "Master Yi", 22 to "Ashe", 51 to "Caitlyn", 53 to "Blitzcrank", 64 to "Lee Sin", 103 to "Ahri", 238 to "Zed", 266 to "Aatrox", 412 to "Thresh", 99 to "Lux", 157 to "Yasuo", 222 to "Jinx", 119 to "Draven", 21 to "Miss Fortune", 54 to "Malphite", 18 to "Tristana", 17 to "Teemo", 25 to "Morgana", 32 to "Amumu"), champ = app.companion.match.Champ(phase = "ban_pick", timer = 22, me = 103,
                turnAction = 1, turnKind = if (intent.getStringExtra("match") == "cban") "ban" else "pick", turnChampion = 0, mine = listOf(0 to 51, 1 to 0, 2 to 103, 3 to 0, 4 to 0), bansMine = listOf(238, 157),
                avail = listOf(1, 11, 22, 51, 53, 64, 103, 266, 412, 99, 157, 222, 119, 21, 54, 18, 17, 25, 32)))
            "caram" -> MatchState(running = true, phase = "ChampSelect", portraits = demoPortraits(), names = mapOf(1 to "Annie", 11 to "Master Yi", 22 to "Ashe", 51 to "Caitlyn", 53 to "Blitzcrank", 64 to "Lee Sin", 103 to "Ahri", 238 to "Zed", 266 to "Aatrox", 412 to "Thresh", 99 to "Lux", 157 to "Yasuo", 222 to "Jinx", 119 to "Draven", 21 to "Miss Fortune", 54 to "Malphite", 18 to "Tristana", 17 to "Teemo", 25 to "Morgana", 32 to "Amumu"), champ = app.companion.match.Champ(aram = true, phase = "ban_pick", timer = 14, me = 103, bench = listOf(11, 22, 53, 64, 266), rerolls = 2,
                mine = listOf(0 to 51, 1 to 64, 2 to 103, 3 to 412, 4 to 18),
                trades = listOf(app.companion.match.Trade(1, 0, "available"), app.companion.match.Trade(2, 3, "received"), app.companion.match.Trade(3, 4, "sent"))))
            "cteam" -> MatchState(running = true, phase = "ChampSelect", portraits = demoPortraits(), names = mapOf(1 to "Annie", 11 to "Master Yi", 22 to "Ashe", 51 to "Caitlyn", 53 to "Blitzcrank", 64 to "Lee Sin", 103 to "Ahri", 238 to "Zed", 266 to "Aatrox", 412 to "Thresh", 99 to "Lux", 157 to "Yasuo", 222 to "Jinx", 119 to "Draven", 21 to "Miss Fortune", 54 to "Malphite", 18 to "Tristana", 17 to "Teemo", 25 to "Morgana", 32 to "Amumu"), champ = app.companion.match.Champ(phase = "ban_pick", timer = 31, me = 103, mine = listOf(0 to 51, 1 to 64, 2 to 103, 3 to 412, 4 to 0), bansMine = listOf(238, 157), bansTheirs = listOf(266)))
             "champ" -> MatchState(running = true, phase = "ChampSelect"); "queue" -> MatchState(running = true, phase = "Matchmaking", queuedAt = System.currentTimeMillis() - 83_000); "game" -> MatchState(running = true, phase = "InProgress")
            "accepted" -> MatchState(running = true, phase = "ReadyCheck", timer = 6, response = "Accepted", readyState = "InProgress")
            else -> MatchState(running = true, phase = "ReadyCheck", timer = 8, response = "None", readyState = "InProgress")
        }
        setContent {
            var off by remember { mutableStateOf(setOf<String>()) }
            val g = GarageState("Aashir-PC", "Bluetooth", BuildConfig.VERSION_NAME, disabled = off)
            val launch = app.companion.launch.LaunchState(launchers = if ("launch" in idle) emptyList() else listOf(app.companion.launch.LaunchItem("discord", "Discord", "discord"), app.companion.launch.LaunchItem("browser", "Browser", "browser"), app.companion.launch.LaunchItem("spotify", "Spotify", "spotify")),
                icons = if ("noicons" in idle) emptyMap() else mapOf("discord" to "0123456789abcdef", "browser" to "0123456789abcdef")) // --es idle noicons: generic glyphs; spotify has no icon to show the fallback beside real ones
            val host = PageHost(deck, DeckActions(press = { _, _ -> hit("club:pad") }, board = { hit("club:board") }), media,
                MediaActions(toggle = { hit("living:toggle") }, next = { hit("living:next") }, prev = { hit("living:prev") }, volume = { hit("living:volume") }),
                g, GarageActions(forget = { hit("garage:forget") }, pair = { hit("garage:pair") }, guide = { hit("garage:guide") }, check = { hit("garage:check") },
                    setPage = { id, on -> hit("garage:page"); off = if (on) off - id else off + id }, credits = { hit("garage:credits") }),
                claude = claude, claudeActions = ClaudeActions(installHooks = { hit("claude:hooks") }),
                launch = launch, launchActions = LaunchActions(icon = { id -> demoIcon(id) }, run = { hit("launch:run") }, offers = { hit("launch:add") }, remove = { hit("launch:remove") }),
                match = matchDemo, matchActions = MatchActions(accept = { hit("league:accept") }, decline = { hit("league:decline") }, find = { hit("league:find") }, champ = app.companion.ui.ChampActions({ hit("league:hover") }, { hit("league:lock") }, { hit("league:swap") }, { hit("league:reroll") }, { id, op -> hit("league:trade:$id:$op") })))
            val tagged = HomePages // HomeScreen tags each page with its id
            CompanionTheme { Surface(Modifier.semantics { testTagsAsResourceId = true }, color = Deck.bg) { Box(Modifier.fillMaxSize()) {
                HomeScreen(host, enabledPages(tagged, off), intent.getIntExtra("page", 0))
                BatteryChip(Modifier.align(androidx.compose.ui.Alignment.TopEnd).padding(10.dp))
            } } }
        }
    }
}

private fun hit(control: String) { android.util.Log.i("KonProbe", "hit $control") } // <page>:<control>, read by android/tools/input_check.py

/** Stand-in PC icons for screenshots: a coloured rounded square with a letter, 64 px, with alpha corners like a real app icon. */
private fun demoIcon(id: String): Bitmap? {
    val (bg, letter) = when (id) { "discord" -> 0xFF5865F2.toInt() to "D"; "browser" -> 0xFFEA8A2B.toInt() to "B"; else -> return null }
    val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    c.drawRoundRect(2f, 2f, 62f, 62f, 16f, 16f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = bg })
    c.drawText(letter, 32f, 45f, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; textSize = 36f; textAlign = android.graphics.Paint.Align.CENTER; isFakeBoldText = true })
    return bmp
}

/** Fake portraits for the preview: a coloured tile with the id's initial, as real PNG bytes through the same decode path. */
private fun demoPortraits(): Map<Int, ByteArray> = (1..500).filter { it in setOf(1, 11, 22, 51, 53, 64, 103, 238, 266, 412, 99, 157, 222, 119, 21, 54, 18, 17, 25, 32) }.associateWith { id ->
    val b = android.graphics.Bitmap.createBitmap(48, 48, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(b)
    c.drawColor(android.graphics.Color.HSVToColor(floatArrayOf((id * 47 % 360).toFloat(), .45f, .55f)))
    c.drawCircle(24f, 20f, 11f, android.graphics.Paint().apply { color = 0x66FFFFFF })
    c.drawRect(8f, 34f, 40f, 48f, android.graphics.Paint().apply { color = 0x55000000 })
    java.io.ByteArrayOutputStream().also { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}
