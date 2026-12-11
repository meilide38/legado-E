package io.legado.app.countaway.reminder

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import io.legado.app.countaway.countdown.CountdownOccurrenceResolver
import io.legado.app.countaway.data.CountdownStore
import io.legado.app.countaway.model.CountMode
import io.legado.app.countaway.model.CountdownEvent
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** 倒数日提醒：每个事件一个不精确闹钟（无需精确闹钟权限），触发后统一重排。 */
object CountdownReminder {

    private const val PREFS = "countdown_reminder"
    private const val KEY_IDS = "scheduled_ids"
    private val DEFAULT_TIME: LocalTime = LocalTime.of(9, 0)

    fun rescheduleAll(context: Context) {
        val app = context.applicationContext
        val am = app.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getStringSet(KEY_IDS, emptySet())?.forEach { id ->
            am.cancel(pendingIntent(app, id, "", ""))
        }
        val scheduled = HashSet<String>()
        val now = ZonedDateTime.now()
        runCatching { CountdownStore.load() }.getOrDefault(emptyList()).forEach { event ->
            val trigger = nextTrigger(event, now) ?: return@forEach
            val text = reminderText(event, trigger)
            runCatching {
                am.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    trigger.toInstant().toEpochMilli(),
                    pendingIntent(app, event.id, event.title, text)
                )
                scheduled.add(event.id)
            }
        }
        prefs.edit().putStringSet(KEY_IDS, scheduled).apply()
    }

    internal fun nextTrigger(event: CountdownEvent, now: ZonedDateTime): ZonedDateTime? {
        val daysBefore = event.reminder.daysBefore ?: return null
        if (event.countMode != CountMode.COUNT_DOWN) return null
        val zone = event.eventZone ?: ZoneId.systemDefault()
        var threshold: LocalDate = now.withZoneSameInstant(zone).toLocalDate()
        repeat(4) {
            val occurrence = CountdownOccurrenceResolver.nextOccurrenceOnOrAfter(event, threshold)
                ?: return null
            val time = if (daysBefore == 0 && event.eventTime != null) event.eventTime else DEFAULT_TIME
            val trigger = occurrence.minusDays(daysBefore.toLong()).atTime(time).atZone(zone)
            if (trigger.toInstant().isAfter(now.toInstant())) return trigger
            threshold = occurrence.plusDays(1)
        }
        return null
    }

    private fun reminderText(event: CountdownEvent, trigger: ZonedDateTime): String {
        val daysBefore = event.reminder.daysBefore ?: 0
        return if (daysBefore == 0) "今天" else "还有 $daysBefore 天"
    }

    private fun pendingIntent(context: Context, id: String, title: String, text: String): PendingIntent {
        val intent = Intent(context, CountdownReminderReceiver::class.java)
            .setAction(CountdownReminderReceiver.ACTION_FIRE)
            .putExtra(CountdownReminderReceiver.EXTRA_ID, id)
            .putExtra(CountdownReminderReceiver.EXTRA_TITLE, title)
            .putExtra(CountdownReminderReceiver.EXTRA_TEXT, text)
        return PendingIntent.getBroadcast(
            context,
            id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
