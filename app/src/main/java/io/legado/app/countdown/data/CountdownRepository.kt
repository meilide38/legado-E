package io.legado.app.countdown.data

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import io.legado.app.countdown.model.CountdownEvent
import java.io.File
import java.io.FileNotFoundException
import java.time.Instant

sealed interface CountdownLoadResult {
    data class Success(val events: List<CountdownEvent>) : CountdownLoadResult
    data class Failure(val problem: CountdownDataProblem) : CountdownLoadResult
}

enum class CountdownMutationResult {
    APPLIED,
    CONFLICT,
}

class CountdownRepository(context: Context) {
    private val baseFile = File(context.filesDir, FILE_NAME)
    private val atomicFile = AtomicFile(baseFile)

    fun loadResult(): CountdownLoadResult = synchronized(FILE_LOCK) {
        loadResultLocked()
    }

    fun exportPayload(): String = synchronized(FILE_LOCK) {
        CountdownStorageCodec.encodeSnapshot(loadSnapshotOrThrowLocked())
    }

    fun loadSnapshot(): CountdownSnapshot = synchronized(FILE_LOCK) {
        loadSnapshotOrThrowLocked()
    }

    /**
     * Applies a sync result only if the local snapshot is still exactly the one
     * used to calculate the merge. Network I/O must never hold FILE_LOCK.
     */
    fun applySyncedSnapshotIfUnchanged(
        expected: CountdownSnapshot,
        replacement: CountdownSnapshot,
    ): Boolean = synchronized(FILE_LOCK) {
        val current = loadSnapshotOrThrowLocked()
        if (current != expected) return@synchronized false
        if (current != replacement) writeLocked(replacement)
        true
    }

    fun previewImport(payload: String): Int = CountdownStorageCodec.decodeSnapshot(payload, enforceImportLimits = true).events.size

    fun importPayload(payload: String): Int = synchronized(FILE_LOCK) {
        val restored = CountdownStorageCodec.decodeSnapshot(payload, enforceImportLimits = true)
        writeLocked(restored)
        restored.events.size
    }

    fun save(events: List<CountdownEvent>) = synchronized(FILE_LOCK) {
        val snapshot = loadSnapshotOrThrowLocked()
        writeLocked(snapshot.copy(events = events))
    }

    fun saveEvent(
        expectedEvent: CountdownEvent?,
        replacement: CountdownEvent,
    ): CountdownMutationResult = saveEventRevision(expectedEvent?.let(EventRevision::of), replacement)

    fun saveEventRevision(
        expectedRevision: String?,
        replacement: CountdownEvent,
    ): CountdownMutationResult = synchronized(FILE_LOCK) {
        val snapshot = loadSnapshotOrThrowLocked()
        val events = snapshot.events.toMutableList()
        val currentIndex = events.indexOfFirst { it.id == replacement.id }
        val now = Instant.now()

        if (expectedRevision == null) {
            if (currentIndex >= 0) return@synchronized CountdownMutationResult.CONFLICT
            events.add(replacement.copy(updatedAt = maxOf(now, replacement.updatedAt)))
        } else {
            if (currentIndex < 0 || EventRevision.of(events[currentIndex]) != expectedRevision) {
                return@synchronized CountdownMutationResult.CONFLICT
            }
            events[currentIndex] = replacement.copy(
                updatedAt = nextStamp(events[currentIndex].updatedAt, now),
            )
        }

        writeLocked(snapshot.copy(events = events))
        CountdownMutationResult.APPLIED
    }

    fun deleteEvent(expectedEvent: CountdownEvent): CountdownMutationResult =
        deleteEventRevision(expectedEvent.id, EventRevision.of(expectedEvent))

    fun deleteEventRevision(id: String, expectedRevision: String): CountdownMutationResult = synchronized(FILE_LOCK) {
        val snapshot = loadSnapshotOrThrowLocked()
        val events = snapshot.events.toMutableList()
        val currentIndex = events.indexOfFirst { it.id == id }
        if (currentIndex < 0 || EventRevision.of(events[currentIndex]) != expectedRevision) {
            return@synchronized CountdownMutationResult.CONFLICT
        }

        val removed = events.removeAt(currentIndex)
        val now = Instant.now()
        val tombstones = snapshot.tombstones
            .filterNot { it.id == id } +
            CountdownTombstone(id, nextStamp(removed.updatedAt, now))
        writeLocked(snapshot.copy(events = events, tombstones = tombstones))
        CountdownMutationResult.APPLIED
    }

    private fun loadResultLocked(): CountdownLoadResult = try {
        val payload = atomicFile.openRead().use(CountdownStorageCodec::readUtf8Payload)
        val events = CountdownStorageCodec.decode(payload)
        if (hasLegacyBirthday(payload)) {
            val snapshot = CountdownStorageCodec.decodeSnapshot(payload)
            writeLocked(snapshot)
        }
        CountdownLoadResult.Success(events)
    } catch (_: FileNotFoundException) {
        if (storageArtifactsExist()) {
            CountdownLoadResult.Failure(CountdownDataProblem.CORRUPT)
        } else {
            CountdownLoadResult.Success(emptyList())
        }
    } catch (error: CountdownDataException) {
        CountdownLoadResult.Failure(error.problem)
    } catch (_: Exception) {
        CountdownLoadResult.Failure(CountdownDataProblem.CORRUPT)
    }

    private fun loadEventsOrThrowLocked(): List<CountdownEvent> = when (val result = loadResultLocked()) {
        is CountdownLoadResult.Success -> result.events
        is CountdownLoadResult.Failure -> throw CountdownDataException(result.problem)
    }

    /**
     * Deletion markers are retained until an event is explicitly recreated.
     * Expiring them by age can resurrect data from a long-offline device.
     * The codec enforces a hard count limit and fails closed instead of dropping markers.
     */
    private fun writeLocked(snapshot: CountdownSnapshot) {
        val payload = CountdownStorageCodec.encodeSnapshot(snapshot).toByteArray(Charsets.UTF_8)
        val stream = atomicFile.startWrite()
        try {
            stream.write(payload)
            stream.flush()
            atomicFile.finishWrite(stream)
        } catch (error: Exception) {
            atomicFile.failWrite(stream)
            throw error
        }
    }

    private fun loadSnapshotOrThrowLocked(): CountdownSnapshot = try {
        val payload = atomicFile.openRead().use(CountdownStorageCodec::readUtf8Payload)
        CountdownStorageCodec.decodeSnapshot(payload).also { snapshot ->
            if (hasLegacyBirthday(payload)) writeLocked(snapshot)
        }
    } catch (_: FileNotFoundException) {
        if (storageArtifactsExist()) {
            throw CountdownDataException(CountdownDataProblem.CORRUPT)
        } else {
            CountdownSnapshot(emptyList())
        }
    } catch (error: CountdownDataException) {
        throw error
    } catch (error: Exception) {
        throw CountdownDataException(CountdownDataProblem.CORRUPT, error)
    }

    /** Remove the retired birthday field from existing local JSON on its first read. */
    private fun hasLegacyBirthday(payload: String): Boolean =
        runCatching { JSONObject(payload).has("birthday") }.getOrDefault(false)

    /** Monotonic stamp: a later write must never look older, even with clock skew. */
    private fun nextStamp(previous: Instant, now: Instant): Instant =
        if (now.isAfter(previous)) now else previous.plusMillis(1)

    private fun storageArtifactsExist(): Boolean =
        baseFile.exists() ||
            File(baseFile.path + LEGACY_BACKUP_SUFFIX).exists() ||
            File(baseFile.path + NEW_FILE_SUFFIX).exists()

    private companion object {
        val FILE_LOCK = Any()
        const val FILE_NAME = "countaways.json"
        const val LEGACY_BACKUP_SUFFIX = ".bak"
        const val NEW_FILE_SUFFIX = ".new"
    }
}
