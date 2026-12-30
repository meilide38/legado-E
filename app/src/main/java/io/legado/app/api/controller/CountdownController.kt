package io.legado.app.api.controller

import io.legado.app.api.ReturnData
import io.legado.app.countdown.data.CountdownIo
import io.legado.app.countdown.data.CountdownLoadResult
import io.legado.app.countdown.data.CountdownMutationResult
import io.legado.app.countdown.data.CountdownMutations
import io.legado.app.countdown.data.CountdownRepository
import io.legado.app.countdown.data.CountdownValidation
import io.legado.app.countdown.data.EventRevision
import io.legado.app.countdown.model.CountMode
import io.legado.app.countdown.model.CountdownEvent
import io.legado.app.countdown.model.EventIcon
import io.legado.app.countdown.model.EventType
import io.legado.app.countdown.model.ReminderOption
import io.legado.app.countdown.model.RepeatRule
import org.json.JSONObject
import splitties.init.appCtx
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference

/**
 * Local Web API for the built-in CountAway event list.
 *
 * All writes go through CountdownMutations on CountdownIo so reminders, widgets,
 * WebDAV backup and cross-device sync keep the same behavior as UI edits.
 */
object CountdownController {
    private val repository by lazy { CountdownRepository(appCtx) }
    private val mutations by lazy { CountdownMutations(appCtx) }

    fun events(parameters: Map<String, List<String>>): ReturnData {
        return when (val loaded = repository.loadResult()) {
            is CountdownLoadResult.Success -> {
                val space = parameters["space"]?.firstOrNull()
                val events = loaded.events
                    .filter { space.isNullOrBlank() || it.space == CountdownEvent.normalizeSpace(space) }
                    .sortedWith(compareBy<CountdownEvent> { it.date }.thenBy { it.eventTime }.thenBy { it.title })
                    .map(::toApiEvent)
                ReturnData().setData(events)
            }
            is CountdownLoadResult.Failure -> ReturnData().setErrorMsg(
                if (loaded.problem.name == "UNSUPPORTED_SCHEMA") "倒数日数据由更新版本创建，请先更新应用"
                else "倒数日数据无法读取，未执行任何修改"
            )
        }
    }

    fun save(postData: String?): ReturnData {
        val json = runCatching { JSONObject(postData ?: error("请求内容为空")) }.getOrElse {
            return ReturnData().setErrorMsg("JSON 格式错误：${it.message ?: "未知错误"}")
        }
        return runCatching {
            val loaded = repository.loadResult()
            val events = (loaded as? CountdownLoadResult.Success)?.events
                ?: return ReturnData().setErrorMsg("倒数日数据无法读取，未执行任何修改")
            val id = json.optString("id").takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString()
            val previous = events.singleOrNull { it.id == id }
            val expectedRevision = json.optString("expectedRevision").takeIf { it.isNotBlank() }
            if (previous != null && expectedRevision == null) {
                return ReturnData().setErrorMsg("修改已有事件必须提供 expectedRevision；请先读取事件列表")
            }
            if (previous == null && expectedRevision != null) {
                return ReturnData().setErrorMsg("事件已不存在或版本已变化，请重新读取事件列表")
            }

            fun optionalString(name: String, fallback: String? = null): String? =
                if (json.has(name) && !json.isNull(name)) json.getString(name) else fallback

            fun string(name: String, fallback: String? = null): String =
                optionalString(name, fallback) ?: error("缺少参数：$name")

            val type = string("type", previous?.type?.storageKey)
                .let { EventType.fromStorageKey(it) ?: EventType.fromLegacyName(it) }
                ?: error("type 不合法")
            val icon = string("icon", previous?.icon?.storageKey)
                .let { EventIcon.fromStorageKey(it) ?: runCatching { EventIcon.valueOf(it) }.getOrNull() }
                ?: EventIcon.defaultFor(type)
            val reminder = string("reminder", previous?.reminder?.storageKey ?: "off")
                .let { ReminderOption.fromStorageKey(it) ?: runCatching { ReminderOption.valueOf(it) }.getOrNull() }
                ?: error("reminder 不合法")
            val repeatRule = string("repeatRule", previous?.repeatRule?.storageKey ?: "none")
                .let { RepeatRule.fromStorageKey(it) ?: runCatching { RepeatRule.valueOf(it) }.getOrNull() }
                ?: error("repeatRule 不合法")
            val countMode = string("countMode", previous?.countMode?.storageKey ?: "count_down")
                .let { CountMode.fromStorageKey(it) ?: runCatching { CountMode.valueOf(it) }.getOrNull() }
                ?: error("countMode 不合法")
            val eventTime = optionalString("eventTime", previous?.eventTime?.toString())
                ?.takeIf { it.isNotBlank() }?.let(LocalTime::parse)
            val eventZone = optionalString("eventZone", previous?.eventZone?.id)
                ?.takeIf { it.isNotBlank() }?.let(ZoneId::of)
            val createdAt = optionalString("createdAt", previous?.createdAt?.toString())
                ?.let(Instant::parse) ?: Instant.now()
            val event = CountdownEvent(
                id = id,
                title = string("title", previous?.title),
                date = string("date", previous?.date?.toString()).let(LocalDate::parse),
                type = type,
                icon = icon,
                reminder = reminder,
                createdAt = createdAt,
                repeatRule = repeatRule,
                countMode = countMode,
                eventTime = eventTime,
                eventZone = eventZone,
                updatedAt = previous?.updatedAt ?: createdAt,
                body = string("body", previous?.body ?: ""),
                subtitle = string("subtitle", previous?.subtitle ?: ""),
                space = CountdownEvent.normalizeSpace(string("space", previous?.space ?: CountdownEvent.SPACE_COUNTDOWN)),
            )
            CountdownValidation.validateStoredEvents(listOf(event))
            val result = onCountdownIo { mutations.save(expectedRevision, previous, event) }
            when (result) {
                CountdownMutationResult.APPLIED -> {
                    val saved = (repository.loadResult() as? CountdownLoadResult.Success)
                        ?.events?.singleOrNull { it.id == id } ?: event
                    ReturnData().setData(toApiEvent(saved))
                }
                CountdownMutationResult.CONFLICT -> ReturnData().setErrorMsg("事件已被修改或删除，请重新读取后再操作")
            }
        }.getOrElse {
            ReturnData().setErrorMsg("保存倒数日失败：${it.message ?: "参数无效"}")
        }
    }

    fun delete(postData: String?): ReturnData {
        val json = runCatching { JSONObject(postData ?: error("请求内容为空")) }.getOrElse {
            return ReturnData().setErrorMsg("JSON 格式错误：${it.message ?: "未知错误"}")
        }
        val id = json.optString("id")
        val revision = json.optString("expectedRevision")
        if (id.isBlank() || revision.isBlank()) {
            return ReturnData().setErrorMsg("删除必须提供 id 和 expectedRevision；请先读取事件列表")
        }
        return runCatching {
            when (onCountdownIo { mutations.delete(id, revision) }) {
                CountdownMutationResult.APPLIED -> ReturnData().setData(mapOf("deleted" to true, "id" to id))
                CountdownMutationResult.CONFLICT -> ReturnData().setErrorMsg("事件已被修改或删除，请重新读取后再操作")
            }
        }.getOrElse {
            ReturnData().setErrorMsg("删除倒数日失败：${it.message ?: "操作异常"}")
        }
    }

    private fun toApiEvent(event: CountdownEvent): Map<String, Any?> = linkedMapOf(
        "id" to event.id,
        "title" to event.title,
        "date" to event.date.toString(),
        "type" to event.type.storageKey,
        "icon" to event.icon.storageKey,
        "reminder" to event.reminder.storageKey,
        "createdAt" to event.createdAt.toString(),
        "updatedAt" to event.updatedAt.toString(),
        "repeatRule" to event.repeatRule.storageKey,
        "countMode" to event.countMode.storageKey,
        "eventTime" to event.eventTime?.toString(),
        "eventZone" to event.eventZone?.id,
        "body" to event.body,
        "subtitle" to event.subtitle,
        "space" to event.space,
        "expectedRevision" to EventRevision.of(event),
    )

    private fun <T> onCountdownIo(task: () -> T): T {
        val latch = CountDownLatch(1)
        val result = AtomicReference<Result<T>>()
        CountdownIo.execute {
            result.set(runCatching(task))
            latch.countDown()
        }
        latch.await()
        return result.get().getOrThrow()
    }
}
