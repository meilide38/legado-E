package io.legado.app.countdown.ui

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.util.TypedValue
import android.view.TouchDelegate
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import io.legado.app.R
import kotlin.math.roundToInt

/** Headline plus full remainder title, with stacked count blocks on the right. */
class HomeEventRow @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
    private val title: TextView get() = findViewById(R.id.eventTitle)
    private val remain: TextView get() = findViewById(R.id.eventTitleRemain)
    private val calendarSpan: TextView get() = findViewById(R.id.eventCalendarSpan)
    private val countTile: View get() = findViewById(R.id.eventCountTile)
    private val status: HomeCountTextView get() = findViewById(R.id.eventStatus)
    private val arrival: View get() = findViewById(R.id.eventArrival)
    private val actions: View get() = findViewById(R.id.eventActions)
    private var overallScale = 1f
    private var bodyScale = 1f
    private var timedCompact = false

    fun bindTimedCompact(enabled: Boolean) {
        if (timedCompact == enabled) return
        timedCompact = enabled
        status.useCompactTimedTile(enabled)
        requestLayout()
    }

    fun bindFontScale(overall: Float, body: Float) {
        if (overall == overallScale && body == bodyScale) return
        overallScale = overall
        bodyScale = body
        HomeFontScale.apply(title, 29f, overall)
        val remainScale = (overall * body).coerceIn(0.5f, 2f)
        remain.setAutoSizeTextTypeUniformWithConfiguration(
            (4f * remainScale).roundToInt().coerceAtLeast(2),
            (13f * remainScale).roundToInt().coerceAtLeast(3),
            (1f * remainScale).roundToInt().coerceAtLeast(1),
            TypedValue.COMPLEX_UNIT_SP,
        )
        HomeFontScale.apply(calendarSpan, 22f, overall)
        status.bindFontScale(overall)
        val columnWidth = dp((128f * overall.coerceIn(0.8f, 1.35f)).roundToInt())
        calendarSpan.layoutParams = calendarSpan.layoutParams.apply { width = columnWidth }
        countTile.layoutParams = countTile.layoutParams.apply { width = columnWidth }
        requestLayout()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        status.prepareForWidth(status.width)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val topPadding = if (arrival.visibility == View.VISIBLE) dp(20) else 0
        if (status.paddingTop != topPadding) {
            status.setPadding(status.paddingLeft, topPadding, status.paddingRight, status.paddingBottom)
        }
        status.prepareForWidth(status.width)
        if (actions.visibility == View.VISIBLE && actions.width > 0) {
            val target = Rect(actions.left - dp(20), actions.top - dp(8), actions.right, actions.bottom + dp(8))
            touchDelegate = TouchDelegate(target, actions)
        } else {
            touchDelegate = null
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}
