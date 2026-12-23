package io.legado.app.countdown.data

import io.legado.app.countdown.model.CountdownEvent
import java.time.Instant

/**
 * Deterministic three-way-free merge: newest edit per id wins, deletions beat older edits.
 * Ties keep the local copy so a device never loses its own write on an equal timestamp.
 */
object CountdownMerge {

    @Suppress("UNUSED_PARAMETER")
    fun merge(
        local: CountdownSnapshot,
        remote: CountdownSnapshot,
        now: Instant,
        @Suppress("UNUSED_PARAMETER") retentionDays: Long = 180L,
    ): CountdownSnapshot {
        val localEvents = local.events.associateBy { it.id }
        val remoteEvents = remote.events.associateBy { it.id }
        val localDeletes = local.tombstones.associateBy { it.id }
        val remoteDeletes = remote.tombstones.associateBy { it.id }

        // Preserve the local display order, then append ids only the remote knows about.
        val ids = LinkedHashSet<String>()
        local.events.forEach { ids.add(it.id) }
        remote.events.forEach { ids.add(it.id) }
        localDeletes.keys.forEach { ids.add(it) }
        remoteDeletes.keys.forEach { ids.add(it) }

        val events = ArrayList<CountdownEvent>(ids.size)
        val tombstones = ArrayList<CountdownTombstone>()

        for (id in ids) {
            val localEvent = localEvents[id]
            val remoteEvent = remoteEvents[id]
            val newestEvent = listOfNotNull(localEvent, remoteEvent).maxByOrNull { it.updatedAt }
            val newestDelete = listOfNotNull(localDeletes[id], remoteDeletes[id])
                .maxByOrNull { it.deletedAt }

            when {
                newestEvent == null && newestDelete == null -> Unit
                newestEvent == null -> tombstones.add(newestDelete!!)
                newestDelete == null -> events.add(newestEvent)
                !newestDelete.deletedAt.isBefore(newestEvent.updatedAt) ->
                    tombstones.add(newestDelete)
                else -> events.add(newestEvent)
            }
        }

        // Never expire deletion markers solely by age: an offline device may
        // reconnect after any fixed retention window and otherwise resurrect old data.
        return CountdownSnapshot(events, tombstones.sortedByDescending { it.deletedAt })
    }

    /** True when two snapshots carry the same events (order-insensitive) and tombstones. */
    fun sameContent(a: CountdownSnapshot, b: CountdownSnapshot): Boolean {
        if (a.events.size != b.events.size) return false
        if (a.events.toSet() != b.events.toSet()) return false
        return a.tombstones.toSet() == b.tombstones.toSet()
    }

}
