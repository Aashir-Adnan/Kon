package app.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.companion.ui.theme.Tokens
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.proto.CmdFail
import app.companion.proto.Outbox
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

/** The notice for a command that had no effect. [deckStatus]: the soundboard's status, to say which Studio setting is missing. */
fun failText(f: CmdFail, deckStatus: String): Int = when (f.why) {
    CmdFail.Why.NoLink -> if (f.step == null) R.string.cmd_no_link else R.string.cmd_link_lost
    // which step it got to, so the owner's report says where it broke
    CmdFail.Why.NoAnswer -> when (f.step) { null -> R.string.cmd_not_sent; Outbox.Step.Sent -> R.string.cmd_not_acked; Outbox.Step.Acked -> R.string.cmd_no_answer }
    CmdFail.Why.Refused -> when (f.code) {
        "unavailable" -> if (f.module == "sounddeck") { if (deckStatus == "disabled") R.string.cmd_sd_off else R.string.cmd_sd_down } else R.string.cmd_media_unsupported
        "unsupported" -> R.string.cmd_media_unsupported
        "not-found" -> R.string.cmd_not_found
        "busy" -> R.string.cmd_busy
        "no-media-session" -> R.string.cmd_no_media
        "refused-by-player" -> R.string.cmd_player_refused
        else -> R.string.cmd_failed
    }
}

/** Which link carries the home ("Connected via Wi-Fi"), or that it dropped and is being retried. Next to the battery chip, same style. */
@Composable
fun LinkChip(via: String, reconnecting: Boolean, modifier: Modifier = Modifier) {
    val (icon, text) = when {
        reconnecting -> (if (via == "bluetooth") R.drawable.ic_bluetooth_off else R.drawable.ic_wifi_off) to R.string.link_reconnecting
        via == "bluetooth" -> R.drawable.ic_bluetooth to R.string.link_bluetooth
        via == "wifi" -> R.drawable.ic_wifi to R.string.link_wifi
        else -> R.drawable.ic_desktop to R.string.link_other
    }
    Row(modifier.height(24.dp).clip(RoundedCornerShape(Tokens.Radius.sm)).background(Deck.panel.copy(alpha = .85f)).padding(horizontal = 8.dp)
        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
        Ic(icon, tint = if (reconnecting) Deck.danger else Deck.text, size = 14.dp)
        Label(stringResource(text, via), size = 11.sp)
    }
}

/** Shows each failed command for 3 s as a small plaque (shared rise-in), newest replaces older. Never blocks input. */
@Composable
fun CmdNotice(fails: Flow<CmdFail>, deckStatus: String, modifier: Modifier = Modifier) {
    var shown by remember { mutableStateOf<Pair<CmdFail, Long>?>(null) }
    LaunchedEffect(fails) { var n = 0L; fails.collect { shown = it to ++n } }
    val cur = shown ?: return
    LaunchedEffect(cur) { delay(3000); if (shown == cur) shown = null }
    key(cur.second) {
        Plaque(modifier.riseIn().semantics { liveRegion = LiveRegionMode.Polite }) {
            Label(stringResource(failText(cur.first, deckStatus), cur.first.code ?: cur.first.command), size = 14.sp, maxLines = 2)
        }
    }
}
