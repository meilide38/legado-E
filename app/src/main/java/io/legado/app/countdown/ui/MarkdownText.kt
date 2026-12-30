package io.legado.app.countdown.ui

import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.graphics.Typeface
import io.legado.app.R
import kotlin.math.roundToInt

private typealias SpanFactory = (Int, Int) -> Any

/**
 * 把 Markdown 文本渲染为富文本。
 * @author AI-Generated
 */
object MarkdownText {
    private val LINK = Regex("""^\[([^\]]+)\]\(([^)\s]+)\)""")
    private val HEADING = Regex("""^(#{1,6})\s+(.*)$""")
    private val TASK = Regex("""^\s*[-*+]\s+\[([ xX])\]\s*(.*)$""")
    private val BULLET = Regex("""^\s*[-*+]\s+(.*)$""")
    private val ORDERED = Regex("""^\s*(\d+)[.)]\s+(.*)$""")
    private val QUOTE = Regex("""^\s*>\s?(.*)$""")
    private val RULE = Regex("""^\s*(?:-{3,}|\*{3,}|_{3,})\s*$""")

    fun renderInline(context: Context, source: String, baseColor: Int, textSizeSp: Float): SpannableStringBuilder {
        val out = SpannableStringBuilder()
        parseInline(context, source, out, emptyList(), baseColor, textSizeSp)
        return out
    }

    fun render(context: Context, source: String, baseColor: Int, textSizeSp: Float): SpannableStringBuilder {
        val out = SpannableStringBuilder()
        val lines = source.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        var inCode = false
        val codeSpans = codeFactories(context, baseColor)
        for (index in lines.indices) {
            val line = lines[index]
            if (line.trim().startsWith("```")) {
                inCode = !inCode
                continue
            }
            if (index > 0) out.append('\n')
            if (inCode) {
                val start = out.length
                out.append(line)
                applyFactories(out, start, out.length, codeSpans)
            } else {
                appendBlockLine(context, out, line, baseColor, textSizeSp)
            }
        }
        return out
    }

    private fun appendBlockLine(
        context: Context,
        out: SpannableStringBuilder,
        line: String,
        baseColor: Int,
        textSizeSp: Float,
    ) {
        val muted = context.getColor(R.color.home_pencil)
        val accent = context.getColor(R.color.home_clay)
        HEADING.matchEntire(line)?.let { match ->
            val level = match.groupValues[1].length
            val start = out.length
            parseInline(context, match.groupValues[2], out, emptyList(), baseColor, textSizeSp)
            if (out.length > start) applyFactories(out, start, out.length, headingFactories(level, baseColor))
            return
        }
        if (RULE.matches(line)) {
            val start = out.length
            out.append("────────")
            out.setSpan(ForegroundColorSpan(muted), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return
        }
        TASK.matchEntire(line)?.let { match ->
            val checked = match.groupValues[1].lowercase() == "x"
            val start = out.length
            out.append(if (checked) "☑ " else "☐ ")
            val bodyStart = out.length
            val extra = if (checked) listOf<SpanFactory> { s, e -> StrikethroughSpan() } else emptyList()
            parseInline(context, match.groupValues[2], out, extra, if (checked) muted else baseColor, textSizeSp)
            out.setSpan(ForegroundColorSpan(accent), start, bodyStart, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return
        }
        BULLET.matchEntire(line)?.let { match ->
            appendListLine(context, out, "• ", match.groupValues[1], baseColor, textSizeSp)
            return
        }
        ORDERED.matchEntire(line)?.let { match ->
            appendListLine(context, out, "${match.groupValues[1]}. ", match.groupValues[2], baseColor, textSizeSp)
            return
        }
        QUOTE.matchEntire(line)?.let { match ->
            val start = out.length
            out.append("│ ")
            val bodyStart = out.length
            val spans = listOf<SpanFactory> { _, _ -> ForegroundColorSpan(muted) }
            parseInline(context, match.groupValues[1], out, spans, muted, textSizeSp)
            out.setSpan(ForegroundColorSpan(accent), start, bodyStart, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return
        }
        parseInline(context, line, out, emptyList(), baseColor, textSizeSp)
    }

    private fun appendListLine(
        context: Context,
        out: SpannableStringBuilder,
        prefix: String,
        body: String,
        baseColor: Int,
        textSizeSp: Float,
    ) {
        val start = out.length
        out.append(prefix)
        val indent = (18 * context.resources.displayMetrics.density).roundToInt()
        val bulletEnd = out.length
        out.setSpan(ForegroundColorSpan(context.getColor(R.color.home_clay)),
            start, bulletEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        parseInline(context, body, out, emptyList(), baseColor, textSizeSp)
        out.setSpan(LeadingMarginSpan.Standard(indent), start, out.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun headingFactories(level: Int, baseColor: Int): List<SpanFactory> = listOf(
        { _, _ -> StyleSpan(Typeface.BOLD) },
        { _, _ -> RelativeSizeSpan(1.32f - level * 0.05f) },
        { _, _ -> ForegroundColorSpan(baseColor) },
    )

    private fun codeFactories(context: Context, baseColor: Int): List<SpanFactory> = listOf(
        { _, _ -> TypefaceSpan("monospace") },
        { _, _ -> ForegroundColorSpan(baseColor) },
        { _, _ -> BackgroundColorSpan(context.getColor(R.color.home_paper_surface_secondary)) },
    )

    private fun applyFactories(
        out: SpannableStringBuilder,
        start: Int,
        end: Int,
        factories: List<SpanFactory>,
    ) {
        for (factory in factories) {
            out.setSpan(factory(start, end), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun parseInline(
        context: Context,
        source: String,
        out: SpannableStringBuilder,
        spans: List<SpanFactory>,
        baseColor: Int,
        textSizeSp: Float,
    ) {
        val plain = StringBuilder()
        var index = 0
        fun flush() {
            if (plain.isEmpty()) return
            val start = out.length
            out.append(plain)
            val extra = listOf<SpanFactory> { _, _ -> ForegroundColorSpan(baseColor) }
            applyFactories(out, start, out.length, spans + extra)
            plain.setLength(0)
        }
        while (index < source.length) {
            val token = readToken(context, source, index, out, spans, baseColor, textSizeSp)
            if (token == null) {
                plain.append(source[index])
                index++
            } else {
                flush()
                index = token
            }
        }
        flush()
    }

    private fun readToken(
        context: Context,
        source: String,
        index: Int,
        out: SpannableStringBuilder,
        spans: List<SpanFactory>,
        baseColor: Int,
        textSizeSp: Float,
    ): Int? {
        if (source[index] == '\\' && index + 1 < source.length) {
            appendPlain(context, out, source[index + 1].toString(), spans, baseColor)
            return index + 2
        }
        if (source[index] == '`') return readCode(context, source, index, out, spans, baseColor)
        if (source[index] == '[') return readLink(context, source, index, out, spans, baseColor, textSizeSp)
        for (marker in listOf("**", "__", "~~", "*", "_")) {
            if (!source.startsWith(marker, index)) continue
            val close = source.indexOf(marker, index + marker.length)
            if (close <= index + marker.length) continue
            val innerColor = if (marker == "~~") context.getColor(R.color.home_pencil) else baseColor
            val start = out.length
            parseInline(context, source.substring(index + marker.length, close), out, spans, innerColor, textSizeSp)
            if (out.length == start) continue
            applyFactories(out, start, out.length, inlineFactories(context, marker, baseColor))
            return close + marker.length
        }
        return null
    }

    private fun readCode(
        context: Context,
        source: String,
        index: Int,
        out: SpannableStringBuilder,
        spans: List<SpanFactory>,
        baseColor: Int,
    ): Int? {
        val close = source.indexOf('`', index + 1)
        if (close <= index + 1) return null
        val start = out.length
        out.append(source.substring(index + 1, close))
        applyFactories(out, start, out.length, spans + codeFactories(context, baseColor))
        return close + 1
    }

    private fun readLink(
        context: Context,
        source: String,
        index: Int,
        out: SpannableStringBuilder,
        spans: List<SpanFactory>,
        baseColor: Int,
        textSizeSp: Float,
    ): Int? {
        val tail = source.substring(index)
        val match = LINK.find(tail) ?: return null
        val url = match.groupValues[2]
        if (!url.startsWith("http://") && !url.startsWith("https://") && !url.startsWith("mailto:")) return null
        val accent = context.getColor(R.color.home_clay)
        val start = out.length
        val linkSpans = spans + listOf<SpanFactory>(
            { _, _ -> ForegroundColorSpan(accent) },
            { _, _ -> UnderlineSpan() },
        )
        parseInline(context, match.groupValues[1], out, spans, accent, textSizeSp)
        if (out.length > start) applyFactories(out, start, out.length, linkSpans)
        return index + match.range.last + 1
    }

    private fun appendPlain(
        context: Context,
        out: SpannableStringBuilder,
        value: String,
        spans: List<SpanFactory>,
        baseColor: Int,
    ) {
        val start = out.length
        out.append(value)
        val colorSpan = listOf<SpanFactory> { _, _ -> ForegroundColorSpan(baseColor) }
        applyFactories(out, start, out.length, spans + colorSpan)
    }

    private fun inlineFactories(context: Context, marker: String, baseColor: Int): List<SpanFactory> = when (marker) {
        "~~" -> listOf(
            { _, _ -> StrikethroughSpan() },
            { _, _ -> ForegroundColorSpan(context.getColor(R.color.home_pencil)) },
        )
        "*", "_" -> listOf({ _, _ -> StyleSpan(Typeface.ITALIC) }, { _, _ -> ForegroundColorSpan(baseColor) })
        else -> listOf({ _, _ -> StyleSpan(Typeface.BOLD) }, { _, _ -> ForegroundColorSpan(baseColor) })
    }
}
