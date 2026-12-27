package io.legado.app.countdown.todo

import android.content.Context
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.UUID

/**
 * 读写待办事项。
 * @author AI-Generated
 */
class TodoRepository(context: Context) {
    private val mPrefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private var mCache: List<TodoItem>? = null

    fun load(): List<TodoItem> {
        mCache?.let { return it }
        val raw = mPrefs.getString(KEY_ITEMS, null) ?: return emptyList()
        val result = ArrayList<TodoItem>()
        try {
            val root = JSONObject(raw)
            val array = root.getJSONArray(KEY_ITEMS)
            for (index in 0 until array.length()) {
                val item = parseItem(array.getJSONObject(index)) ?: continue
                result.add(item)
            }
        } catch (error: JSONException) {
            return emptyList()
        }
        mCache = result
        return result
    }

    fun add(title: String, dueDate: LocalDate? = null, isImportant: Boolean = false): TodoItem {
        val now = System.currentTimeMillis()
        val item = TodoItem(
            id = UUID.randomUUID().toString(),
            title = title.trim().take(MAX_TITLE_LENGTH),
            dueDate = dueDate,
            isImportant = isImportant,
            createdAt = now,
            updatedAt = now,
        )
        save(load() + item)
        return item
    }

    fun update(id: String, title: String, dueDate: LocalDate?, isImportant: Boolean) {
        val items = load().map {
            if (it.id == id) it.copy(
                title = title.trim().take(MAX_TITLE_LENGTH),
                dueDate = dueDate,
                isImportant = isImportant,
                updatedAt = System.currentTimeMillis(),
            ) else it
        }
        save(items)
    }

    fun toggle(id: String) {
        val items = load().map {
            if (it.id == id) it.copy(isDone = !it.isDone, updatedAt = System.currentTimeMillis()) else it
        }
        save(items)
    }

    fun delete(id: String) {
        save(load().filterNot { it.id == id })
    }

    fun clearCompleted() {
        save(load().filterNot { it.isDone })
    }

    private fun save(items: List<TodoItem>) {
        val trimmed = items.take(MAX_ITEMS)
        mCache = trimmed
        val root = JSONObject()
        val array = JSONArray()
        for (item in trimmed) {
            val obj = JSONObject()
            obj.put("id", item.id)
            obj.put("title", item.title)
            obj.put("isDone", item.isDone)
            obj.put("dueDate", item.dueDate?.toString().orEmpty())
            obj.put("isImportant", item.isImportant)
            obj.put("createdAt", item.createdAt)
            obj.put("updatedAt", item.updatedAt)
            array.put(obj)
        }
        root.put(KEY_ITEMS, array)
        mPrefs.edit().putString(KEY_ITEMS, root.toString()).apply()
    }

    private fun parseItem(obj: JSONObject): TodoItem? {
        val id = obj.optString("id")
        val title = obj.optString("title")
        if (id.isBlank() || title.isBlank()) return null
        val dateText = obj.optString("dueDate")
        val dueDate = if (dateText.isBlank()) null else try {
            LocalDate.parse(dateText)
        } catch (error: DateTimeParseException) {
            null
        }
        return TodoItem(
            id = id,
            title = title,
            isDone = obj.optBoolean("isDone"),
            dueDate = dueDate,
            isImportant = obj.optBoolean("isImportant"),
            createdAt = obj.optLong("createdAt", 0L),
            updatedAt = obj.optLong("updatedAt", 0L),
        )
    }

    private companion object {
        const val PREFS_NAME = "countaway_todo"
        const val KEY_ITEMS = "items"
        const val MAX_TITLE_LENGTH = 2_000
        const val MAX_ITEMS = 500
    }
}
