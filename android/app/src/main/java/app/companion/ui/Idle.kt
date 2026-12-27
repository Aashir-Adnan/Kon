package app.companion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.ui.theme.Tokens

/**
 * What a page shows in place of its focal content while its feature is inactive (Studio closed, nothing playing, ...).
 * A softly glowing icon over a small plaque; the scenery behind is untouched. [action] adds one button under it.
 * The only motion is the glow's slow breathing (opacity + scale, shared tokens, still under reduced motion, off while the page is off-screen).
 */
@Composable
fun IdleScreen(icon: Int, title: String, hint: String, active: Boolean, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Column(modifier.fillMaxSize().padding(4.dp).riseIn(), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp), Alignment.Center) {
            if (active) Glow()
            Ic(icon, tint = Deck.text, size = 32.dp)
        }
        Plaque {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Label(title, size = 16.sp, maxLines = 2)
                if (hint.isNotEmpty()) Body(hint, color = Deck.dim, size = 12.sp, maxLines = 2)
            }
        }
        if (action != null) Btn(action, onAction, primary = true, size = 13.sp)
    }
}

/** Soft accent glow behind the icon: its opacity and size breathe slowly. */
@Composable
private fun Glow() {
    val t = infinite(Tokens.Motion.LoopBreathe, easing = Tokens.Motion.easeInOut, reverse = true)
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = .35f + .4f * t.value; scaleX = .9f + .2f * t.value; scaleY = scaleX }) {
        drawCircle(Brush.radialGradient(listOf(Deck.hi, Deck.hi.copy(alpha = 0f)), center, size.minDimension / 2))
    }
}
