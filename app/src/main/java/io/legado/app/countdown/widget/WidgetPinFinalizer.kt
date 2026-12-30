package io.legado.app.countdown.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import io.legado.app.countdown.countdown.CountdownTime
import io.legado.app.countdown.data.CountdownLoadResult
import io.legado.app.countdown.data.CountdownRepository
import io.legado.app.countdown.data.EventTransport

internal enum class WidgetPinFinalizeResult {
    APPLIED,
    ALREADY_MATCHING,
    CONFLICT,
    EVENT_MISSING,
    INVALID_WIDGET_ID,
}

internal object WidgetPinFinalizer {
    @Synchronized
    fun finalize(
        context: Context,
        appWidgetId: Int,
        snapshot: WidgetPinRequestSnapshot,
    ): WidgetPinFinalizeResult {
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            return WidgetPinFinalizeResult.INVALID_WIDGET_ID
        }

        val appContext = context.applicationContext
        val resolved = if (EventTransport.isReference(snapshot.eventId)) {
            val events = (CountdownRepository(appContext).loadResult() as? CountdownLoadResult.Success)
                ?.events ?: return WidgetPinFinalizeResult.EVENT_MISSING
            val event = EventTransport.resolve(events, snapshot.eventId)
                ?: return WidgetPinFinalizeResult.EVENT_MISSING
            snapshot.copy(eventId = event.id)
        } else snapshot
        val preferences = WidgetPreferences(appContext)
        val existing = preferences.get(appWidgetId)
        if (existing != null) {
            return if (WidgetPinResultPolicy.matchesSnapshot(existing, resolved)) {
                WidgetDefaultsPreferences(appContext).save(snapshot.style)
                WidgetPinFinalizeResult.ALREADY_MATCHING
            } else {
                WidgetPinFinalizeResult.CONFLICT
            }
        }

        val eventExists = when (val result = CountdownRepository(appContext).loadResult()) {
            is CountdownLoadResult.Success -> result.events.any { it.id == resolved.eventId }
            is CountdownLoadResult.Failure -> false
        }
        if (!WidgetPinResultPolicy.shouldApply(
                validWidgetId = true,
                eventExists = eventExists,
                existing = null,
            )
        ) {
            return WidgetPinFinalizeResult.EVENT_MISSING
        }

        preferences.save(
            appWidgetId = appWidgetId,
            eventId = resolved.eventId,
            appearance = snapshot.style.appearance,
            background = snapshot.style.background,
            eventSelection = WidgetEventSelection.FIXED,
        )
        WidgetDefaultsPreferences(appContext).save(snapshot.style)

        val manager = AppWidgetManager.getInstance(appContext)
        val provider = ComponentName(appContext, CountdownWidgetProvider::class.java)
        if (WidgetInstanceValidator.isOwnedBy(manager, appWidgetId, provider)) {
            val timeSnapshot = CountdownTime.snapshot()
            CountdownWidgetProvider.updateWidget(appContext, manager, appWidgetId, timeSnapshot)
            WidgetUpdateScheduler.ensureScheduled(appContext, timeSnapshot)
        } else {
            WidgetUpdateScheduler.ensureScheduled(appContext, CountdownTime.snapshot())
        }

        return WidgetPinFinalizeResult.APPLIED
    }
}
