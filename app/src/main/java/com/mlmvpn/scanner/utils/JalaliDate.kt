package com.mlmvpn.scanner.utils

import java.util.Calendar
import java.util.Locale

/**
 * Exact Gregorian-to-Jalali (Solar Hijri / Shamsi) calendar converter and bilingual date range formatter.
 */
object JalaliDate {

    data class DateParts(val year: Int, val month: Int, val day: Int)

    private val jalaliMonthsFa = arrayOf(
        "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
        "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند"
    )

    private val gregorianMonthsEn = arrayOf(
        "Jan", "Feb", "Mar", "Apr", "May", "Jun",
        "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"
    )

    fun gregorianToJalali(gy: Int, gm: Int, gd: Int): DateParts {
        val gdm = intArrayOf(0, 31, 59, 90, 120, 151, 181, 212, 243, 273, 304, 334)
        val gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666 + (365 * gy) + ((gy2 + 3) / 4) - ((gy2 + 99) / 100) + ((gy2 + 399) / 400) + gd + gdm[gm - 1]
        var jy = -1595 + (33 * (days / 12053))
        days %= 12053
        jy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            jy += (days - 1) / 365
            days = (days - 1) % 365
        }
        val jm = if (days < 186) 1 + (days / 31) else 7 + ((days - 186) / 30)
        val jd = 1 + if (days < 186) (days % 31) else ((days - 186) % 30)
        return DateParts(jy, jm, jd)
    }

    fun fromMillisJalali(millis: Long): DateParts {
        val cal = Calendar.getInstance().apply { timeInMillis = millis }
        return gregorianToJalali(
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH)
        )
    }

    fun fromMillisGregorian(millis: Long): DateParts {
        val cal = Calendar.getInstance().apply { timeInMillis = millis }
        return DateParts(
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH)
        )
    }

    fun formatJalaliNumeric(parts: DateParts): String =
        String.format(Locale.US, "%04d/%02d/%02d", parts.year, parts.month, parts.day)

    fun formatJalaliShort(parts: DateParts): String {
        val monthName = jalaliMonthsFa.getOrElse(parts.month - 1) { "" }
        return "${parts.day} $monthName ${parts.year}"
    }

    fun formatGregorianShort(parts: DateParts): String {
        val monthName = gregorianMonthsEn.getOrElse(parts.month - 1) { "" }
        return "$monthName ${parts.day}, ${parts.year}"
    }

    fun formatGregorianNumeric(parts: DateParts): String =
        String.format(Locale.US, "%04d/%02d/%02d", parts.year, parts.month, parts.day)

    /**
     * Formats an exact inclusive start–end date range for the selected Data Usage interval.
     * - `days == 1`: rolling 24h window (yesterday's date to today's date, or single today date if same calendar day)
     * - `days > 1`: `(days - 1)` days ago up to today (e.g. 7 days = today - 6d .. today).
     */
    fun formatRange(days: Int, nowMs: Long = System.currentTimeMillis(), isFa: Boolean): String {
        val endMs = nowMs
        val startMs = if (days <= 1) {
            nowMs - 24L * 3600L * 1000L
        } else {
            nowMs - (days - 1).toLong() * 24L * 3600L * 1000L
        }
        return if (isFa) {
            val s = fromMillisJalali(startMs)
            val e = fromMillisJalali(endMs)
            if (days <= 1) {
                "${formatJalaliNumeric(e)} (${formatJalaliShort(e)} - ۲۴ ساعت اخیر)"
            } else {
                "${formatJalaliNumeric(s)} – ${formatJalaliNumeric(e)}"
            }
        } else {
            val s = fromMillisGregorian(startMs)
            val e = fromMillisGregorian(endMs)
            if (days <= 1) {
                "${formatGregorianShort(e)} (Last 24h)"
            } else {
                "${formatGregorianNumeric(s)} – ${formatGregorianNumeric(e)}"
            }
        }
    }
}
