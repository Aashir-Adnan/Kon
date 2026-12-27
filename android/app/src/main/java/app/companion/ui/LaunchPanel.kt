package app.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.launch.ItemState
import app.companion.launch.LaunchState
import app.companion.scenery.*
import app.companion.ui.theme.Tokens
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType

/** Everything the launch page can do. Each maps to a protocol message that carries ids or a link, never a path. */
class LaunchActions(
    val run: (String) -> Unit = {}, val dismiss: () -> Unit = {}, val offers: () -> Unit = {}, val add: (String) -> Unit = {},
    val addLink: (String) -> Unit = {}, val remove: (String) -> Unit = {}, val move: (String, Int) -> Unit = { _, _ -> }, val clearOp: () -> Unit = {},
    /** The PC's real icon for a launcher id (decoded, size-capped), or null: the tile then keeps its generic glyph. */
    val icon: suspend (String) -> android.graphics.Bitmap? = { null },
)

/** Icon key from the PC catalog -> drawable. Unknown keys draw as a generic app. Only ever a lookup: nothing is executed from it. */
fun launchIcon(key: String): Int = when (key) {
    "spotify", "jam" -> R.drawable.ic_music
    "browser", "link" -> R.drawable.ic_link
    "discord" -> R.drawable.ic_soundboard
    "rocket" -> R.drawable.ic_play
    else -> R.drawable.ic_desktop
}

/** Status string for a gateway, or null for none. A failure's own text (from the PC) is shown instead when there is one. */
@StringRes fun launchStatus(s: ItemState?): Int? = when (s) {
    ItemState.Launching -> R.string.launch_starting
    ItemState.Launched -> R.string.launch_opened
    ItemState.AlreadyRunning -> R.string.launch_already
    ItemState.Failed -> R.string.launch_failed
    null -> null
}

/**
 * The launch page: app tiles in the arcade niche. Tap the centred tile to launch it, tap a neighbour to bring it to the
 * centre. One Edit tile at the end: in edit mode every tile shows a hold-to-remove button and an Add tile appears; Done (the
 * same end slot) leaves it. Taps send an id from the PC's catalog, nothing else.
 */
@Composable
fun LaunchPage(st: LaunchState, a: LaunchActions, active: Boolean, connected: Boolean = true) {
    val list = rememberLazyListState()
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    LaunchedEffect(active, connected) { if (!active || !connected) editing = false } // leaving the page or the PC ends edit mode
    val busy = st.running != null || !connected
    Box(Modifier.fillMaxSize()) {
        val t = rememberSceneClock(active)
        SceneView(rememberScene("launcher"), fx = { l, s -> livingFx(l, s, t.value, Deck.accent, .8f) }) { sc ->
            with(sc) {
                Box(Modifier.anchor("focal", minH = 200.dp)) {
                    if (connected && st.launchers.isEmpty() && !editing) IdleScreen(R.drawable.ic_gateway, stringResource(R.string.idle_launch_t), stringResource(R.string.idle_launch_s), active, action = stringResource(R.string.idle_launch_btn), onAction = { editing = true })
                    else TileCarousel(st.launchers.size, Modifier.fillMaxSize(), list,
                        onActivate = { if (!busy && !editing) a.run(st.launchers[it].id) }, desc = { st.launchers[it].name }, key = { st.launchers[it].id },
                        extras = endTiles(launchEnd(editing, connected), { a.offers(); adding = true }, { editing = !editing })) { i ->
                        val l = st.launchers[i]
                        val s = st.progress[l.id]
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            if (s == ItemState.Launching) Spinner(Modifier.size(28.dp))
                            else TileIcon(l.id, st.icons[l.id], a.icon) { Ic(launchIcon(l.icon), tint = when (s) { ItemState.Failed -> Deck.danger; ItemState.Launched, ItemState.AlreadyRunning -> Deck.ok; else -> Deck.text }, size = 32.dp) }
                            Label(l.name, Modifier.padding(horizontal = 4.dp), size = 13.sp, maxLines = 2)
                            val line = launchStatus(s)?.let { if (s == ItemState.Failed) st.errors[l.id] ?: stringResource(it) else stringResource(it) }
                            if (line != null) Label(line, Modifier.padding(horizontal = 4.dp), size = 11.sp, color = if (s == ItemState.Failed) Deck.danger else Deck.dim, weight = FontWeight.Normal)
                        }
                        if (editing) Box(Modifier.align(Alignment.TopEnd).riseIn()) { Seal(stringResource(R.string.launch_remove, l.name)) { a.remove(l.id) } }
                    }
                }
            }
        }
        val opErr = st.lastOp?.takeIf { !it.ok }
        val note: String? = when {
            !connected -> stringResource(R.string.launch_pc_off)
            st.result?.code == "too-fast" -> stringResource(R.string.launch_wait)
            opErr != null -> opErr.error ?: stringResource(R.string.launch_didnt_work)
            else -> null
        }
        if (note != null && !adding) Plaque(Modifier.align(Alignment.BottomCenter).padding(bottom = Tokens.Space.lg).riseIn().pressable(onTap = a.clearOp)) { Label(note, size = 12.sp, maxLines = 2) }
        if (adding) AddGateway(st, a) { adding = false; a.clearOp() }
    }
}

/**
 * A tile's picture: the generic glyph, with the PC's real icon fading in over it once loaded. One fixed-size box either way, so
 * nothing shifts while it loads. Reduced motion: it just appears. [hash] only keys the reload when the PC sends a new picture.
 */
@Composable
fun TileIcon(id: String, hash: String?, load: suspend (String) -> android.graphics.Bitmap?, size: androidx.compose.ui.unit.Dp = 44.dp, glyph: @Composable () -> Unit) {
    val bmp by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, id, hash) { value = load(id)?.asImageBitmap() }
    val reduced = rememberReducedMotion()
    val shown by animateFloatAsState(if (bmp != null) 1f else 0f, if (reduced) snap() else tween(Tokens.Motion.DurMed, easing = Tokens.Motion.easeOut), label = "tile-icon")
    Box(Modifier.size(size), Alignment.Center) {
        Box(Modifier.graphicsLayer { alpha = 1f - shown }) { glyph() }
        bmp?.let { Image(it, null, Modifier.fillMaxSize().graphicsLayer { alpha = shown }) }
    }
}

/** The end tiles for a state: Edit outside edit mode, Add then Done in it; none while the PC is away. Pure, so it is unit-tested. */
enum class LaunchEnd { Edit, Add, Done }
fun launchEnd(editing: Boolean, connected: Boolean): List<LaunchEnd> = when {
    !connected -> emptyList()
    editing -> listOf(LaunchEnd.Add, LaunchEnd.Done)
    else -> listOf(LaunchEnd.Edit)
}

@Composable
private fun endTiles(kinds: List<LaunchEnd>, add: () -> Unit, toggle: () -> Unit): List<EndTile> = kinds.map { k ->
    val (icon, label) = when (k) { LaunchEnd.Edit -> R.drawable.ic_edit to R.string.launch_edit; LaunchEnd.Add -> R.drawable.ic_plus to R.string.launch_add; LaunchEnd.Done -> R.drawable.ic_check to R.string.launch_done }
    val text = stringResource(label)
    EndTile(k.name, text, if (k == LaunchEnd.Add) add else toggle) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Ic(icon, tint = Deck.text, size = 28.dp); Label(text, size = 13.sp)
        }
    }
}

/** Round hold-to-confirm remove button (the shared HoldButton). */
@Composable
private fun Seal(desc: String, onConfirm: () -> Unit) = HoldButton(R.drawable.ic_trash, desc, onConfirm, Modifier.size(40.dp), iconSize = 18.dp)

/** Offer list from the PC plus a link field in a dialog card. Tapping an offer sends its id; the field sends a link the PC validates. */
@Composable
private fun AddGateway(st: LaunchState, a: LaunchActions, close: () -> Unit) {
    var link by remember { mutableStateOf("") }
    val before = remember { st.launchers.size }
    LaunchedEffect(st.launchers.size) { if (st.launchers.size > before) close() } // the PC accepted: its new catalog arrived
    Box(Modifier.fillMaxSize().background(Color(0xAA000000)).pointerInput(Unit) { detectTapGestures { close() } }, Alignment.Center) {
        Card(Modifier.widthIn(max = 420.dp).fillMaxHeight(.9f).pointerInput(Unit) { detectTapGestures {} }.riseIn()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Label(stringResource(R.string.launch_add_title), size = 16.sp, align = TextAlign.Start, modifier = Modifier.weight(1f))
                IconBtn(R.drawable.ic_close, stringResource(R.string.close), close, size = 48.dp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Tokens.Space.sm), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).heightIn(min = 48.dp).panel().padding(horizontal = 12.dp), Alignment.CenterStart) {
                    BasicTextField(link, { link = it }, Modifier.fillMaxWidth(), singleLine = true, cursorBrush = SolidColor(Deck.text),
                        textStyle = TextStyle(color = Deck.text, fontSize = 15.sp), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
                    if (link.isEmpty()) Body(stringResource(R.string.launch_link_hint), color = Deck.text.copy(alpha = .6f), size = 13.sp, align = TextAlign.Start, maxLines = 1)
                }
                Btn(stringResource(R.string.launch_link_add), { a.addLink(link.trim()) }, primary = true, icon = R.drawable.ic_check)
            }
            st.lastOp?.takeIf { !it.ok }?.let { Body(it.error ?: stringResource(R.string.launch_didnt_work), color = Deck.danger, size = 13.sp) }
            val offers = st.offers
            if (offers == null) Body(stringResource(R.string.launch_asking), size = 13.sp)
            else LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(Tokens.Space.xs)) {
                items(offers, key = { it.id }) { o ->
                    Btn(o.name, { a.add(o.id) }, Modifier.fillMaxWidth(), icon = launchIcon(o.icon))
                }
            }
        }
    }
}
