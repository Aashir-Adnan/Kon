package app.companion.scenery

import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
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

/**
 * One gesture, one owner, between a carousel and the page pager around it. A drag that moved the carousel keeps its
 * leftover and its fling here, so the pager is never dragged part-way (it was left stuck between pages, or skipped one).
 * A drag that starts with the carousel already at its end moves nothing here and goes wholly to the pager, fling included
 * (see [ownedFling]).
 */
class OneOwner : NestedScrollConnection {
    var moved = false; private set
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (consumed.x != 0f) moved = true
        return if (moved) available else Offset.Zero
    }
    override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
        (if (moved) available else Velocity.Zero).also { moved = false }
}

/** Flings with [snap] only when this gesture moved the carousel; otherwise hands the whole velocity on. A snap fling
 *  swallows it even when it cannot move, and without velocity the pager never settled: it rested part-way between pages. */
@Composable
fun ownedFling(owner: OneOwner, snap: FlingBehavior): FlingBehavior = remember(owner, snap) {
    object : FlingBehavior {
        override suspend fun ScrollScope.performFling(initialVelocity: Float): Float =
            if (owner.moved) with(snap) { performFling(initialVelocity) } else initialVelocity
    }
}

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
 * - [extras]: ghost (dimmed) tiles after the last entry (the launcher's Edit, or Add and Done), each acting on tap.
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
    extras: List<EndTile> = emptyList(),
    content: @Composable BoxScope.(Int) -> Unit,
) {
    val reduced = rememberReducedMotion()
    val scope = rememberCoroutineScope()
    val select = rememberUpdatedState(onSelect)
    val total = count + extras.size
    LaunchedEffect(state) {
        snapshotFlow { if (state.isScrollInProgress) -1 else centredItem(state) }.distinctUntilChanged().collect {
            if (it in 0 until count) select.value(it)
        }
    }
    val owner = remember { OneOwner() }
    BoxWithConstraints(modifier.nestedScroll(owner)) {
        val h = maxHeight * .86f; val w = tileWidth(h)
        val side = ((maxWidth - w) / 2).coerceAtLeast(0.dp)
        LazyRow(Modifier.fillMaxSize(), state, PaddingValues(horizontal = side), verticalAlignment = Alignment.CenterVertically,
            flingBehavior = ownedFling(owner, rememberSnapFlingBehavior(state))) {
            items(total, key = { if (it < count) key(it) else "end-" + extras[it - count].key }) { i ->
                val ghost = i >= count
                val end = extras.getOrNull(i - count)
                Box(Modifier.size(w, h)
                    .graphicsLayer { // shrink + fade with distance from the centre (transform/opacity only)
                        val info = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == i }
                        val mid = (state.layoutInfo.viewportStartOffset + state.layoutInfo.viewportEndOffset) / 2f
                        val d = info?.let { abs(it.offset + it.size / 2f - mid) / it.size }?.coerceAtMost(2f) ?: 1f
                        val k = if (reduced) (if (d < .5f) 1f else .8f) else 1f - .18f * d
                        scaleX = k; scaleY = k; transformOrigin = androidx.compose.ui.graphics.TransformOrigin(.5f, 1f)
                        alpha = (if (ghost) .55f else 1f) * (1f - .3f * d.coerceAtMost(1f))
                    }
                    .semantics { contentDescription = end?.desc ?: desc(i); role = Role.Button; selected = centredItem(state) == i }
                    .pressable(onTap = {
                        if (end != null) end.onTap()
                        else if (centredItem(state) == i) onActivate(i)
                        else scope.launch { if (reduced) state.scrollToItem(i) else state.animateScrollToItem(i) }
                    })) {
                    Box(Modifier.fillMaxSize().padding(horizontal = 6.dp).clip(RoundedCornerShape(Tokens.Radius.lg))
                        .background(if (ghost) Color.White.copy(alpha = .06f) else Deck.panel.copy(alpha = .92f))
                        .border(2.dp, if (ghost) Deck.bezel else Color.Transparent, RoundedCornerShape(Tokens.Radius.lg)).padding(8.dp), Alignment.Center) {
                        if (end != null) end.content(this) else content(i)
                    }
                }
            }
        }
    }
}

/** A ghost tile after the entries: [key] keeps its slot stable, [desc] is its spoken label. */
class EndTile(val key: String, val desc: String, val onTap: () -> Unit, val content: @Composable BoxScope.() -> Unit)

/** Slot width of one tile at [height]. */
fun tileWidth(height: Dp): Dp = height * .8f
