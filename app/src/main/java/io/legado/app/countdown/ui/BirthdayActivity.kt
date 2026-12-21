package io.legado.app.countdown.ui

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import io.legado.app.R
import io.legado.app.countdown.data.BirthdayAge
import io.legado.app.countdown.data.BirthdayProfile
import io.legado.app.countdown.data.CountdownIo
import io.legado.app.countdown.data.CountdownRepository
import io.legado.app.countdown.sync.CountdownSync
import io.legado.app.countdown.webdav.WebDavBackupScheduler
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter

class BirthdayActivity : BaseActivity() {
    private val repository by lazy { CountdownRepository(applicationContext) }
    private var birthAt: LocalDateTime? = null
    private var editingDate = LocalDate.of(2000, 1, 1)
    private var editingTime = LocalTime.MIDNIGHT
    private lateinit var agePanel: LinearLayout
    private lateinit var reflectionPage: LinearLayout
    private lateinit var editPanel: LinearLayout
    private lateinit var birthdayTitle: TextView
    private lateinit var birthdaySubtitle: TextView
    private var birthdayPulse: ObjectAnimator? = null
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            renderAge()
            if (!isFinishing && !isDestroyed && birthAt != null) handler.postDelayed(this, 1_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        CountdownIo.submit(
            task = { repository.loadSnapshot().birthday },
            onComplete = { result ->
                if (isFinishing || isDestroyed) return@submit
                birthAt = result.getOrNull()?.birthAt
                birthAt?.let { editingDate = it.toLocalDate(); editingTime = it.toLocalTime() }
                render()
            },
        )
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(24), dp(22), dp(24))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(255, 240, 220), Color.rgb(255, 222, 218), Color.rgb(244, 230, 255)))
        }
        val birthdayScroll = ScrollView(this).apply { isFillViewport = true }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        birthdayScroll.addView(content)
        root.addView(birthdayScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        content.addView(text("🎂  🎉  ✨  🎈  🎉  🎂", 29, Color.rgb(177, 94, 73), true))
        content.addView(text(getString(R.string.life_counter_title), 17, Color.rgb(132, 83, 75), false).apply {
            setPadding(0, dp(12), 0, dp(18))
        })
        birthdayTitle = text(getString(R.string.life_counter_birthday), 38, Color.rgb(176, 77, 73), true)
        content.addView(birthdayTitle)
        birthdaySubtitle = text(getString(R.string.life_counter_birthday_subtitle), 15, Color.rgb(132, 83, 75), false)
        content.addView(birthdaySubtitle.apply { setPadding(0, dp(8), 0, dp(24)) })
        agePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = rounded(Color.WHITE, 30); setPadding(dp(18), dp(22), dp(18), dp(22))
        }
        content.addView(agePanel, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })
        editPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            background = rounded(Color.WHITE, 26); setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        content.addView(editPanel, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })
        content.addView(Button(this).apply {
            text = getString(R.string.life_counter_enter); isAllCaps = false
            setOnClickListener {
                birthdayScroll.visibility = android.view.View.GONE
                reflectionPage.visibility = android.view.View.VISIBLE
            }
        }, LinearLayout.LayoutParams(-1, dp(50)))

        reflectionPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(32), dp(28), dp(32))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(25, 29, 42), Color.rgb(39, 43, 58), Color.rgb(24, 31, 43)))
            visibility = android.view.View.GONE
        }
        reflectionPage.addView(text(getString(R.string.life_expectancy_value), 54, Color.WHITE, true)
            .apply { setPadding(0, 0, 0, dp(8)) })
        reflectionPage.addView(text(getString(R.string.life_expectancy_label), 17, Color.rgb(218, 220, 228), false)
            .apply { setPadding(0, 0, 0, dp(10)) })
        reflectionPage.addView(text(getString(R.string.life_expectancy_source), 14, Color.rgb(155, 190, 230), false).apply {
            paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
            isClickable = true
            contentDescription = getString(R.string.life_expectancy_source)
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://data.worldbank.org/indicator/SP.DYN.LE00.IN?locations=1W")))
            }
        })
        val quoteColor = Color.rgb(241, 237, 229)
        reflectionPage.addView(text(getString(R.string.life_quote_independence), 20, quoteColor, true).apply {
            setPadding(0, dp(54), 0, dp(30))
        })
        reflectionPage.addView(text(getString(R.string.life_quote_wind), 20, quoteColor, true))
        root.addView(reflectionPage, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun render() {
        val today = LocalDate.now()
        val birthdayToday = birthAt?.let { it.monthValue == today.monthValue && it.dayOfMonth == today.dayOfMonth } == true
        birthdayTitle.visibility = if (birthdayToday) android.view.View.VISIBLE else android.view.View.GONE
        birthdaySubtitle.visibility = if (birthdayToday) android.view.View.VISIBLE else android.view.View.GONE
        editPanel.visibility = if (birthdayToday) android.view.View.GONE else android.view.View.VISIBLE
        if (birthdayToday && birthdayPulse == null) {
            birthdayPulse = ObjectAnimator.ofPropertyValuesHolder(
                birthdayTitle,
                PropertyValuesHolder.ofFloat("scaleX", 1f, 1.05f),
                PropertyValuesHolder.ofFloat("scaleY", 1f, 1.05f),
            ).apply {
                duration = 1_100L
                repeatCount = ObjectAnimator.INFINITE
                repeatMode = ObjectAnimator.REVERSE
                start()
            }
        } else if (!birthdayToday) {
            birthdayPulse?.cancel()
            birthdayPulse = null
            birthdayTitle.scaleX = 1f
            birthdayTitle.scaleY = 1f
        }
        renderAge()
        renderEditor()
        handler.removeCallbacks(tick)
        if (birthAt != null) handler.post(tick)
    }

    private fun renderAge() {
        val profile = birthAt ?: return
        val now = LocalDateTime.now()
        if (profile.isAfter(now)) return
        val age = runCatching { BirthdayAge.between(profile, now) }.getOrNull() ?: return
        agePanel.removeAllViews()
        agePanel.addView(text(getString(R.string.life_counter_elapsed), 15, Color.rgb(132, 83, 75), false))
        agePanel.addView(text(getString(R.string.life_counter_age, age.years, age.months, age.days),
            24, Color.rgb(166, 79, 69), true).apply { setPadding(0, dp(12), 0, dp(10)) })
        agePanel.addView(text(getString(R.string.life_counter_clock, age.hours, age.minutes, age.seconds),
            28, Color.rgb(95, 80, 115), true))
        agePanel.addView(text(getString(R.string.life_counter_total_days, age.totalDays),
            16, Color.rgb(132, 83, 75), false).apply { setPadding(0, dp(10), 0, 0) })
    }

    private fun renderEditor() {
        editPanel.removeAllViews()
        editPanel.addView(text(getString(if (birthAt == null) R.string.life_counter_set else R.string.life_counter_change),
            18, Color.rgb(120, 76, 75), true))
        editPanel.addView(Button(this).apply {
            text = getString(R.string.life_counter_date, editingDate.format(DateTimeFormatter.ISO_DATE))
            isAllCaps = false
            setOnClickListener {
                DatePickerDialog(this@BirthdayActivity, { _, y, m, d ->
                    editingDate = LocalDate.of(y, m + 1, d); renderEditor()
                }, editingDate.year, editingDate.monthValue - 1, editingDate.dayOfMonth).show()
            }
        }, LinearLayout.LayoutParams(-1, -2))
        editPanel.addView(Button(this).apply {
            text = getString(R.string.life_counter_time, editingTime.format(DateTimeFormatter.ofPattern("HH:mm:ss")))
            isAllCaps = false
            setOnClickListener {
                TimePickerDialog(this@BirthdayActivity, { _, h, m ->
                    editingTime = LocalTime.of(h, m, editingTime.second); renderEditor()
                }, editingTime.hour, editingTime.minute, true).show()
            }
        }, LinearLayout.LayoutParams(-1, -2))
        editPanel.addView(Button(this).apply {
            text = getString(R.string.life_counter_seconds, editingTime.second); isAllCaps = false
            setOnClickListener { chooseSecond() }
        }, LinearLayout.LayoutParams(-1, -2))
        editPanel.addView(Button(this).apply {
            text = getString(R.string.life_counter_save); isAllCaps = false
            setOnClickListener { saveBirthday() }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
    }

    private fun chooseSecond() {
        val picker = NumberPicker(this).apply { minValue = 0; maxValue = 59; value = editingTime.second }
        AlertDialog.Builder(this).setTitle(R.string.life_counter_seconds).setView(picker)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                editingTime = editingTime.withSecond(picker.value); renderEditor()
            }.show()
    }

    private fun saveBirthday() {
        val value = LocalDateTime.of(editingDate, editingTime)
        if (value.isAfter(LocalDateTime.now())) {
            Toast.makeText(this, R.string.life_counter_invalid, Toast.LENGTH_LONG).show(); return
        }
        CountdownIo.submit(task = {
            repository.saveBirthday(BirthdayProfile(value))
            WebDavBackupScheduler.mutationCommitted(applicationContext)
            CountdownSync.scheduleSync(applicationContext)
            value
        }, onComplete = { result ->
            result.onSuccess {
                birthAt = it; render()
                Toast.makeText(this, R.string.life_counter_saved, Toast.LENGTH_LONG).show()
            }.onFailure {
                Toast.makeText(this, it.localizedMessage ?: getString(R.string.data_error_title), Toast.LENGTH_LONG).show()
            }
        })
    }

    private fun text(value: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply {
        text = value; textSize = size.toFloat(); setTextColor(color); gravity = Gravity.CENTER
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        birthdayPulse?.cancel()
        birthdayPulse = null
        super.onDestroy()
    }

    companion object { const val EXTRA_BIRTHDAY_CELEBRATION = "birthday_celebration" }
}
