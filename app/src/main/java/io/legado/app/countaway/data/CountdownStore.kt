package io.legado.app.countaway.data

import android.util.AtomicFile
import io.legado.app.countaway.model.CountdownEvent
import org.json.JSONObject
import splitties.init.appCtx
import java.io.File
import java.io.FileNotFoundException

/**
 * 倒数日本地存储。
 * - countaways.json：与 CountAway 应用完全相同的 JSON 格式（可互相导入）
 * - countaways-meta.json：每个事件的最后修改时间与删除记录，用于 WebDAV 多设备合并
 */
object CountdownStore {

    const val EVENTS_FILE_NAME = "countaways.json"
    const val META_FILE_NAME = "countaways-meta.json"

    private val lock = Any()
    private val eventsFile get() = File(appCtx.filesDir, EVENTS_FILE_NAME)
    private val metaFile get() = File(appCtx.filesDir, META_FILE_NAME)

    class Meta(
        val updated: MutableMap<String, Long> = HashMap(),
        val deleted: MutableMap<String, Long> = HashMap(),
    ) {
        fun toJson(): String = JSONObject()
            .put("updated", JSONObject(updated as Map<*, *>))
            .put("deleted", JSONObject(deleted as Map<*, *>))
            .toString()

        companion object {
            fun parse(text: String?): Meta {
                val meta = Meta()
                if (text.isNullOrBlank()) return meta
                runCatching {
                    val root = JSONObject(text)
                    root.optJSONObject("updated")?.let { o ->
                        o.keys().forEach { k -> meta.updated[k] = o.optLong(k) }
                    }
                    root.optJSONObject("deleted")?.let { o ->
                        o.keys().forEach { k -> meta.deleted[k] = o.optLong(k) }
                    }
                }
                return meta
            }
        }
    }

    fun load(): List<CountdownEvent> = synchronized(lock) { loadLocked() }

    fun upsert(event: CountdownEvent) = synchronized(lock) {
        val list = loadLocked().toMutableList()
        val index = list.indexOfFirst { it.id == event.id }
        if (index >= 0) list[index] = event else list.add(event)
        val meta = loadMetaLocked()
        meta.updated[event.id] = System.currentTimeMillis()
        meta.deleted.remove(event.id)
        saveLocked(list, meta)
    }

    fun delete(id: String) = synchronized(lock) {
        val list = loadLocked().filterNot { it.id == id }
        val meta = loadMetaLocked()
        meta.updated.remove(id)
        meta.deleted[id] = System.currentTimeMillis()
        saveLocked(list, meta)
    }

    /** 导出为 CountAway 通用 JSON */
    fun exportEventsJson(): String = synchronized(lock) {
        CountdownStorageCodec.encode(loadLocked())
    }

    fun exportMetaJson(): String = synchronized(lock) { loadMetaLocked().toJson() }

    /** 把 CountAway 备份文件导入（按 id 合并，已有的以导入为准） */
    fun importEventsJson(payload: String): Int = synchronized(lock) {
        val incoming = CountdownStorageCodec.decodeForImport(payload)
        val map = LinkedHashMap<String, CountdownEvent>()
        loadLocked().forEach { map[it.id] = it }
        val meta = loadMetaLocked()
        val now = System.currentTimeMillis()
        incoming.forEach {
            map[it.id] = it
            meta.updated[it.id] = now
            meta.deleted.remove(it.id)
        }
        saveLocked(map.values.toList(), meta)
        incoming.size
    }

    /**
     * 与另一份数据（云端或备份包）合并，返回合并后本地是否发生变化。
     * 规则：同一 id 取修改时间更新的一份；删除记录晚于修改时间则删除；缺少元数据的一方视为时间 0。
     */
    fun merge(remoteEventsJson: String?, remoteMetaJson: String?): Boolean = synchronized(lock) {
        val remoteEvents = if (remoteEventsJson.isNullOrBlank()) {
            emptyList()
        } else {
            CountdownStorageCodec.decodeForImport(remoteEventsJson)
        }
        val remoteMeta = Meta.parse(remoteMetaJson)
        val localEvents = loadLocked()
        val localMeta = loadMetaLocked()
        val before = CountdownStorageCodec.encode(localEvents) + localMeta.toJson()

        val localMap = LinkedHashMap<String, CountdownEvent>()
        localEvents.forEach { localMap[it.id] = it }
        val remoteMap = remoteEvents.associateBy { it.id }

        val mergedUpdated = HashMap<String, Long>()
        val mergedDeleted = HashMap<String, Long>()
        (localMeta.deleted.keys + remoteMeta.deleted.keys).forEach { id ->
            mergedDeleted[id] = maxOf(localMeta.deleted[id] ?: 0L, remoteMeta.deleted[id] ?: 0L)
        }

        val result = LinkedHashMap<String, CountdownEvent>()
        (localMap.keys + remoteMap.keys).forEach { id ->
            val localTs = localMeta.updated[id] ?: 0L
            val remoteTs = remoteMeta.updated[id] ?: 0L
            val event = when {
                localMap[id] == null -> remoteMap[id]
                remoteMap[id] == null -> localMap[id]
                remoteTs > localTs -> remoteMap[id]
                else -> localMap[id]
            } ?: return@forEach
            val ts = maxOf(localTs, remoteTs)
            val deletedAt = mergedDeleted[id]
            if (deletedAt != null && deletedAt >= ts) return@forEach
            result[id] = event
            mergedUpdated[id] = ts
            mergedDeleted.remove(id)
        }

        val newMeta = Meta(mergedUpdated, mergedDeleted)
        val after = CountdownStorageCodec.encode(result.values.toList()) + newMeta.toJson()
        if (after == before) return@synchronized false
        saveLocked(result.values.toList(), newMeta)
        true
    }

    private fun loadLocked(): List<CountdownEvent> {
        val atomic = AtomicFile(eventsFile)
        return try {
            val payload = atomic.openRead().use(CountdownStorageCodec::readUtf8Payload)
            CountdownStorageCodec.decode(payload)
        } catch (_: FileNotFoundException) {
            emptyList()
        }
    }

    private fun loadMetaLocked(): Meta {
        val file = metaFile
        return if (file.exists()) Meta.parse(runCatching { file.readText() }.getOrNull()) else Meta()
    }

    private fun saveLocked(events: List<CountdownEvent>, meta: Meta) {
        val payload = CountdownStorageCodec.encode(events).toByteArray(Charsets.UTF_8)
        val atomic = AtomicFile(eventsFile)
        val stream = atomic.startWrite()
        try {
            stream.write(payload)
            stream.flush()
            atomic.finishWrite(stream)
        } catch (error: Exception) {
            atomic.failWrite(stream)
            throw error
        }
        metaFile.writeText(meta.toJson())
    }
}
