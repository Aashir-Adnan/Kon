package app.companion.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.material3.Text
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.claude.*
import app.companion.scenery.BubbleShape
import app.companion.scenery.ClaudeArt
import app.companion.scenery.SceneView
import app.companion.scenery.rememberScene
import app.companion.scenery.OneOwner
import androidx.compose.ui.input.nestedscroll.nestedScroll
import app.companion.scenery.rememberSceneClock
import app.companion.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlin.math.abs

class ClaudeActions(val installHooks: () -> Unit = {}) {
    constructor(m: ClaudeModule) : this(m::requestInstallHooks)
}

@androidx.annotation.StringRes
fun claudeLabelRes(k: ClaudeKind): Int = when (k) {
    ClaudeKind.Idle -> R.string.claude_idle; ClaudeKind.Working -> R.string.claude_working; ClaudeKind.Waiting -> R.string.claude_waiting
    ClaudeKind.Finished -> R.string.claude_finished; ClaudeKind.Error -> R.string.claude_error
}

/** Card border, lamp light and state-line colour for a session state. */
fun claudeColor(k: ClaudeKind?): Color = when (k) {
    ClaudeKind.Working -> Tokens.Colors.accent
    ClaudeKind.Waiting -> Tokens.Colors.warn
    ClaudeKind.Finished -> Tokens.Colors.success
    ClaudeKind.Error -> Tokens.Colors.error
    else -> Tokens.Colors.dim
}

private const val CARD_STEP = .27f  // neighbour spacing, fraction of the stage width
private const val AVATAR_H = .22f    // avatar height, fraction of the stage
private const val CARD_W = .22f      // centre card width, fraction of the stage width (neighbours scale down)

/**
 * The Claude Code page, on the garage desk: one card per session above the desk (the one that needs you in the centre) and the
 * pixel mascot, who strolls the desk top below the cards (so he never stands in front of their text) and says a quote when
 * tapped (tap again to dismiss). The desk lamp takes the centre session's colour. Everything lives inside the scene's `focal` rect.
 */
@Composable
fun ClaudePage(c: ClaudeState, active: Boolean, installHooks: () -> Unit = {}) {
    val reduced = rememberReducedMotion()
    val ctx = LocalContext.current
    val quotes = remember { runCatching { parseQuotes(ctx.resources.openRawResource(R.raw.claude_quotes).bufferedReader().readText()) }.getOrDefault(emptyList()) }
    val carousel = remember { StatueCarousel() }
    val avatar = remember { ClaudeAvatar(quotes, Rand { Math.random().toFloat() }) }
    avatar.still = reduced
    var second by remember { mutableIntStateOf(0) } // wall-clock tick: pin expiry and the "for 3m 05s" text
    LaunchedEffect(active) { while (active) { delay(1000); second++ } }
    var pick by remember { mutableIntStateOf(0) }   // bumped by swipes
    @Suppress("UNUSED_EXPRESSION") second; @Suppress("UNUSED_EXPRESSION") pick
    val view = carousel.view(c.sessions)
    val focus = view.centreSession
    val st = remember { mutableStateOf(avatar.state()) }
    val clock = rememberSceneClock(active) // walk-frame clock: pauses off-screen, frozen under reduced motion

    LaunchedEffect(focus?.kind) { avatar.attention(focus?.kind) }
    LaunchedEffect(c.finishedTick) { if (c.finishedTick > 0) avatar.celebrate(System.currentTimeMillis()) }
    LaunchedEffect(c.urgentTick) { if (c.urgentTick > 0) { carousel.release(); pick++ } }
    LaunchedEffect(active) { if (active) while (true) withFrameMillis { st.value = avatar.step(it) } }

    val tint by animateColorAsState(claudeColor(focus?.kind), if (reduced) snap() else tween(Tokens.Motion.DurGlow, easing = Tokens.Motion.easeInOut), label = "tint")
    val lit by animateFloatAsState(if (focus == null) .3f else 1f, Motion.spec(reduced, Tokens.Motion.DurMed), label = "lit")
    SceneView(rememberScene("claude"), fx = { l, _ -> if (l.additive) { filter = ColorFilter.tint(tint, BlendMode.Modulate); alpha = lit } }) { sc ->
        with(sc) {
            val noHooks = c.supported && c.hooks == "not-installed"
            if (noHooks || (c.supported && c.sessions.isEmpty())) { // idle: say why there are no session cards
                var asked by remember { mutableStateOf(false) }
                Box(Modifier.anchor("focal")) {
                    if (noHooks) IdleScreen(R.drawable.ic_claude, stringResource(R.string.idle_hooks_t), stringResource(if (asked) R.string.idle_hooks_asked else R.string.idle_hooks_s), active,
                        action = stringResource(R.string.idle_hooks_btn), onAction = { asked = true; installHooks() })
                    else IdleScreen(R.drawable.ic_claude, stringResource(R.string.idle_claude_t), stringResource(R.string.idle_claude_s), active)
                }
            } else
            Stage(view, st, clock, avatar, reduced, c.supported, Modifier.anchor("focal"), second, canSwipe = { d -> carousel.canSwipe(c.sessions, d) }, onSwipe = { d -> carousel.swipe(c.sessions, d); pick++ })
        }
    }
}

@Composable
private fun Stage(view: CarouselView, st: State<AvatarState>, clock: State<Long>, avatar: ClaudeAvatar, reduced: Boolean, supported: Boolean, modifier: Modifier, second: Int, canSwipe: (Int) -> Boolean, onSwipe: (Int) -> Unit) {
    var drag by remember { mutableFloatStateOf(0f) }
    var owned by remember { mutableStateOf(false) } // this gesture moved the carousel: keep its fling from paging
    val thresholdPx = with(LocalDensity.current) { 56.dp.toPx() }
    val can = rememberUpdatedState(canSwipe); val swipe = rememberUpdatedState(onSwipe)
    // scrollable, not draggable: a delta it returns unconsumed (no card that way, or no sessions) goes on to the page
    // pager through nested scroll, like a LazyRow at its end. draggable kept every drag here, so the page could not be left.
    val scroll = rememberScrollableState { dx ->
        if (!can.value(if (drag + dx < 0) 1 else -1)) { drag = 0f; 0f } else {
            owned = true; drag += dx
            if (abs(drag) > thresholdPx) { swipe.value(if (drag < 0) 1 else -1); drag = 0f }
            dx
        }
    }
    val fling = remember { object : FlingBehavior {
        override suspend fun ScrollScope.performFling(initialVelocity: Float): Float { val v = if (owned) 0f else initialVelocity; owned = false; drag = 0f; return v }
    } }
    val owner = remember { OneOwner() } // a drag that moved the cards never also drags the pager part-way
    BoxWithConstraints(modifier.nestedScroll(owner).scrollable(scroll, Orientation.Horizontal, flingBehavior = fling)) {
        val w = maxWidth; val h = maxHeight
        val d = LocalDensity.current
        val slide = remember { Animatable(0f) }
        var prevCentre by remember { mutableIntStateOf(view.centre) }
        LaunchedEffect(view.centre) {
            val diff = (prevCentre - view.centre).toFloat(); prevCentre = view.centre
            if (!reduced && diff != 0f && view.centre >= 0) { slide.snapTo(diff.coerceIn(-1f, 1f)); slide.animateTo(0f, tween(Tokens.Motion.DurMed, easing = Tokens.Motion.easeOut)) } else slide.snapTo(0f)
        }
        val offsets = if (view.centre < 0) listOf(null to 0) else (-2..2).mapNotNull { o -> view.ordered.getOrNull(view.centre + o)?.let { it to o } }
        if (view.centre < 0) SessionCard(null, 0, w, h, slide, second, stringResource(if (supported) R.string.claude_none else R.string.claude_unavailable))
        else offsets.forEach { (s, o) -> SessionCard(s, o, w, h, slide, second) }

        // avatar on the desk top, below the cards (feet 6dp below the edge like the sprite's own padding)
        val aH = h * AVATAR_H; val aW = aH * ClaudeArt.AvatarAspect
        val avatarDesc = stringResource(R.string.claude_avatar_desc)
        Box(Modifier.offset(y = h - aH + 6.dp).size(aW, aH).graphicsLayer { translationX = st.value.x * with(d) { w.toPx() } - with(d) { aW.toPx() } / 2 }
            .semantics { contentDescription = avatarDesc }
            .clickable(remember { MutableInteractionSource() }, null) { avatar.tap(System.currentTimeMillis()) }) {
            Avatar(st, clock)
        }
        Bubble(st, w, h, aH, d)
    }
}

/** One session card: the mascot in the session's pose, its folder name, and for the centre card the state line. [o] is the slot relative to the centre (-2..2); no session = the empty card. */
@Composable
private fun BoxWithConstraintsScope.SessionCard(s: ClaudeSession?, o: Int, w: androidx.compose.ui.unit.Dp, h: androidx.compose.ui.unit.Dp, slide: Animatable<Float, *>, second: Int, emptyText: String = "") {
    val d = LocalDensity.current
    val scale = when (abs(o)) { 0 -> 1f; 1 -> .78f; else -> .6f }
    val a = when (abs(o)) { 0 -> 1f; 1 -> .8f; else -> .5f }
    val laneTop = h * (1f - AVATAR_H) - 6.dp           // the cards end above the avatar's walk lane
    val cw = w * CARD_W; val ch = minOf(laneTop, cw * 1.15f)
    val color by animateColorAsState(claudeColor(s?.kind), tween(Tokens.Motion.DurGlow, easing = Tokens.Motion.easeInOut), label = "card")
    val idle = s == null || s.kind == ClaudeKind.Idle
    val pose = when (s?.kind) { ClaudeKind.Working -> ClaudeArt.work; ClaudeKind.Waiting -> ClaudeArt.wave; ClaudeKind.Finished -> ClaudeArt.celebrate; null, ClaudeKind.Idle -> ClaudeArt.rest; else -> ClaudeArt.idle }
    val label = s?.let { stringResource(claudeLabelRes(it.kind)) }
    val desc = if (s == null) emptyText else stringResource(R.string.claude_state_desc, s.name, label!!)
    val shape = RoundedCornerShape(Tokens.Radius.lg)
    Column(Modifier.offset(x = w * (.5f + o * CARD_STEP) - cw / 2, y = laneTop - ch).size(cw, ch)
        .graphicsLayer { translationX = slide.value * CARD_STEP * with(d) { w.toPx() }; alpha = a; scaleX = scale; scaleY = scale; transformOrigin = TransformOrigin(.5f, 1f) }
        .semantics { contentDescription = desc }
        .clip(shape).background(Deck.panel.copy(alpha = .92f)).border(2.dp, if (idle) Deck.bezel else color, shape).padding(8.dp),
        Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Box(Modifier.weight(1f, fill = false).aspectRatio(ClaudeArt.AvatarAspect)) {
            Image(painterResource(pose), null, Modifier.fillMaxSize().graphicsLayer { this.alpha = if (s == null) .35f else 1f })
            if (s?.kind == ClaudeKind.Error) Ic(R.drawable.ic_warning, Modifier.align(Alignment.TopEnd), Deck.danger, 18.dp)
        }
        Label(s?.name ?: emptyText, size = if (s == null) 11.sp else 13.sp, maxLines = if (s == null) 2 else 1)
        if (s != null && o == 0) Label(label + (s.tool?.let { " · $it" } ?: "") + " · " + ClaudePageModel.elapsed(s.since, System.currentTimeMillis().also { @Suppress("UNUSED_EXPRESSION") second }),
            size = 10.sp, color = if (idle) Deck.dim else color, weight = FontWeight.Normal)
    }
}

/** Walk cycle from the scene clock; talk / wave / celebrate frames for those states; mirrored by facing. */
@Composable
private fun Avatar(st: State<AvatarState>, clock: State<Long>) {
    val frame by remember { derivedStateOf {
        val s = st.value
        when {
            s.reaction == Reaction.Celebrate -> ClaudeArt.celebrate
            s.reaction == Reaction.Wave -> ClaudeArt.wave
            s.speech != null -> ClaudeArt.talk
            s.mode == AvatarMode.Walking -> ClaudeArt.walk[((clock.value / ClaudeArt.WalkFrameMs) % 4).toInt()]
            else -> ClaudeArt.idle
        }
    } }
    Image(painterResource(frame), "Claude", Modifier.fillMaxSize().graphicsLayer { scaleX = st.value.facing.toFloat() })
}

@Composable
private fun BoxWithConstraintsScope.Bubble(st: State<AvatarState>, w: androidx.compose.ui.unit.Dp, h: androidx.compose.ui.unit.Dp, aH: androidx.compose.ui.unit.Dp, d: androidx.compose.ui.unit.Density) {
    val sp by remember { derivedStateOf { st.value.speech } }
    var shown by remember { mutableStateOf<Speech?>(null) }
    if (sp != null) shown = sp
    val alpha by animateFloatAsState(if (sp != null) 1f else 0f, tween(Tokens.Motion.DurMed, easing = Tokens.Motion.easeOut), label = "bubble")
    val s = shown ?: return
    val bw = minOf(w * .6f, 240.dp)
    val shape = remember { BubbleShape() }
    Column(Modifier.align(Alignment.TopStart).offset(y = h - aH - 54.dp).width(bw)
        .graphicsLayer { this.alpha = alpha; translationX = (st.value.x * with(d) { w.toPx() } - with(d) { bw.toPx() } / 2).coerceIn(0f, with(d) { (w - bw).toPx() }); translationY = (1f - alpha) * 6.dp.toPx() }
        .background(Deck.text, shape).padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 6.dp + shape.tail)) {
        Text(s.quote.text, color = Deck.bg, fontSize = 13.sp, lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
        s.quote.by?.let { Text("— $it", color = Deck.bezel, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}
