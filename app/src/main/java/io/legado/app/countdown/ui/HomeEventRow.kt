package io.legado.app.countdown.ui

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.util.TypedValue
import android.view.TouchDelegate
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import io.legado.app.R
import kotlin.math.roundToInt

/**
 * Fixed-size countdown card. Left text either shrinks to fit (自适应) or keeps
 * the chosen sp size and scrolls inside the card (卡片内滑动); right count blocks stay fixed.
 */
class HomeEventRow @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {
    private val title: TextView get() = findViewById(R.id.eventTitle)
    private val titleScroll: HomeTitleScrollView get() = findViewById(R.id.eventTitleScroll)
    private val calendarSpan: TextView get() = findViewById(R.id.eventCalendarSpan)
    private val countTile: View get() = findViewById(R.id.eventCountTile)
    private val status: HomeCountTextView get() = findViewById(R.id.eventStatus)
    private val arrival: View get() = findViewById(R.id.eventArrival)
    private val actions: View get() = findViewById(R.id.eventActions)
    private var cardTextSizeSp = -1
    private var scrollMode = false
    private var timedCompact = false

    fun bindTimedCompact(enabled: Boolean) {
        if (timedCompact == enabled) return
        timedCompact = enabled
        status.useCompactTimedTile(enabled)
        requestLayout()
    }

    fun bindCardText(textSizeSp: Int, scrollMode: Boolean) {
        if (cardTextSizeSp == textSizeSp && this.scrollMode == scrollMode) return
        cardTextSizeSp = textSizeSp
        this.scrollMode = scrollMode
        titleScroll.setFitToViewport(!scrollMode)
        if (scrollMode) {
            // 固定字号，不自动缩小；内容超出时在卡片内上下滑动。
            title.setAutoSizeTextTypeWithDefaults(TextView.AUTO_SIZE_TEXT_TYPE_NONE)
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp.toFloat())
            titleScroll.scrollTo(0, 0)
        } else {
            // 自适应：从 4sp 起自动缩小到刚好放满卡片高度。
            title.setAutoSizeTextTypeUniformWithConfiguration(
                4, textSizeSp, 1, TypedValue.COMPLEX_UNIT_SP,
            )
        }
        status.bindFontScale(1f)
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
