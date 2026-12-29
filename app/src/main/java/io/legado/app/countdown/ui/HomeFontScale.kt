package io.legado.app.countdown.ui

import android.content.Context
import android.util.TypedValue
import android.widget.TextView

/**
 * 倒数日卡片文字的显示偏好：正文字号（sp）与「自适应缩小 / 卡片内滑动」显示方式。
 * 字号直接按 sp 记账，不再叠加百分比，面板上调多少就是多大。
 * @author AI-Generated
 */
internal object HomeFontScale {
    private const val PREFS = "countaway_ui"
    private const val KEY_SIZE = "card_font_size_sp"
    private const val KEY_SCROLL = "card_text_scroll_mode"

    const val SIZE_MIN = 13
    const val SIZE_MAX = 25
    const val SIZE_STEP = 1
    const val DEFAULT_SIZE = 13
    const val DEFAULT_SCROLL_MODE = false

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun cardTextSizeSp(context: Context): Int =
        prefs(context).getInt(KEY_SIZE, DEFAULT_SIZE).coerceIn(SIZE_MIN, SIZE_MAX)

    fun scrollMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SCROLL, DEFAULT_SCROLL_MODE)

    fun save(context: Context, sizeSp: Int, scrollMode: Boolean) {
        prefs(context).edit()
            .putInt(KEY_SIZE, sizeSp.coerceIn(SIZE_MIN, SIZE_MAX))
            .putBoolean(KEY_SCROLL, scrollMode)
            .apply()
    }

    fun apply(view: TextView, baseSp: Float, scale: Float = 1f) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, baseSp * scale)
    }
}
