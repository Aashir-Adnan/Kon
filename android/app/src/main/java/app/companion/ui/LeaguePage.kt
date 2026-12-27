package app.companion.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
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

class MatchActions(val accept: () -> Unit = {}, val decline: () -> Unit = {}) {
    constructor(m: MatchModule) : this(m::accept, m::decline)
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
    SceneView(rememberScene("league"), fx = { l, s ->
        if (l.name.startsWith("crowd")) { val i = l.name.last() - '0'; val ms = Tokens.Motion.LoopBob + i * 80; dy = -wave(t.value, ms, i * 420f / ms) * 0.0055f * s.h * on }
        else if (l.name == "beams" || l.name == "glow") { filter = ColorFilter.tint(beam, BlendMode.Modulate); alpha = on * (1f - .3f * wave(t.value, Tokens.Motion.LoopBreathe)) }
    }) { sc ->
        with(sc) { Box(Modifier.anchor("focal"), Alignment.Center) {
            if (m.supported && !m.running) IdleScreen(R.drawable.ic_desktop, stringResource(R.string.lg_closed_t), "", active) else Centre(m, v, a)
        } }
    }
}

@Composable
private fun Centre(m: MatchState, v: LeagueView, a: MatchActions) {
    if (m.canAnswer) { ReadyCheck(a); return }
    Column(Modifier.fillMaxSize().padding(4.dp), Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Plaque { Label(stringResource(v.title), size = 16.sp, color = if (v.tone == Tone.Dim) Deck.text else tint(v.tone)) }
        m.answerError?.let { Body(stringResource(if (it == "not-pending") R.string.lg_err_late else R.string.lg_err_fail), color = Deck.danger, size = 13.sp) }
    }
}

// Own drawing in the spirit of a queue pop-up: deep navy panel, gold rules, big gold-edged Accept, ring countdown. No Riot art or fonts.
private val Navy = Color(0xFF0B1424)
private val NavyHi = Color(0xFF16233A)
private val Gold = Color(0xFFD4AF5A)
private val GoldDk = Color(0xFF8F7232)

/** The ready check: heading, ring countdown, Accept, small hold-to-decline. The countdown runs on the phone from the moment the check appears. */
@Composable
private fun ReadyCheck(a: MatchActions) {
    val reduced = rememberReducedMotion()
    var left by remember { mutableIntStateOf(TOTAL_S) }
    LaunchedEffect(Unit) { while (left > 0) { delay(1000); left-- } }
    val enter by animateFloatAsState(1f, if (reduced) snap() else tween(Mo.DurMed), label = "ready-in")
    Column(Modifier.graphicsLayer { alpha = enter; scaleX = .94f + .06f * enter; scaleY = .94f + .06f * enter }
        .clip(RoundedCornerShape(4.dp)).background(Navy).border(2.dp, Gold, RoundedCornerShape(4.dp)).padding(3.dp)
        .border(1.dp, GoldDk, RoundedCornerShape(2.dp)).padding(horizontal = 14.dp, vertical = 8.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
        Text(stringResource(R.string.lg_found_t).uppercase(), color = Gold, fontWeight = FontWeight.Bold, fontSize = 17.sp, letterSpacing = 2.sp, maxLines = 1)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Ring(left)
            Box(Modifier.widthIn(min = 120.dp).height(46.dp).semantics(mergeDescendants = true) { role = Role.Button }.pressable(onTap = a.accept)
                .background(NavyHi, RoundedCornerShape(3.dp)).border(2.dp, Gold, RoundedCornerShape(3.dp)), Alignment.Center) {
                Text(stringResource(R.string.lg_accept), color = Gold, fontWeight = FontWeight.Bold, fontSize = 18.sp, letterSpacing = 2.sp)
            }
            HoldButton(R.drawable.ic_close, stringResource(R.string.lg_decline_desc), a.decline, Modifier.size(40.dp), bg = NavyHi)
        }
    }
}

/** Seconds left as a gold ring. It steps once a second (no animated geometry); the number is cut in the middle. */
@Composable
private fun Ring(left: Int) {
    Box(Modifier.size(46.dp), Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = 4.dp.toPx(); val inset = w / 2
            drawArc(GoldDk.copy(alpha = .35f), 0f, 360f, false, Offset(inset, inset), Size(size.width - w, size.height - w), style = Stroke(w))
            drawArc(Gold, -90f, 360f * left / TOTAL_S, false, Offset(inset, inset), Size(size.width - w, size.height - w), style = Stroke(w, cap = StrokeCap.Butt))
        }
        Text(left.toString(), color = Gold, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

private const val TOTAL_S = 10 // a League ready check lasts about 10 s
