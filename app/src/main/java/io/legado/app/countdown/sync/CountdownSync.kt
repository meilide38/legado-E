package io.legado.app.countdown.sync

import android.content.Context
import android.os.Handler
import android.os.Looper
import io.legado.app.countdown.data.CountdownMerge
import io.legado.app.countdown.data.CountdownMarkdownCodec
import io.legado.app.countdown.data.CountdownMutations
import io.legado.app.countdown.data.CountdownRepository
import io.legado.app.countdown.data.CountdownSnapshot
import io.legado.app.countdown.data.CountdownStorageCodec
import io.legado.app.help.AppWebDav
import io.legado.app.countdown.webdav.WebDavStore
import kotlinx.coroutines.runBlocking
import java.time.Instant
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 双向同步：拉取远端快照 → 按 id 合并 → 本地有变化就落盘 → 远端有变化就上传。
 * 复用阅读的 WebDAV 账号（AppWebDav），文件固定为 <webdav根>/countdown/countaways.md；旧 JSON 文件可自动读取迁移。
 */
object CountdownSync {

    data class Outcome(
        val uploaded: Boolean,
        val appliedLocally: Boolean,
        val eventCount: Int,
    )

    @Volatile
    var lastSyncAt: Long = 0L
        private set

    @Volatile
    var lastError: String? = null
        private set

    private val busy = AtomicBoolean(false)
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "CountAway-WebDavSync").apply { isDaemon = true }
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scheduler = Handler(Looper.getMainLooper())
    private var pending: Runnable? = null
    private const val DOWNLOAD_SYNC_TRIGGER_DELAY_MS = 60L
    private const val UPLOAD_SYNC_TRIGGER_DELAY_MS = 60L
    private const val DEFAULT_MUTATION_SYNC_DELAY_MS = maxOf(DOWNLOAD_SYNC_TRIGGER_DELAY_MS, UPLOAD_SYNC_TRIGGER_DELAY_MS)
    private const val RETRY_SYNC_DELAY_MS = 15_000L

    fun isAvailable(): Boolean = runCatching { AppWebDav.isOk }.getOrDefault(false)

    fun isBusy(): Boolean = busy.get()

    /** Reserves the shared WebDAV lane for a standalone upload/restore operation. */
    fun tryBeginExternalOperation(): Boolean = busy.compareAndSet(false, true)

    /** Releases a reservation obtained with [tryBeginExternalOperation]. */
    fun endExternalOperation() {
        busy.set(false)
    }

    /** 保存后快速合并上传；短暂合并连续编辑，并在忙碌或网络失败时重试。 */
    fun scheduleSync(context: Context, delayMs: Long = DEFAULT_MUTATION_SYNC_DELAY_MS) {
        if (!isAvailable()) return
        val app = context.applicationContext
        // Serialize debounce state on the main looper because mutations can finish
        // on different IO workers.
        scheduler.post {
            pending?.let { scheduler.removeCallbacks(it) }
            val runnable = Runnable {
                pending = null
                requestSync(app) { result ->
                    if ((result == null || result.isFailure) && isAvailable()) {
                        scheduleSync(app, RETRY_SYNC_DELAY_MS)
                    }
                }
            }
            pending = runnable
            scheduler.postDelayed(runnable, delayMs.coerceAtLeast(0L))
        }
    }

    /**
     * Fire-and-forget sync. [onDone] runs on the main thread; it receives null when
     * another sync is already running (the caller should simply refresh later).
     */
    fun requestSync(context: Context, onDone: ((Result<Outcome>?) -> Unit)? = null) {
        val app = context.applicationContext
        if (!isAvailable()) {
            onDone?.let { mainHandler.post { it(null) } }
            return
        }
        if (!busy.compareAndSet(false, true)) {
            onDone?.let { mainHandler.post { it(null) } }
            return
        }
        executor.execute {
            val result = runCatching { runBlocking { sync(app) } }
            busy.set(false)
            result.exceptionOrNull()?.let { error ->
                val message = error.message ?: error.javaClass.simpleName
                lastError = message
                runCatching {
                    WebDavStore.update(app) { state ->
                        state.copy(lastError = message, retryCount = state.retryCount + 1)
                    }
                }
            }
            mainHandler.post { onDone?.invoke(result) }
        }
    }

    suspend fun sync(context: Context): Outcome {
        if (!AppWebDav.isOk) throw IllegalStateException("WEBDAV_NOT_CONFIGURED")
        val app = context.applicationContext
        val repository = CountdownRepository(app)
        val local = repository.loadSnapshot()
        val remotePayload = AppWebDav.downloadCountdown()
        val remote = remotePayload?.let { CountdownStorageCodec.decodeSnapshot(CountdownMarkdownCodec.decode(it)) }
            ?: CountdownSnapshot(emptyList())
        val remoteIsMarkdown = remotePayload?.trimStart()?.startsWith("# 倒数日备份") == true

        val merged = if (remotePayload == null) {
            local
        } else {
            CountdownMerge.merge(local, remote, Instant.now())
        }

        val localChanged = !CountdownMerge.sameContent(merged, local)
        if (localChanged) {
            repository.applySyncedSnapshot(merged)
            CountdownMutations(app).reconcile()
        }

        val remoteChanged = remotePayload == null || !remoteIsMarkdown || !CountdownMerge.sameContent(merged, remote)
        if (remoteChanged) {
            AppWebDav.uploadCountdown(CountdownMarkdownCodec.encode(CountdownStorageCodec.encodeSnapshot(merged)))
        }

        val syncedAt = System.currentTimeMillis()
        runCatching {
            WebDavStore.update(app) { state ->
                state.copy(
                    savedRevision = if (remoteChanged) state.dirtyRevision else state.savedRevision,
                    lastVerified = if (remoteChanged) syncedAt else state.lastVerified,
                    lastUploadedAt = if (remoteChanged) syncedAt else state.lastUploadedAt,
                    lastSyncAt = syncedAt,
                    lastError = null,
                    retryCount = 0,
                )
            }
        }
        lastSyncAt = syncedAt
        lastError = null
        return Outcome(remoteChanged, localChanged, merged.events.size)
    }
}
