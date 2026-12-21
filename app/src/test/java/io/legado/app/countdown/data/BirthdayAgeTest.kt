package io.legado.app.countdown.data

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class BirthdayAgeTest {
    @Test
    fun ageCountsCalendarPartsAndClockRemainder() {
        val age = BirthdayAge.between(
            LocalDateTime.of(2000, 1, 2, 3, 4, 5),
            LocalDateTime.of(2026, 12, 22, 6, 7, 8),
        )
        assertEquals(26L, age.years)
        assertEquals(11L, age.months)
        assertEquals(20L, age.days)
        assertEquals(3L, age.hours)
        assertEquals(3L, age.minutes)
        assertEquals(3L, age.seconds)
    }

    @Test(expected = IllegalArgumentException::class)
    fun futureBirthTimeIsRejected() {
        BirthdayAge.between(LocalDateTime.of(2030, 1, 1, 0, 0), LocalDateTime.now())
    }
}
