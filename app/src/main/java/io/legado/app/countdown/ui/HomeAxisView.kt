package io.legado.app.countdown.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import io.legado.app.R
import io.legado.app.countdown.model.CountdownEvent
import java.time.LocalDate
import java.time.ZonedDateTime
import java.text.NumberFormat
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 以每年 6 月 30 日为主事件刻度的年度时间轴。
 * 左侧是主事件卡（天数数值块位于标题下方），右侧最多展示 8 张当年事件卡；
 * 最右侧是可拖动的时间轴，滑动带阻尼、惯性与跨格振动反馈。
 *
 * @author AI-Generated
 */
internal class HomeAxisView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    var onOpenYear: ((Int) -> Unit)? = null
    var onAddInYear: ((Int) -> Unit)? = null

    private data class YearBucket(
        val main: CountdownEvent? = null,
        val others: List<CountdownEvent> = emptyList(),
    )

    private val minYear = 2004
    private val maxYear = 2035
    private val buckets = HashMap<Int, YearBucket>()
    private var today: LocalDate = LocalDate.now()
    private var overallScale = 1f
    private var bodyScale = 1f
    private var initialized = false

    private var anchorYear = 2026
    private var targetY = 0f
    private var virtualY = 0f
    private var velocity = 0f
    private var pulseYear = -1
    private var lastTickYear = -1
    private var animator: ValueAnimator? = null

    private var downX = 0f
    private var downY = 0f
    private var dragStartY = 0f
    private var dragStartTarget = 0f
    private var lastMoveY = 0f
    private var lastMoveT = 0L
    private var dragging = false
    private var moved = false
    private var railDrag = false

    private val bgColor = color(R.color.home_paper_background)
    private val inkColor = color(R.color.home_ink)
    private val pencilColor = color(R.color.home_pencil)
    private val accentColor = color(R.color.home_clay)
    private val cardBg = blend(bgColor, inkColor, 0.055f)
    private val activeCardBg = blend(bgColor, accentColor, 0.10f)
    private val miniBg = blend(bgColor, inkColor, 0.028f)
    private val numBg = blend(bgColor, accentColor, 0.16f)
    private val borderColor = blend(bgColor, inkColor, 0.16f)
    private val activeBorderColor = blend(bgColor, accentColor, 0.52f)
    private val railBg = blend(bgColor, inkColor, 0.025f)

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val accentPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val numPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val capsulePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        setWillNotDraw(false)
        isClickable = true
        isFocusable = true
    }

    fun setFontScale(overall: Float, body: Float) {
        overallScale = overall.coerceIn(0.65f, 2f)
        bodyScale = body.coerceIn(0.6f, 1.6f)
        invalidate()
    }

    fun submit(events: List<CountdownEvent>, today: LocalDate, now: ZonedDateTime) {
        this.today = today
        buckets.clear()
        events.groupBy { it.date.year }.forEach { (year, list) ->
            val sorted = list.sortedWith(compareBy<CountdownEvent> { it.date }.thenBy { it.title })
            val main = sorted.firstOrNull { it.date.monthValue == 6 && it.date.dayOfMonth == 30 }
            val others = sorted.filter { it !== main }
            buckets[year] = YearBucket(main, others)
        }
        if (!initialized) {
            initialized = true
            anchorYear = today.year.coerceIn(minYear, maxYear)
            virtualY = yForYear(anchorYear)
            targetY = virtualY
            lastTickYear = anchorYear
        }
        invalidate()
    }

    fun jumpToToday() {
        animateToYear(today.year.coerceIn(minYear, maxYear))
    }

    fun currentYear(): Int = anchorYear

    private fun dp(value: Float): Float =
        value * resources.displayMetrics.density

    private fun sp(value: Float): Float =
        value * overallScale * resources.displayMetrics.scaledDensity

    private fun bodySp(value: Float): Float =
        value * overallScale * bodyScale * resources.displayMetrics.scaledDensity

    private fun rowHeight(): Float = dp(258f) * overallScale.coerceIn(0.85f, 1.4f)

    private fun railWidth(): Float = dp(68f)

    private fun cursorOffset(): Float = height * 0.14f

    private fun minScrollY(): Float = yForYear(minYear)

    private fun maxScrollY(): Float = yForYear(maxYear)

    private fun yForYear(year: Int): Float = (year - minYear) * rowHeight() - cursorOffset()

    private fun yearAt(scrollY: Float): Int =
        (((scrollY + cursorOffset()) / rowHeight()).roundToInt() + minYear)
            .coerceIn(minYear, maxYear)

    private fun rowTop(year: Int): Float = (year - minYear) * rowHeight() - virtualY

    private fun color(res: Int): Int = androidx.core.content.ContextCompat.getColor(context, res)

    private fun blend(background: Int, foreground: Int, ratio: Float): Int =
        androidx.core.graphics.ColorUtils.blendARGB(background, foreground, ratio)

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (initialized && oldh == 0) {
            virtualY = yForYear(anchorYear)
            targetY = virtualY
        } else if (initialized) {
            val diff = (h - oldh) * 0.14f
            virtualY += diff
            targetY += diff
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(bgColor)
        drawRows(canvas)
        drawRail(canvas)
    }

    private fun drawRows(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val rowH = rowHeight()
        val railX = w - railWidth()
        val cardLeft = dp(28f)
        val cardRight = railX - dp(8f)
        val cardW = cardRight - cardLeft
        if (cardW <= dp(80f)) return
        val splitX = cardLeft + cardW * 0.44f
        val axisX = dp(14f)

        for (year in minYear..maxYear) {
            val rowTop = rowTop(year)
            if (rowTop + rowH < -dp(20f) || rowTop > h + dp(20f)) continue
            val bucket = buckets[year] ?: YearBucket()
            val isAnchor = year == anchorYear
            val dotY = rowTop + dp(30f)

            strokePaint.color = blend(bgColor, inkColor, if (isAnchor) 0.30f else 0.14f)
            strokePaint.strokeWidth = dp(2f)
            canvas.drawLine(axisX, rowTop - dp(2f), axisX, rowTop + rowH + dp(2f), strokePaint)
            fillPaint.color = if (isAnchor) accentColor else blend(bgColor, inkColor, 0.24f)
            canvas.drawCircle(axisX, dotY, dp(if (isAnchor) 6f else 4.5f), fillPaint)
            if (isAnchor) {
                strokePaint.color = blend(bgColor, accentColor, 0.35f)
                strokePaint.strokeWidth = dp(3f)
                canvas.drawCircle(axisX, dotY, dp(9.5f), strokePaint)
            }

            val cardTop = rowTop + dp(8f)
            val cardBottom = rowTop + rowH - dp(8f)
            val radius = dp(15f)
            fillPaint.style = Paint.Style.FILL
            fillPaint.color = if (isAnchor) activeCardBg else cardBg
            canvas.drawRoundRect(RectF(cardLeft, cardTop, cardRight, cardBottom), radius, radius, fillPaint)
            strokePaint.style = Paint.Style.STROKE
            strokePaint.color = if (isAnchor) activeBorderColor else borderColor
            strokePaint.strokeWidth = dp(1f)
            canvas.drawRoundRect(RectF(cardLeft, cardTop, cardRight, cardBottom), radius, radius, strokePaint)

            drawMainHalf(canvas, year, bucket.main, isAnchor, cardLeft, splitX, cardTop, cardBottom)
            drawCardsHalf(canvas, year, bucket.others, splitX, cardRight, cardTop, cardBottom)
        }
    }

    private fun drawMainHalf(
        canvas: Canvas,
        year: Int,
        main: CountdownEvent?,
        isAnchor: Boolean,
        left: Float,
        right: Float,
        top: Float,
        bottom: Float,
    ) {
        val pad = dp(14f)
        var y = top + pad
        val titleSize = sp(20f).coerceAtMost((right - left - pad * 2) / 5f)
        titlePaint.color = inkColor
        titlePaint.textSize = titleSize
        titlePaint.isFakeBoldText = true
        val title = main?.title?.takeIf { it.isNotBlank() } ?: "$year · 6/30"
        val maxLines = if (overallScale > 1.35f) 2 else 1
        val layout = StaticLayout.Builder.obtain(title, 0, title.length, titlePaint,
            (right - left - pad * 2).roundToInt())
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0f, 1.18f)
            .setIncludePad(false)
            .setMaxLines(maxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
        canvas.save()
        canvas.translate(left + pad, y)
        layout.draw(canvas)
        canvas.restore()
        y += layout.height + dp(5f)

        textPaint.isFakeBoldText = false
        textPaint.color = pencilColor
        textPaint.textSize = bodySp(11.5f)
        val dateText = main?.date?.let { "${it.year}年${it.monthValue}月${it.dayOfMonth}日" }
            ?: "${year}年6月30日"
        canvas.drawText(ellipsize(dateText, textPaint, right - left - pad * 2), left + pad, y + textPaint.textSize, textPaint)
        y += textPaint.textSize + dp(6f)

        accentPaint.isFakeBoldText = false
        accentPaint.color = accentColor
        accentPaint.textSize = bodySp(10f)
        val tag = if (main != null) {
            context.getString(R.string.axis_main_tag)
        } else {
            context.getString(R.string.axis_main_missing)
        }
        canvas.drawText(ellipsize(tag, accentPaint, right - left - pad * 2), left + pad, y + accentPaint.textSize, accentPaint)

        // 天数数值块：位于标题与日期下方
        val days = main?.let { ChronoUnit.DAYS.between(it.date, today) } ?: 0L
        val boxTop = bottom - pad - dp(62f)
        val boxRight = min(right - pad, left + pad + dp(148f))
        fillPaint.color = numBg
        canvas.drawRoundRect(RectF(left + pad, boxTop, boxRight, bottom - pad), dp(10f), dp(10f), fillPaint)
        strokePaint.color = blend(bgColor, accentColor, 0.34f)
        strokePaint.strokeWidth = dp(1f)
        canvas.drawRoundRect(RectF(left + pad, boxTop, boxRight, bottom - pad), dp(10f), dp(10f), strokePaint)

        numPaint.isFakeBoldText = true
        numPaint.color = inkColor
        numPaint.textSize = sp(22f).coerceAtMost(dp(34f))
        val numberFormat = NumberFormat.getNumberInstance(Locale.getDefault())
        val primary = if (main == null) "—" else numberFormat.format(abs(days))
        val unit = if (main == null) context.getString(R.string.axis_no_main)
        else when {
            days == 0L -> context.getString(R.string.axis_days_today)
            days > 0L -> context.getString(R.string.axis_days_ago)
            else -> context.getString(R.string.axis_days_until)
        }
        val baseY = boxTop + dp(26f)
        canvas.drawText(primary, left + pad + dp(9f), baseY, numPaint)
        val primaryWidth = numPaint.measureText(primary)
        accentPaint.isFakeBoldText = false
        accentPaint.color = accentColor
        accentPaint.textSize = bodySp(10.5f)
        canvas.drawText(unit, left + pad + dp(9f) + primaryWidth + dp(5f), baseY, accentPaint)

        textPaint.color = pencilColor
        textPaint.textSize = bodySp(9.5f)
        val sub = if (main == null) "" else ymString(abs(days))
        if (sub.isNotEmpty()) {
            canvas.drawText(sub, left + pad + dp(9f), bottom - pad - dp(10f), textPaint)
        }
    }

    private fun drawCardsHalf(
        canvas: Canvas,
        year: Int,
        others: List<CountdownEvent>,
        left: Float,
        right: Float,
        top: Float,
        bottom: Float,
    ) {
        val pad = dp(12f)
        val innerLeft = left + pad * 0.6f
        val innerRight = right - pad
        val headY = top + dp(18f)
        accentPaint.isFakeBoldText = true
        accentPaint.color = accentColor
        accentPaint.textSize = bodySp(10.5f)
        val summary = "$year 年 · ${others.size} 个事件"
        canvas.drawText(ellipsize(summary, accentPaint, innerRight - innerLeft - dp(64f)),
            innerLeft, headY, accentPaint)
        textPaint.isFakeBoldText = false
        textPaint.color = pencilColor
        textPaint.textSize = bodySp(9.5f)
        val detailHint = context.getString(R.string.axis_open_detail)
        canvas.drawText(detailHint, innerRight - textPaint.measureText(detailHint), headY, textPaint)

        val gridTop = top + dp(28f)
        val gridBottom = bottom - dp(10f)
        val gap = dp(6f)
        val shown = others.take(8)
        val cols = if (width < dp(560f)) 1 else 2
        val rows = 4
        val cellW = (innerRight - innerLeft - gap * (cols - 1)) / cols
        val cellH = (gridBottom - gridTop - gap * (rows - 1)) / rows
        if (cellW <= 0 || cellH <= 0) return

        for (index in 0 until cols * rows) {
            val col = index % cols
            val row = index / cols
            val x = innerLeft + col * (cellW + gap)
            val y = gridTop + row * (cellH + gap)
            val event = shown.getOrNull(index)
            if (event == null) {
                if (index != shown.size) continue
                strokePaint.style = Paint.Style.STROKE
                strokePaint.color = blend(bgColor, inkColor, 0.12f)
                strokePaint.strokeWidth = dp(1f)
                canvas.drawRoundRect(RectF(x, y, x + cellW, y + cellH), dp(8f), dp(8f), strokePaint)
                textPaint.color = pencilColor
                textPaint.textSize = bodySp(10f)
                val hint = context.getString(R.string.axis_add_year)
                canvas.drawText(ellipsize(hint, textPaint, cellW - dp(10f)),
                    x + dp(5f), y + cellH / 2f + textPaint.textSize * 0.35f, textPaint)
                continue
            }
            fillPaint.color = miniBg
            canvas.drawRoundRect(RectF(x, y, x + cellW, y + cellH), dp(8f), dp(8f), fillPaint)
            strokePaint.color = borderColor
            canvas.drawRoundRect(RectF(x, y, x + cellW, y + cellH), dp(8f), dp(8f), strokePaint)

            accentPaint.isFakeBoldText = false
            accentPaint.color = accentColor
            accentPaint.textSize = bodySp(8.5f)
            val dateLabel = "${event.date.monthValue.toString().padStart(2, '0')}-${event.date.dayOfMonth.toString().padStart(2, '0')}"
            canvas.drawText(dateLabel, x + dp(6f), y + dp(11f), accentPaint)

            textPaint.isFakeBoldText = true
            textPaint.color = inkColor
            textPaint.textSize = bodySp(10.5f)
            canvas.drawText(ellipsize(event.title, textPaint, cellW - dp(12f)),
                x + dp(6f), y + cellH - dp(6f), textPaint)
        }
    }

    private fun drawRail(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val railX = w - railWidth()
        fillPaint.color = railBg
        canvas.drawRect(railX, 0f, w, h, fillPaint)
        strokePaint.color = borderColor
        strokePaint.strokeWidth = dp(1f)
        canvas.drawLine(railX, 0f, railX, h, strokePaint)

        val headH = dp(26f)
        val axisX = w - dp(12f)
        val cursorY = cursorOffset()
        strokePaint.color = borderColor
        strokePaint.strokeWidth = dp(2f)
        canvas.drawLine(axisX, headH, axisX, h - headH, strokePaint)
        strokePaint.color = accentColor
        strokePaint.strokeWidth = dp(2f)
        canvas.drawLine(axisX, headH, axisX, cursorY, strokePaint)

        textPaint.isFakeBoldText = false
        textPaint.color = accentColor
        textPaint.textSize = bodySp(9.5f)
        val nowText = context.getString(R.string.axis_now)
        canvas.drawText(nowText, railX + (railWidth() - textPaint.measureText(nowText)) / 2f,
            headH - dp(8f), textPaint)
        textPaint.color = pencilColor
        val laterText = context.getString(R.string.axis_later)
        canvas.drawText(laterText, railX + (railWidth() - textPaint.measureText(laterText)) / 2f,
            h - dp(8f), textPaint)

        for (year in minYear..maxYear) {
            val sy = rowTop(year) + dp(30f)
            if (sy < headH || sy > h - headH) continue
            val passed = year <= anchorYear
            val pulsed = year == pulseYear
            strokePaint.color = when {
                pulsed -> accentColor
                passed -> blend(bgColor, accentColor, 0.65f)
                else -> blend(bgColor, inkColor, 0.24f)
            }
            strokePaint.strokeWidth = dp(if (pulsed) 2f else 1.4f)
            canvas.drawLine(axisX - dp(6f), sy, axisX, sy, strokePaint)
            textPaint.isFakeBoldText = pulsed
            textPaint.color = when {
                pulsed -> accentColor
                passed -> pencilColor
                else -> blend(bgColor, inkColor, 0.34f)
            }
            textPaint.textSize = bodySp(if (pulsed) 10.5f else 9.5f)
            canvas.drawText(year.toString(), railX + dp(4f), sy + textPaint.textSize * 0.35f, textPaint)
        }

        // 游标胶囊固定在上方，代表「现在」；往下拖动把后面的年份拉上来
        val capsuleLeft = railX + dp(3f)
        val capsuleRight = axisX - dp(2f)
        capsulePaint.color = accentColor
        canvas.drawRoundRect(RectF(capsuleLeft, cursorY - dp(13f), capsuleRight, cursorY + dp(13f)),
            dp(7f), dp(7f), capsulePaint)
        textPaint.isFakeBoldText = true
        textPaint.color = Color.WHITE
        textPaint.textSize = bodySp(10f)
        val label = anchorYear.toString()
        canvas.drawText(label, capsuleLeft + (capsuleRight - capsuleLeft - textPaint.measureText(label)) / 2f,
            cursorY + textPaint.textSize * 0.36f, textPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isEnabled) return false
                animator?.cancel()
                downX = event.x
                downY = event.y
                dragStartY = event.y
                dragStartTarget = targetY
                lastMoveY = event.y
                lastMoveT = SystemClock.uptimeMillis()
                velocity = 0f
                dragging = true
                moved = false
                railDrag = event.x >= width - railWidth()
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return true
                val dy = event.y - dragStartY
                if (abs(dy) > dp(6f) || abs(event.x - downX) > dp(6f)) moved = true
                var desired = dragStartTarget - dy
                val lo = minScrollY()
                val hi = maxScrollY()
                if (desired < lo) desired = lo + (desired - lo) * 0.35f
                if (desired > hi) desired = hi + (desired - hi) * 0.35f
                targetY = desired
                val now = SystemClock.uptimeMillis()
                val dt = max(8L, now - lastMoveT)
                velocity = (lastMoveY - event.y) / dt * 16f
                lastMoveY = event.y
                lastMoveT = now
                // 阻尼滞后逼近手指目标
                virtualY += (targetY - virtualY) * 0.62f
                checkTick()
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return true
                dragging = false
                if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    invalidate()
                    return true
                }
                if (!moved) {
                    handleClick(event.x, event.y)
                    invalidate()
                    return true
                }
                // 惯性 + 吸附到 6/30 行
                val predicted = virtualY + velocity * 5f
                animateToYear(yearAt(predicted))
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun animateToYear(year: Int) {
        val to = yForYear(year.coerceIn(minYear, maxYear))
        val from = virtualY
        animator?.cancel()
        if (abs(to - from) < 0.5f) {
            virtualY = to
            targetY = to
            anchorYear = year.coerceIn(minYear, maxYear)
            checkTick()
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(from, to).apply {
            duration = 320L
            interpolator = DecelerateInterpolator(1.8f)
            addUpdateListener { anim ->
                val value = anim.animatedValue as Float
                virtualY = value
                targetY = to
                checkTick()
                invalidate()
            }
            start()
        }
    }

    private fun checkTick() {
        val year = yearAt(virtualY)
        if (year != lastTickYear) {
            lastTickYear = year
            anchorYear = year
            pulseYear = year
            haptic(year == today.year)
            postDelayed({ if (pulseYear == year) { pulseYear = -1; invalidate() } }, 240L)
        }
    }

    private fun haptic(strong: Boolean) {
        try {
            val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (vibrator?.hasVibrator() == true) {
                val ms = if (strong) 18L else 10L
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(ms)
                }
            }
        } catch (_: Exception) {
            // 部分设备禁用振动时静默降级
        }
        try {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        } catch (_: Exception) {
            // 无障碍或系统限制时忽略
        }
    }

    private fun handleClick(x: Float, y: Float) {
        if (x >= width - railWidth()) {
            val year = (minYear + ((y + virtualY - dp(30f)) / rowHeight()).roundToInt())
                .coerceIn(minYear, maxYear)
            animateToYear(year)
            return
        }
        val cardLeft = dp(28f)
        val cardRight = width - railWidth() - dp(8f)
        val rowH = rowHeight()
        val year = minYear + ((y + virtualY) / rowH).toInt()
        if (year !in minYear..maxYear) return
        val rowTop = rowTop(year)
        if (y < rowTop + dp(8f) || y > rowTop + rowH - dp(8f) || x < cardLeft || x > cardRight) return
        onOpenYear?.invoke(year)
    }

    private fun ellipsize(text: CharSequence, paint: TextPaint, maxWidth: Float): String {
        if (maxWidth <= 0f) return ""
        return TextUtils.ellipsize(text, paint, maxWidth, TextUtils.TruncateAt.END).toString()
    }

    private fun ymString(days: Long): String {
        val years = (days / 365.2425).toInt()
        val restAfterYears = days - years * 365.2425
        val months = (restAfterYears / 30.4375).toInt()
        val restDays = (restAfterYears - months * 30.4375).roundToInt()
        return buildString {
            if (years > 0) append("${years}年")
            if (months > 0) append("${months}个月")
            if (restDays > 0) append("${restDays}天")
        }
    }
}
