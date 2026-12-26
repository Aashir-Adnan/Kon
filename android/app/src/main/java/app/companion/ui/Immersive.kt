package app.companion.ui

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import app.companion.ui.theme.Tokens
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.companion.R

/** Immersive, full bleed: status and navigation bars hidden, content drawn behind the notch. Call on create, resume and every focus
 *  gain (dialogs and permission prompts take focus). Android always lets an edge swipe peek the bars; transient keeps that peek an
 *  overlay that hides itself again, and the next focus change re-applies the hide. */
fun Activity.hideSystemBars() {
    if (android.os.Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
    WindowCompat.setDecorFitsSystemWindows(window, false)
    WindowCompat.getInsetsController(window, window.decorView).run {
        hide(WindowInsetsCompat.Type.systemBars())
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }
}

/** Battery level 0..1 from the sticky ACTION_BATTERY_CHANGED broadcast, live while composed; null until known. */
@Composable
fun rememberBattery(): State<Float?> {
    val ctx = LocalContext.current
    val level = remember { mutableStateOf<Float?>(null) }
    DisposableEffect(ctx) {
        fun read(i: Intent) = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1).takeIf { it > 0 }?.let { s -> i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1).takeIf { it >= 0 }?.let { it / s.toFloat() } }
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { level.value = read(i) } }
        ContextCompat.registerReceiver(ctx, r, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)?.let { level.value = read(it) }
        onDispose { ctx.unregisterReceiver(r) }
    }
    return level
}

/** The phone's battery as a small rounded chip with a battery icon (no percentage text): fill = level, red when low. Stands in for the hidden status bar. */
@Composable
fun BatteryChip(modifier: Modifier = Modifier) {
    val level = rememberBattery().value ?: return
    val desc = stringResource(R.string.battery_desc, (level * 100).toInt())
    Box(modifier.size(40.dp, 24.dp).clip(RoundedCornerShape(Tokens.Radius.sm)).background(Deck.panel.copy(alpha = .85f)).semantics { contentDescription = desc }, Alignment.Center) {
        Canvas(Modifier.size(24.dp, 12.dp)) { cell(level, Deck.dim, Offset.Zero, if (level < .2f) Deck.danger else Deck.text) }
    }
}

private fun DrawScope.cell(level: Float, c: Color, o: Offset, fill: Color = c) {
    val u = density; val w = size.width - 3 * u; val h = size.height
    drawRoundRect(c, o + Offset(u * .75f, u * .75f), Size(w - u * 1.5f, h - u * 1.5f), CornerRadius(2 * u), style = Stroke(1.5f * u))
    drawRect(c, o + Offset(w + .5f * u, h * .3f), Size(2.5f * u, h * .4f)) // the nub
    drawRect(fill, o + Offset(3 * u, 3 * u), Size((w - 6 * u) * level.coerceIn(.06f, 1f), h - 6 * u))
}
