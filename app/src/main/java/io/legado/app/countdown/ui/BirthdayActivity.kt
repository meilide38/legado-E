package io.legado.app.countdown.ui

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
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
    private var editorOpen = false
    private var birthdayDataLoaded = false
    private lateinit var birthdayScroll: ScrollView
    private lateinit var headerTitle: TextView
    private lateinit var birthdayTitle: TextView
    private lateinit var birthdaySubtitle: TextView
    private lateinit var birthDateValue: TextView
    private lateinit var birthTimeValue: TextView
    private lateinit var ageValue: TextView
    private lateinit var clockValue: TextView
    private lateinit var totalDaysValue: TextView
    private lateinit var editEntry: Button
    private lateinit var editPanel: LinearLayout
    private lateinit var editTitle: TextView
    private lateinit var editDateButton: Button
    private lateinit var editTimeButton: Button
    private lateinit var editSecondButton: Button
    private lateinit var reflectionPage: LinearLayout
    private var birthdayPulse: ObjectAnimator? = null
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            renderAge()
            if (birthAt != null) {
                val delay = 1_000L - (System.currentTimeMillis() % 1_000L) + 20L
                handler.postDelayed(this, delay)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        CountdownIo.submit(
            task = { repository.loadSnapshot().birthday },
            onComplete = { result ->
                if (isFinishing || isDestroyed) return@submit
                result.onSuccess { snapshot ->
                    birthAt = snapshot.birthday?.birthAt
                    birthAt?.let { editingDate = it.toLocalDate(); editingTime = it.toLocalTime() }
                    birthdayDataLoaded = true
                    editEntry.isEnabled = true
                    render()
                }.onFailure {
                    // Do not let the default editor values overwrite data that failed to load.
                    birthdayDataLoaded = false
                    editEntry.isEnabled = false
                    Toast.makeText(this, R.string.data_error_title, Toast.LENGTH_LONG).show()
                }
            },
        )
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(255, 240, 220), Color.rgb(255, 222, 218), Color.rgb(244, 230, 255)))
        }
        birthdayScroll = ScrollView(this).apply { isFillViewport = true }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(24), dp(22), dp(24))
        }
        birthdayScroll.addView(content)
        root.addView(birthdayScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        content.addView(text("🎂  🎉  ✨  🎈", 24, Color.rgb(177, 94, 73), true))
        headerTitle = text(getString(R.string.life_counter_title), 16, Color.rgb(132, 83, 75), false).apply {
            setPadding(0, dp(8), 0, dp(14))
        }
        content.addView(headerTitle)
        birthdayTitle = text(getString(R.string.life_counter_birthday), 36, Color.rgb(176, 77, 73), true)
        content.addView(birthdayTitle)
        birthdaySubtitle = text(getString(R.string.life_counter_birthday_subtitle), 15, Color.rgb(132, 83, 75), false)
        content.addView(birthdaySubtitle.apply { setPadding(0, dp(6), 0, dp(14)) })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(Color.WHITE, 30)
            setPadding(dp(20), dp(20), dp(20), dp(18))
        }
        card.addView(smallLabel(getString(R.string.life_counter_birth_date_label)))
        birthDateValue = text(getString(R.string.life_counter_unset_date), 32, Color.rgb(166, 79, 69), true).apply {
            setPadding(0, dp(6), 0, dp(14))
        }
        card.addView(birthDateValue)
        card.addView(smallLabel(getString(R.string.life_counter_birth_time_label)))
        birthTimeValue = text(getString(R.string.life_counter_empty_clock), 25, Color.rgb(95, 80, 115), true).apply {
            setPadding(0, dp(4), 0, dp(14))
        }
        card.addView(birthTimeValue)
        card.addView(divider())
        card.addView(smallLabel(getString(R.string.life_counter_elapsed)).apply { setPadding(0, dp(14), 0, 0) })
        ageValue = text(getString(R.string.life_counter_unset_value), 22, Color.rgb(166, 79, 69), true).apply {
            setPadding(0, dp(6), 0, dp(2))
        }
        card.addView(ageValue)
        clockValue = text(getString(R.string.life_counter_empty_clock), 31, Color.rgb(95, 80, 115), true).apply {
            setPadding(0, dp(2), 0, dp(6))
        }
        card.addView(clockValue)
        totalDaysValue = text(getString(R.string.life_counter_unset_hint), 15, Color.rgb(132, 83, 75), false)
        card.addView(totalDaysValue)
        content.addView(card, LinearLayout.LayoutParams(-1, -2))

        editEntry = Button(this).apply {
            text = getString(R.string.life_counter_edit_entry)
            isAllCaps = false
            textSize = 17f
            // Snapshot loading is asynchronous; editing stays disabled until it completes.
            setOnClickListener {
                Toast.makeText(this@BirthdayActivity, R.string.life_counter_edit_tip, Toast.LENGTH_SHORT).show()
            }
            setOnLongClickListener {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                openEditor()
                true
            }
            contentDescription = getString(R.string.life_counter_edit_hint)
        }
        content.addView(editEntry, LinearLayout.LayoutParams(-1, dp(54)).apply { topMargin = dp(12) })
        content.addView(text(getString(R.string.life_counter_edit_hint), 13, Color.rgb(132, 83, 75), false).apply {
            setPadding(0, dp(6), 0, dp(4))
        })

        editPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(Color.WHITE, 26)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            visibility = View.GONE
        }
        editTitle = text(getString(R.string.life_counter_edit_title), 18, Color.rgb(120, 76, 75), true)
        editPanel.addView(editTitle)
        editDateButton = editorButton("") {
            DatePickerDialog(this@BirthdayActivity, { _, y, m, d ->
                editingDate = LocalDate.of(y, m + 1, d)
                renderEditor()
            }, editingDate.year, editingDate.monthValue - 1, editingDate.dayOfMonth).show()
        }
        editPanel.addView(editDateButton, LinearLayout.LayoutParams(-1, -2))
        editTimeButton = editorButton("") {
            TimePickerDialog(this@BirthdayActivity, { _, h, m ->
                editingTime = LocalTime.of(h, m, editingTime.second)
                renderEditor()
            }, editingTime.hour, editingTime.minute, true).show()
        }
        editPanel.addView(editTimeButton, LinearLayout.LayoutParams(-1, -2))
        editSecondButton = editorButton("") { chooseSecond() }
        editPanel.addView(editSecondButton, LinearLayout.LayoutParams(-1, -2))
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        actions.addView(Button(this).apply {
            text = getString(R.string.action_cancel)
            isAllCaps = false
            setOnClickListener { closeEditor() }
        }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { rightMargin = dp(6) })
        actions.addView(Button(this).apply {
            text = getString(R.string.life_counter_save)
            isAllCaps = false
            setOnClickListener { saveBirthday() }
        }, LinearLayout.LayoutParams(0, dp(48), 1f).apply { leftMargin = dp(6) })
        editPanel.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        content.addView(editPanel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        content.addView(Button(this).apply {
            text = getString(R.string.life_counter_enter)
            isAllCaps = false
            setOnClickListener {
                birthdayScroll.visibility = View.GONE
                reflectionPage.visibility = View.VISIBLE
            }
        }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(10) })

        reflectionPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(32), dp(28), dp(32))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(25, 29, 42), Color.rgb(39, 43, 58), Color.rgb(24, 31, 43)))
            visibility = View.GONE
        }
        reflectionPage.addView(text(getString(R.string.life_expectancy_value), 54, Color.WHITE, true)
            .apply { setPadding(0, 0, 0, dp(8)) })
        reflectionPage.addView(text(getString(R.string.life_expectancy_label), 17, Color.rgb(218, 220, 228), false)
            .apply { setPadding(0, 0, 0, dp(10)) })
        reflectionPage.addView(text(getString(R.string.life_expectancy_source), 14, Color.rgb(155, 190, 230), false).apply {
            paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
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
        reflectionPage.addView(text(getString(R.string.life_quote_wind), 20, quoteColor, true).apply {
            setPadding(0, 0, 0, dp(30))
        })
        reflectionPage.addView(Button(this).apply {
            text = getString(R.string.life_counter_back)
            isAllCaps = false
            setOnClickListener {
                reflectionPage.visibility = View.GONE
                birthdayScroll.visibility = View.VISIBLE
            }
        }, LinearLayout.LayoutParams(-1, dp(48)))
        root.addView(reflectionPage, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    private fun render() {
        val today = LocalDate.now()
        val birthdayToday = birthAt?.let { it.monthValue == today.monthValue && it.dayOfMonth == today.dayOfMonth } == true
        birthdayTitle.visibility = if (birthdayToday) View.VISIBLE else View.GONE
        birthdaySubtitle.visibility = if (birthdayToday) View.VISIBLE else View.GONE
        headerTitle.visibility = if (birthdayToday) View.GONE else View.VISIBLE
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
        editPanel.visibility = if (editorOpen) View.VISIBLE else View.GONE
        renderAge()
        renderEditor()
        handler.removeCallbacks(tick)
        if (birthAt != null) handler.post(tick)
    }

    private fun renderAge() {
        val profile = birthAt
        if (profile == null) {
            birthDateValue.text = getString(R.string.life_counter_unset_date)
            birthTimeValue.text = getString(R.string.life_counter_empty_clock)
            ageValue.text = getString(R.string.life_counter_unset_value)
            clockValue.text = getString(R.string.life_counter_empty_clock)
            totalDaysValue.text = getString(R.string.life_counter_unset_hint)
            return
        }
        birthDateValue.text = getString(
            R.string.life_counter_birth_date_format,
            profile.year, profile.monthValue, profile.dayOfMonth,
        )
        birthTimeValue.text = getString(
            R.string.life_counter_clock,
            profile.hour, profile.minute, profile.second,
        )
        val now = LocalDateTime.now()
        if (profile.isAfter(now)) {
            ageValue.text = getString(R.string.life_counter_unset_value)
            clockValue.text = getString(R.string.life_counter_empty_clock)
            totalDaysValue.text = getString(R.string.life_counter_invalid)
            return
        }
        val age = runCatching { BirthdayAge.between(profile, now) }.getOrNull() ?: return
        ageValue.text = getString(R.string.life_counter_age, age.years, age.months, age.days)
        clockValue.text = getString(R.string.life_counter_clock, age.hours, age.minutes, age.seconds)
        totalDaysValue.text = getString(R.string.life_counter_total_days, age.totalDays)
    }

    private fun renderEditor() {
        editTitle.text = getString(if (birthAt == null) R.string.life_counter_set else R.string.life_counter_edit_title)
        editDateButton.text = getString(R.string.life_counter_date, editingDate.format(DateTimeFormatter.ISO_DATE))
        editTimeButton.text = getString(R.string.life_counter_time, editingTime.format(DateTimeFormatter.ofPattern("HH:mm:ss")))
        editSecondButton.text = getString(R.string.life_counter_seconds, editingTime.second)
    }

    private fun openEditor() {
        editorOpen = true
        editPanel.visibility = View.VISIBLE
        renderEditor()
        birthdayScroll.post { birthdayScroll.smoothScrollTo(0, editPanel.top) }
    }

    private fun closeEditor() {
        editorOpen = false
        editPanel.visibility = View.GONE
    }

    private fun chooseSecond() {
        val picker = NumberPicker(this).apply { minValue = 0; maxValue = 59; value = editingTime.second }
        AlertDialog.Builder(this).setTitle(R.string.life_counter_seconds).setView(picker)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                editingTime = editingTime.withSecond(picker.value)
                renderEditor()
            }.show()
    }

    private fun saveBirthday() {
        val value = LocalDateTime.of(editingDate, editingTime)
        if (value.isAfter(LocalDateTime.now())) {
            Toast.makeText(this, R.string.life_counter_invalid, Toast.LENGTH_LONG).show()
            return
        }
        CountdownIo.submit(
            task = {
                repository.saveBirthday(BirthdayProfile(value))
                WebDavBackupScheduler.mutationCommitted(applicationContext)
                CountdownSync.scheduleSync(applicationContext)
                value
            },
            onComplete = { result ->
                if (isFinishing || isDestroyed) return@submit
                result.onSuccess {
                    birthAt = it
                    closeEditor()
                    render()
                    Toast.makeText(this, R.string.life_counter_saved, Toast.LENGTH_LONG).show()
                }.onFailure {
                    Toast.makeText(this, it.localizedMessage ?: getString(R.string.data_error_title), Toast.LENGTH_LONG).show()
                }
            },
        )
    }

    private fun editorButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun smallLabel(label: String) = text(label, 14, Color.rgb(132, 83, 75), false)

    private fun divider() = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(-1, dp(1)).apply {
            topMargin = dp(6)
            bottomMargin = dp(10)
        }
        setBackgroundColor(Color.rgb(238, 231, 231))
    }

    private fun text(value: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        gravity = Gravity.CENTER
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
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
