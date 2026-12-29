package io.legado.app.countdown.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ScrollView
import kotlin.math.abs

/**
 * 卡片标题区容器。
 *
 * - 自适应模式（[fitToViewport] = true）：把内容高度锁成卡片视口高度，
 *   让 TextView 的 auto-size 按卡片高度把字缩到刚好放下；
 * - 卡片内滑动模式（[fitToViewport] = false）：内容按自然高度测量，超出部分
 *   在卡片内上下滑动；划到边界后把滑动手势交还外层列表；
 *   未发生滑动时把轻点/长按交还给卡片本身（打开事件、长按加小组件）。
 */
class HomeTitleScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ScrollView(context, attrs) {

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downY = 0f
    private var dragging = false
    private var longPressed = false
    private var fitToViewport = true

    override fun performLongClick(): Boolean {
        val handled = super.performLongClick()
        if (handled) longPressed = true
        return handled
    }

    /** 自适应模式为 true，卡片内滑动模式为 false。 */
    fun setFitToViewport(enabled: Boolean) {
        if (fitToViewport == enabled) return
        fitToViewport = enabled
        requestLayout()
    }

    override fun measureChildWithMargins(
        child: View,
        parentWidthMeasureSpec: Int,
        widthUsed: Int,
        parentHeightMeasureSpec: Int,
        heightUsed: Int,
    ) {
        if (!fitToViewport) {
            super.measureChildWithMargins(child, parentWidthMeasureSpec, widthUsed, parentHeightMeasureSpec, heightUsed)
            return
        }
        val lp = child.layoutParams as ViewGroup.MarginLayoutParams
        val availableHeight = (View.MeasureSpec.getSize(parentHeightMeasureSpec) -
            paddingTop - paddingBottom - lp.topMargin - lp.bottomMargin - heightUsed).coerceAtLeast(0)
        child.measure(
            ViewGroup.getChildMeasureSpec(
                parentWidthMeasureSpec,
                paddingLeft + paddingRight + lp.leftMargin + lp.rightMargin + widthUsed,
                lp.width,
            ),
            View.MeasureSpec.makeMeasureSpec(availableHeight, View.MeasureSpec.EXACTLY),
        )
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = ev.y
                dragging = false
                longPressed = false
                val scrollable = !fitToViewport && (canScrollVertically(1) || canScrollVertically(-1))
                parent?.requestDisallowInterceptTouchEvent(scrollable)
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = downY - ev.y
                if (abs(dy) > touchSlop) dragging = true
                val textCanFollow = !fitToViewport && (
                    (dy > 0 && canScrollVertically(1)) || (dy < 0 && canScrollVertically(-1))
                    )
                parent?.requestDisallowInterceptTouchEvent(textCanFollow)
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                if (!dragging && !longPressed) performClick()
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return super.dispatchTouchEvent(ev)
    }
}
