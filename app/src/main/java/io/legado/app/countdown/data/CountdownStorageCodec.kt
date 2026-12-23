package io.legado.app.countdown.data

import io.legado.app.countdown.model.CountMode
import io.legado.app.countdown.model.CountdownEvent
import io.legado.app.countdown.model.EventIcon
import io.legado.app.countdown.model.EventType
import io.legado.app.countdown.model.ReminderOption
import io.legado.app.countdown.model.RepeatRule
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

enum class CountdownDataProblem {
    CORRUPT,
    UNSUPPORTED_SCHEMA,
}

class CountdownDataException(
    val problem: CountdownDataProblem,
    cause: Throwable? = null,
) : Exception(cause)

object CountdownStorageSchema {
    const val LEGACY_VERSION = 1
    const val PREVIOUS_VERSION = 2
    const val NOTIFICATION_VERSION = 3
    const val REMINDER_VERSION = 4
    const val REPEAT_RULE_VERSION = 5
    const val EXPANDED_RECURRENCE_VERSION = 6
    const val COUNT_MODE_VERSION = 7
    const val OPTIONAL_TIME_VERSION = 8
    const val PREVIOUS_SYNC_VERSION = 9
    const val SYNC_VERSION = 10
    const val BODY_VERSION = 11
    const val CURRENT_VERSION = BODY_VERSION

    fun isSupported(version: Int): Boolean = version in LEGACY_VERSION..CURRENT_VERSION

    fun problemFor(version: Int): CountdownDataProblem? = when {
        isSupported(version) -> null
        version > CURRENT_VERSION -> CountdownDataProblem.UNSUPPORTED_SCHEMA
        else -> CountdownDataProblem.CORRUPT
    }

    fun repeatRuleFor(version: Int, rawStorageKey: String?): RepeatRule? = when (version) {
        LEGACY_VERSION,
        PREVIOUS_VERSION,
        NOTIFICATION_VERSION,
        REMINDER_VERSION,
        -> RepeatRule.NONE
        REPEAT_RULE_VERSION,
        EXPANDED_RECURRENCE_VERSION,
        COUNT_MODE_VERSION,
        OPTIONAL_TIME_VERSION,
        PREVIOUS_SYNC_VERSION,
        SYNC_VERSION,
        BODY_VERSION,
        -> rawStorageKey?.let(RepeatRule::fromStorageKey)
        else -> null
    }

    fun countModeFor(version: Int, rawStorageKey: String?): CountMode? = when (version) {
        LEGACY_VERSION,
        PREVIOUS_VERSION,
        NOTIFICATION_VERSION,
        REMINDER_VERSION,
        REPEAT_RULE_VERSION,
        EXPANDED_RECURRENCE_VERSION,
        -> CountMode.COUNT_DOWN
        COUNT_MODE_VERSION,
        OPTIONAL_TIME_VERSION,
        PREVIOUS_SYNC_VERSION,
        SYNC_VERSION,
        BODY_VERSION,
        -> rawStorageKey?.let(CountMode::fromStorageKey)
        else -> null
    }
}

object CountdownStorageCodec {
    fun readUtf8Payload(
        input: InputStream,
        maxBytes: Int = Int.MAX_VALUE,
    ): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(READ_BUFFER_BYTES)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count.toLong()
            if (total > maxBytes.toLong()) {
                throw CountdownDataException(CountdownDataProblem.CORRUPT)
            }
            output.write(buffer, 0, count)
        }

        return try {
            Charsets.UTF_8
                .newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(output.toByteArray()))
                .toString()
        } catch (error: CharacterCodingException) {
            throw CountdownDataException(CountdownDataProblem.CORRUPT, error)
        }
    }

    fun decode(payload: String): List<CountdownEvent> = decodePayload(payload, enforceImportLimits = false)

    fun decodeForImport(payload: String): List<CountdownEvent> = decodePayload(payload, enforceImportLimits = true)

    /** Reads events plus deletion markers. Older documents simply carry no tombstones. */
    fun decodeSnapshot(payload: String, enforceImportLimits: Boolean = false): CountdownSnapshot {
        val events = decodePayload(payload, enforceImportLimits)
        val root = try {
            JSONObject(payload)
        } catch (error: Exception) {
            throw CountdownDataException(CountdownDataProblem.CORRUPT, error)
        }
        val raw = root.optJSONArray(KEY_TOMBSTONES) ?: JSONArray()
        if (raw.length() > MAX_TOMBSTONES) throw CountdownDataException(CountdownDataProblem.CORRUPT)
        val tombstones = buildList {
            for (index in 0 until raw.length()) {
                val item = raw.optJSONObject(index) ?: continue
                val id = item.optString(KEY_ID).takeIf(String::isNotBlank) ?: continue
                val deletedAt = runCatching { Instant.parse(item.getString(KEY_DELETED_AT)) }
                    .getOrElse { continue }
                add(CountdownTombstone(id, deletedAt))
            }
        }
        val rawBirthday = root.opt(KEY_BIRTHDAY)
        if (rawBirthday != null && rawBirthday !== JSONObject.NULL && rawBirthday !is JSONObject) {
            throw CountdownDataException(CountdownDataProblem.CORRUPT)
        }
        val birthday = root.optJSONObject(KEY_BIRTHDAY)?.let { item ->
            runCatching {
                BirthdayProfile(java.time.LocalDateTime.parse(item.getString(KEY_BIRTH_AT)), Instant.parse(item.getString(KEY_UPDATED_AT)))
            }.getOrElse { throw CountdownDataException(CountdownDataProblem.CORRUPT, it) }
        }
        return CountdownSnapshot(events, tombstones, birthday)
    }

    fun encodeSnapshot(snapshot: CountdownSnapshot): String {
        CountdownValidation.validateStoredEvents(snapshot.events)
        val payload = JSONObject()
            .put(KEY_SCHEMA_VERSION, CountdownStorageSchema.CURRENT_VERSION)
            .put(KEY_EVENTS, JSONArray().apply {
                snapshot.events.forEach { put(toJson(it)) }
            })
            .put(KEY_TOMBSTONES, JSONArray().apply {
                snapshot.tombstones.takeLast(MAX_TOMBSTONES).forEach { tombstone ->
                    put(JSONObject().put(KEY_ID, tombstone.id).put(KEY_DELETED_AT, tombstone.deletedAt.toString()))
                }
            })
            .apply {
                snapshot.birthday?.let { profile ->
                    put(KEY_BIRTHDAY, JSONObject().put(KEY_BIRTH_AT, profile.birthAt.toString()).put(KEY_UPDATED_AT, profile.updatedAt.toString()))
                }
            }
            .toString()
        return payload
    }

    private fun decodePayload(payload: String, enforceImportLimits: Boolean): List<CountdownEvent> {
        CountdownValidation.validatePayloadSize(payload)

        try {
            val root = JSONObject(payload)
            if (!root.has(KEY_SCHEMA_VERSION)) {
                throw CountdownDataException(CountdownDataProblem.CORRUPT)
            }

            val rawSchemaVersion = root.get(KEY_SCHEMA_VERSION)
            if (rawSchemaVersion !is Int) {
                throw CountdownDataException(CountdownDataProblem.CORRUPT)
            }
            val schemaVersion = rawSchemaVersion
            CountdownStorageSchema.problemFor(schemaVersion)?.let { problem ->
                throw CountdownDataException(problem)
            }
            if (!root.has(KEY_EVENTS)) {
                throw CountdownDataException(CountdownDataProblem.CORRUPT)
            }

            val events = root.getJSONArray(KEY_EVENTS)
            if (events.length() > CountdownValidation.MAX_EVENTS) {
                throw CountdownDataException(CountdownDataProblem.CORRUPT)
            }

            val parsed = buildList {
                for (index in 0 until events.length()) {
                    add(parseEvent(events.getJSONObject(index), schemaVersion))
                }
            }
            if (enforceImportLimits) {
                CountdownValidation.validateImportedEvents(parsed)
            } else {
                CountdownValidation.validateStoredEvents(parsed)
            }
            return parsed
        } catch (error: CountdownDataException) {
            throw error
        } catch (error: Exception) {
            throw CountdownDataException(CountdownDataProblem.CORRUPT, error)
        }
    }

    fun encode(events: List<CountdownEvent>): String {
        CountdownValidation.validateStoredEvents(events)
        val payload = JSONObject()
            .put(KEY_SCHEMA_VERSION, CountdownStorageSchema.CURRENT_VERSION)
            .put(KEY_EVENTS, JSONArray().apply {
                events.forEach { put(toJson(it)) }
            })
            .toString()
        CountdownValidation.validatePayloadSize(payload)
        return payload
    }

    private fun parseEvent(json: JSONObject, schemaVersion: Int): CountdownEvent {
        val rawType = json.getString(KEY_TYPE)
        val type = when (schemaVersion) {
            CountdownStorageSchema.LEGACY_VERSION -> EventType.fromLegacyName(rawType)
            CountdownStorageSchema.PREVIOUS_VERSION,
            CountdownStorageSchema.NOTIFICATION_VERSION,
            CountdownStorageSchema.REMINDER_VERSION,
            CountdownStorageSchema.REPEAT_RULE_VERSION,
            CountdownStorageSchema.EXPANDED_RECURRENCE_VERSION,
            CountdownStorageSchema.COUNT_MODE_VERSION,
            CountdownStorageSchema.OPTIONAL_TIME_VERSION,
            CountdownStorageSchema.PREVIOUS_SYNC_VERSION,
            CountdownStorageSchema.SYNC_VERSION,
            CountdownStorageSchema.BODY_VERSION,
            -> EventType.fromStorageKey(rawType)
            else -> null
        } ?: throw CountdownDataException(CountdownDataProblem.CORRUPT)

        val icon = when (schemaVersion) {
            CountdownStorageSchema.LEGACY_VERSION,
            CountdownStorageSchema.PREVIOUS_VERSION,
            -> EventIcon.defaultFor(type)
            CountdownStorageSchema.NOTIFICATION_VERSION ->
                EventIcon.fromStorageKey(json.optString(KEY_ICON)) ?: EventIcon.defaultFor(type)
            CountdownStorageSchema.REMINDER_VERSION,
            CountdownStorageSchema.REPEAT_RULE_VERSION,
            CountdownStorageSchema.EXPANDED_RECURRENCE_VERSION,
            CountdownStorageSchema.COUNT_MODE_VERSION,
            CountdownStorageSchema.OPTIONAL_TIME_VERSION,
            CountdownStorageSchema.PREVIOUS_SYNC_VERSION,
            CountdownStorageSchema.SYNC_VERSION,
            CountdownStorageSchema.BODY_VERSION,
            -> EventIcon.fromStorageKey(json.getString(KEY_ICON))
                ?: throw CountdownDataException(CountdownDataProblem.CORRUPT)
            else -> throw CountdownDataException(CountdownDataProblem.CORRUPT)
        }

        val reminder = when (schemaVersion) {
            CountdownStorageSchema.LEGACY_VERSION,
            CountdownStorageSchema.PREVIOUS_VERSION,
            -> ReminderOption.OFF
            CountdownStorageSchema.NOTIFICATION_VERSION ->
                if (json.optBoolean(KEY_NOTIFY_ON_ARRIVAL, false)) {
                    ReminderOption.ON_DAY
                } else {
                    ReminderOption.OFF
                }
            CountdownStorageSchema.REMINDER_VERSION,
            CountdownStorageSchema.REPEAT_RULE_VERSION,
            CountdownStorageSchema.EXPANDED_RECURRENCE_VERSION,
            CountdownStorageSchema.COUNT_MODE_VERSION,
            CountdownStorageSchema.OPTIONAL_TIME_VERSION,
            CountdownStorageSchema.PREVIOUS_SYNC_VERSION,
            CountdownStorageSchema.SYNC_VERSION,
            CountdownStorageSchema.BODY_VERSION,
            -> ReminderOption.fromStorageKey(json.getString(KEY_REMINDER))
                ?: throw CountdownDataException(CountdownDataProblem.CORRUPT)
            else -> throw CountdownDataException(CountdownDataProblem.CORRUPT)
        }

        val repeatRule = CountdownStorageSchema.repeatRuleFor(
            schemaVersion,
            if (schemaVersion >= CountdownStorageSchema.REPEAT_RULE_VERSION) {
                json.getString(KEY_REPEAT_RULE)
            } else {
                null
            },
        ) ?: throw CountdownDataException(CountdownDataProblem.CORRUPT)

        val countMode = CountdownStorageSchema.countModeFor(
            schemaVersion,
            if (schemaVersion >= CountdownStorageSchema.COUNT_MODE_VERSION) {
                json.getString(KEY_COUNT_MODE)
            } else {
                null
            },
        ) ?: throw CountdownDataException(CountdownDataProblem.CORRUPT)

        val supportsTime = schemaVersion >= CountdownStorageSchema.OPTIONAL_TIME_VERSION
        val hasTime = supportsTime && json.has(KEY_EVENT_TIME)
        val hasZone = supportsTime && json.has(KEY_EVENT_ZONE)
        if (hasTime != hasZone) throw CountdownDataException(CountdownDataProblem.CORRUPT)

        val eventTime = if (hasTime) {
            val raw = json.get(KEY_EVENT_TIME) as? String
                ?: throw CountdownDataException(CountdownDataProblem.CORRUPT)
            if (!TIME_FORMAT.matches(raw)) throw CountdownDataException(CountdownDataProblem.CORRUPT)
            LocalTime.parse(raw)
        } else null
        val eventZone = if (hasZone) {
            val raw = json.get(KEY_EVENT_ZONE) as? String
                ?: throw CountdownDataException(CountdownDataProblem.CORRUPT)
            ZoneId.of(raw)
        } else null

        val createdAt = Instant.parse(json.getString(KEY_CREATED_AT))
        val updatedAt = if (schemaVersion >= CountdownStorageSchema.PREVIOUS_SYNC_VERSION) {
            json.optString(KEY_UPDATED_AT).takeIf(String::isNotBlank)?.let(Instant::parse) ?: createdAt
        } else {
            createdAt
        }

        return CountdownEvent(
            id = json.getString(KEY_ID),
            title = json.getString(KEY_TITLE),
            date = LocalDate.parse(json.getString(KEY_DATE)),
            type = type,
            icon = icon,
            reminder = reminder,
            createdAt = createdAt,
            repeatRule = repeatRule,
            countMode = countMode,
            eventTime = eventTime,
            eventZone = eventZone,
            updatedAt = updatedAt,
            body = if (schemaVersion >= CountdownStorageSchema.BODY_VERSION) json.optString(KEY_BODY) else "",
        )
    }

    private fun toJson(event: CountdownEvent): JSONObject = JSONObject()
        .put(KEY_ID, event.id)
        .put(KEY_TITLE, event.title)
        .put(KEY_DATE, event.date.toString())
        .put(KEY_TYPE, event.type.storageKey)
        .put(KEY_ICON, event.icon.storageKey)
        .put(KEY_REMINDER, event.reminder.storageKey)
        .put(KEY_REPEAT_RULE, event.repeatRule.storageKey)
        .put(KEY_COUNT_MODE, event.countMode.storageKey)
        .put(KEY_CREATED_AT, event.createdAt.toString())
        .put(KEY_UPDATED_AT, event.updatedAt.toString())
        .put(KEY_BODY, event.body)
        .apply {
            if (event.eventTime != null && event.eventZone != null) {
                put(KEY_EVENT_TIME, event.eventTime.toString())
                put(KEY_EVENT_ZONE, event.eventZone.id)
            }
        }

    private const val KEY_SCHEMA_VERSION = "schemaVersion"
    private const val KEY_EVENTS = "events"
    private const val KEY_ID = "id"
    private const val KEY_TITLE = "title"
    private const val KEY_BODY = "body"
    private const val KEY_DATE = "date"
    private const val KEY_TYPE = "type"
    private const val KEY_ICON = "iconKey"
    private const val KEY_REMINDER = "reminderKey"
    private const val KEY_REPEAT_RULE = "repeatRule"
    private const val KEY_COUNT_MODE = "countMode"
    private const val KEY_EVENT_TIME = "eventTime"
    private const val KEY_EVENT_ZONE = "eventZone"
    private val TIME_FORMAT = Regex("""\d{2}:\d{2}""")
    private const val KEY_NOTIFY_ON_ARRIVAL = "notifyOnArrival"
    private const val KEY_CREATED_AT = "createdAt"
    private const val KEY_UPDATED_AT = "updatedAt"
    private const val KEY_TOMBSTONES = "tombstones"
    private const val KEY_BIRTHDAY = "birthday"
    private const val KEY_BIRTH_AT = "birthAt"
    private const val KEY_DELETED_AT = "deletedAt"
    private const val READ_BUFFER_BYTES = 16 * 1024
    private const val MAX_TOMBSTONES = 500
}
