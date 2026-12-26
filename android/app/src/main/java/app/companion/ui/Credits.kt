package app.companion.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.R

/** Credits (reached from the Settings page): the art sources. */
@Composable
fun CreditsScreen(onClose: () -> Unit) {
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(12.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn(R.drawable.ic_arrow_right, stringResource(R.string.back), onClose, Modifier.graphicsLayer { scaleX = -1f }, ghost = true, size = 48.dp)
            Label(stringResource(R.string.credits), size = 22.sp)
        }
        Label(stringResource(R.string.credits_art), size = 15.sp, align = TextAlign.Start)
        Body(stringResource(R.string.credits_art_body), align = TextAlign.Start)
    }
}
