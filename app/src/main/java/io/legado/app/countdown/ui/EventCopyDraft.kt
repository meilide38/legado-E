package io.legado.app.countdown.ui

import io.legado.app.countdown.model.CountdownEvent
import io.legado.app.countdown.model.ReminderOption
import java.time.Instant

/** A copy is a new unsaved record, never a second identity for the source. */
internal object EventCopyDraft {
    fun create(source: CountdownEvent, id: String, createdAt: Instant): CountdownEvent {
        require(id.isNotBlank() && id != source.id)
        return source.copy(id = id, createdAt = createdAt, reminder = ReminderOption.OFF)
    }
}
