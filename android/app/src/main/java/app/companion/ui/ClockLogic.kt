package app.companion.ui

import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

/** Pure clock maths: no Android, so it is unit-tested on the JVM. */

class HandAngles(val hour: Float, val minute: Float, val second: Float) // degrees, clockwise from 12

fun handAngles(h: Int, m: Int, s: Int) = HandAngles((h % 12) * 30f + m * 0.5f, m * 6f + s * 0.1f, s * 6f)

/** The day for the plaque: "SATURDAY" (locale's full weekday name, upper case). */
fun dayText(t: LocalDateTime, locale: Locale): String = t.dayOfWeek.getDisplayName(TextStyle.FULL_STANDALONE, locale).uppercase(locale)

/** The date for the calendar: day of month in the locale's digits ("26") and the month name ("DECEMBER"). */
fun dateParts(t: LocalDateTime, locale: Locale): Pair<String, String> =
    String.format(locale, "%d", t.dayOfMonth) to t.month.getDisplayName(TextStyle.FULL_STANDALONE, locale).uppercase(locale)

/** Milliseconds until the next redraw: the next second (perSecond) or the next minute. */
fun msUntilNextTick(nowMs: Long, perSecond: Boolean): Long {
    val step = if (perSecond) 1000L else 60_000L
    return step - Math.floorMod(nowMs, step)
}

/** Night look from 22:00 to 05:59. */
fun isNight(h: Int) = h >= 22 || h < 6
