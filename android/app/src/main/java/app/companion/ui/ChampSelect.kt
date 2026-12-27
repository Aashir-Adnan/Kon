package app.companion.ui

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
class ChampActions(val hover: (Int) -> Unit = {}, val lock: () -> Unit = {}, val swap: (Int) -> Unit = {}, val reroll: () -> Unit = {})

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

@Composable
private fun Tile(label: String, modifier: Modifier = Modifier, selected: Boolean = false, dim: Boolean = false, onTap: (() -> Unit)? = null) {
    val m = if (onTap != null) modifier.semantics { role = Role.Button }.pressable(onTap = onTap) else modifier
    Box(m.alpha(if (dim) .4f else 1f).background(if (selected) Teal else Navy, RoundedCornerShape(4.dp))
        .border(if (selected) 2.dp else 1.dp, if (selected) Gold else GoldDk, RoundedCornerShape(4.dp)).padding(4.dp), Alignment.Center) {
        Text(label, color = Cream, fontSize = 11.sp, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Grid(m: MatchState, c: Champ, a: ChampActions?) {
    var q by remember { mutableStateOf("") }
    var picked by remember(c.turnAction) { mutableIntStateOf(c.turnChampion) }
    val shown = remember(c.avail, q, m.names) { c.avail.map { it to name(m, it) }.filter { q.isBlank() || it.second.contains(q.trim(), true) }.sortedBy { it.second } }
    Row(Modifier.padding(end = 60.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) { // clear of the battery chip
        BasicTextField(q, { q = it }, Modifier.weight(1f).height(32.dp).border(1.dp, GoldDk, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 6.dp),
            singleLine = true, textStyle = androidx.compose.ui.text.TextStyle(color = Cream, fontSize = 13.sp), cursorBrush = SolidColor(Gold),
            decorationBox = { f -> if (q.isEmpty()) Text(stringResource(R.string.cs_search), color = Color(0xFF7A8794), fontSize = 13.sp); f() })
        if (a != null) GoldButton(stringResource(if (c.turnKind == "ban") R.string.cs_ban else R.string.cs_lock), { a.lock() }, Modifier.widthIn(min = 120.dp).height(32.dp).alpha(if (picked > 0) 1f else .4f))
    }
    LazyVerticalGrid(GridCells.Adaptive(84.dp), Modifier.fillMaxSize().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(shown, key = { it.first }) { (id, n) ->
            Tile(n, Modifier.height(48.dp), selected = id == picked, onTap = a?.let { { picked = id; it.hover(id) } })
        }
    }
}

@Composable
private fun Aram(m: MatchState, c: Champ, a: ChampActions?) {
    Row(Modifier.padding(end = 60.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Tile(name(m, c.me), Modifier.size(width = 120.dp, height = 64.dp), selected = true)
        Text(stringResource(R.string.cs_yours), color = Color(0xFF9AA4B0), fontSize = 12.sp, modifier = Modifier.weight(1f))
        if (a != null && c.rerolls > 0) GoldButton(stringResource(R.string.cs_reroll, c.rerolls), { a.reroll() }, Modifier.widthIn(min = 130.dp).height(36.dp))
    }
    Text(stringResource(R.string.cs_bench), color = Color(0xFF9AA4B0), fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp, bottom = 6.dp))
    LazyVerticalGrid(GridCells.Adaptive(84.dp), Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items(c.bench, key = { it }) { id -> Tile(name(m, id), Modifier.height(48.dp), onTap = a?.let { { it.swap(id) } }) }
    }
    if (c.bench.isEmpty()) Text(stringResource(R.string.cs_bench_empty), color = Color(0xFF9AA4B0), fontSize = 12.sp)
}

@Composable
private fun Team(m: MatchState, c: Champ) {
    Text(stringResource(R.string.cs_team), color = Color(0xFF9AA4B0), fontSize = 12.sp, modifier = Modifier.padding(bottom = 6.dp))
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) { c.mine.forEach { (_, id) -> Tile(name(m, id), Modifier.weight(1f).height(56.dp), selected = id == c.me && id > 0) } }
    Text(stringResource(R.string.cs_bans), color = Color(0xFF9AA4B0), fontSize = 12.sp, modifier = Modifier.padding(top = 12.dp, bottom = 6.dp))
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(6.dp)) { (c.bansMine + c.bansTheirs).take(10).forEach { id -> Tile(name(m, id), Modifier.weight(1f).height(40.dp), dim = true) } }
}
