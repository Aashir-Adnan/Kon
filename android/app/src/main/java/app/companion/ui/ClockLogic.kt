package app.companion.ui

import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

/** Pure clock maths: no Android, so it is unit-tested on the JVM. */

class HandAngles(val hour: Float, val minute: Float, val second: Float) // degrees, clockwise from 12

fun handAngles(h: Int, m: Int, s: Int) = HandAngles((h % 12) * 30f + m * 0.5f, m * 6f + s * 0.1f, s * 6f)

fun weekdayText(t: LocalDateTime, locale: Locale) = t.dayOfWeek.getDisplayName(TextStyle.FULL, locale)
fun monthText(t: LocalDateTime, locale: Locale) = t.month.getDisplayName(TextStyle.FULL, locale)

/** "WEDNESDAY · 26 DECEMBER", weekday optional. */
fun dateLine(t: LocalDateTime, weekday: Boolean, locale: Locale): String =
    ((if (weekday) weekdayText(t, locale) + " · " else "") + t.dayOfMonth + " " + monthText(t, locale)).uppercase(locale)

/** Milliseconds until the next redraw: the next second (perSecond) or the next minute. */
fun msUntilNextTick(nowMs: Long, perSecond: Boolean): Long {
    val step = if (perSecond) 1000L else 60_000L
    return step - Math.floorMod(nowMs, step)
}

/** Night look from 22:00 to 05:59. */
fun isNight(h: Int) = h >= 22 || h < 6
