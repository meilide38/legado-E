package io.legado.app.countdown.ui

import java.time.LocalDate
import java.time.Period

/** Calendar-based duration, independent of month length and leap years. */
internal object CalendarSpanFormatter {
    data class Span(val years: Int, val months: Int, val days: Int)

    fun between(first: LocalDate, second: LocalDate): Span {
        val start = minOf(first, second)
        val end = maxOf(first, second)
        val period = Period.between(start, end)
        return Span(period.years, period.months, period.days)
    }

    fun format(first: LocalDate, second: LocalDate): String {
        val span = between(first, second)
        return when {
            span.years > 0 -> "${span.years}年 · ${span.months}个月 · ${span.days}天"
            span.months > 0 -> "${span.months}个月 · ${span.days}天"
            else -> "${span.days}天"
        }
    }
}
