package io.legado.app.countdown.webdav

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context

/** Schedules WebDAV background backups only; local JSON backups remain manual. */
internal object WebDavBackupScheduler {
    const val CHANGE_JOB_ID = 1276201
    const val DAILY_JOB_ID = 1276202
    private const val DAY = 24L * 60 * 60 * 1000
    private const val HOUR = 60L * 60 * 1000

    fun mutationCommitted(context: Context) {
        val app = context.applicationContext
        runCatching {
            WebDavStore.update(app) { state ->
                if (state.enabled) state.copy(
                    dirtyRevision = state.dirtyRevision + 1,
                    retryCount = 0,
                    lastError = null,
                ) else state
            }
            ensureScheduled(app)
        }
    }

    fun ensureScheduled(context: Context) {
        val app = context.applicationContext
        val state = runCatching { WebDavStore.read(app) }.getOrNull() ?: return
        val scheduler = app.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        if (!state.enabled) {
            cancel(app)
            return
        }
        val component = ComponentName(app, WebDavBackupJobService::class.java)
        ensureJob(scheduler, JobInfo.Builder(DAILY_JOB_ID, component)
            .setPeriodic(DAY, HOUR).setPersisted(true).build())
        val pendingBackup = state.dirtyRevision > state.savedRevision && state.retryCount < 3
        if (pendingBackup) {
            val delay = when (state.retryCount) {
                0 -> 60_000L
                1 -> 15L * 60_000L
                else -> HOUR
            }
            ensureJob(scheduler, JobInfo.Builder(CHANGE_JOB_ID, component)
                .setMinimumLatency(delay).build())
        } else {
            scheduler.cancel(CHANGE_JOB_ID)
        }
    }

    fun cancel(context: Context) {
        val scheduler = context.applicationContext
            .getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        scheduler.cancel(CHANGE_JOB_ID)
        scheduler.cancel(DAILY_JOB_ID)
    }

    private fun ensureJob(scheduler: JobScheduler, info: JobInfo) {
        val pending = scheduler.getPendingJob(info.id)
        if (pending?.service != info.service) {
            if (pending != null) scheduler.cancel(info.id)
            scheduler.schedule(info)
        }
    }
}
