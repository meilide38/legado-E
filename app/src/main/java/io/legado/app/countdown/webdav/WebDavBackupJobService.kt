package io.legado.app.countdown.webdav

import android.app.job.JobParameters
import android.app.job.JobService
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.FutureTask
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Runs due WebDAV backups independently from local file backup features. */
class WebDavBackupJobService : JobService() {
    private val handler = Handler(Looper.getMainLooper())
    private val running = mutableMapOf<Int, FutureTask<Unit>>()

    override fun onStartJob(params: JobParameters): Boolean {
        if (!WebDavStore.isEnabled(applicationContext)) return false
        lateinit var task: FutureTask<Unit>
        task = FutureTask {
            runCatching { WebDavBackupEngine.backupIfDue(applicationContext) }
            handler.post {
                if (running[params.jobId] === task) {
                    running.remove(params.jobId)
                    jobFinished(params, false)
                    handler.postDelayed({
                        runCatching { WebDavBackupScheduler.ensureScheduled(applicationContext) }
                    }, 1_000L)
                }
            }
            Unit
        }
        running[params.jobId] = task
        return try {
            EXECUTOR.execute(task)
            true
        } catch (_: Exception) {
            running.remove(params.jobId)
            false
        }
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel(true)
        return false
    }

    private companion object {
        val EXECUTOR = ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, ArrayBlockingQueue<Runnable>(2),
            { job -> Thread(job, "CountAway-WebDavBackup").apply { isDaemon = true } },
            ThreadPoolExecutor.AbortPolicy(),
        )
    }
}
