package app.companion.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.delay
import app.companion.ui.theme.Tokens.Motion as Mo
import androidx.compose.foundation.layout.*
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource
import app.companion.R
import app.companion.match.MatchModule
import app.companion.match.MatchState
import app.companion.scenery.*
import app.companion.ui.theme.Tokens

class MatchActions(val accept: () -> Unit = {}, val decline: () -> Unit = {}, val find: () -> Unit = {}) {
    constructor(m: MatchModule) : this(m::accept, m::decline, m::find)
}

enum class Tone { Dim, Calm, Queue, Alert, Ok }

/** What the centre of the page says for a match state (string resources). Pure, so it is unit-tested. */
data class LeagueView(@StringRes val title: Int, val tone: Tone)

fun leagueView(m: MatchState): LeagueView = when {
    !m.supported -> LeagueView(R.string.lg_update_t, Tone.Dim)
    !m.running -> LeagueView(R.string.lg_closed_t, Tone.Dim)
    m.matchFound -> when (m.response) {
        "Accepted" -> LeagueView(R.string.lg_accepted_t, Tone.Ok)
        "Declined" -> LeagueView(R.string.lg_declined_t, Tone.Dim)
        else -> LeagueView(R.string.lg_found_t, Tone.Alert)
    }
    else -> when (m.phase) {
        "Lobby" -> LeagueView(R.string.lg_lobby_t, Tone.Calm)
        "Matchmaking" -> LeagueView(R.string.lg_queue_t, Tone.Queue)
        "ChampSelect" -> LeagueView(R.string.lg_champ_t, Tone.Calm)
        "GameStart", "InProgress", "Reconnect" -> LeagueView(R.string.lg_game_t, Tone.Ok)
        "WaitingForStats", "PreEndOfGame", "EndOfGame" -> LeagueView(R.string.lg_over_t, Tone.Dim)
        else -> LeagueView(R.string.lg_idle_t, Tone.Calm)
    }
}

/** Beam colour (and the state title's colour) per state. */
private fun tint(t: Tone): Color = when (t) {
    Tone.Dim -> Deck.dim; Tone.Calm -> Deck.accent; Tone.Queue -> Deck.warn; Tone.Alert -> Deck.hi; Tone.Ok -> Deck.ok
}

/** League page: the club's DJ screen shows the state; on a ready check it adds Accept, a countdown and a small hold-to-decline. The beams take the state colour. */
@Composable
fun LeaguePage(m: MatchState, a: MatchActions, active: Boolean) {
    val v = leagueView(m)
    val t = rememberSceneClock(active)
    val reduced = rememberReducedMotion()
    val beam by animateColorAsState(tint(v.tone), if (reduced) snap() else tween(Tokens.Motion.DurGlow, easing = Tokens.Motion.easeInOut), label = "beam")
    val on = if (m.running) 1f else .35f
    Box(Modifier.fillMaxSize()) {
    SceneView(rememberScene("league"), fx = { l, s ->
        if (l.name.startsWith("crowd")) { val i = l.name.last() - '0'; val ms = Tokens.Motion.LoopBob + i * 80; dy = -wave(t.value, ms, i * 420f / ms) * 0.0055f * s.h * on }
        else if (l.name == "beams" || l.name == "glow") { filter = ColorFilter.tint(beam, BlendMode.Modulate); alpha = on * (1f - .3f * wave(t.value, Tokens.Motion.LoopBreathe)) }
    }) { sc ->
        with(sc) { Box(Modifier.anchor("focal"), Alignment.Center) {
            if (m.supported && !m.running) IdleScreen(R.drawable.ic_desktop, stringResource(R.string.lg_closed_t), "", active) else Centre(m, v, a)
        } }
    }
    if (m.canAnswer) ReadyCheck(a)
    }
}

@Composable
private fun Centre(m: MatchState, v: LeagueView, a: MatchActions) {
    if (m.canAnswer) return // the ready check is drawn over the whole page
    Column(Modifier.fillMaxSize().padding(4.dp), Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Plaque {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Label(stringResource(v.title), size = 16.sp, color = if (v.tone == Tone.Dim) Deck.text else tint(v.tone))
                if (m.phase == "Matchmaking" && m.queuedAt != null) Elapsed(m.queuedAt)
            }
        }
        if (m.canFind) GoldButton(stringResource(R.string.lg_find), a.find, Modifier.widthIn(min = 150.dp).height(40.dp))
        m.answerError?.let { Body(stringResource(when (it) { "not-pending" -> R.string.lg_err_late; "not-in-lobby" -> R.string.lg_err_lobby; "refused" -> R.string.lg_err_refused; else -> R.string.lg_err_fail }), color = Deck.danger, size = 13.sp) }
    }
}

// Own drawing, in the spirit of a queue pop-up: a ring around a dim landscape, a gold emblem, serif title, wide Accept. No Riot art, logos or fonts.
private val Gold = Color(0xFFD4AF5A)
private val GoldDk = Color(0xFF8F7232)
private val Cyan = Color(0xFF3FC8F0)
private val Cream = Color(0xFFF0E6D2)
private val Night = Color(0xFF050B14)
private val Teal = Color(0xFF0E3A44)

/** The ready check, drawn over the whole page: ring countdown around a dim landscape, emblem, title, Accept, small hold-to-decline. */
@Composable
private fun ReadyCheck(a: MatchActions) {
    val reduced = rememberReducedMotion()
    var left by remember { mutableIntStateOf(TOTAL_S) } // the countdown runs on the phone from the moment the check appears
    LaunchedEffect(Unit) { while (left > 0) { delay(1000); left-- } }
    val enter by animateFloatAsState(1f, if (reduced) snap() else tween(Mo.DurMed), label = "ready-in")
    BoxWithConstraints(Modifier.fillMaxSize().graphicsLayer { alpha = enter; scaleX = .95f + .05f * enter; scaleY = .95f + .05f * enter }.background(Night.copy(alpha = .86f)), Alignment.Center) {
        val d = maxHeight * .76f
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(d), Alignment.Center) {
                Disc(left)
                Column(Modifier.align(Alignment.Center).padding(bottom = d * .1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Emblem(Modifier.size(d * .2f))
                    Text(stringResource(R.string.lg_found_t).uppercase(), color = Cream, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 22.sp,
                        letterSpacing = 2.sp, maxLines = 1, modifier = Modifier.padding(top = 6.dp))
                    Text(stringResource(R.string.lg_ready_check), color = Color(0xFF9AA4B0), fontSize = 11.sp, letterSpacing = 1.sp, maxLines = 1)
                }
                GoldButton(stringResource(R.string.lg_accept), a.accept, Modifier.align(Alignment.BottomCenter).offset(y = 20.dp).widthIn(min = 150.dp).height(40.dp))
            }
            Box(Modifier.padding(top = 30.dp), Alignment.Center) {
                HoldButton(null, stringResource(R.string.lg_decline_desc), a.decline, Modifier.size(width = 96.dp, height = 28.dp), bg = Color(0xFF14202E), showFill = true)
                Text(stringResource(R.string.lg_decline), Modifier.clearAndSetSemantics {}, color = Cream, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 1.sp)
            }
        }
    }
}

/** The popup's wide dark-teal button with a gold double border (Accept, Find match). Tap only. */
@Composable
private fun GoldButton(text: String, onTap: () -> Unit, modifier: Modifier) {
    Box(modifier.semantics(mergeDescendants = true) { role = Role.Button }.pressable(onTap = onTap).background(Teal, RoundedCornerShape(4.dp))
        .border(2.dp, Gold, RoundedCornerShape(4.dp)).padding(2.dp).border(1.dp, GoldDk, RoundedCornerShape(3.dp)), Alignment.Center) {
        Text(text, color = Cream, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 17.sp, letterSpacing = 2.sp)
    }
}

/** Gold outer ring, a gap, a thick cyan progress ring that empties (steps once a second: no animated geometry) with a glow at its leading end, and the dim landscape inside. */
@Composable
private fun Disc(left: Int) {
    Canvas(Modifier.fillMaxSize()) {
        val r = size.minDimension / 2; val c = center; val u = density
        drawCircle(Brush.linearGradient(listOf(Gold, GoldDk, Gold)), r - 1 * u, c, style = Stroke(2.5f * u))
        val w = 9f * u; val rr = r - 14f * u; val tl = Offset(c.x - rr, c.y - rr); val sz = Size(rr * 2, rr * 2)
        drawArc(Cyan.copy(alpha = .12f), 0f, 360f, false, tl, sz, style = Stroke(w))
        val sweep = 360f * left / TOTAL_S
        drawArc(Cyan.copy(alpha = .22f), -90f, sweep, false, Offset(tl.x - 2 * u, tl.y - 2 * u), Size(sz.width + 4 * u, sz.height + 4 * u), style = Stroke(w + 4 * u))
        drawArc(Cyan, -90f, sweep, false, tl, sz, style = Stroke(w, cap = StrokeCap.Round))
        val ang = Math.toRadians((-90f + sweep).toDouble()); val tip = Offset(c.x + rr * Math.cos(ang).toFloat(), c.y + rr * Math.sin(ang).toFloat())
        drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = .9f), Cyan.copy(alpha = .5f), Color.Transparent), tip, 16f * u), 16f * u, tip)
        // the dim landscape
        val ir = rr - w / 2 - 5 * u
        val disc = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c.x - ir, c.y - ir, c.x + ir, c.y + ir)) }
        clipPath(disc) {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF2E6272), Color(0xFF1B4152), Color(0xFF0C2230)), c.y - ir, c.y + ir))
            val hills = Path().apply {
                moveTo(c.x - ir, c.y + ir * .1f); lineTo(c.x - ir * .55f, c.y - ir * .08f); lineTo(c.x - ir * .2f, c.y + ir * .08f); lineTo(c.x + ir * .25f, c.y - ir * .2f)
                lineTo(c.x + ir * .6f, c.y + ir * .05f); lineTo(c.x + ir, c.y - ir * .05f); lineTo(c.x + ir, c.y + ir); lineTo(c.x - ir, c.y + ir); close()
            }
            drawPath(hills, Color(0xFF173B4B))
            val trees = Path().apply {
                moveTo(c.x - ir, c.y + ir); var x = c.x - ir; var up = true
                while (x < c.x + ir) { lineTo(x, c.y + ir * (if (up) .52f else .68f)); x += ir * .09f; up = !up }
                lineTo(c.x + ir, c.y + ir); close()
            }
            drawPath(trees, Color(0xFF08161F))
            drawRect(Brush.radialGradient(0f to Color.Transparent, .6f to Color.Transparent, 1f to Night.copy(alpha = .8f), center = c, radius = ir, tileMode = TileMode.Clamp))
        }
    }
}

/** A generic gold shield-hexagon, two outlines and a small diamond: our own shape. */
@Composable
private fun Emblem(modifier: Modifier) {
    Canvas(modifier) {
        val c = center; val r = size.minDimension / 2; val u = density
        fun hex(k: Float) = Path().apply { for (i in 0 until 6) { val a = Math.toRadians(60.0 * i - 90); val p = Offset(c.x + r * k * Math.cos(a).toFloat(), c.y + r * k * Math.sin(a).toFloat()); if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }; close() }
        val g = Brush.linearGradient(listOf(Color(0xFFF1D98F), Gold, GoldDk), Offset.Zero, Offset(size.width, size.height))
        drawPath(hex(1f), g, style = Stroke(3f * u)); drawPath(hex(.76f), g, style = Stroke(2f * u))
        val dm = Path().apply { moveTo(c.x, c.y - r * .36f); lineTo(c.x + r * .3f, c.y); lineTo(c.x, c.y + r * .36f); lineTo(c.x - r * .3f, c.y); close() }
        drawPath(dm, g)
    }
}

/** mm:ss since the queue started. Ticks once a second as plain text. */
@Composable
private fun Elapsed(since: Long) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(since) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val s = ((now - since) / 1000).coerceAtLeast(0)
    Label("%d:%02d".format(s / 60, s % 60), size = 16.sp, color = Deck.dim)
}

private const val TOTAL_S = 10 // a League ready check lasts about 10 s
