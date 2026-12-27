package app.companion.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.match.Champ
import app.companion.match.MatchState

/** What a tap in champion select does. Each is one command to the PC, only on a tap. Null in [MatchActions] = view only. */
class ChampActions(val hover: (Int) -> Unit = {}, val lock: () -> Unit = {}, val swap: (Int) -> Unit = {}, val reroll: () -> Unit = {}, val trade: (Int, String) -> Unit = { _, _ -> })

private fun name(m: MatchState, id: Int) = if (id <= 0) "—" else m.names[id] ?: "#$id"

/** "27" -> "0:27" */
private fun mmss(s: Int) = "%d:%02d".format(s / 60, s % 60)

/**
 * Champion select in landscape: the ring popup on the left (title + phase timer, the ring counts the phase down), the content on
 * the right. Draft: a searchable grid while it is my turn to ban or pick, else my team's picks and the bans. ARAM: my champion, the
 * bench (tap to swap) and the reroll count. Same navy, gold and serif as every other League state.
 */
@Composable
fun ChampSelect(m: MatchState, c: Champ, a: ChampActions?, active: Boolean, glow: State<Float>?) {
    var total by remember(c.phase, c.turnAction) { mutableIntStateOf(maxOf(c.timer, 1)) }
    if (c.timer > total) total = c.timer
    BoxWithConstraints(Modifier.fillMaxSize().background(Night).padding(horizontal = 20.dp, vertical = 12.dp)) {
        val d = maxHeight * .62f
        Row(Modifier.fillMaxSize(), Arrangement.spacedBy(20.dp), Alignment.CenterVertically) {
            Box(Modifier.size(d), Alignment.Center) {
                Disc(c.timer / total.toFloat(), if (active) glow else null)
                Column(Modifier.padding(bottom = d * .06f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Emblem(Modifier.size(d * .17f))
                    Text(stringResource(titleOf(c)), color = Cream, fontFamily = FontFamily.Serif, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                        letterSpacing = 1.sp, maxLines = 2, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp, start = 24.dp, end = 24.dp))
                    PopupSub(mmss(c.timer))
                    m.answerError?.let { e -> Text(m.answerReason ?: stringResource(if (e == "failed") R.string.lg_err_fail else R.string.cs_err_gone), color = Color(0xFFFFB4A8), fontSize = 11.sp, maxLines = 2, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp, start = 28.dp, end = 28.dp)) }
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight().border(2.dp, Gold, RoundedCornerShape(6.dp)).background(Navy2, RoundedCornerShape(6.dp)).padding(10.dp)) {
                when {
                    c.aram -> Aram(m, c, a)
                    c.myTurn -> Grid(m, c, a)
                    else -> Team(m, c)
                }
            }
        }
    }
}

private fun titleOf(c: Champ) = when {
    c.aram -> R.string.cs_aram
    c.turnKind == "ban" -> R.string.cs_your_ban
    c.turnKind == "pick" -> R.string.cs_your_pick
    c.phase == "planning" -> R.string.cs_planning
    c.phase == "finalization" -> R.string.cs_final
    else -> R.string.lg_champ_t
}

/** A champion: the portrait when we have it (name only as a tiny caption and for accessibility), else the name. */
@Composable
private fun Tile(m: MatchState, id: Int, modifier: Modifier = Modifier, selected: Boolean = false, dim: Boolean = false, onTap: (() -> Unit)? = null, badge: @Composable (BoxScope.() -> Unit)? = null) {
    val nm = name(m, id)
    val img = remember(m.portraits[id]) { m.portraits[id]?.let { b -> runCatching { BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull() } }
    val tap = if (onTap != null) modifier.pressable(onTap = onTap) else modifier
    Box(tap.semantics(mergeDescendants = true) { contentDescription = nm; if (onTap != null) role = Role.Button }
        .alpha(if (dim) .4f else 1f).background(if (selected) Teal else Navy, RoundedCornerShape(4.dp))
        .border(if (selected) 2.dp else 1.dp, if (selected) Gold else GoldDk, RoundedCornerShape(4.dp)).padding(2.dp), Alignment.Center) {
        if (img != null) {
            Image(img, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
            Text(nm, color = Cream, fontSize = 8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.BottomCenter).background(Color(0xAA000000)).fillMaxWidth(), textAlign = TextAlign.Center)
        } else Text(nm, color = Cream, fontSize = 11.sp, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
        badge?.invoke(this)
    }
}

@Composable
private fun Grid(m: MatchState, c: Champ, a: ChampActions?) {
    var q by remember { mutableStateOf("") }
    var picked by remember(c.turnAction) { mutableIntStateOf(c.turnChampion) }
    val shown = remember(c.avail, q, m.names) { c.avail.map { it to name(m, it) }.filter { q.isBlank() || it.second.contains(q.trim(), true) }.sortedBy { it.second } }
    LaunchedEffect(c.turnChampion) { if (c.turnChampion > 0) picked = c.turnChampion } // the client's own hover wins
    Row(Modifier.padding(end = 60.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { // clear of the battery chip
        BasicTextField(q, { q = it }, Modifier.weight(1f).height(32.dp).border(1.dp, GoldDk, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 6.dp),
            singleLine = true, textStyle = androidx.compose.ui.text.TextStyle(color = Cream, fontSize = 13.sp), cursorBrush = SolidColor(Gold),
            decorationBox = { f -> if (q.isEmpty()) Text(stringResource(R.string.cs_search), color = Color(0xFF7A8794), fontSize = 13.sp); f() })
        if (a != null) GoldButton(stringResource(if (c.turnKind == "ban") R.string.cs_ban else R.string.cs_lock), { a.lock() }, Modifier.widthIn(min = 120.dp).height(32.dp).alpha(if (picked > 0) 1f else .4f))
    }
    LazyVerticalGrid(GridCells.Adaptive(64.dp), Modifier.fillMaxSize().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(shown, key = { it.first }) { (id, _) ->
            Tile(m, id, Modifier.aspectRatio(1f), selected = id == picked, onTap = a?.let { { picked = id; it.hover(id) } })
        }
    }
}

@Composable
private fun Aram(m: MatchState, c: Champ, a: ChampActions?) {
    Row(Modifier.padding(end = 60.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Tile(m, c.me, Modifier.size(72.dp), selected = true)
        Column(Modifier.weight(1f)) {
            Text(name(m, c.me), color = Cream, fontSize = 14.sp, fontFamily = FontFamily.Serif)
            Text(stringResource(R.string.cs_yours), color = Color(0xFF9AA4B0), fontSize = 11.sp)
        }
        if (a != null && c.rerolls > 0) GoldButton(stringResource(R.string.cs_reroll, c.rerolls), { a.reroll() }, Modifier.widthIn(min = 130.dp).height(36.dp))
    }
    Trades(m, c, a)
    Text(stringResource(R.string.cs_bench), color = Color(0xFF9AA4B0), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
    LazyVerticalGrid(GridCells.Adaptive(64.dp), Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(c.bench, key = { it }) { id -> Tile(m, id, Modifier.aspectRatio(1f), onTap = a?.let { { it.swap(id) } }) }
    }
    if (c.bench.isEmpty()) Text(stringResource(R.string.cs_bench_empty), color = Color(0xFF9AA4B0), fontSize = 12.sp)
}

/** My teammates, each with a swap control when the client offers a trade with them; a request they sent me shows Accept / Decline. */
@Composable
private fun Trades(m: MatchState, c: Champ, a: ChampActions?) {
    val mates = c.mine.filter { it.first != c.mine.firstOrNull { p -> p.second == c.me }?.first }
    if (mates.isEmpty() && c.trades.isEmpty()) return
    Text(stringResource(R.string.cs_team), color = Color(0xFF9AA4B0), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) {
        mates.forEach { (cell, id) ->
            val t = c.trades.firstOrNull { it.cell == cell && it.state in setOf("available", "sent", "received") }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Tile(m, id, Modifier.size(56.dp), selected = t?.state == "received")
                if (t != null && a != null) {
                    val (label, op) = when (t.state) { "available" -> R.string.cs_swap to "request"; "sent" -> R.string.cs_cancel to "cancel"; else -> R.string.cs_swap_wait to "" }
                    if (op.isNotEmpty()) Text(stringResource(label), color = Gold, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 3.dp).semantics { role = Role.Button }
                        .pressable(onTap = { a.trade(t.id, op) }).border(1.dp, GoldDk, RoundedCornerShape(3.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
                    else Text(stringResource(label), color = Color(0xFF9AA4B0), fontSize = 10.sp)
                } else if (t?.state == "sent") Text(stringResource(R.string.cs_sent), color = Color(0xFF9AA4B0), fontSize = 10.sp)
            }
        }
    }
    c.trades.firstOrNull { it.state == "received" }?.let { t ->
        val who = c.mine.firstOrNull { it.first == t.cell }?.second ?: 0
        Row(Modifier.fillMaxWidth().padding(top = 6.dp).background(Teal, RoundedCornerShape(4.dp)).border(1.dp, Gold, RoundedCornerShape(4.dp)).padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.cs_incoming, name(m, who)), color = Cream, fontSize = 12.sp, modifier = Modifier.weight(1f))
            if (a != null) {
                GoldButton(stringResource(R.string.cs_accept), { a.trade(t.id, "accept") }, Modifier.widthIn(min = 120.dp).height(30.dp))
                GoldButton(stringResource(R.string.cs_decline), { a.trade(t.id, "decline") }, Modifier.widthIn(min = 120.dp).height(30.dp))
            }
        }
    }
}

@Composable
private fun Team(m: MatchState, c: Champ) {
    Text(stringResource(R.string.cs_team), color = Color(0xFF9AA4B0), fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) { c.mine.forEach { (_, id) -> Tile(m, id, Modifier.weight(1f).aspectRatio(1f), selected = id == c.me && id > 0) } }
    Text(stringResource(R.string.cs_bans), color = Color(0xFF9AA4B0), fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) { (c.bansMine + c.bansTheirs).take(10).forEach { id -> Tile(m, id, Modifier.weight(1f).aspectRatio(1f), dim = true) } }
}
