package com.mlmvpn.scanner

import com.mlmvpn.scanner.utils.JalaliDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class JalaliDateTest {

    @Test
    fun gregorianToJalali_knownDatesAndLeapYearsAreExact() {
        // Nowruz 1403 (2024-03-20)
        assertEquals(JalaliDate.DateParts(1403, 1, 1), JalaliDate.gregorianToJalali(2024, 3, 20))
        // Gregorian leap day (2024-02-29) -> 1402/12/10
        assertEquals(JalaliDate.DateParts(1402, 12, 10), JalaliDate.gregorianToJalali(2024, 2, 29))
        // Jalali leap year 1403 Esfand 30 (2025-03-20)
        assertEquals(JalaliDate.DateParts(1403, 12, 30), JalaliDate.gregorianToJalali(2025, 3, 20))
        // Nowruz 1404 (2025-03-21)
        assertEquals(JalaliDate.DateParts(1404, 1, 1), JalaliDate.gregorianToJalali(2025, 3, 21))
    }

    @Test
    fun formatRange_formatsExactInclusiveWindowsInFaAndEn() {
        val cal = Calendar.getInstance().apply {
            set(2025, Calendar.MARCH, 27, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val nowMs = cal.timeInMillis

        // 7-day inclusive range: March 21..27, 2025 == 1404/01/01 .. 1404/01/07
        val fa7 = JalaliDate.formatRange(7, nowMs, isFa = true)
        assertEquals("1404/01/01 – 1404/01/07", fa7)

        val en7 = JalaliDate.formatRange(7, nowMs, isFa = false)
        assertEquals("2025/03/21 – 2025/03/27", en7)

        // 1-day (Last 24h)
        val fa1 = JalaliDate.formatRange(1, nowMs, isFa = true)
        assertTrue(fa1.startsWith("1404/01/07"))
        val en1 = JalaliDate.formatRange(1, nowMs, isFa = false)
        assertTrue(en1.contains("Mar 27, 2025"))
    }
}
