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
import io.legado.app.countdown.webdav.WebDavClient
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
    private val DEFAULT_MUTATION_SYNC_DELAY_MS = maxOf(DOWNLOAD_SYNC_TRIGGER_DELAY_MS, UPLOAD_SYNC_TRIGGER_DELAY_MS)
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
        val config = WebDavStore.read(app).config
            ?: throw WebDavClient.WebDavException(WebDavClient.Failure.CONFIG)
        val client = WebDavClient(config)

        // Re-read both sides after any compare-and-set conflict. Never write a merge
        // based on a local snapshot that changed while the network request was running.
        repeat(MAX_SYNC_ATTEMPTS) {
            val remoteDocument = downloadRemote(client)
            val local = repository.loadSnapshot()
            val remotePayload = remoteDocument?.content
            val remote = remotePayload?.let {
                CountdownStorageCodec.decodeSnapshot(CountdownMarkdownCodec.decode(it))
            } ?: CountdownSnapshot(emptyList())
            val remoteIsMarkdown = remotePayload?.trimStart()?.startsWith("# 倒数日备份") == true

            val merged = if (remotePayload == null) local else CountdownMerge.merge(local, remote, Instant.now())

            if (!repository.applySyncedSnapshotIfUnchanged(local, merged)) {
                return@repeat
            }

            val localChanged = local != merged
            if (localChanged) {
                CountdownMutations(app).reconcile()
            }

            val remoteChanged = remoteDocument == null ||
                remoteDocument.fileName != WebDavClient.FILE_NAME ||
                !remoteIsMarkdown ||
                !CountdownMerge.sameContent(merged, remote)
            if (remoteChanged) {
                val payload = CountdownMarkdownCodec.encode(CountdownStorageCodec.encodeSnapshot(merged))
                if (!uploadRemoteIfUnchanged(client, remoteDocument, payload)) {
                    return@repeat
                }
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

        throw WebDavClient.WebDavException(WebDavClient.Failure.BUSY, 412)
    }

    private data class RemoteDocument(
        val fileName: String,
        val content: String,
        val etag: String?,
    )

    private fun downloadRemote(client: WebDavClient): RemoteDocument? {
        for (name in listOf(WebDavClient.FILE_NAME, WebDavClient.LEGACY_FILE_NAME)) {
            try {
                val remote = client.downloadWithEtag(name)
                return RemoteDocument(name, remote.content, remote.etag)
            } catch (error: WebDavClient.WebDavException) {
                if (error.failure != WebDavClient.Failure.NOT_FOUND) throw error
            }
        }
        return null
    }

    /** Conditional writes prevent one device from overwriting a newer remote document. */
    private fun uploadRemoteIfUnchanged(
        client: WebDavClient,
        remote: RemoteDocument?,
        payload: String,
    ): Boolean {
        if (remote == null || remote.fileName != WebDavClient.FILE_NAME) {
            return client.uploadIfAbsent(WebDavClient.FILE_NAME, payload)
        }
        val etag = remote.etag
            ?: throw WebDavClient.WebDavException(WebDavClient.Failure.BUSY, 412)
        return client.uploadIfMatch(WebDavClient.FILE_NAME, payload, etag)
    }

    private const val MAX_SYNC_ATTEMPTS = 5
}
