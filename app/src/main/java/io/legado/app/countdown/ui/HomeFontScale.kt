package io.legado.app.countdown.ui

import android.content.Context
import android.util.TypedValue
import android.widget.TextView
import kotlin.math.min

/**
 * 倒数日 / To Do 共用的应用内字体缩放偏好，独立于系统字体大小。
 * @author AI-Generated
 */
internal object HomeFontScale {
    private const val PREFS = "countaway_ui"
    private const val KEY_OVERALL = "font_scale_overall_percent"
    private const val KEY_BODY = "font_scale_body_percent"

    const val OVERALL_MIN = 65
    const val OVERALL_MAX = 200
    const val BODY_MIN = 60
    const val BODY_MAX = 160
    const val STEP = 5
    const val DEFAULT_PERCENT = 100

    fun overallPercent(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_OVERALL, DEFAULT_PERCENT).coerceIn(OVERALL_MIN, OVERALL_MAX)

    fun bodyPercent(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getInt(KEY_BODY, DEFAULT_PERCENT).coerceIn(BODY_MIN, BODY_MAX)

    fun overall(context: Context): Float = overallPercent(context) / 100f

    fun body(context: Context): Float = bodyPercent(context) / 100f

    fun save(context: Context, overallPercent: Int, bodyPercent: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_OVERALL, overallPercent.coerceIn(OVERALL_MIN, OVERALL_MAX))
            .putInt(KEY_BODY, bodyPercent.coerceIn(BODY_MIN, BODY_MAX))
            .apply()
    }

    fun apply(view: TextView, baseSp: Float, scale: Float, maxScale: Float = Float.MAX_VALUE) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, baseSp * min(scale, maxScale))
    }
}
