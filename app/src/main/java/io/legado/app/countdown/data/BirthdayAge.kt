package io.legado.app.countdown.data

import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

data class BirthdayAge(
    val years: Long, val months: Long, val days: Long,
    val hours: Long, val minutes: Long, val seconds: Long, val totalDays: Long,
) {
    companion object {
        fun between(birthAt: LocalDateTime, now: LocalDateTime): BirthdayAge {
            require(!birthAt.isAfter(now)) { "Birth time cannot be in the future" }
            var cursor = birthAt
            val years = ChronoUnit.YEARS.between(cursor, now)
            cursor = cursor.plusYears(years)
            val months = ChronoUnit.MONTHS.between(cursor, now)
            cursor = cursor.plusMonths(months)
            val days = ChronoUnit.DAYS.between(cursor, now)
            cursor = cursor.plusDays(days)
            val hours = ChronoUnit.HOURS.between(cursor, now)
            cursor = cursor.plusHours(hours)
            val minutes = ChronoUnit.MINUTES.between(cursor, now)
            cursor = cursor.plusMinutes(minutes)
            val seconds = ChronoUnit.SECONDS.between(cursor, now)
            return BirthdayAge(years, months, days, hours, minutes, seconds,
                ChronoUnit.DAYS.between(birthAt.toLocalDate(), now.toLocalDate()))
        }
    }
}
