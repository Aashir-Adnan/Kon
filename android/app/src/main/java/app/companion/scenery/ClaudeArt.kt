package app.companion.scenery

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.companion.R

/**
 * Claude monitor sprites: the plain pixel mascot from design/scenery/mascot.py (a swappable asset). The avatar walks the
 * bottom edge of the claude scene's "focal" rect (the desk top); session cards show the same mascot in a pose per state.
 */
object ClaudeArt {
    /** Avatar, 72x56, feet on the bottom edge, facing right (mirror for left). */
    val idle = R.drawable.mascot_idle
    val talk = R.drawable.mascot_talk
    val walk = intArrayOf(R.drawable.mascot_walk1, R.drawable.mascot_walk2, R.drawable.mascot_walk3, R.drawable.mascot_walk4)
    val wave = R.drawable.mascot_wave
    val celebrate = R.drawable.mascot_celebrate
    /** Session poses on the cards: working (typing), resting (idle, eyes half shut). */
    val work = R.drawable.mascot_work
    val rest = R.drawable.mascot_rest
    const val AvatarAspect = 72f / 56f
    /** One walk frame per this many ms (4 frames, about two steps a second at 0.06 stage widths/s). */
    const val WalkFrameMs = 140
}

/** Speech bubble with a downward tail at the bottom centre; it stretches to any size. Pad the content by [tail] at the bottom. */
class BubbleShape(private val corner: Dp = 14.dp, val tail: Dp = 9.dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val r = with(density) { corner.toPx() }; val t = with(density) { tail.toPx() }
        val body = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height - t, CornerRadius(r))) }
        val tip = Path().apply { moveTo(size.width / 2 - t, size.height - t - 1); lineTo(size.width / 2, size.height); lineTo(size.width / 2 + t, size.height - t - 1); close() }
        return Outline.Generic(Path.combine(PathOperation.Union, body, tip))
    }
}
