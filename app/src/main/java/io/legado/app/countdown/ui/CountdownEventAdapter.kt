package io.legado.app.countdown.ui

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.BaseAdapter
import android.widget.ImageView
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
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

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
    private var showSectionHeaders = false
    private var compactRows = false
    private var fontScaleOverall = 1f
    private var fontScaleBody = 1f

    fun setFontScale(overall: Float, body: Float) {
        if (fontScaleOverall == overall && fontScaleBody == body) return
        fontScaleOverall = overall
        fontScaleBody = body
        notifyDataSetChanged()
    }

    fun setCompactRows(compact: Boolean) {
        if (compactRows != compact) {
            compactRows = compact
            notifyDataSetChanged()
        }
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
        showSectionHeaders = items.asSequence()
            .map { sectionFor(it, now) }
            .distinct()
            .take(2)
            .count() > 1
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
            val text = timeText(event, now)
            val detail = row.findViewById<TextView>(R.id.eventTimeDetail)
            if (detail.text.toString() != text) detail.text = text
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
            val title = EventTransport.preview(event.title)
            val meta = row.findViewById<TextView>(R.id.eventMeta).text
            val status = statusView.contentDescription
            row.contentDescription = listOf(title, meta, timeAccessibilityText(event, now), status, spanText)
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

    private fun timeText(event: CountdownEvent, now: ZonedDateTime): String =
        TimedEventResolver.resolve(event, now)?.subday() ?: ""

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
        view.bindCompactRows(compactRows)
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
        val locale = context.resources.configuration.locales[0]
        val dateFormatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)

        view.findViewById<ImageView>(R.id.eventIcon).apply {
            setImageResource(EventIconPresentation.drawableRes(event.icon))
            contentDescription = context.getString(EventIconPresentation.labelRes(event.icon))
        }
        view.findViewById<TextView>(R.id.eventTitle).apply {
            val title = EventTransport.preview(event.title)
            val subtitle = event.subtitle.trim()
            val display = SpannableStringBuilder(
                MarkdownText.renderInline(context, title, context.getColor(R.color.home_ink), 29f * fontScaleOverall))
            if (subtitle.isNotEmpty() && !compactRows) {
                display.append('\n')
                val start = display.length
                display.append(
                    MarkdownText.renderInline(context, subtitle, context.getColor(R.color.home_pencil), 24f * fontScaleOverall))
                display.setSpan(RelativeSizeSpan(0.92f), start, display.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                display.setSpan(ForegroundColorSpan(context.getColor(R.color.home_pencil)), start, display.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                display.setSpan(StyleSpan(Typeface.NORMAL), start, display.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            text = display
            maxLines = when { compactRows -> 1; timed != null -> 2; else -> Int.MAX_VALUE }
            ellipsize = if (compactRows || timed != null) TextUtils.TruncateAt.END else null
            contentDescription = if (subtitle.isEmpty()) title else "$title, $subtitle"
        }
        val eventType = context.getString(EventTypePresentation.labelRes(event.type))
        val dateText = value.displayDate.format(dateFormatter)
        val formattedDate = if (timed != null && event.eventTime != null) {
            val clock = EventTimeText.time(context, timed.target)
            val ambiguous = timed.target.zone.rules
                .getValidOffsets(timed.target.toLocalDateTime()).size > 1
            val zone = if (timed.target.zone != currentTime.zone || ambiguous) {
                " · " + timed.target.format(DateTimeFormatter.ofPattern("z", locale)) +
                    (if (ambiguous) " (${timed.target.offset})" else "")
            } else ""
            dateText + " · " + clock + zone
        } else dateText
        val meta = when {
            value.countUpState != null && timed != null -> context.getString(
                if (value.countUpState == CountUpState.STARTS_IN)
                    R.string.home_start_date else R.string.home_since_date, formattedDate)
            value.countUpState != null -> HomeEventText.startDate(context, value)
            event.repeatRule == RepeatRule.NONE -> context.getString(R.string.event_meta, eventType, formattedDate)
            else -> context.getString(R.string.event_meta_repeating, eventType, formattedDate,
                context.getString(repeatLabelRes(event.repeatRule)))
        }
        view.findViewById<TextView>(R.id.eventMeta).apply {
            visibility = if (compactRows) View.GONE else View.VISIBLE
            text = if (compactRows) "" else meta
            maxLines = Int.MAX_VALUE
            ellipsize = null
        }
        val bodyPreview = event.body.trim()
        view.findViewById<TextView>(R.id.eventBodyPreview).apply {
            if (compactRows || bodyPreview.isEmpty()) {
                visibility = View.GONE
                text = ""
            } else {
                val lines = bodyPreview.replace("\r\n", "\n").split('\n').take(6)
                visibility = View.VISIBLE
                text = MarkdownText.render(context, lines.joinToString("\n"),
                    context.getColor(R.color.home_pencil), 22f * fontScaleOverall * fontScaleBody)
            }
        }
        val calendarDate = timed?.occurrenceDate ?: value.displayDate
        view.findViewById<TextView>(R.id.eventCalendarSpan).apply {
            text = HomeEventText.calendarSpan(context, calendarDate, currentTime.toLocalDate())
            contentDescription = text
        }
        view.findViewById<TextView>(R.id.eventTimeDetail).apply {
            visibility = if (timed == null || compactRows) View.GONE else View.VISIBLE
            text = if (timed == null) "" else timeText(event, currentTime)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_NONE
        }
        val statusView = view.findViewById<TextView>(R.id.eventStatus).apply {
            animate().withEndAction(null).cancel()
            text = if (timed == null) HomeEventText.status(context, value)
                else timeDaysText(event, currentTime)
            contentDescription = if (timed == null) EventCountText.status(context, value)
                else timeDaysText(event, currentTime)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(statusColor(event, currentTime))
            scaleX = 1f
            scaleY = 1f
            alpha = 1f
        }
        ArrivalIllustration.bindHome(context, view.findViewById(R.id.eventArrival),
            ArrivalStage.from(value.countdownStatus))
        val sectionDescription = bindSectionHeader(view, position, event)
        view.contentDescription = listOfNotNull(sectionDescription, EventTransport.preview(event.title), event.subtitle.takeIf(String::isNotBlank), meta,
            if (timed != null) timeAccessibilityText(event, currentTime) else null, statusView.contentDescription,
            view.findViewById<TextView>(R.id.eventCalendarSpan).text)
            .joinToString(", ")
        bindAddWidgetAction(view, event)
        bindRowActions(view, event)
        return view
    }

    private fun bindSectionHeader(view: HomeEventRow, position: Int, event: CountdownEvent): String? {
        val section = sectionFor(event, currentTime)
        val previous = if (position > 0) sectionFor(items[position - 1], currentTime) else null
        if (compactRows || !showSectionHeaders || previous == section) {
            view.bindSectionHeader(null, null)
            return null
        }
        val (labelRes, accessibilityRes) = when (section) {
            HomeSection.UPCOMING -> R.string.home_section_upcoming to R.string.home_section_upcoming_accessibility
            HomeSection.COUNT_UP -> R.string.home_section_count_up to R.string.home_section_count_up_accessibility
            HomeSection.PAST -> R.string.home_section_past to R.string.home_section_past_accessibility
        }
        val label = context.getString(labelRes)
        val accessibility = context.getString(accessibilityRes)
        view.bindSectionHeader(label, accessibility)
        return accessibility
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

    private fun repeatLabelRes(repeatRule: RepeatRule): Int = when (repeatRule) {
        RepeatRule.NONE -> R.string.repeat_never
        RepeatRule.WEEKLY -> R.string.repeat_weekly
        RepeatRule.MONTHLY -> R.string.repeat_monthly
        RepeatRule.YEARLY -> R.string.repeat_yearly
    }
}
