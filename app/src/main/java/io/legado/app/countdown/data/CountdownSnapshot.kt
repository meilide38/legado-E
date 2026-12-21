package io.legado.app.countdown.data

import io.legado.app.countdown.model.CountdownEvent
import java.time.Instant
import java.time.LocalDateTime

/** A deleted event marker so removals propagate to other devices instead of being resurrected. */
data class CountdownTombstone(
    val id: String,
    val deletedAt: Instant,
)

data class BirthdayProfile(val birthAt: LocalDateTime, val updatedAt: Instant = Instant.now())

/** Everything a backup document can carry: live events plus deletion markers. */
data class CountdownSnapshot(
    val events: List<CountdownEvent>,
    val tombstones: List<CountdownTombstone> = emptyList(),
    val birthday: BirthdayProfile? = null,
)
