package io.legado.app.countdown.notification

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import io.legado.app.countdown.countdown.CountdownTime
import io.legado.app.countdown.countdown.CountdownTimeSnapshot
import io.legado.app.countdown.data.CountdownLoadResult
import io.legado.app.countdown.data.CountdownRepository
import java.time.LocalDate
import java.time.Instant
import java.time.ZonedDateTime

object ArrivalNotificationScheduler {
    const val ACTION_ARRIVAL_CHECK = "io.legado.app.countdown.notification.ARRIVAL_CHECK"
    const val CHANNEL_ID = "countdown_arrivals"

    private var planned: ArrivalReminderTiming.Plan? = null

    @Synchronized
    fun ensureScheduled(
        context: Context,
        snapshot: CountdownTimeSnapshot = CountdownTime.snapshot(),
    ) {
        if (!canPostNotifications(context)) {
            cancel(context)
            return
        }

        val events = when (val result = CountdownRepository(context).loadResult()) {
            is CountdownLoadResult.Success -> result.events
            is CountdownLoadResult.Failure -> return
        }
        val state = ArrivalNotificationState(context)
        val next = events.mapNotNull { event ->
            val localToday = ArrivalNotificationPolicy.localToday(event, snapshot.now)
            val date = ArrivalNotificationPolicy.nextPendingDate(
                event, localToday, state::wasDelivered, state::canAttempt,
            ) ?: return@mapNotNull null
            val millis = triggerMillis(snapshot.now, date, event, state.lastFailure(event, date))
                ?: return@mapNotNull null
            ArrivalReminderTiming.Plan(millis, date,
                event.eventZone?.takeIf { event.eventTime != null }?.id ?: snapshot.zone.id)
        }.minByOrNull { it.triggerMillis } ?: run {
            cancel(context)
            return
        }
        if (ArrivalReminderTiming.keepEarlier(planned, next)) return
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        runCatching {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                next.triggerMillis,
                pendingIntent(context),
            )
            planned = next
        }.onFailure {
            cancel(context)
        }
    }

    @Synchronized
    fun invalidatePlan() {
        planned = null
    }

    @Synchronized
    fun cancel(context: Context) {
        planned = null
        runCatching {
            context.getSystemService(AlarmManager::class.java).cancel(pendingIntent(context))
        }
    }

    fun hasNotificationPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun canPostNotifications(context: Context): Boolean {
        if (!hasNotificationPermission(context)) return false

        val manager = context.getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return false

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        val channel = manager.getNotificationChannel(CHANNEL_ID)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    internal fun triggerMillis(now: ZonedDateTime, eventDate: LocalDate, lastFailure: Instant? = null): Long? =
        runCatching { ArrivalReminderTiming.triggerTime(now, eventDate, lastFailure).toInstant().toEpochMilli() }.getOrNull()

    internal fun triggerTime(now: ZonedDateTime, eventDate: LocalDate): ZonedDateTime =
        ArrivalReminderTiming.triggerTime(now, eventDate)

    internal fun triggerMillis(
        now: ZonedDateTime, eventDate: LocalDate,
        event: io.legado.app.countdown.model.CountdownEvent,
        lastFailure: Instant? = null,
    ): Long? = runCatching {
        triggerTime(now, eventDate, event, lastFailure).toInstant().toEpochMilli()
    }.getOrNull()

    internal fun triggerTime(
        now: ZonedDateTime, eventDate: LocalDate,
        event: io.legado.app.countdown.model.CountdownEvent,
        lastFailure: Instant? = null,
    ): ZonedDateTime {
        val time = event.eventTime
        val zone = event.eventZone
        return if (time != null && zone != null)
            ArrivalReminderTiming.eventTriggerTime(now, eventDate, time, zone, lastFailure)
        else ArrivalReminderTiming.triggerTime(now, eventDate, lastFailure)
    }

    private fun pendingIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE,
        Intent(context, ArrivalNotificationReceiver::class.java).setAction(ACTION_ARRIVAL_CHECK),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private const val REQUEST_CODE = 41_900
}
