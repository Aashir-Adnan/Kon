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
 * A lamp-lit icon over a carved tabula; the scenery behind is untouched. [action] adds one stone button under it.
 * The only motion is the lamp's slow breathing (opacity + scale, shared tokens, still under reduced motion, off while the page is off-screen).
 */
@Composable
fun IdleScreen(icon: Int, title: String, hint: String, active: Boolean, modifier: Modifier = Modifier, face: Face = Face.Marble, iconFace: Face = Face.Slate, // Slate icon = light ink, for dark tablets
               action: String? = null, onAction: () -> Unit = {}) {
    Column(modifier.fillMaxSize().padding(4.dp).riseIn(), Arrangement.spacedBy(8.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Box(Modifier.size(64.dp), Alignment.Center) {
            if (active) LampGlow()
            EngIc(icon, iconFace, size = 32.dp)
        }
        Tabula(face = face, seed = title.hashCode()) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Engraved(title, face, size = 16.sp, maxLines = 2)
                Engraved(hint, face, size = 11.sp, maxLines = 2)
            }
        }
        if (action != null) StoneButton(action, onAction, face = Face.Bronze, size = 13.sp)
    }
}

/** Flickering-lamp glow behind the icon: a soft amber disc whose opacity and size breathe slowly. */
@Composable
private fun LampGlow() {
    val t = infinite(Tokens.Motion.LoopBreathe, easing = Tokens.Motion.easeInOut, reverse = true)
    Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = .35f + .4f * t.value; scaleX = .9f + .2f * t.value; scaleY = scaleX }) {
        drawCircle(Brush.radialGradient(listOf(Tokens.Greek.flame, Tokens.Greek.flame.copy(alpha = 0f)), center, size.minDimension / 2))
    }
}
