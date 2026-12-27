package app.companion.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.media.MediaModule
import app.companion.media.MediaState
import app.companion.scenery.*
import app.companion.sounddeck.DeckState
import app.companion.ui.theme.Tokens
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

class MediaActions(val toggle: () -> Unit = {}, val next: () -> Unit = {}, val prev: () -> Unit = {}, val volume: (Float) -> Unit = {}) {
    constructor(m: MediaModule) : this(m::toggle, m::next, m::prev, m::setVolume)
}

class GarageState(val pc: String?, val via: String?, val version: String, val upToDate: Boolean = false, val checking: Boolean = false, val disabled: Set<String> = emptySet())
class GarageActions(val forget: () -> Unit = {}, val pair: () -> Unit = {}, val guide: () -> Unit = {}, val check: () -> Unit = {}, val setPage: (id: String, on: Boolean) -> Unit = { _, _ -> },
                    val credits: () -> Unit = {}, val link: () -> Unit = {})

// ---------- living room ----------

/** Spotify page: the TV shows cover, title, artist and transport; the soundbar is the PC volume; the backlight takes the cover colour. */
@Composable
fun LivingPage(m: MediaState, a: MediaActions, active: Boolean) {
    val reduced = rememberReducedMotion()
    val glow by animateColorAsState(m.glow?.let { Color(it) } ?: Deck.accent, if (reduced) snap() else tween(Tokens.Motion.DurGlow, easing = Tokens.Motion.easeInOut), label = "glow")
    val glowOn by animateFloatAsState(if (m.supported && m.available) 1f else .35f, Motion.spec(reduced, Tokens.Motion.DurMed), label = "glowOn")
    val t = rememberSceneClock(active)
    SceneView(rememberScene("spotify"), fx = { l, s -> livingFx(l, s, t.value, glow, glowOn) }) { sc ->
        with(sc) {
            Box(Modifier.anchor("screen"), Alignment.Center) { TvScreen(m, a, active) }
            if (m.supported) SoundbarVolume(m.volume, a.volume, Modifier.anchor("volume", minH = 56.dp))
        }
    }
}

/** The living room's ambient motion, reused by the clock and launcher rooms: backlight tint/brightness, the plant sways. */
fun LayerFx.livingFx(l: Layer, s: SceneScope, t: Long, glow: Color, glowOn: Float) {
    when (l.name) {
        "glow" -> { filter = ColorFilter.tint(glow, BlendMode.Modulate); alpha = glowOn }
        "plant" -> { rot = (wave(t, Tokens.Motion.LoopSway) - .5f) * 1.2f; pivot = s.at(l.rect[0] + (l.rect[2] - l.rect[0]) * .3f, l.rect[1] + (l.rect[3] - l.rect[1]) * .6f) }
    }
}

@Composable
private fun TvScreen(m: MediaState, a: MediaActions, active: Boolean) = BoxWithConstraints(Modifier.fillMaxSize().padding(14.dp), Alignment.Center) {
    when {
        !m.supported -> Notice(R.drawable.ic_desktop, stringResource(R.string.media_needs_windows))
        !m.available -> IdleScreen(R.drawable.ic_music, stringResource(R.string.idle_media_t), stringResource(R.string.idle_media_s), active)
        else -> {
          val cover = minOf(maxHeight * .44f, maxWidth * .34f, 132.dp)
          Column(Modifier.fillMaxSize().riseIn(), Arrangement.SpaceEvenly, Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Box(Modifier.size(cover).clip(RoundedCornerShape(Tokens.Radius.md)).background(Deck.bezel)) {
                    m.cover?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                }
                Column(Modifier.weight(1f)) {
                    Label(m.title, size = 20.sp, maxLines = 2, align = androidx.compose.ui.text.style.TextAlign.Start)
                    Body(m.artist, color = Deck.dim, size = 15.sp, align = androidx.compose.ui.text.style.TextAlign.Start, maxLines = 1)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                IconBtn(R.drawable.ic_skip_back, stringResource(R.string.media_previous), a.prev, ghost = true, size = 60.dp, tint = Deck.text)
                IconBtn(if (m.playing) R.drawable.ic_pause else R.drawable.ic_play, stringResource(if (m.playing) R.string.media_pause else R.string.media_play), a.toggle, primary = true, size = 68.dp)
                IconBtn(R.drawable.ic_skip_forward, stringResource(R.string.media_next), a.next, ghost = true, size = 60.dp, tint = Deck.text)
            }
          }
        }
    }
}

@Composable
private fun Notice(icon: Int, text: String) = Column(Modifier.riseIn(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
    Ic(icon, tint = Deck.dim, size = 36.dp); Label(text, size = 15.sp, color = Deck.dim, weight = FontWeight.Normal)
}

/** LED segments on the soundbar; tap or drag anywhere along it (the touch area is taller than the bar). */
@Composable
private fun SoundbarVolume(value: Float, onChange: (Float) -> Unit, modifier: Modifier) {
    val cb = rememberUpdatedState(onChange)
    val v = rememberUpdatedState(value)
    var w by remember { mutableFloatStateOf(1f) }
    val pct = (value * 100).roundToInt()
    val label = stringResource(R.string.pc_volume)
    Canvas(modifier
        .semantics { contentDescription = label; progressBarRangeInfo = ProgressBarRangeInfo(value, 0f..1f); stateDescription = "$pct%"
            setProgress { cb.value(it.coerceIn(0f, 1f)); true } }
        .onSizeChanged { w = it.width.toFloat().coerceAtLeast(1f) }
        .pointerInput(Unit) { detectTapGestures(onPress = { o -> cb.value((o.x / w).coerceIn(0f, 1f)) }) }
        .pointerInput(Unit) { detectHorizontalDragGestures { c, _ -> cb.value((c.position.x / w).coerceIn(0f, 1f)) } }) {
        val n = 20; val gap = 3.dp.toPx(); val sw = (size.width - 16.dp.toPx() - gap * (n - 1)) / n; val sh = 6.dp.toPx()
        val lit = (v.value * n).roundToInt()
        for (i in 0 until n) drawRoundRect(if (i < lit) Deck.hi else Color.White.copy(alpha = .12f),
            Offset(8.dp.toPx() + i * (sw + gap), (size.height - sh) / 2), Size(sw, sh), CornerRadius(2.dp.toPx()))
    }
}

// ---------- garage ----------

/**
 * Settings page: a garage. The page board on the right wall lists every registry page with an on/off switch (required pages
 * show a lock). Everything else is an object on the bench: clipboard (guide), plate (version, tap = check for updates),
 * monitor (paired PC / pair), pair box, e-stop (hold to forget).
 */
@Composable
fun GaragePage(g: GarageState, a: GarageActions, active: Boolean, pages: List<HomePage> = HomePages) = Box(Modifier.fillMaxSize()) {
    GarageScene(g, a, active, pages)
    Row(Modifier.align(Alignment.BottomStart).displayCutoutPadding().padding(10.dp), Arrangement.spacedBy(8.dp)) {
        Btn(stringResource(R.string.credits), a.credits, size = 11.sp)
        Btn(stringResource(R.string.diag_link), a.link, size = 11.sp) // diagnostics: which link, how far each command got
    }
}

@Composable
private fun GarageScene(g: GarageState, a: GarageActions, active: Boolean, pages: List<HomePage>) {
    val t = rememberSceneClock(active)
    val reduced = rememberReducedMotion()
    var gone by remember { mutableStateOf(false) }
    val fade by animateFloatAsState(if (gone) 0f else 1f, Motion.spec(reduced, Tokens.Motion.DurMed), finishedListener = { if (gone) { a.forget(); gone = false } }, label = "forget")
    var hint by remember { mutableStateOf(false) }
    LaunchedEffect(hint) { if (hint) { delay(2500); hint = false } }
    SceneView(rememberScene("garage"), fx = { l, s ->
        if (l.name == "gear") { rot = (t.value % Tokens.Motion.LoopHue) * 360f / Tokens.Motion.LoopHue; pivot = s.at((l.rect[0] + l.rect[2]) / 2, l.rect[3]) }
    }) { sc ->
        with(sc) {
            val dark = Color(0xFF1B1C20)
            PageBoard(pages, g.disabled, a.setPage, Modifier.anchor("board"))
            val guideLabel = stringResource(R.string.guide)
            Column(Modifier.anchor("guide", 56.dp).semantics(mergeDescendants = true) { contentDescription = guideLabel; role = Role.Button }.pressable(onTap = a.guide),
                Arrangement.Center, Alignment.CenterHorizontally) {
                Ic(R.drawable.ic_play, tint = dark, size = 30.dp); Text(guideLabel, color = dark, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
            val versionLabel = stringResource(R.string.version_check, g.version)
            Box(Modifier.anchor("plate", minH = 48.dp).semantics { contentDescription = versionLabel; role = Role.Button }.pressable(onTap = { if (!g.checking) a.check() }), Alignment.Center) {
                Text("v${g.version}", color = dark, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 18.sp, maxLines = 1)
            }
            val checkLabel = stringResource(R.string.check_updates)
            Box(Modifier.anchor("check", 48.dp).semantics { contentDescription = checkLabel; role = Role.Button }.pressable(onTap = { if (!g.checking) a.check() }), Alignment.Center) {
                val spin = if (g.checking) infinite(1100) else null
                val ok by animateFloatAsState(if (g.upToDate) 1f else 0f, Motion.spec(reduced, Tokens.Motion.DurMed), label = "ok")
                Ic(R.drawable.ic_refresh, Modifier.graphicsLayer { rotationZ = (spin?.value ?: 0f) * 360f; alpha = 1f - ok }, dark, 24.dp)
                Ic(R.drawable.ic_check, Modifier.graphicsLayer { alpha = ok; scaleX = .6f + .4f * ok; scaleY = scaleX }, Tokens.Colors.accent, 24.dp)
            }
            val pairLabel = stringResource(R.string.pair_computer)
            Column(Modifier.anchor("monitor").graphicsLayer { alpha = fade }.then(if (g.pc == null) Modifier.semantics { contentDescription = pairLabel; role = Role.Button }.pressable(onTap = a.pair) else Modifier),
                Arrangement.Center, Alignment.CenterHorizontally) {
                if (g.pc != null) {
                    Ic(R.drawable.ic_desktop, tint = Deck.text, size = 30.dp)
                    Label(g.pc, Modifier.padding(horizontal = 8.dp), weight = FontWeight.Medium)
                    Ic(when { g.via?.contains("USB", true) == true -> R.drawable.ic_usb; g.via == "wifi" -> R.drawable.ic_wifi; else -> R.drawable.ic_bluetooth }, tint = Deck.hi, size = 18.dp)
                } else { Ic(R.drawable.ic_desktop, tint = Deck.dim, size = 30.dp); Ic(R.drawable.ic_plus, tint = Deck.dim, size = 20.dp) }
            }
            Box(Modifier.anchor("pair", 56.dp).semantics { contentDescription = pairLabel; role = Role.Button }.pressable(onTap = a.pair), Alignment.Center) {
                Ic(R.drawable.ic_pair, tint = Deck.text, size = 30.dp)
            }
            if (g.pc != null) {
                val r = rect("forget")
                HoldButton(null, stringResource(R.string.forget_computer), { gone = true }, Modifier.anchor("forget", 64.dp), onTap = { hint = true }, bg = Color.Transparent, onCancel = { hint = true })
                if (hint && r != null) {
                    val d = LocalDensity.current
                    Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(0, (r.top - with(d) { 48.dp.toPx() }).roundToInt()) }.fillMaxWidth().wrapContentWidth().riseIn()) {
                        Plaque { Label(stringResource(R.string.forget_hint), size = 13.sp, weight = FontWeight.Normal) } }
                }
            }
        }
    }
}

/** The page board: one row per page (icon, title, switch) in two columns; tap a row to switch it. */
@Composable
private fun PageBoard(pages: List<HomePage>, disabled: Set<String>, setPage: (String, Boolean) -> Unit, modifier: Modifier) = BoxWithConstraints(modifier.panel(Deck.panel.copy(alpha = .9f), Tokens.Radius.lg).padding(6.dp)) {
    val gap = 4.dp
    val cols = if (pages.size > 4) 2 else 1
    val rows = (pages.size + cols - 1) / cols
    val w = (maxWidth - gap * (cols - 1)) / cols
    val h = minOf((maxHeight - gap * (rows - 1)) / rows, 52.dp)
    Column(Modifier.fillMaxSize(), Arrangement.spacedBy(gap, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        pages.chunked(cols).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(gap)) { row.forEach { p -> PageCard(p, p.required || p.id !in disabled, setPage, Modifier.size(w, h)) } }
        }
    }
}

@Composable
private fun PageCard(p: HomePage, on: Boolean, setPage: (String, Boolean) -> Unit, modifier: Modifier) {
    val reduced = rememberReducedMotion()
    val dim by animateFloatAsState(if (on) 1f else .55f, Motion.spec(reduced, Tokens.Motion.DurMed), label = "card")
    val title = stringResource(p.title)
    val state = stringResource(if (p.required) R.string.state_always_on else if (on) R.string.state_on else R.string.state_off)
    Row(modifier
        .semantics(mergeDescendants = true) { contentDescription = title; stateDescription = state
            if (!p.required) { role = Role.Switch; onClick { setPage(p.id, !on); true } } }
        // a required page is a label, not a control: no switch role, no press, no card behind it, only the lock
        .then(if (p.required) Modifier else Modifier.pressable(onTap = { setPage(p.id, !on) }))
        .graphicsLayer { alpha = dim }.then(if (p.required) Modifier else Modifier.panel(Deck.bezel)).padding(start = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
        Ic(p.icon, tint = if (on) Deck.hi else Deck.dim, size = 18.dp)
        Label(title, Modifier.weight(1f), size = 11.sp, align = androidx.compose.ui.text.style.TextAlign.Start)
        if (p.required) Box(Modifier.size(48.dp), Alignment.Center) { Ic(R.drawable.ic_lock, tint = Deck.dim, size = 16.dp) } else Toggle(on, null, title)
    }
}
