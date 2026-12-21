package io.legado.app.countdown.data

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.Assert.assertNull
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

    @Test
    fun birthdaySnapshotRoundTripsAndKeepsSchemaNineReadable() {
        val birthday = BirthdayProfile(LocalDateTime.of(1999, 12, 31, 23, 59, 42))
        val encoded = CountdownStorageCodec.encodeSnapshot(CountdownSnapshot(emptyList(), birthday = birthday))
        assertEquals(birthday, CountdownStorageCodec.decodeSnapshot(encoded).birthday)
        assertNull(CountdownStorageSchema.problemFor(9))
    }

    @Test
    fun totalDaysCountsFullElapsedDaysNotCalendarDateChanges() {
        val birth = LocalDateTime.of(2020, 1, 1, 12, 0)
        assertEquals(0L, BirthdayAge.between(birth, LocalDateTime.of(2020, 1, 2, 11, 59, 59)).totalDays)
        assertEquals(1L, BirthdayAge.between(birth, LocalDateTime.of(2020, 1, 2, 12, 0)).totalDays)
    }

    @Test(expected = IllegalArgumentException::class)
    fun futureBirthTimeIsRejected() {
        BirthdayAge.between(LocalDateTime.of(2030, 1, 1, 0, 0), LocalDateTime.now())
    }
}
