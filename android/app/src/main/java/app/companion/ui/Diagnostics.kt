package app.companion.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.LinkState
import app.companion.R
import app.companion.proto.CmdEntry
import kotlinx.coroutines.delay

/** Everything the owner needs for a bug report, in plain text. Pure, so it is unit-tested. */
fun diagLines(state: LinkState, reconnecting: Boolean, bytesIn: Long, bytesOut: Long, errors: Map<String, String>, cmds: List<CmdEntry>): List<String> = buildList {
    add(when (state) {
        is LinkState.Connected -> "Link: ${state.via}" + (if (reconnecting) " (dropped, reconnecting)" else " (up, ping answered)") +
            " · ${if (state.ready.encrypted) "encrypted" else "legacy"} · PC ${state.ready.companionVersion ?: "?"}"
        is LinkState.Connecting -> "Link: connecting via ${state.via}"
        is LinkState.Failed -> "Link: not connected: ${state.reason}" + (state.detail?.let { " ($it)" } ?: "")
        LinkState.NotPaired -> "Link: not paired"
    })
    add("Bytes: sent $bytesOut, received $bytesIn")
    errors.toSortedMap().forEach { (t, e) -> add("Last $t problem: $e") }
    add("Commands (newest first):")
    if (cmds.isEmpty()) add("  none yet")
    cmds.forEach { c -> add("  ${c.command}: ${c.step}" + (if (c.endAt > 0) " in ${c.endAt - c.at} ms" else " (open)")) }
}

/** Link diagnostics (reached from the garage). Refreshes once a second while shown. */
@Composable
fun DiagnosticsScreen(lines: () -> List<String>, onClose: () -> Unit) {
    var now by remember { mutableStateOf(lines()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = lines() } }
    Column(Modifier.fillMaxSize().displayCutoutPadding().padding(12.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn(R.drawable.ic_arrow_right, stringResource(R.string.back), onClose, Modifier.graphicsLayer { scaleX = -1f }, ghost = true, size = 48.dp)
            Label(stringResource(R.string.diag_link), size = 22.sp)
        }
        now.forEach { Body(it, align = TextAlign.Start, size = 14.sp) }
    }
}
