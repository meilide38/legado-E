package io.legado.app.countdown.webdav

import android.content.Context
import io.legado.app.countdown.data.CountdownImportSnapshot
import io.legado.app.countdown.data.CountdownMarkdownCodec
import io.legado.app.countdown.data.CountdownMutations
import io.legado.app.countdown.data.CountdownRepository
import io.legado.app.countdown.data.CountdownStorageCodec
import io.legado.app.countdown.sync.CountdownSync
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.security.MessageDigest

/** Uploads and restores verified Markdown documents; never runs on the UI thread. */
internal object WebDavBackupEngine {
    data class Outcome(val uploaded: Boolean, val verifiedAt: Long)
    data class BackupVersion(val fileName: String, val timestamp: Long)
    private data class VersionIndex(
        val versions: List<BackupVersion> = emptyList(),
        val pendingDeletions: List<String> = emptyList(),
    )
    private data class IndexLock(val token: String)

    private val lock = Any()

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
            "%02x".format(it)
        }

    fun backupNow(context: Context): Outcome = synchronized(lock) {
        val app = context.applicationContext
        val state = WebDavStore.read(app)
        val config = state.config ?: throw WebDavClient.WebDavException(WebDavClient.Failure.CONFIG)
        val payload = CountdownMarkdownCodec.encode(CountdownRepository(app).exportPayload())
        val digest = sha256(payload.toByteArray(StandardCharsets.UTF_8))
        val client = WebDavClient(config)
        val indexLock = acquireIndexLock(client)
        try {
            val initialIndex = readVersionIndex(client)
            val timestamp = maxOf(System.currentTimeMillis(), (initialIndex.versions.firstOrNull()?.timestamp ?: 0L) + 1L)
            val versionName = "CountAway-backup-$timestamp-${UUID.randomUUID().toString().take(8)}.md"

            client.upload(versionName, payload)
            client.upload(WebDavClient.FILE_NAME, payload)
            val echoed = client.download(WebDavClient.FILE_NAME)
            CountdownStorageCodec.decodeSnapshot(CountdownMarkdownCodec.decode(echoed), enforceImportLimits = true)
            check(sha256(echoed.toByteArray(StandardCharsets.UTF_8)) == digest) {
                "Remote copy does not match the uploaded backup"
            }

            // The conditional lock serializes index writers across devices.
            val latestIndex = readVersionIndex(client)
            val candidates = listOf(BackupVersion(versionName, timestamp)) + latestIndex.versions + initialIndex.versions
            val retained = mergeVersions(candidates)
            val retainedNames = retained.mapTo(mutableSetOf(), BackupVersion::fileName)
            val evicted = candidates.distinctBy(BackupVersion::fileName)
                .filterNot { it.fileName in retainedNames }
                .map(BackupVersion::fileName)
            val pending = (initialIndex.pendingDeletions + latestIndex.pendingDeletions + evicted).distinct()
            writeVersionIndex(client, retained, pending, indexLock)

            // Keep failed DELETEs in the index so a later upload can retry them.
            val failedDeletes = pending.filter { name ->
                renewIndexLock(client, indexLock)
                runCatching { client.delete(name) }.isFailure
            }
            val afterCleanup = readVersionIndex(client)
            val finalCandidates = listOf(BackupVersion(versionName, timestamp)) + afterCleanup.versions + retained
            val finalRetained = mergeVersions(finalCandidates)
            val finalNames = finalRetained.mapTo(mutableSetOf(), BackupVersion::fileName)
            val finalEvicted = finalCandidates.distinctBy(BackupVersion::fileName)
                .filterNot { it.fileName in finalNames }
                .map(BackupVersion::fileName)
            val concurrentPending = afterCleanup.pendingDeletions.filterNot { it in pending }
            val finalPending = (failedDeletes + concurrentPending + finalEvicted).distinct()
            writeVersionIndex(client, finalRetained, finalPending, indexLock)

            var confirmed = readVersionIndex(client)
            if (confirmed.versions.none { it.fileName == versionName }) {
                val repaired = mergeVersions(confirmed.versions + finalRetained + BackupVersion(versionName, timestamp))
                val repairedNames = repaired.mapTo(mutableSetOf(), BackupVersion::fileName)
                val repairEvicted = (confirmed.versions + finalRetained)
                    .distinctBy(BackupVersion::fileName)
                    .filterNot { it.fileName in repairedNames }
                    .map(BackupVersion::fileName)
                writeVersionIndex(client, repaired, (finalPending + repairEvicted).distinct(), indexLock)
                confirmed = readVersionIndex(client)
            }
            check(confirmed.versions.any { it.fileName == versionName }) {
                "The remote backup index could not be updated"
            }

            val verifiedAt = System.currentTimeMillis()
            WebDavStore.update(app) {
                it.copy(
                    savedRevision = state.dirtyRevision,
                    lastVerified = verifiedAt,
                    lastUploadedAt = verifiedAt,
                    lastError = if (confirmed.pendingDeletions.isEmpty()) null else "RETENTION",
                    retryCount = 0,
                )
            }
            Outcome(true, verifiedAt)
        } finally {
            releaseIndexLock(client, indexLock)
        }
    }

    /** Best-effort periodic upload; never throws so the SAF worker can still finish. */
    fun backupIfDue(context: Context) {
        val state = runCatching { WebDavStore.read(context.applicationContext) }.getOrNull() ?: return
        if (!state.enabled) return
        if (state.savedRevision >= state.dirtyRevision) return
        if (!CountdownSync.tryBeginExternalOperation()) return
        try {
            runCatching { backupNow(context) }.onFailure {
                val code = (it as? WebDavClient.WebDavException)?.failure?.name ?: "FAILED"
                runCatching { WebDavStore.update(context) { current -> current.copy(lastError = code, retryCount = current.retryCount + 1) } }
            }
        } finally {
            CountdownSync.endExternalOperation()
        }
    }

    fun probe(context: Context) {
        val config = WebDavStore.read(context.applicationContext).config
            ?: throw WebDavClient.WebDavException(WebDavClient.Failure.CONFIG)
        WebDavClient(config).probe()
    }

    fun listBackups(context: Context): List<BackupVersion> {
        val config = WebDavStore.read(context.applicationContext).config
            ?: throw WebDavClient.WebDavException(WebDavClient.Failure.CONFIG)
        val client = WebDavClient(config)
        val index = readVersionIndex(client)
        val latest = try {
            client.download(WebDavClient.FILE_NAME)
            BackupVersion(WebDavClient.FILE_NAME, 0L)
        } catch (error: WebDavClient.WebDavException) {
            if (error.failure != WebDavClient.Failure.NOT_FOUND) throw error
            runCatching { client.download(WebDavClient.LEGACY_FILE_NAME) }
                .fold(
                    onSuccess = { BackupVersion(WebDavClient.LEGACY_FILE_NAME, 0L) },
                    onFailure = { legacyError ->
                        if ((legacyError as? WebDavClient.WebDavException)?.failure == WebDavClient.Failure.NOT_FOUND) null
                        else throw legacyError
                    },
                )
        }
        return (listOfNotNull(latest) + index.versions)
            .distinctBy(BackupVersion::fileName)
            .take(MAX_VERSIONS + 1)
    }

    /** Downloads the selected remote document and validates it without touching stored events. */
    fun fetchPayload(context: Context, fileName: String = WebDavClient.FILE_NAME): String = synchronized(lock) {
        val config = WebDavStore.read(context.applicationContext).config
            ?: throw WebDavClient.WebDavException(WebDavClient.Failure.CONFIG)
        val client = WebDavClient(config)
        val document = try {
            client.download(fileName)
        } catch (error: WebDavClient.WebDavException) {
            if (fileName != WebDavClient.FILE_NAME || error.failure != WebDavClient.Failure.NOT_FOUND) throw error
            client.download(WebDavClient.LEGACY_FILE_NAME)
        }
        val payload = CountdownMarkdownCodec.decode(document)
        CountdownStorageCodec.decodeSnapshot(payload, enforceImportLimits = true)
        payload
    }

    fun previewCount(context: Context, payload: String): Int =
        CountdownRepository(context.applicationContext).previewImport(payload)

    /** Applies a previously validated payload through the same path as a file import. */
    fun applyRestore(context: Context, payload: String) = synchronized(lock) {
        val app = context.applicationContext
        val snapshot = CountdownImportSnapshot.create(app)
        try {
            snapshot.write(payload)
            CountdownMutations(app).applyImport(snapshot)
            WebDavStore.update(app) { it.copy(lastRestored = System.currentTimeMillis(), lastError = null) }
        } finally {
            snapshot.clear()
        }
        Unit
    }

    private fun acquireIndexLock(client: WebDavClient): IndexLock {
        val token = UUID.randomUUID().toString()
        repeat(LOCK_ATTEMPTS) {
            val now = System.currentTimeMillis()
            val existing = try {
                client.downloadWithEtag(LOCK_FILE_NAME)
            } catch (error: WebDavClient.WebDavException) {
                if (error.failure == WebDavClient.Failure.NOT_FOUND) null else throw error
            }

            if (existing == null) {
                val payload = lockPayload(token, now + LOCK_TTL_MS)
                if (client.uploadIfAbsent(LOCK_FILE_NAME, payload)) {
                    val confirmed = client.downloadWithEtag(LOCK_FILE_NAME)
                    if (lockToken(confirmed.content) == token) {
                        if (confirmed.etag != null) return IndexLock(token)
                        // Without an ETag, ownership cannot be renewed or released safely.
                        runCatching { client.delete(LOCK_FILE_NAME) }
                        throw WebDavClient.WebDavException(WebDavClient.Failure.BUSY, 423)
                    }
                }
            } else {
                val expiresAt = lockExpiry(existing.content)
                if (expiresAt <= now) {
                    val payload = lockPayload(token, now + LOCK_TTL_MS)
                    val etag = existing.etag
                    if (etag != null && client.uploadIfMatch(LOCK_FILE_NAME, payload, etag)) {
                        val confirmed = client.downloadWithEtag(LOCK_FILE_NAME)
                        if (lockToken(confirmed.content) == token) return IndexLock(token)
                    }
                }
            }
            Thread.sleep(LOCK_RETRY_DELAY_MS)
        }
        throw WebDavClient.WebDavException(WebDavClient.Failure.BUSY, 423)
    }

    private fun renewIndexLock(client: WebDavClient, lock: IndexLock) {
        val current = client.downloadWithEtag(LOCK_FILE_NAME)
        if (lockToken(current.content) != lock.token) {
            throw WebDavClient.WebDavException(WebDavClient.Failure.BUSY, 423)
        }
        val etag = current.etag
            ?: throw WebDavClient.WebDavException(WebDavClient.Failure.BUSY, 423)
        val renewed = lockPayload(lock.token, System.currentTimeMillis() + LOCK_TTL_MS)
        if (!client.uploadIfMatch(LOCK_FILE_NAME, renewed, etag)) {
            throw WebDavClient.WebDavException(WebDavClient.Failure.BUSY, 423)
        }
    }

    private fun releaseIndexLock(client: WebDavClient, lock: IndexLock) {
        val current = runCatching { client.downloadWithEtag(LOCK_FILE_NAME) }.getOrNull() ?: return
        if (lockToken(current.content) != lock.token) return
        val etag = current.etag ?: return
        runCatching { client.deleteIfMatch(LOCK_FILE_NAME, etag) }
    }

    private fun lockPayload(token: String, expiresAt: Long): String =
        JSONObject().put("token", token).put("expiresAt", expiresAt).toString()

    private fun lockToken(raw: String): String? = runCatching { JSONObject(raw).optString("token").takeIf(String::isNotBlank) }.getOrNull()

    private fun lockExpiry(raw: String): Long = runCatching { JSONObject(raw).optLong("expiresAt", 0L) }.getOrDefault(0L)

    private fun readVersionIndex(client: WebDavClient): VersionIndex {
        val raw = try {
            client.download(INDEX_FILE_NAME)
        } catch (error: WebDavClient.WebDavException) {
            if (error.failure == WebDavClient.Failure.NOT_FOUND) return VersionIndex()
            throw error
        }
        val root = JSONObject(raw)
        require(root.optInt("version") == INDEX_VERSION) { "Unsupported WebDAV backup index" }
        val entries = root.optJSONArray("versions")
        val versions = buildList {
            if (entries != null) {
                for (index in 0 until entries.length()) {
                    val item = entries.optJSONObject(index) ?: continue
                    val fileName = item.optString("fileName")
                    val timestamp = item.optLong("timestamp", 0L)
                    if (isBackupFileName(fileName) && timestamp > 0L) {
                        add(BackupVersion(fileName, timestamp))
                    }
                }
            }
        }.distinctBy(BackupVersion::fileName).sortedByDescending(BackupVersion::timestamp)
        val pending = root.optJSONArray("pendingDeletions")
        val deletions = buildList {
            if (pending != null) {
                for (index in 0 until pending.length()) {
                    val name = pending.optString(index)
                    if (isBackupFileName(name)) add(name)
                }
            }
        }.distinct()
        return VersionIndex(versions, deletions)
    }

    private fun writeVersionIndex(
        client: WebDavClient,
        versions: List<BackupVersion>,
        pending: List<String>,
        lock: IndexLock,
    ) {
        renewIndexLock(client, lock)
        val index = JSONObject().apply {
            put("version", INDEX_VERSION)
            put("versions", JSONArray().apply {
                versions.forEach { item ->
                    put(JSONObject().put("fileName", item.fileName).put("timestamp", item.timestamp))
                }
            })
            put("pendingDeletions", JSONArray().apply { pending.forEach { put(it) } })
        }
        client.upload(INDEX_FILE_NAME, index.toString())
    }

    private fun mergeVersions(candidates: List<BackupVersion>): List<BackupVersion> =
        candidates.distinctBy(BackupVersion::fileName)
            .sortedByDescending(BackupVersion::timestamp)
            .take(MAX_VERSIONS)

    private fun isBackupFileName(name: String): Boolean =
        name.matches(Regex("CountAway-backup-[0-9]{13}(?:-[a-f0-9]{8})?\\.(?:md|json)"))

    private const val MAX_VERSIONS = 10
    private const val INDEX_VERSION = 1
    private const val INDEX_FILE_NAME = "CountAway-versions.json"
    private const val LOCK_FILE_NAME = "CountAway-versions.lock"
    private const val LOCK_TTL_MS = 5 * 60 * 1000L
    private const val LOCK_ATTEMPTS = 20
    private const val LOCK_RETRY_DELAY_MS = 500L
}
