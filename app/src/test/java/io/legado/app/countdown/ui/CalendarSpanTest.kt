package io.legado.app.countdown.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class CalendarSpanTest {
    @Test
    fun wholeYearsAndRemainderMonthsAreCalendarBased() {
        assertEquals(
            "1年 · 2个月 · 3天",
            CalendarSpanFormatter.format(LocalDate.of(2025, 1, 1), LocalDate.of(2026, 3, 4)),
        )
    }

    @Test
    fun lessThanOneYearShowsMonthsAndDays() {
        assertEquals(
            "11个月 · 2天",
            CalendarSpanFormatter.format(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 3)),
        )
    }

    @Test
    fun lessThanOneMonthShowsDaysOnly() {
        assertEquals(
            "29天",
            CalendarSpanFormatter.format(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 1, 30)),
        )
    }

    @Test
    fun pastAndFutureDatesUseTheSameAbsoluteSpan() {
        val first = LocalDate.of(2025, 1, 1)
        val second = LocalDate.of(2026, 3, 4)
        assertEquals(CalendarSpanFormatter.format(first, second), CalendarSpanFormatter.format(second, first))
    }
}
