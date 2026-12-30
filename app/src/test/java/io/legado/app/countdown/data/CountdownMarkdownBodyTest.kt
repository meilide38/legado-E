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
    fun markdownBodySectionCanBeEditedWithoutEditingEmbeddedJson() {
        val json = CountdownStorageCodec.encodeSnapshot(CountdownSnapshot(listOf(event("旧正文"))))
        val markdown = CountdownMarkdownCodec.encode(json)
            .let { markdown -> markdown.substringBefore("## 正文") + "## 正文" + markdown.substringAfter("## 正文").replace("旧正文", "修改后的正文") }
        val restored = CountdownStorageCodec.decodeSnapshot(CountdownMarkdownCodec.decode(markdown))

        assertEquals("修改后的正文", restored.events.single().body)
    }

    @Test
    fun aggregateDocumentCanExceedFormerFiveMegabyteLimit() {
        val body = "a".repeat(CountdownValidation.MAX_BODY_BYTES)
        val events = (0 until 11).map { index -> event(body).copy(id = "note-$index") }

        val payload = CountdownStorageCodec.encodeSnapshot(CountdownSnapshot(events))

        assertTrue(payload.toByteArray(Charsets.UTF_8).size > 5 * 1024 * 1024)
        assertEquals(11, CountdownStorageCodec.decodeSnapshot(payload).events.size)
    }

    @Test
    fun legacyBirthdayMetadataIsIgnoredAndNotWrittenBack() {
        val root = JSONObject(CountdownStorageCodec.encodeSnapshot(CountdownSnapshot(listOf(event()))))
        root.put("birthday", JSONObject().put("birthAt", "2004-07-25T00:00:00").put("updatedAt", createdAt.toString()))

        val restored = CountdownStorageCodec.decodeSnapshot(root.toString())
        val rewritten = CountdownStorageCodec.encodeSnapshot(restored)

        assertTrue(!rewritten.contains("birthday"))
        assertEquals(1, restored.events.size)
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
    fun optionalSubtitleRoundTripsAndOldEventsDefaultToEmpty() {
        val withSubtitle = event("正文").copy(subtitle = "阶段目标")
        val encoded = CountdownStorageCodec.encodeSnapshot(CountdownSnapshot(listOf(withSubtitle)))
        assertEquals("阶段目标", CountdownStorageCodec.decodeSnapshot(encoded).events.single().subtitle)
        assertTrue(CountdownMarkdownCodec.encode(encoded).contains("阶段目标"))

        val legacy = JSONObject(encoded)
        legacy.getJSONArray("events").getJSONObject(0).remove("subtitle")
        assertEquals("", CountdownStorageCodec.decodeSnapshot(legacy.toString()).events.single().subtitle)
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
    fun subtitleChangesAffectConflictRevision() {
        assertTrue(EventRevision.of(event().copy(subtitle = "第一阶段")) !=
            EventRevision.of(event().copy(subtitle = "第二阶段")))
    }

    @Test
    fun bodyChangesAffectConflictRevision() {
        assertTrue(EventRevision.of(event("first")) != EventRevision.of(event("second")))
    }
}
