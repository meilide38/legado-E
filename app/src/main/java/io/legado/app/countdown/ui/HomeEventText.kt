package io.legado.app.countdown.ui

import android.content.Context
import io.legado.app.R
import io.legado.app.countdown.countdown.CountdownStatus
import io.legado.app.countdown.countdown.CountUpState
import io.legado.app.countdown.countdown.EventCountValue
import java.text.NumberFormat
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Compact Home copy; widget and sharing strings deliberately keep their own contracts. */
internal object HomeEventText {
    fun status(context: Context, value: EventCountValue): String {
        if (value.countdownStatus == CountdownStatus.TODAY) return context.getString(R.string.status_today)
        val resource = when {
            value.countUpState == CountUpState.STARTS_IN -> R.plurals.home_days_until_start
            value.countUpState == CountUpState.ELAPSED -> R.plurals.home_days_since
            value.countdownStatus == CountdownStatus.DONE -> R.plurals.home_days_ago
            value.countdownStatus == CountdownStatus.THREE_DAYS ||
                value.countdownStatus == CountdownStatus.TWO_DAYS ||
                value.countdownStatus == CountdownStatus.TOMORROW -> R.plurals.home_days_arrival
            else -> R.plurals.home_days
        }
        val number = NumberFormat.getIntegerInstance(context.resources.configuration.locales[0]).format(value.magnitude)
        return context.resources.getQuantityString(resource,
            value.magnitude.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(), number)
    }

    fun calendarSpan(context: Context, target: java.time.LocalDate, today: java.time.LocalDate): String {
        val span = CalendarSpanFormatter.between(target, today)
        val locale = context.resources.configuration.locales[0]
        val numbers = NumberFormat.getIntegerInstance(locale)
        return when {
            span.years > 0 -> context.getString(
                R.string.home_calendar_span_year_month_day,
                numbers.format(span.years), numbers.format(span.months), numbers.format(span.days),
            )
            span.months > 0 -> context.getString(
                R.string.home_calendar_span_month_day,
                numbers.format(span.months), numbers.format(span.days),
            )
            else -> context.getString(R.string.home_calendar_span_days, numbers.format(span.days))
        }
    }

    fun targetDate(context: Context, date: java.time.LocalDate): String =
        date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)
            .withLocale(context.resources.configuration.locales[0]))

    fun startDate(context: Context, value: EventCountValue): String {
        val date = value.displayDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(context.resources.configuration.locales[0]))
        return context.getString(if (value.countUpState == CountUpState.STARTS_IN)
            R.string.home_start_date else R.string.home_since_date, date)
    }
}
