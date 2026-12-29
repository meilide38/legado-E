package io.legado.app.countdown.ui

import android.app.AlertDialog
import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import io.legado.app.R
import io.legado.app.countdown.data.CountdownDataProblem
import io.legado.app.countdown.model.CountdownEvent
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * 绑定一个页面空间的 6/30 主轴年度时间线。
 * 数据来自共享的 CountdownRepository，与 WebDAV 同步、合并、备份机制完全一致。
 *
 * @author AI-Generated
 */
class HomePageController(
    context: Context,
    root: View,
    val space: String,
    private val onOpenEvent: (CountdownEvent) -> Unit,
    private val onAddWidget: (CountdownEvent) -> Unit,
    private val onEventActions: (CountdownEvent, View) -> Unit,
    private val onAdd: (String) -> Unit,
    private val onQueryChanged: (String) -> Unit,
) {
    private val mAxis: HomeAxisView = root.findViewById(R.id.countdownAxis)
    private val mSearchInput: EditText = root.findViewById(R.id.homeSearchInput)
    private val mEmptyState: View = root.findViewById(R.id.emptyState)
    private val mEmptyStateIcon: View = root.findViewById(R.id.emptyStateIcon)
    private val mEmptyTitle: TextView = root.findViewById(R.id.emptyTitle)
    private val mEmptyDescription: TextView = root.findViewById(R.id.emptyDescription)
    private val mAddButton: Button = root.findViewById(R.id.addCountdownButton)
    private val mIsTodo = space == CountdownEvent.SPACE_TODO
    private val mYearEvents = HashMap<Int, List<CountdownEvent>>()
    private var mTimed = false
    private var mOverallScale = 1f
    private var mBodyScale = 1f
    private var mToday: LocalDate = LocalDate.now()
    private var mNow: ZonedDateTime = ZonedDateTime.now()
    private var mVisibleEvents: List<CountdownEvent> = emptyList()

    init {
        mAddButton.setOnClickListener { onAdd(space) }
        mAxis.onOpenYear = ::showYearDialog
        mSearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: Editable?) {
                onQueryChanged(text?.toString().orEmpty())
            }
        })
        mSearchInput.hint = context.getString(
            if (mIsTodo) R.string.todo_search_hint else R.string.home_search_hint,
        )
        mAddButton.setText(if (mIsTodo) R.string.todo_add_event else R.string.action_add_countdown)
    }

    fun hasTimedEvents(): Boolean = mTimed

    fun setCompactRows(compact: Boolean) = Unit

    fun setFontScale(overall: Float, body: Float) {
        mOverallScale = overall
        mBodyScale = body
        mAxis.setFontScale(overall, body)
        val chrome = overall.coerceAtMost(1.5f)
        HomeFontScale.apply(mSearchInput, 16f, chrome)
        HomeFontScale.apply(mAddButton, 16f, chrome)
        HomeFontScale.apply(mEmptyTitle, 31f, chrome)
        HomeFontScale.apply(mEmptyDescription, 24f, chrome)
    }

    fun setEnabled(enabled: Boolean) {
        mAxis.isEnabled = enabled
        mSearchInput.isEnabled = enabled
        mAddButton.isEnabled = enabled
        mAddButton.alpha = if (enabled) 1f else 0.45f
    }

    fun tick(now: ZonedDateTime) {
        mNow = now
    }

    fun submit(
        allEvents: List<CountdownEvent>,
        today: LocalDate,
        now: ZonedDateTime,
        query: String,
    ) {
        mToday = today
        mNow = now
        mEmptyState.visibility = View.GONE
        val inSpace = allEvents.filter { it.space == space }
        val needle = query.trim()
        val visible = inSpace.filter { event ->
            needle.isEmpty() ||
                event.title.contains(needle, ignoreCase = true) ||
                event.subtitle.contains(needle, ignoreCase = true) ||
                event.body.contains(needle, ignoreCase = true)
        }
        mVisibleEvents = visible
        mTimed = visible.any { it.eventTime != null }
        mYearEvents.clear()
        visible.groupBy { it.date.year }.forEach { (year, list) -> mYearEvents[year] = list }
        mAxis.submit(visible, today, now)
    }

    fun showEmptyLabels() {
        mEmptyStateIcon.visibility = View.VISIBLE
        mEmptyTitle.setText(if (mIsTodo) R.string.todo_empty else R.string.empty_title)
        mEmptyDescription.setText(
            if (mIsTodo) R.string.todo_empty_description else R.string.empty_description,
        )
    }

    fun showError(problem: CountdownDataProblem) {
        mYearEvents.clear()
        mVisibleEvents = emptyList()
        mAxis.submit(emptyList(), LocalDate.now(), ZonedDateTime.now())
        mEmptyState.visibility = View.VISIBLE
        mEmptyStateIcon.visibility = View.GONE
        if (problem == CountdownDataProblem.UNSUPPORTED_SCHEMA) {
            mEmptyTitle.setText(R.string.data_newer_version_title)
            mEmptyDescription.setText(R.string.data_newer_version_description)
        } else {
            mEmptyTitle.setText(R.string.data_error_title)
            mEmptyDescription.setText(R.string.data_error_description)
        }
    }

    /** 年度详情卡片：显示这一年的事件总数、主事件数、其他事件数及全部内容。 */
    private fun showYearDialog(year: Int) {
        val context = mAxis.context
        val events = mYearEvents[year].orEmpty().sortedBy { it.date }
        val main = events.filter { it.date.monthValue == 6 && it.date.dayOfMonth == 30 }
        val others = events.filterNot { it.date.monthValue == 6 && it.date.dayOfMonth == 30 }
        val summary = buildString {
            append(context.getString(R.string.axis_year_summary, events.size, main.size, others.size))
            if (others.size > 8) append(context.getString(R.string.axis_year_more_cards))
        }
        val accent = ContextCompat.getColor(context, R.color.home_clay)
        val ink = ContextCompat.getColor(context, R.color.home_ink)
        val pencil = ContextCompat.getColor(context, R.color.home_pencil)
        val cardBg = androidx.core.graphics.ColorUtils.blendARGB(
            ContextCompat.getColor(context, R.color.home_paper_background), ink, 0.06f,
        )
        val pad = dp(context, 16f)

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad / 2)
        }
        container.addView(TextView(context).apply {
            text = "$year 年"
            textSize = 22f * mOverallScale
            setTextColor(accent)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        container.addView(TextView(context).apply {
            text = summary
            textSize = 12f * mOverallScale
            setTextColor(pencil)
            setPadding(0, dp(context, 4f), 0, dp(context, 12f))
        })

        if (events.isEmpty()) {
            container.addView(TextView(context).apply {
                text = context.getString(R.string.axis_no_events)
                textSize = 14f * mOverallScale
                setTextColor(pencil)
                setPadding(0, dp(context, 16f), 0, dp(context, 16f))
            })
        }

        events.forEach { event ->
            val isMain = event.date.monthValue == 6 && event.date.dayOfMonth == 30
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundDrawable(HomeAxisDrawable(cardBg, accent, isMain))
                setPadding(dp(context, 12f), dp(context, 10f), dp(context, 12f), dp(context, 10f))
            }
            val dateLine = buildString {
                append(event.date.toString())
                if (isMain) append(" · ").append(context.getString(R.string.axis_main_tag))
            }
            item.addView(TextView(context).apply {
                text = dateLine
                textSize = 10f * mOverallScale
                setTextColor(accent)
            })
            item.addView(TextView(context).apply {
                text = MarkdownText.renderInline(context, event.title, ink, 16f * mOverallScale)
                textSize = 16f * mOverallScale
                setTextColor(ink)
                setPadding(0, dp(context, 3f), 0, 0)
            })
            val body = event.body.trim()
            if (body.isNotEmpty()) {
                item.addView(TextView(context).apply {
                    text = MarkdownText.render(context, body, pencil, 12f * mOverallScale * mBodyScale)
                    textSize = 12f * mOverallScale * mBodyScale
                    setTextColor(pencil)
                    setPadding(0, dp(context, 5f), 0, 0)
                })
            }
            val actions = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, dp(context, 6f), 0, 0)
            }
            actions.addView(TextView(context).apply {
                text = context.getString(R.string.axis_event_edit)
                textSize = 12f * mOverallScale
                setTextColor(accent)
                setPadding(dp(context, 10f), dp(context, 4f), dp(context, 10f), dp(context, 4f))
                setOnClickListener { onOpenEvent(event) }
            })
            actions.addView(TextView(context).apply {
                text = context.getString(R.string.axis_event_more)
                textSize = 12f * mOverallScale
                setTextColor(accent)
                setPadding(dp(context, 10f), dp(context, 4f), dp(context, 10f), dp(context, 4f))
                setOnClickListener { onEventActions(event, this) }
            })
            item.addView(actions)
            item.setOnClickListener { onOpenEvent(event) }
            container.addView(item, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            container.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 8f))
            })
        }

        val scroll = ScrollView(context).apply { addView(container) }
        val yearDialog = AlertDialog.Builder(context)
            .setTitle(R.string.axis_year_detail_title)
            .setView(scroll)
            .setPositiveButton(R.string.action_cancel, null)
            .create()
        val addButton = Button(context).apply {
            text = context.getString(R.string.axis_add_in_year)
            textSize = 13f * mOverallScale
            setOnClickListener {
                yearDialog.dismiss()
                onAdd(space)
            }
        }
        container.addView(addButton, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)

        dialog = yearDialog
        DialogPresentation.polish(yearDialog)
        yearDialog.show()
    }

    private var dialog: AlertDialog? = null

    fun dismissDialog() {
        dialog?.dismiss()
        dialog = null
    }

    private fun dp(context: Context, value: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, context.resources.displayMetrics).toInt()

    /** 圆角年度条目背景，主事件左侧带橙色竖条。 */
    private class HomeAxisDrawable(
        private val fill: Int,
        private val accent: Int,
        private val main: Boolean,
    ) : android.graphics.drawable.Drawable() {
        private val rect = android.graphics.RectF()
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = fill }
        private val barPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = accent }

        override fun draw(canvas: android.graphics.Canvas) {
            val b = bounds
            rect.set(b.left.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat())
            val r = Math.min(b.height() / 6f, 18f)
            canvas.drawRoundRect(rect, r, r, paint)
            if (main) {
                barPaint.strokeWidth = (b.width() * 0.012f).coerceAtLeast(3f)
                canvas.drawLine(b.left.toFloat() + barPaint.strokeWidth / 2f, b.top + r / 2f,
                    b.left.toFloat() + barPaint.strokeWidth / 2f, b.bottom - r / 2f, barPaint)
            }
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
            barPaint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {
            paint.colorFilter = colorFilter
            barPaint.colorFilter = colorFilter
        }

        override fun getOpacity(): Int = android.graphics.PixelFormat.OPAQUE
    }
}
