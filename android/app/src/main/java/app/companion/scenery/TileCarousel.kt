package app.companion.scenery

import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import app.companion.ui.Deck
import app.companion.ui.theme.Tokens
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.companion.ui.pressable
import app.companion.ui.rememberReducedMotion
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Index of the item whose centre is nearest the row's centre (the selected tile), or -1 when empty. */
fun centredItem(state: LazyListState): Int {
    val info = state.layoutInfo
    val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2
    return info.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - mid) }?.index ?: -1
}

/**
 * The launcher's carousel of app tiles (put it on the launcher scene's TV, `Modifier.anchor("focal")`). Swipe or fling to move;
 * it snaps so one tile sits in the centre (the selected one, full size; the others shrink and fade with distance). Stateless
 * about the entries: the launcher page owns them.
 *
 * - [count] entries; [content] draws entry i inside its tile (icon + name).
 * - [onSelect] fires when a different entry settles in the centre; [onActivate] when the centred one is tapped.
 *   Tapping a side tile scrolls it to the centre.
 * - [onAdd]: when set, a ghost (dimmed) tile after the last entry adds one on tap; it draws [addContent].
 * - [key]: a stable key per entry (e.g. its id) so the row keeps its place when entries are added or removed.
 */
@Composable
fun TileCarousel(
    count: Int,
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    onSelect: (Int) -> Unit = {},
    onActivate: (Int) -> Unit = {},
    desc: (Int) -> String = { "${it + 1}" },
    key: (Int) -> Any = { it },
    onAdd: (() -> Unit)? = null,
    addContent: @Composable BoxScope.() -> Unit = {},
    content: @Composable BoxScope.(Int) -> Unit,
) {
    val reduced = rememberReducedMotion()
    val scope = rememberCoroutineScope()
    val select = rememberUpdatedState(onSelect)
    val total = count + if (onAdd != null) 1 else 0
    LaunchedEffect(state) {
        snapshotFlow { if (state.isScrollInProgress) -1 else centredItem(state) }.distinctUntilChanged().collect {
            if (it in 0 until count) select.value(it)
        }
    }
    BoxWithConstraints(modifier) {
        val h = maxHeight * .86f; val w = tileWidth(h)
        val side = ((maxWidth - w) / 2).coerceAtLeast(0.dp)
        LazyRow(Modifier.fillMaxSize(), state, PaddingValues(horizontal = side), verticalAlignment = Alignment.CenterVertically,
            flingBehavior = rememberSnapFlingBehavior(state)) {
            items(total, key = { if (it < count) key(it) else "kit-add" }) { i ->
                val ghost = i >= count
                Box(Modifier.size(w, h)
                    .graphicsLayer { // shrink + fade with distance from the centre (transform/opacity only)
                        val info = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }
                        val mid = (state.layoutInfo.viewportStartOffset + state.layoutInfo.viewportEndOffset) / 2f
                        val d = info?.let { abs(it.offset + it.size / 2f - mid) / it.size }?.coerceAtMost(2f) ?: 1f
                        val k = if (reduced) (if (d < .5f) 1f else .8f) else 1f - .18f * d
                        scaleX = k; scaleY = k; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 1f)
                        alpha = (if (ghost) .55f else 1f) * (1f - .3f * d.coerceAtMost(1f))
                    }
                    .semantics { contentDescription = if (ghost) "Add" else desc(i); role = Role.Button; selected = centredItem(state) == i }
                    .pressable(onTap = {
                        if (ghost) onAdd?.invoke()
                        else if (centredItem(state) == i) onActivate(i)
                        else scope.launch { if (reduced) state.scrollToItem(i) else state.animateScrollToItem(i) }
                    })) {
                    Box(Modifier.fillMaxSize().padding(horizontal = 6.dp).clip(RoundedCornerShape(Tokens.Radius.lg))
                        .background(if (ghost) Color.White.copy(alpha = .06f) else Deck.panel.copy(alpha = .92f))
                        .border(2.dp, if (ghost) Deck.bezel else Color.Transparent, RoundedCornerShape(Tokens.Radius.lg)).padding(8.dp), Alignment.Center) {
                        if (ghost) addContent() else content(i)
                    }
                }
            }
        }
    }
}

/** Slot width of one tile at [height]. */
fun tileWidth(height: Dp): Dp = height * .8f
