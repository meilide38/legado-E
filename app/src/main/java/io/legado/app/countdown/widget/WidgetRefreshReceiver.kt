package io.legado.app.countdown.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import io.legado.app.countdown.countdown.CountdownTime
import io.legado.app.countdown.backup.AutoBackupScheduler
import io.legado.app.countdown.data.CountdownIo
import io.legado.app.countdown.data.CountdownLoadResult
import io.legado.app.countdown.data.CountdownRepository
import io.legado.app.countdown.notification.ArrivalNotificationScheduler
import io.legado.app.countdown.notification.ArrivalNotifier

class WidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!WidgetRefreshActionPolicy.shouldRefresh(intent?.action)) return

        val pending = goAsync()
        val appContext = context.applicationContext
        val snapshot = CountdownTime.snapshot()

        CountdownIo.execute {
            try {
                when (val result = CountdownRepository(appContext).loadResult()) {
                    is CountdownLoadResult.Success ->
                        ArrivalNotifier.reconcileVisibleNotifications(appContext, result.events, snapshot)
                    is CountdownLoadResult.Failure -> Unit
                }
                CountdownWidgetProvider.updateAllWidgets(appContext, snapshot)
                runCatching { TimeWidgetProvider.updateAllWidgets(appContext, snapshot) }
                    .onFailure { android.util.Log.e("CountAwayTimeWidget",
                        "Time widget refresh failed without affecting classic widgets", it) }
                WidgetUpdateScheduler.ensureScheduled(appContext, snapshot)
                if (intent?.action in setOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED,
                        Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)) {
                    ArrivalNotificationScheduler.invalidatePlan()
                }
                ArrivalNotificationScheduler.ensureScheduled(appContext, snapshot)
                if (intent?.action == Intent.ACTION_BOOT_COMPLETED ||
                    intent?.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                    runCatching { AutoBackupScheduler.ensureScheduled(appContext) }
                }
            } finally {
                pending.finish()
            }
        }
    }
}

internal object WidgetRefreshActionPolicy {
    private val refreshActions = setOf(
        WidgetUpdateScheduler.ACTION_DAILY_REFRESH,
        TimeWidgetBoundaryScheduler.ACTION_TARGET_BOUNDARY,
        Intent.ACTION_BOOT_COMPLETED,
        Intent.ACTION_MY_PACKAGE_REPLACED,
        Intent.ACTION_TIME_CHANGED,
        Intent.ACTION_TIMEZONE_CHANGED,
        Intent.ACTION_DATE_CHANGED,
        Intent.ACTION_LOCALE_CHANGED,
    )

    fun shouldRefresh(action: String?): Boolean = action in refreshActions
}
