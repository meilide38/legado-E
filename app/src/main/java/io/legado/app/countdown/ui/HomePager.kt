package io.legado.app.countdown.ui

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.LinearLayout
import android.widget.Scroller
import kotlin.math.abs
import kotlin.math.max

/**
 * 双页横向滑动容器。
 * @author AI-Generated
 */
class HomePager @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {
    var onPageChanged: ((Int) -> Unit)? = null
    private val mScroller = Scroller(context)
    private val mTouchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val mFlingVelocity = ViewConfiguration.get(context).scaledMinimumFlingVelocity
    private var mVelocity: VelocityTracker? = null
    private var mCurrentPage = 0
    private var mStartX = 0f
    private var mStartY = 0f
    private var mStartScrollX = 0
    private var mIntercepting = false

    init {
        orientation = HORIZONTAL
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            val params = child.layoutParams
            if (params.width != w) {
                params.width = w
                child.layoutParams = params
            }
        }
        mScroller.abortAnimation()
        scrollTo(mCurrentPage * w, 0)
    }

    fun currentPage(): Int = mCurrentPage

    fun setPage(page: Int, animate: Boolean = true) {
        val target = page.coerceIn(0, max(0, childCount - 1))
        mCurrentPage = target
        val dest = target * width
        if (animate) {
            mScroller.startScroll(scrollX, 0, dest - scrollX, 0, SCROLL_DURATION_MS)
        } else {
            mScroller.abortAnimation()
            scrollTo(dest, 0)
        }
        onPageChanged?.invoke(target)
        invalidate()
    }

    override fun computeScroll() {
        if (mScroller.computeScrollOffset()) {
            scrollTo(mScroller.currX, 0)
            postInvalidate()
        }
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mScroller.abortAnimation()
                mStartX = event.x
                mStartY = event.y
                mIntercepting = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(event.x - mStartX)
                val dy = abs(event.y - mStartY)
                if (!mIntercepting && dx > mTouchSlop && dx > dy * DIRECTION_RATIO) {
                    mStartScrollX = scrollX
                    mIntercepting = true
                    beginVelocity(event)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> endVelocity()
        }
        return mIntercepting
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mStartX = event.x
                mStartScrollX = scrollX
                beginVelocity(event)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (mStartX - event.x).toInt()
                mVelocity?.addMovement(event)
                scrollTo(clampScroll(mStartScrollX + dx), 0)
                return true
            }
            MotionEvent.ACTION_UP -> {
                val velocity = finishVelocity(event)
                settlePage(velocity)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                endVelocity()
                setPage(mCurrentPage)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun settlePage(velocity: Float) {
        val threshold = width / PAGE_THRESHOLD_DIVISOR
        val delta = scrollX - mCurrentPage * width
        val next = when {
            delta < -threshold || velocity > mFlingVelocity -> mCurrentPage - 1
            delta > threshold || velocity < -mFlingVelocity -> mCurrentPage + 1
            else -> mCurrentPage
        }
        setPage(next)
    }

    private fun clampScroll(value: Int): Int = value.coerceIn(0, max(0, childCount - 1) * width)

    private fun beginVelocity(event: MotionEvent) {
        endVelocity()
        mVelocity = VelocityTracker.obtain().apply { addMovement(event) }
    }

    private fun finishVelocity(event: MotionEvent): Float {
        val tracker = mVelocity ?: return 0f
        tracker.addMovement(event)
        tracker.computeCurrentVelocity(1000)
        val velocity = tracker.xVelocity
        endVelocity()
        return velocity
    }

    private fun endVelocity() {
        mVelocity?.recycle()
        mVelocity = null
    }

    private companion object {
        const val SCROLL_DURATION_MS = 260
        const val PAGE_THRESHOLD_DIVISOR = 4
        const val DIRECTION_RATIO = 1.2f
    }
}
