package io.legado.app.countdown.data

import io.legado.app.countdown.countdown.CountdownDateDomain
import io.legado.app.countdown.model.CountMode
import io.legado.app.countdown.model.CountdownEvent
import io.legado.app.countdown.model.ReminderOption
import io.legado.app.countdown.model.RepeatRule
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

object CountdownValidation {
    const val MAX_TITLE_BYTES = 500 * 1024
    /** Compatibility alias; title limits are measured in UTF-8 bytes. */
    const val MAX_TITLE_LENGTH = MAX_TITLE_BYTES
    const val MAX_EVENTS = 10_000
    const val MAX_BODY_BYTES = 500 * 1024
    const val MAX_SUBTITLE_LENGTH = 80

    /** Reject a nonexistent user-selected anchor; later recurring DST gaps normalize separately. */
    fun isSelectableTimedOccurrence(date: LocalDate, time: LocalTime, zone: ZoneId): Boolean =
        zone.rules.getValidOffsets(LocalDateTime.of(date, time)).isNotEmpty()

    fun validateStoredEvents(events: List<CountdownEvent>) {
        if (events.size > MAX_EVENTS) throw corruptData()

        val ids = HashSet<String>(events.size)
        events.forEach { event ->
            if (
                event.id.isBlank() ||
                event.title.isBlank() ||
                event.title.toByteArray(Charsets.UTF_8).size > MAX_TITLE_BYTES ||
                event.body.toByteArray(Charsets.UTF_8).size > MAX_BODY_BYTES ||
                !CountdownDateDomain.contains(event.date) ||
                !ids.add(event.id) ||
                ((event.eventTime == null) != (event.eventZone == null)) ||
                (event.eventTime?.second ?: 0) != 0 ||
                (event.eventTime?.nano ?: 0) != 0 ||
                (event.eventTime != null && event.eventZone != null &&
                    !isSelectableTimedOccurrence(event.date, event.eventTime, event.eventZone)) ||
                (
                    event.countMode == CountMode.COUNT_UP &&
                        (event.repeatRule != RepeatRule.NONE || event.reminder != ReminderOption.OFF)
                )
            ) {
                throw corruptData()
            }
        }
    }

    fun validateImportedEvents(events: List<CountdownEvent>) {
        // Preserve all historical metadata while enforcing the per-note UTF-8 byte limit.
        validateStoredEvents(events)
    }


    fun isTitleWithinLimit(title: String): Boolean =
        title.toByteArray(Charsets.UTF_8).size <= MAX_TITLE_BYTES

    private fun corruptData(): CountdownDataException =
        CountdownDataException(CountdownDataProblem.CORRUPT)
}
