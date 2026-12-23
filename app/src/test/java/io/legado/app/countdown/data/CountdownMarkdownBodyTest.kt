package io.legado.app.countdown.data

import io.legado.app.countdown.model.CountdownEvent
import io.legado.app.countdown.model.EventType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class CountdownMarkdownBodyTest {
    private val createdAt = Instant.parse("2026-01-01T00:00:00Z")

    private fun event(body: String = "") = CountdownEvent(
        id = "novel-note",
        title = "小说正文",
        date = LocalDate.of(2027, 1, 1),
        type = EventType.EVENT,
        createdAt = createdAt,
        body = body,
    )

    @Test
    fun bodyRoundTripsThroughJsonAndMarkdown() {
        val body = "第一章\n" + "这是正文。".repeat(200)
        val json = CountdownStorageCodec.encodeSnapshot(CountdownSnapshot(listOf(event(body))))
        val markdown = CountdownMarkdownCodec.encode(json)
        val restored = CountdownStorageCodec.decodeSnapshot(CountdownMarkdownCodec.decode(markdown))

        assertEquals(body, restored.events.single().body)
        assertTrue(markdown.contains("## 正文"))
        assertTrue(markdown.contains(body))
    }

    @Test
    fun legacySchemaTenLoadsWithoutBody() {
        val current = JSONObject(CountdownStorageCodec.encodeSnapshot(CountdownSnapshot(listOf(event("new body")))))
        current.put("schemaVersion", CountdownStorageSchema.SYNC_VERSION)
        current.getJSONArray("events").getJSONObject(0).remove("body")

        val restored = CountdownStorageCodec.decodeSnapshot(current.toString())

        assertEquals("", restored.events.single().body)
        assertNull(CountdownStorageSchema.problemFor(CountdownStorageSchema.SYNC_VERSION))
    }

    @Test
    fun bodyLimitIsFiveHundredKilobytesPerEvent() {
        val allowed = "a".repeat(CountdownValidation.MAX_BODY_BYTES)
        CountdownStorageCodec.encodeSnapshot(CountdownSnapshot(listOf(event(allowed))))

        val tooLarge = allowed + "a"
        val failure = runCatching {
            CountdownStorageCodec.encodeSnapshot(CountdownSnapshot(listOf(event(tooLarge))))
        }.exceptionOrNull()

        assertTrue(failure is CountdownDataException)
    }

    @Test
    fun bodyChangesAffectConflictRevision() {
        assertTrue(EventRevision.of(event("first")) != EventRevision.of(event("second")))
    }
}
