package io.legado.app.countdown.data

import org.json.JSONObject
import java.time.Instant

/**
 * Converts the canonical JSON backup document into a readable Markdown (.md) file and back.
 * Local storage remains JSON; exports and WebDAV synchronization use Markdown.
 */
object CountdownMarkdownCodec {
    const val MAX_DOCUMENT_BYTES = Int.MAX_VALUE

    private const val TITLE = "# 倒数日备份"
    private const val FORMAT_NAME = "CountAway Markdown v2"
    private const val FENCE_OPEN = "```countaway-json"
    private const val FENCE_CLOSE = "```"
    private const val KEY_EVENTS = "events"

    fun encode(snapshotPayload: String, exportedAt: Instant = Instant.now()): String {
        val root = try {
            JSONObject(snapshotPayload)
        } catch (error: Exception) {
            throw CountdownDataException(CountdownDataProblem.CORRUPT, error)
        }
        val events = root.optJSONArray(KEY_EVENTS)
            ?: throw CountdownDataException(CountdownDataProblem.CORRUPT)
        // Keep the machine-readable block compact; long notes live in the readable
        // Markdown section below and are restored by decode().
        val embeddedRoot = JSONObject(snapshotPayload)
        val embeddedEvents = embeddedRoot.optJSONArray(KEY_EVENTS)
            ?: throw CountdownDataException(CountdownDataProblem.CORRUPT)
        for (index in 0 until embeddedEvents.length()) {
            embeddedEvents.optJSONObject(index)?.remove("body")
        }

        return buildString {
            appendLine(TITLE)
            appendLine()
            appendLine("- 备份格式：$FORMAT_NAME")
            appendLine("- 导出时间：${exportedAt}")
            appendLine("- 事件数量：${events.length()}")
            appendLine()
            appendLine("## 事件概览")
            appendLine()
            if (events.length() == 0) {
                appendLine("（暂无事件）")
            } else {
                appendLine("| # | 标题 | 小标题 | 日期 | 类型 | 计数方式 | 重复 | 提醒 |")
                appendLine("| ---: | --- | --- | --- | --- | --- | --- | --- |")
                for (index in 0 until events.length()) {
                    val event = events.optJSONObject(index) ?: continue
                    append("| ${index + 1} ")
                    append("| ${escapeTableCell(event.optString("title")).ifBlank { "（未命名）" }} ")
                    append("| ${escapeTableCell(event.optString("subtitle"))} ")
                    append("| ${escapeTableCell(formatDate(event))} ")
                    append("| ${typeLabel(event.optString("type"))} ")
                    append("| ${countModeLabel(event.optString("countMode"))} ")
                    append("| ${repeatLabel(event.optString("repeatRule"))} ")
                    append("| ${reminderLabel(event.optString("reminderKey"))} |")
                    appendLine()
                }
            }
            appendLine()
            appendLine("## 备份数据")
            appendLine()
            appendLine("> 导入时会读取下面 `countaway-json` 代码块中的完整数据，请保持代码块完整。")
            appendLine()
            appendLine(FENCE_OPEN)
            appendLine(embeddedRoot.toString(2))
            appendLine(FENCE_CLOSE)
            appendLine()
            appendLine("## 正文")
            appendLine()
            for (index in 0 until events.length()) {
                val event = events.optJSONObject(index) ?: continue
                val body = event.optString("body")
                if (body.isBlank()) continue
                appendLine("### " + escapeMarkdownHeading(event.optString("title")) + " <!-- countaway-body:" + event.optString("id") + " -->")
                appendLine()
                append(body)
                appendLine()
                appendLine()
            }
        }
    }

    /**
     * Returns the canonical JSON payload for import. Legacy JSON files are still accepted
     * so backups created before the Markdown switch do not become unusable.
     */
    fun decode(document: String): String {
        val text = document.removePrefix("\uFEFF").trimStart()
        if (text.isBlank()) throw corrupt()
        if (text.startsWith("{")) return text.trim()

        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var index = 0
        while (index < lines.size) {
            val line = lines[index].trim()
            if (line == FENCE_OPEN || line.startsWith("$FENCE_OPEN ")) {
                val start = index + 1
                var end = start
                while (end < lines.size && lines[end].trim() != FENCE_CLOSE) end++
                if (end >= lines.size) throw corrupt()
                val payload = lines.subList(start, end).joinToString("\n").trim()
                if (payload.isEmpty()) throw corrupt()
                try {
                    JSONObject(payload)
                } catch (error: Exception) {
                    throw corrupt(error)
                }
                return applyReadableBodies(text, payload)
            }
            index++
        }
        throw corrupt()
    }

    /** Applies edits made in the readable Markdown body sections to the embedded data. */
    private fun applyReadableBodies(document: String, payload: String): String {
        val lines = document.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val section = lines.indexOfFirst { it.trim() == "## 正文" }
        if (section < 0) return payload

        val root = try {
            JSONObject(payload)
        } catch (error: Exception) {
            throw corrupt(error)
        }
        val events = root.optJSONArray(KEY_EVENTS) ?: throw corrupt()
        val eventIndexes = HashMap<String, Int>(events.length())
        for (index in 0 until events.length()) {
            val id = events.optJSONObject(index)?.optString("id").orEmpty()
            if (id.isNotBlank()) eventIndexes[id] = index
        }

        val marker = Regex("""^### .*<!-- countaway-body:(.*?) -->$""")
        var activeId: String? = null
        var skipHeadingSeparator = true
        var hasBodyLine = false
        val body = StringBuilder()
        fun flush() {
            val id = activeId ?: return
            val eventIndex = eventIndexes[id] ?: return
            val event = events.optJSONObject(eventIndex) ?: return
            val value = body.toString().removeSuffix("\n").removeSuffix("\n")
            event.put("body", value)
        }
        for (line in lines.drop(section + 1)) {
            val match = marker.matchEntire(line.trimEnd())
            if (match != null) {
                flush()
                activeId = match.groupValues[1]
                skipHeadingSeparator = true
                hasBodyLine = false
                body.setLength(0)
            } else if (activeId != null) {
                if (skipHeadingSeparator && line.isEmpty()) {
                    skipHeadingSeparator = false
                    continue
                }
                skipHeadingSeparator = false
                if (hasBodyLine) body.append('\n')
                body.append(line)
                hasBodyLine = true
            }
        }
        flush()
        return root.toString()
    }

    private fun escapeMarkdownHeading(value: String): String =
        value.replace("\n", " ").replace("\r", " ").trim()

    private fun formatDate(event: JSONObject): String {
        val date = event.optString("date")
        val time = event.optString("eventTime")
        if (time.isBlank()) return date
        val zone = event.optString("eventZone")
        return if (zone.isBlank()) "$date $time" else "$date $time ($zone)"
    }

    private fun escapeTableCell(value: String): String =
        value.replace("\\", "\\\\")
            .replace("|", "\\|")
            .replace("\r\n", " ")
            .replace('\r', ' ')
            .replace('\n', ' ')
            .trim()

    private fun typeLabel(key: String): String = when (key) {
        "trip" -> "旅行"
        "exam" -> "考试"
        "party" -> "聚会"
        "birthday" -> "生日"
        "anniversary" -> "纪念日"
        "concert" -> "演出"
        "deadline" -> "截止日"
        "event" -> "事件"
        "custom" -> "自定义"
        else -> key.ifBlank { "事件" }
    }

    private fun countModeLabel(key: String): String = when (key) {
        "count_up" -> "正数"
        "count_down" -> "倒数"
        else -> "倒数"
    }

    private fun repeatLabel(key: String): String = when (key) {
        "none" -> "不重复"
        "weekly" -> "每周"
        "monthly" -> "每月"
        "yearly" -> "每年"
        else -> key.ifBlank { "不重复" }
    }

    private fun reminderLabel(key: String): String = when (key) {
        "off" -> "不提醒"
        "on_day" -> "当天"
        "one_day" -> "提前 1 天"
        "three_days" -> "提前 3 天"
        "seven_days" -> "提前 7 天"
        else -> key.ifBlank { "不提醒" }
    }

    private fun corrupt(cause: Throwable? = null): CountdownDataException =
        CountdownDataException(CountdownDataProblem.CORRUPT, cause)
}
