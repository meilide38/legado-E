package io.legado.app.countdown.model

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class CountdownEvent(
    val id: String,
    val title: String,
    val date: LocalDate,
    val type: EventType,
    val icon: EventIcon = EventIcon.defaultFor(type),
    val reminder: ReminderOption = ReminderOption.OFF,
    val createdAt: Instant,
    val repeatRule: RepeatRule = RepeatRule.NONE,
    val countMode: CountMode = CountMode.COUNT_DOWN,
    val eventTime: LocalTime? = null,
    val eventZone: ZoneId? = null,
    /** 最近一次写入时间，用于多设备合并；老数据没有该字段时回退到 createdAt。 */
    val updatedAt: Instant = createdAt,
    /** Long-form note stored separately from the short title in the editor. */
    val body: String = "",
    /** Optional short subheading shown above event details. */
    val subtitle: String = "",
    /** 归属的页面空间，缺省为倒数日。 */
    val space: String = SPACE_COUNTDOWN,
) {
    companion object {
        const val SPACE_COUNTDOWN = "countdown"
        const val SPACE_TODO = "todo"

        fun normalizeSpace(raw: String?): String =
            if (raw == SPACE_TODO) SPACE_TODO else SPACE_COUNTDOWN
    }
}
