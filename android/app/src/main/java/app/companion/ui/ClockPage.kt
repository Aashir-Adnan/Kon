package app.companion.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import java.util.Locale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import app.companion.scenery.SceneView
import app.companion.scenery.rememberScene
import app.companion.scenery.rememberSceneClock
import kotlinx.coroutines.delay
import java.time.LocalDateTime

/**
 * Always-on clock page: only the analog face, on the study wall clock (anchor "focal", at the frame centre, so the face sits
 * at the screen centre on any landscape aspect); the day sits on the plaque beside it, the date on the calendar. Standalone, needs no link to the desktop. Ticks once a second while [active];
 * nothing runs per frame. Night (22:00-06:00) dims the page.
 */
@Composable
fun ClockPage(active: Boolean) {
    val locale = remember { Locale.getDefault() }
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(active) {
        while (active) {
            now = LocalDateTime.now()
            delay(msUntilNextTick(System.currentTimeMillis(), perSecond = true))
        }
    }
    Box(Modifier.fillMaxSize()) {
        val t = rememberSceneClock(active)
        SceneView(rememberScene("clock"), fx = { l, s -> livingFx(l, s, t.value, Deck.accent, .45f) }, overlay = { sc ->
            with(sc) {
                AnalogFace(now, Modifier.anchor("focal").testTag("clockface"))
                // day on the plaque left of the clock, date on the calendar right of it; both follow `now`, so they turn at midnight
                Box(Modifier.anchor("day").testTag("clockday"), Alignment.Center) { FitText(dayText(now, locale), Deck.hi, 12.sp) }
                val (d, m) = dateParts(now, locale)
                Column(Modifier.anchor("date").testTag("clockdate"), Arrangement.Center, Alignment.CenterHorizontally) {
                    FitText(d, CalendarInk, 26.sp, FontWeight.Bold); FitText(m, CalendarInk, 9.sp)
                }
            }
        })
        if (isNight(now.hour)) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .35f))) // low-brightness night look
    }
}

private val CalendarInk = Color(0xFF2A2522) // printed ink on the calendar's paper (part of the art, not a theme colour)

/** One line, shrunk to fit its box's width (long weekday or month names in some locales). */
@Composable
private fun FitText(text: String, color: Color, max: TextUnit, weight: FontWeight = FontWeight.SemiBold) = BoxWithConstraints(contentAlignment = Alignment.Center) {
    val fit = with(LocalDensity.current) { (maxWidth.toPx() * .92f / (text.length.coerceAtLeast(1) * .62f)).toSp() }
    Text(text, maxLines = 1, softWrap = false, style = TextStyle(color = color, fontSize = if (fit < max) fit else max, fontWeight = weight, letterSpacing = 0.5.sp))
}

/** Ticks and hands drawn on the wall clock's own face: the canvas is the face (the focal box), centred on it. */
@Composable
private fun AnalogFace(t: LocalDateTime, modifier: Modifier) {
    val a = handAngles(t.hour, t.minute, t.second)
    val ink = Deck.text; val accent = Deck.hi
    Canvas(modifier) {
        val c = center; val r = size.minDimension / 2 * .9f
        for (i in 0 until 60) {
            val big = i % 5 == 0
            rotate(i * 6f, c) {
                drawLine(if (big) ink else Deck.dim, Offset(c.x, c.y - r), Offset(c.x, c.y - r + (if (big) r * .1f else r * .045f)), if (big) r * .03f else r * .012f, StrokeCap.Round)
            }
        }
        fun hand(deg: Float, len: Float, w: Float, col: Color) = rotate(deg, c) { drawLine(col, c, Offset(c.x, c.y - r * len), w, StrokeCap.Round) }
        hand(a.hour, .5f, r * .055f, ink); hand(a.minute, .76f, r * .04f, ink); hand(a.second, .84f, r * .015f, accent)
        drawCircle(accent, r * .04f, c)
    }
}
