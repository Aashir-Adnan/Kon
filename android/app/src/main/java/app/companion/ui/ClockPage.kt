package app.companion.ui

import android.text.format.DateFormat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.companion.scenery.SceneView
import app.companion.scenery.rememberScene
import app.companion.scenery.rememberSceneClock
import app.companion.ui.theme.Tokens
import kotlinx.coroutines.delay
import java.text.DateFormatSymbols
import java.time.LocalDateTime
import java.util.Locale

/**
 * Always-on clock page: a wall clock in the living room, where the TV hangs on the Spotify page (anchor "focal"). Standalone, needs no link
 * to the desktop. Ticks only while [active] (once a second for analog, once a minute for digital); nothing runs per frame.
 * Tap flips analog/digital (remembered). Night (22:00-06:00) dims the page.
 */
@Composable
fun ClockPage(active: Boolean) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("clock", 0) }
    var analog by remember { mutableStateOf(prefs.getBoolean("analog", false)) }
    val is24 = remember { DateFormat.is24HourFormat(ctx) }
    val locale = remember { Locale.getDefault() }
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(active, analog) {
        while (active) {
            now = LocalDateTime.now()
            delay(msUntilNextTick(System.currentTimeMillis(), perSecond = analog))
        }
    }
    val night = isNight(now.hour)
    val driftPx = with(LocalDensity.current) { 6.dp.toPx() }
    Box(Modifier.fillMaxSize().pointerInput(Unit) {
        detectTapGestures { analog = !analog; prefs.edit().putBoolean("analog", analog).apply() }
    }) {
        val t = rememberSceneClock(active)
        SceneView(rememberScene("clock"), fx = { l, s -> livingFx(l, s, t.value, Deck.accent, .45f) }, overlay = { sc ->
            with(sc) {
                // the face drifts a few dp along a slow loop (transform only; steps once a minute) against OLED burn-in
                val (dx, dy) = driftOffset(now.hour * 60 + now.minute, driftPx)
                Box(Modifier.anchor("focal").graphicsLayer { translationX = dx; translationY = dy }, Alignment.Center) {
                    if (analog) AnalogFace(now, locale) else DigitalFace(now, is24, locale)
                }
            }
        })
        if (night) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .35f))) // low-brightness night look
    }
}

/** Weekday and date under the time. */
@Composable
private fun DateLines(t: LocalDateTime, accent: Color, locale: Locale) {
    Label(weekdayText(t, locale).uppercase(locale), size = 12.sp, color = accent)
    Label(t.dayOfMonth.toString() + " " + monthText(t, locale).uppercase(locale), size = 12.sp)
}

@Composable
private fun DigitalFace(t: LocalDateTime, is24: Boolean, locale: Locale) {
    val tx = timeText(t.hour, t.minute, is24)
    BoxWithConstraints(Modifier.fillMaxSize(), Alignment.Center) {
        val size = with(LocalDensity.current) { minOf(maxWidth.toPx() * 0.25f, maxHeight.toPx() * 0.4f).toSp() }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Label(tx.time, size = size, maxLines = 1)
            if (tx.suffix.isNotEmpty()) Label(DateFormatSymbols.getInstance(locale).amPmStrings[if (t.hour < 12) 0 else 1], size = 11.sp)
            Spacer(Modifier.height(6.dp))
            DateLines(t, Deck.hi, locale)
        }
    }
}

@Composable
private fun AnalogFace(t: LocalDateTime, locale: Locale) {
    val a = handAngles(t.hour, t.minute, t.second)
    val ink = Deck.text; val accent = Deck.hi
    Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
        Canvas(Modifier.weight(1f, fill = false).fillMaxHeight(.7f).aspectRatio(1f)) {
            val c = center; val r = size.minDimension / 2
            drawCircle(Deck.panel.copy(alpha = .92f), r * 1.08f, c) // the wall clock's dial
            drawCircle(Deck.bezel, r * 1.08f, c, style = androidx.compose.ui.graphics.drawscope.Stroke(r * .04f))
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
        Spacer(Modifier.height(4.dp))
        DateLines(t, accent, locale)
    }
}
