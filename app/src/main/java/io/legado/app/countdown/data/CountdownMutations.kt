package io.legado.app.countdown.data

import android.content.Context
import io.legado.app.countdown.countdown.CountdownTime
import io.legado.app.countdown.webdav.WebDavBackupScheduler
import io.legado.app.countdown.model.CountdownEvent
import io.legado.app.countdown.notification.ArrivalNotificationPolicy
import io.legado.app.countdown.notification.ArrivalNotificationScheduler
import io.legado.app.countdown.notification.ArrivalNotificationState
import io.legado.app.countdown.notification.ArrivalNotifier
import io.legado.app.countdown.sync.CountdownSync
import io.legado.app.countdown.widget.CountdownWidgetProvider
import io.legado.app.countdown.widget.TimeWidgetProvider
import io.legado.app.countdown.widget.WidgetUpdateScheduler

/** Called on CountdownIo: persistence and its follow-up work outlive the initiating UI. */
class CountdownMutations(context: Context) {
    private val context = context.applicationContext
    private val repository = CountdownRepository(this.context)

    fun save(expectedRevision: String?, previous: CountdownEvent?, event: CountdownEvent): CountdownMutationResult {
        val result = repository.saveEventRevision(expectedRevision, event)
        if (result == CountdownMutationResult.APPLIED) {
            if (ArrivalNotificationPolicy.shouldResetDeliveryState(previous, event)) {
                runCatching { ArrivalNotificationState(context).remove(event.id) }
            }
            runCatching { ArrivalNotifier.cancelEvent(context, event.id) }
            reconcile()
            WebDavBackupScheduler.mutationCommitted(context)
            CountdownSync.scheduleSync(context)
        }
        return result
    }

    fun delete(id: String, expectedRevision: String): CountdownMutationResult {
        val result = repository.deleteEventRevision(id, expectedRevision)
        if (result == CountdownMutationResult.APPLIED) {
            runCatching { ArrivalNotificationState(context).remove(id) }
            runCatching { ArrivalNotifier.cancelEvent(context, id) }
            reconcile()
            WebDavBackupScheduler.mutationCommitted(context)
            CountdownSync.scheduleSync(context)
        }
        return result
    }

    fun applyImport(snapshot: CountdownImportSnapshot) {
        try {
            repository.importPayload(snapshot.claimPayload())
            runCatching { ArrivalNotificationState(context).clear() }
            runCatching { ArrivalNotifier.cancelAllEventNotifications(context) }
            reconcile()
            WebDavBackupScheduler.mutationCommitted(context)
            CountdownSync.scheduleSync(context)
        } finally {
            runCatching { snapshot.clear() }
        }
    }

    fun reconcile() {
        val time = CountdownTime.snapshot()
        ArrivalNotificationScheduler.invalidatePlan()
        runCatching { CountdownWidgetProvider.updateAllWidgets(context, time) }
        runCatching { TimeWidgetProvider.updateAllWidgets(context, time) }
        runCatching { WidgetUpdateScheduler.ensureScheduled(context, time) }
        runCatching { ArrivalNotificationScheduler.ensureScheduled(context, time) }
    }
}
