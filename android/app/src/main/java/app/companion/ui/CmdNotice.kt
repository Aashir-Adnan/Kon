package app.companion.ui

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.sp
import app.companion.R
import app.companion.proto.CmdFail
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

/** The notice for a command that had no effect. [deckStatus]: the soundboard's status, to say which Studio setting is missing. */
fun failText(f: CmdFail, deckStatus: String): Int = when (f.why) {
    CmdFail.Why.NoLink -> R.string.cmd_no_link
    CmdFail.Why.NoAnswer -> R.string.cmd_no_answer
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
