package io.legado.app.countdown.ui

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import io.legado.app.R
import io.legado.app.countdown.countdown.CountdownTime
import io.legado.app.countdown.countdown.MonthEventIndex
import io.legado.app.countdown.data.CountdownIo
import io.legado.app.countdown.data.CountdownLoadResult
import io.legado.app.countdown.data.CountdownRepository
import io.legado.app.countdown.data.EventTransport
import io.legado.app.countdown.model.CountdownEvent
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.FormatStyle
import java.time.format.TextStyle

class CalendarActivity : BaseActivity() {
    private lateinit var repository: CountdownRepository
    private lateinit var monthLabel: TextView
    private lateinit var weekdayRow: LinearLayout
    private lateinit var grid: LinearLayout
    private var month: YearMonth = YearMonth.now()
    private var events: List<CountdownEvent> = emptyList()
    private var buckets: Map<LocalDate, List<CountdownEvent>> = emptyMap()
    private var loadGeneration = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_calendar)
        InsetUtils.applySystemBarPadding(findViewById(R.id.calendarRoot))
        repository = CountdownRepository(this)
        monthLabel = findViewById(R.id.calendarMonthLabel)
        weekdayRow = findViewById(R.id.calendarWeekdayRow)
        grid = findViewById(R.id.calendarGrid)

        findViewById<View>(R.id.calendarBackButton).setOnClickListener { finish() }
        findViewById<View>(R.id.calendarTodayButton).setOnClickListener {
            month = YearMonth.now()
            render()
        }
        findViewById<View>(R.id.calendarPrevMonth).setOnClickListener {
            month = month.minusMonths(1)
            render()
        }
        findViewById<View>(R.id.calendarNextMonth).setOnClickListener {
            month = month.plusMonths(1)
            render()
        }
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onPause() {
        loadGeneration += 1
        super.onPause()
    }

    private fun load() {
        val generation = ++loadGeneration
        CountdownIo.submit(
            task = { repository.loadResult() },
            onComplete = { result ->
                if (generation != loadGeneration || isFinishing || isDestroyed) return@submit
                events = (result as? CountdownLoadResult.Success)?.events.orEmpty()
                render()
            },
        )
    }

    private fun render() {
        val today = CountdownTime.snapshot().today
        monthLabel.text = getString(R.string.calendar_month_format, month.year, month.monthValue)
        buckets = MonthEventIndex.index(events, month)
        renderWeekdays()
        grid.removeAllViews()
        val leading = month.atDay(1).dayOfWeek.value - 1
        val length = month.lengthOfMonth()
        val rows = (leading + length + 6) / 7
        var dayOfMonth = 1
        for (rowIndex in 0 until rows) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
            }
            for (column in 0 until 7) {
                val slot = rowIndex * 7 + column
                if (slot < leading || dayOfMonth > length) {
                    row.addView(spacer())
                } else {
                    row.addView(dayCell(month.atDay(dayOfMonth), today))
                    dayOfMonth += 1
                }
            }
            grid.addView(row)
        }
    }

    private fun renderWeekdays() {
        weekdayRow.removeAllViews()
        val locale = resources.configuration.locales[0] ?: java.util.Locale.getDefault()
        for (index in 0 until 7) {
            val label = DayOfWeek.of(index + 1).getDisplayName(TextStyle.SHORT, locale)
            val view = TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextColor(getColor(R.color.secondary_text))
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            weekdayRow.addView(view)
        }
    }

    private fun spacer(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
    }

    private fun dayCell(date: LocalDate, today: LocalDate): View {
        val count = buckets[date].orEmpty().size
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(52), 1f)
            background = getDrawable(R.drawable.calendar_day)
            isClickable = true
            isFocusable = true
            contentDescription = describe(date, count)
        }
        val number = TextView(this).apply {
            text = date.dayOfMonth.toString()
            gravity = Gravity.CENTER
            textSize = 15f
            setTextColor(getColor(if (date == today) R.color.accent_text else R.color.foreground))
            if (date == today) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply { topMargin = dp(4) }
            background = getDrawable(R.drawable.calendar_dot)
            visibility = if (count > 0) View.VISIBLE else View.INVISIBLE
        }
        cell.addView(number)
        cell.addView(dot)
        cell.setOnClickListener { showDay(date) }
        return cell
    }

    private fun describe(date: LocalDate, count: Int): String {
        val formatted = date.format(FormatStyle.MEDIUM.localized(resources.configuration.locales[0]))
        return if (count == 0) {
            getString(R.string.calendar_no_events) + " · " + formatted
        } else {
            formatted + " · " + count
        }
    }

    private fun showDay(date: LocalDate) {
        val dayEvents = buckets[date].orEmpty()
        if (dayEvents.isEmpty()) {
            Toast.makeText(this, R.string.calendar_no_events, Toast.LENGTH_SHORT).show()
            return
        }
        val titles = dayEvents.map { it.title }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(date.format(FormatStyle.MEDIUM.localized(resources.configuration.locales[0])))
            .setItems(titles) { dialog, which ->
                dialog.dismiss()
                startActivity(
                    Intent(this, EditorActivity::class.java)
                        .putExtra(EditorActivity.EXTRA_EVENT_ID, EventTransport.wireId(dayEvents[which].id)),
                )
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun FormatStyle.localized(locale: java.util.Locale?) =
        java.time.format.DateTimeFormatter.ofLocalizedDate(this)
            .withLocale(locale ?: java.util.Locale.getDefault())

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
