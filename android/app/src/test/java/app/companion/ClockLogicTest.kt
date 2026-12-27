package app.companion

import app.companion.ui.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.util.Locale

class ClockLogicTest {
    @Test fun handAngles() {
        val a = handAngles(15, 30, 30)
        assertEquals(105f, a.hour, .01f); assertEquals(183f, a.minute, .01f); assertEquals(180f, a.second, .01f)
        assertEquals(0f, handAngles(0, 0, 0).hour, 0f); assertEquals(0f, handAngles(12, 0, 0).hour, 0f)
    }

    @Test fun dayAndDateAreSeparate() {
        val t = LocalDateTime.of(2026, 12, 26, 9, 0)
        assertEquals("SATURDAY", dayText(t, Locale.ENGLISH))
        assertEquals("26" to "DECEMBER", dateParts(t, Locale.ENGLISH))
        assertEquals("SAMEDI", dayText(t, Locale.FRENCH))
        assertEquals("26" to "DÉCEMBRE", dateParts(t, Locale.FRENCH))
        assertEquals("1" to "JANUARY", dateParts(LocalDateTime.of(2027, 1, 1, 0, 0), Locale.ENGLISH)) // no leading zero
        assertEquals("FRIDAY", dayText(LocalDateTime.of(2027, 1, 1, 0, 0), Locale.ENGLISH)) // midnight is already the new day
    }

    @Test fun tickIsOnTheNextBoundaryAndNeverZero() {
        assertEquals(1000L, msUntilNextTick(5000, true)); assertEquals(1L, msUntilNextTick(5999, true))
        assertEquals(60_000L, msUntilNextTick(120_000, false)); assertEquals(1L, msUntilNextTick(179_999, false))
        assertTrue(msUntilNextTick(-1, true) in 1..1000)
    }

    @Test fun nightWindow() {
        assertTrue(isNight(22)); assertTrue(isNight(23)); assertTrue(isNight(0)); assertTrue(isNight(5))
        assertFalse(isNight(6)); assertFalse(isNight(12)); assertFalse(isNight(21))
    }
}
