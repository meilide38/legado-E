package io.legado.app.countdown.data

import io.legado.app.countdown.model.CountdownEvent
import io.legado.app.countdown.model.EventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class CountdownMergeTest {

    private val t0 = Instant.parse("2026-01-01T00:00:00Z")
    private val t1 = Instant.parse("2026-01-02T00:00:00Z")
    private val now = Instant.parse("2026-06-01T00:00:00Z")

    private fun event(id: String, title: String, updatedAt: Instant) = CountdownEvent(
        id = id,
        title = title,
        date = LocalDate.of(2027, 1, 1),
        type = EventType.EVENT,
        createdAt = t0,
        updatedAt = updatedAt,
    )

    @Test
    fun `newer edit wins and local wins ties`() {
        val local = CountdownSnapshot(listOf(event("a", "本地新", t1)))
        val remote = CountdownSnapshot(listOf(event("a", "远端旧", t0)))

        val merged = CountdownMerge.merge(local, remote, now)

        assertEquals(1, merged.events.size)
        assertEquals("本地新", merged.events.first().title)

        val tie = CountdownMerge.merge(
            CountdownSnapshot(listOf(event("a", "本地", t1))),
            CountdownSnapshot(listOf(event("a", "远端", t1))),
            now,
        )
        assertEquals("本地", tie.events.first().title)
    }

    @Test
    fun `remote edit is applied when it is newer`() {
        val merged = CountdownMerge.merge(
            CountdownSnapshot(listOf(event("a", "旧", t0))),
            CountdownSnapshot(listOf(event("a", "新", t1))),
            now,
        )
        assertEquals("新", merged.events.first().title)
    }

    @Test
    fun `deletion propagates and blocks older edits`() {
        val merged = CountdownMerge.merge(
            CountdownSnapshot(listOf(event("a", "仍在本机", t0))),
            CountdownSnapshot(emptyList(), listOf(CountdownTombstone("a", t1))),
            now,
        )
        assertTrue(merged.events.isEmpty())
        assertEquals(1, merged.tombstones.size)
    }

    @Test
    fun `recreating an event after deletion keeps it`() {
        val merged = CountdownMerge.merge(
            CountdownSnapshot(listOf(event("a", "重新创建", t1.plusSeconds(60)))),
            CountdownSnapshot(emptyList(), listOf(CountdownTombstone("a", t1))),
            now,
        )
        assertEquals(1, merged.events.size)
        assertTrue(merged.tombstones.isEmpty())
    }

    @Test
    fun `union keeps events from both sides and preserves local order`() {
        val local = CountdownSnapshot(listOf(event("b", "B", t0), event("a", "A", t0)))
        val remote = CountdownSnapshot(listOf(event("c", "C", t0)))

        val merged = CountdownMerge.merge(local, remote, now)

        assertEquals(listOf("b", "a", "c"), merged.events.map { it.id })
    }

    @Test
    fun `old tombstones are retained for long offline devices`() {
        val old = Instant.parse("2024-01-01T00:00:00Z")
        val merged = CountdownMerge.merge(
            CountdownSnapshot(emptyList(), listOf(CountdownTombstone("x", old))),
            CountdownSnapshot(emptyList()),
            now,
        )
        assertEquals(listOf("x"), merged.tombstones.map { it.id })
    }

    @Test
    fun `storage codec preserves deletion markers beyond the previous limit`() {
        val markers = (1..501).map { index ->
            CountdownTombstone("deleted-$index", t0.plusSeconds(index.toLong()))
        }
        val encoded = CountdownStorageCodec.encodeSnapshot(CountdownSnapshot(emptyList(), markers))
        val decoded = CountdownStorageCodec.decodeSnapshot(encoded)
        assertEquals(501, decoded.tombstones.size)
    }

    @Test
    fun `old tombstone prevents resurrection of an older offline event`() {
        val deletedAt = Instant.parse("2024-01-01T00:00:00Z")
        val staleDeviceEvent = event("x", "离线旧事件", Instant.parse("2023-12-01T00:00:00Z"))
        val merged = CountdownMerge.merge(
            CountdownSnapshot(emptyList(), listOf(CountdownTombstone("x", deletedAt))),
            CountdownSnapshot(listOf(staleDeviceEvent)),
            now,
        )
        assertTrue(merged.events.isEmpty())
        assertEquals(listOf("x"), merged.tombstones.map { it.id })
    }
}
