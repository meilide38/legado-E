package io.legado.app.countdown.ui

import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.TextView
import io.legado.app.R
import io.legado.app.countdown.countdown.ArrivalStage
import io.legado.app.countdown.countdown.CountUpState
import io.legado.app.countdown.countdown.CountdownTime
import io.legado.app.countdown.countdown.CountdownEventOrder
import io.legado.app.countdown.countdown.CountdownStatus
import io.legado.app.countdown.countdown.EventCountResolver
import io.legado.app.countdown.countdown.TimedCountDirection
import io.legado.app.countdown.countdown.TimedEventResolver
import io.legado.app.countdown.data.EventTransport
import io.legado.app.countdown.model.CountMode
import io.legado.app.countdown.model.CountdownEvent
import io.legado.app.countdown.model.RepeatRule
import java.time.Instant
import java.time.LocalDate
import java.text.NumberFormat
import java.time.ZonedDateTime

class CountdownEventAdapter(
    private val context: Context,
    private val onAddWidget: ((CountdownEvent) -> Unit)? = null,
    private val onOpenEvent: ((CountdownEvent) -> Unit)? = null,
    private val onEventActions: ((CountdownEvent, View) -> Unit)? = null,
) : BaseAdapter() {
    private val inflater = LayoutInflater.from(context)
    private var items: List<CountdownEvent> = emptyList()
    private var today: LocalDate = CountdownTime.snapshot().today
    private var currentTime: ZonedDateTime = CountdownTime.snapshot().now
    private var fontScaleOverall = 1f
    private var fontScaleBody = 1f

    fun setFontScale(overall: Float, body: Float) {
        if (fontScaleOverall == overall && fontScaleBody == body) return
        fontScaleOverall = overall
        fontScaleBody = body
        notifyDataSetChanged()
    }

    private var nextTimedBoundary: Instant? = null

    fun submit(
        events: List<CountdownEvent>,
        today: LocalDate,
        now: ZonedDateTime = CountdownTime.snapshot().now,
    ) {
        // Keep date-only ordering untouched; time-enabled records require
        // the next REAL occurrence, not merely the calendar date.
        this.items = if (events.any { it.eventTime != null })
            CountdownEventOrder.sortedForDisplay(events, today, now) else events
        this.today = today
        currentTime = now
        nextTimedBoundary = items.asSequence()
            .mapNotNull { TimedEventResolver.resolve(it, now) }
            .filter { it.direction != TimedCountDirection.ELAPSED }
            .map { it.target.toInstant() }
            .filter { it.isAfter(now.toInstant()) }
            .minOrNull()
        notifyDataSetChanged()
    }

    fun hasTimedEvents(): Boolean = items.any { it.eventTime != null }

    /** Only visible clock labels are updated; no list reload, disk writes or widget work. */
    fun tickVisible(list: ListView, now: ZonedDateTime) {
        // Crossing a selected HH:mm changes the event's occurrence and section,
        // not just the ticking characters. Reorder once at that boundary,
        // without performing disk I/O or re-sorting every second.
        if (nextTimedBoundary?.let { !now.toInstant().isBefore(it) } == true) {
            submit(CountdownEventOrder.sortedForDisplay(items, today, now), today, now)
            return
        }
        currentTime = now
        for (index in 0 until list.childCount) {
            val eventIndex = list.firstVisiblePosition + index
            val event = items.getOrNull(eventIndex) ?: continue
            if (event.eventTime == null) continue
            val row = list.getChildAt(index) as? HomeEventRow ?: continue
            val statusView = row.findViewById<TextView>(R.id.eventStatus)
            val days = timeDaysText(event, now)
            if (statusView.text.toString() != days) statusView.text = days
            statusView.setTextColor(statusColor(event, now))
            statusView.contentDescription = days
            val calendarSpan = row.findViewById<TextView>(R.id.eventCalendarSpan)
            val spanText = HomeEventText.calendarSpan(
                context,
                TimedEventResolver.resolve(event, now)?.occurrenceDate ?: event.date,
                now.toLocalDate(),
            )
            if (calendarSpan.text.toString() != spanText) calendarSpan.text = spanText
            val targetDate = row.findViewById<TextView>(R.id.eventTargetDate)
            val dateText = HomeEventText.targetDate(context,
                TimedEventResolver.resolve(event, now)?.occurrenceDate ?: event.date)
            if (targetDate.text.toString() != dateText) targetDate.text = dateText
            targetDate.contentDescription = dateText
            val title = EventTransport.preview(event.title)
            val status = statusView.contentDescription
            row.contentDescription = listOf(title, timeAccessibilityText(event, now), status, spanText)
                .joinToString(", ")
        }
    }

    private fun timeDaysText(event: CountdownEvent, now: ZonedDateTime): String {
        val value = TimedEventResolver.resolve(event, now) ?: return ""
        val quantity = value.days.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        val localized = NumberFormat.getIntegerInstance(
            context.resources.configuration.locales[0]).format(value.days)
        return context.resources.getQuantityString(
            R.plurals.timed_days_magnitude, quantity, localized)
    }

    private fun timeAccessibilityText(event: CountdownEvent, now: ZonedDateTime): String {
        val value = TimedEventResolver.resolve(event, now) ?: return ""
        val resource = when (value.direction) {
            TimedCountDirection.REMAINING -> R.string.timed_remaining
            TimedCountDirection.STARTS_IN -> R.string.timed_starts_in
            TimedCountDirection.ELAPSED -> R.string.timed_elapsed
        }
        return context.getString(resource, value.subday())
    }

    override fun getCount(): Int = items.size
    override fun getItem(position: Int): CountdownEvent = items[position]
    override fun getItemId(position: Int): Long = getItem(position).id.hashCode().toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = (convertView as? HomeEventRow)
            ?: inflater.inflate(R.layout.item_countdown, parent, false) as HomeEventRow
        val event = getItem(position)
        val timed = TimedEventResolver.resolve(event, currentTime)
        view.bindFontScale(fontScaleOverall, fontScaleBody)
        view.bindTimedCompact(timed != null)
        val original = EventCountResolver.resolve(event, today)
        val value = when {
            timed == null -> original
            event.countMode == CountMode.COUNT_DOWN -> {
                val calendarValue = EventCountResolver.resolve(
                    timed.occurrenceDate, RepeatRule.NONE, event.countMode, today)
                calendarValue.copy(
                    magnitude = timed.days,
                    countdownStatus = when {
                        timed.direction == TimedCountDirection.ELAPSED -> CountdownStatus.DONE
                        calendarValue.countdownStatus == CountdownStatus.DONE -> CountdownStatus.TODAY
                        else -> calendarValue.countdownStatus
                    },
                )
            }
            else -> original.copy(
                displayDate = timed.occurrenceDate,
                magnitude = timed.days,
                countUpState = if (timed.direction == TimedCountDirection.STARTS_IN)
                    CountUpState.STARTS_IN else CountUpState.ELAPSED,
            )
        }
        view.foreground = null
        val title = EventTransport.preview(event.title)
        val plainTitle = MarkdownText.renderInline(
            context, title, context.getColor(R.color.home_ink), 29f * fontScaleOverall,
        ).toString()
        val (head, rest) = splitTitle(plainTitle)
        view.findViewById<TextView>(R.id.eventTitle).apply {
            val display = SpannableStringBuilder(
                MarkdownText.renderInline(context, head, context.getColor(R.color.home_ink), 29f * fontScaleOverall),
            )
            if (rest.isNotEmpty()) {
                val start = display.length
                display.append("…")
                display.setSpan(ForegroundColorSpan(context.getColor(R.color.home_clay)),
                    start, display.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            text = display
            contentDescription = title
        }
        view.findViewById<TextView>(R.id.eventTitleRemain).apply {
            if (rest.isEmpty()) {
                visibility = View.GONE
                text = ""
            } else {
                visibility = View.VISIBLE
                val display = SpannableStringBuilder()
                val tagStart = display.length
                display.append("续 ")
                display.setSpan(ForegroundColorSpan(context.getColor(R.color.home_clay)),
                    tagStart, display.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                display.append(MarkdownText.renderInline(context, rest,
                    context.getColor(R.color.home_pencil), 13f * fontScaleOverall * fontScaleBody))
                text = display
            }
        }
        val calendarDate = timed?.occurrenceDate ?: value.displayDate
        view.findViewById<TextView>(R.id.eventTargetDate).apply {
            text = HomeEventText.targetDate(context, calendarDate)
            contentDescription = text
        }
        view.findViewById<TextView>(R.id.eventCalendarSpan).apply {
            text = HomeEventText.calendarSpan(context, calendarDate, currentTime.toLocalDate())
            contentDescription = text
        }
        val statusView = view.findViewById<TextView>(R.id.eventStatus).apply {
            animate().withEndAction(null).cancel()
            text = if (timed == null) HomeEventText.status(context, value)
                else timeDaysText(event, currentTime)
            contentDescription = if (timed == null) EventCountText.status(context, value)
                else timeDaysText(event, currentTime)
            setTextColor(statusColor(event, currentTime))
            scaleX = 1f
            scaleY = 1f
            alpha = 1f
        }
        ArrivalIllustration.bindHome(context, view.findViewById(R.id.eventArrival),
            ArrivalStage.from(value.countdownStatus))
        view.contentDescription = listOfNotNull(title,
            if (timed != null) timeAccessibilityText(event, currentTime) else null,
            statusView.contentDescription,
            view.findViewById<TextView>(R.id.eventTargetDate).text,
            view.findViewById<TextView>(R.id.eventCalendarSpan).text)
            .joinToString(", ")
        bindAddWidgetAction(view, event)
        bindRowActions(view, event)
        return view
    }

    /** First six non-space characters form the headline; the rest goes to the full remainder box. */
    private fun splitTitle(source: String): Pair<String, String> {
        val chars = source.toList()
        var nonSpace = 0
        var cut = chars.size
        for (i in chars.indices) {
            if (!chars[i].isWhitespace()) {
                nonSpace++
                if (nonSpace == 6) {
                    cut = i + 1
                    break
                }
            }
        }
        if (nonSpace <= 6) return source.trim() to ""
        return chars.take(cut).joinToString("").trimEnd() to chars.drop(cut).joinToString("").trim()
    }

    private fun sectionFor(event: CountdownEvent, now: ZonedDateTime): HomeSection {
        if (event.countMode == CountMode.COUNT_UP) return HomeSection.COUNT_UP
        val timed = TimedEventResolver.resolve(event, now)
        if (timed != null) {
            return if (timed.direction == TimedCountDirection.ELAPSED) HomeSection.PAST
                else HomeSection.UPCOMING
        }
        return sectionFor(EventCountResolver.resolve(event, today))
    }

    private fun sectionFor(value: io.legado.app.countdown.countdown.EventCountValue): HomeSection = when {
        value.countUpState != null -> HomeSection.COUNT_UP
        value.countdownStatus == io.legado.app.countdown.countdown.CountdownStatus.DONE -> HomeSection.PAST
        else -> HomeSection.UPCOMING
    }

    private enum class HomeSection { UPCOMING, COUNT_UP, PAST }

    /** Upcoming events use the active accent; elapsed/count-up events are visually muted. */
    private fun statusColor(event: CountdownEvent, now: ZonedDateTime): Int =
        when (sectionFor(event, now)) {
            HomeSection.UPCOMING -> context.getColor(R.color.home_clay)
            HomeSection.COUNT_UP, HomeSection.PAST -> context.getColor(R.color.home_pencil)
        }

    private fun bindRowActions(view: View, event: CountdownEvent) {
        view.setOnClickListener(onOpenEvent?.let { open ->
            View.OnClickListener { if (interactionEnabled(view)) open(event) }
        })
        view.isFocusable = onOpenEvent != null
        view.setOnLongClickListener(onAddWidget?.let { add ->
            View.OnLongClickListener {
                if (!interactionEnabled(view)) return@OnLongClickListener false
                add(event)
                true
            }
        })
        view.findViewById<View>(R.id.eventActions).apply {
            tag = event.id
            visibility = if (onEventActions == null) View.GONE else View.VISIBLE
            contentDescription = context.getString(R.string.event_actions_description, EventTransport.preview(event.title))
            setOnClickListener {
                if (interactionEnabled(this)) onEventActions?.invoke(event, this)
            }
        }
    }

    private fun bindAddWidgetAction(view: View, event: CountdownEvent) {
        val action = onAddWidget
        if (action == null) {
            view.accessibilityDelegate = null
            return
        }
        view.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.addAction(AccessibilityNodeInfo.AccessibilityAction(
                    AccessibilityNodeInfo.ACTION_LONG_CLICK,
                    context.getString(R.string.widget_add_accessibility_action),
                ))
            }
            override fun performAccessibilityAction(host: View, actionId: Int, arguments: Bundle?): Boolean {
                if (actionId == AccessibilityNodeInfo.ACTION_LONG_CLICK && interactionEnabled(host)) {
                    action(event)
                    return true
                }
                return super.performAccessibilityAction(host, actionId, arguments)
            }
        }
    }

    private fun interactionEnabled(view: View): Boolean {
        var current: View? = view
        while (current != null) {
            if (!current.isEnabled) return false
            current = current.parent as? View
        }
        return true
    }
}
