package io.legado.app.countdown.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.TextView
import kotlin.math.abs

/**
 * One-line event title that can be read with a horizontal finger swipe.
 * Taps are forwarded to the containing event row so the existing editor action remains intact.
 */
class SwipeTextView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : androidx.appcompat.widget.AppCompatTextView(context, attrs) {

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var swiping = false

    init {
        isHorizontallyScrollable = true
        maxLines = 1
        isClickable = true
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastX = event.x
                swiping = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val deltaX = lastX - event.x
                if (!swiping && abs(event.x - downX) > touchSlop &&
                    abs(event.x - downX) > abs(event.y - downY)
                ) {
                    swiping = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (swiping) {
                    val contentWidth = layout?.getLineWidth(0)?.toInt() ?: width
                    val maxScroll = (contentWidth - width).coerceAtLeast(0)
                    scrollTo((scrollX + deltaX.toInt()).coerceIn(0, maxScroll), 0)
                    lastX = event.x
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!swiping) performClick()
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                swiping = false
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        (parent as? View)?.performClick()
        return true
    }
}
