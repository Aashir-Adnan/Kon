package app.companion.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
data class LeagueView(@StringRes val title: Int, @StringRes val sub: Int, val tone: Tone)

fun leagueView(m: MatchState): LeagueView = when {
    !m.supported -> LeagueView(R.string.lg_update_t, R.string.lg_update_s, Tone.Dim)
    !m.running -> LeagueView(R.string.lg_closed_t, R.string.lg_closed_s, Tone.Dim)
    m.matchFound -> when (m.response) {
        "Accepted" -> LeagueView(R.string.lg_accepted_t, R.string.lg_accepted_s, Tone.Ok)
        "Declined" -> LeagueView(R.string.lg_declined_t, R.string.lg_declined_s, Tone.Dim)
        else -> LeagueView(R.string.lg_found_t, R.string.lg_found_s, Tone.Alert)
    }
    else -> when (m.phase) {
        "Lobby" -> LeagueView(R.string.lg_lobby_t, R.string.lg_lobby_s, Tone.Calm)
        "Matchmaking" -> LeagueView(R.string.lg_queue_t, R.string.lg_queue_s, Tone.Queue)
        "ChampSelect" -> LeagueView(R.string.lg_champ_t, R.string.lg_champ_s, Tone.Calm)
        "GameStart", "InProgress", "Reconnect" -> LeagueView(R.string.lg_game_t, R.string.lg_game_s, Tone.Ok)
        "WaitingForStats", "PreEndOfGame", "EndOfGame" -> LeagueView(R.string.lg_over_t, R.string.lg_over_s, Tone.Dim)
        else -> LeagueView(R.string.lg_idle_t, R.string.lg_idle_s, Tone.Calm)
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
            if (m.supported && !m.running) IdleScreen(R.drawable.ic_desktop, stringResource(R.string.lg_closed_t), stringResource(R.string.lg_closed_s), active) else Centre(m, v, a)
        } }
    }
}

@Composable
private fun Centre(m: MatchState, v: LeagueView, a: MatchActions) {
    val reduced = rememberReducedMotion()
    Column(Modifier.fillMaxSize().padding(4.dp), Arrangement.spacedBy(6.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Plaque {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Label(stringResource(v.title), size = 16.sp, color = if (v.tone == Tone.Dim) Deck.text else tint(v.tone))
                Body(stringResource(v.sub), color = Deck.dim, size = 12.sp, maxLines = 2)
            }
        }
        if (m.canAnswer) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Btn(stringResource(R.string.lg_accept), a.accept, Modifier.widthIn(min = 132.dp).heightIn(min = 52.dp), primary = true, icon = R.drawable.ic_check, size = 18.sp)
                HoldButton(R.drawable.ic_close, stringResource(R.string.lg_decline_desc), a.decline)
            }
            val left = (m.timer ?: 0).coerceIn(0, TOTAL_S)
            val frac by animateFloatAsState(left / TOTAL_S.toFloat(), if (reduced) snap() else tween(1000, easing = LinearEasing), label = "ready-left")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Label(stringResource(R.string.lg_seconds, left), size = 13.sp, color = Deck.warn)
                Box(Modifier.width(110.dp).height(5.dp).clip(CircleShape).background(Deck.bezel)) {
                    Box(Modifier.fillMaxSize().graphicsLayer { scaleX = frac; transformOrigin = TransformOrigin(0f, .5f) }.background(Deck.warn))
                }
            }
        }
        m.answerError?.let { Body(stringResource(if (it == "not-pending") R.string.lg_err_late else R.string.lg_err_fail), color = Deck.danger, size = 13.sp) }
    }
}

private const val TOTAL_S = 10 // a League ready check lasts about 10 s
