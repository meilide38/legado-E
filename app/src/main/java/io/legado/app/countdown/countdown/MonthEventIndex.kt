package io.legado.app.countdown.countdown

import io.legado.app.countdown.model.CountdownEvent
import io.legado.app.countdown.model.RepeatRule
import java.time.LocalDate
import java.time.YearMonth

/**
 * Maps every calendar day of a month to the events that occur on that day.
 *
 * Recurring events are expanded inside the requested window only, so the month grid never
 * needs to materialise a full occurrence history.
 */
object MonthEventIndex {
    fun index(
        events: List<CountdownEvent>,
        month: YearMonth,
    ): Map<LocalDate, List<CountdownEvent>> {
        val start = month.atDay(1)
        val end = month.atEndOfMonth()
        val buckets = LinkedHashMap<LocalDate, MutableList<CountdownEvent>>()
        events.forEach { event ->
            occurrences(event, start, end).forEach { date ->
                buckets.getOrPut(date) { mutableListOf() }.add(event)
            }
        }
        return buckets.mapValues { (_, value) -> value.sortedBy { it.title.lowercase() } }
    }

    /** Occurrence dates of [event] inside the inclusive window [start] .. [end]. */
    fun occurrences(event: CountdownEvent, start: LocalDate, end: LocalDate): List<LocalDate> {
        if (start.isAfter(end)) return emptyList()
        val floor = maxOf(start, event.date)
        if (floor.isAfter(end)) return emptyList()
        return when (event.repeatRule) {
            RepeatRule.NONE -> if (event.date in start..end) listOf(event.date) else emptyList()
            RepeatRule.WEEKLY -> {
                val offset = (event.date.dayOfWeek.value - start.dayOfWeek.value + 7) % 7
                val first = start.plusDays(offset.toLong())
                buildList {
                    var cursor = maxOf(first, floor)
                    while (!cursor.isAfter(end)) {
                        add(cursor)
                        cursor = cursor.plusWeeks(1)
                    }
                }
            }
            RepeatRule.MONTHLY -> buildList {
                var month = YearMonth.from(start)
                val last = YearMonth.from(end)
                while (!month.isAfter(last)) {
                    val day = minOf(event.date.dayOfMonth, month.lengthOfMonth())
                    val candidate = month.atDay(day)
                    if (candidate in floor..end) add(candidate)
                    month = month.plusMonths(1)
                }
            }
            RepeatRule.YEARLY -> buildList {
                for (year in start.year..end.year) {
                    val day = minOf(event.date.dayOfMonth, YearMonth.of(year, event.date.month).lengthOfMonth())
                    val candidate = LocalDate.of(year, event.date.month, day)
                    if (candidate in floor..end) add(candidate)
                }
            }
        }
    }
}
