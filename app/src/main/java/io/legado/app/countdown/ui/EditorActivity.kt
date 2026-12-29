package io.legado.app.countdown.ui

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.TimePicker
import android.widget.TextView
import android.widget.Toast
import io.legado.app.R
import io.legado.app.countdown.countdown.CountdownDateDomain
import io.legado.app.countdown.countdown.CountdownTime
import io.legado.app.countdown.countdown.CountdownTimeSnapshot
import io.legado.app.countdown.data.CountdownDataProblem
import io.legado.app.countdown.data.CountdownIo
import io.legado.app.countdown.data.CountdownLoadResult
import io.legado.app.countdown.data.CountdownMutationResult
import io.legado.app.countdown.data.CountdownRepository
import io.legado.app.countdown.data.CountdownValidation
import io.legado.app.countdown.model.CountMode
import io.legado.app.countdown.model.CountUpPreset
import io.legado.app.countdown.model.CountdownEvent
import io.legado.app.countdown.model.EventIcon
import io.legado.app.countdown.model.EventType
import io.legado.app.countdown.model.ReminderOption
import io.legado.app.countdown.model.RepeatRule
import io.legado.app.countdown.notification.ArrivalNotificationPolicy
import io.legado.app.countdown.share.EventShareLauncher
import io.legado.app.countdown.data.CountdownMutations
import io.legado.app.countdown.data.EventRevision
import io.legado.app.countdown.data.EventTransport
import io.legado.app.countdown.data.RetainedOperation
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.UUID

class EditorActivity : BaseActivity() {
    private val customIcons = EventIcon.customChoices
    private lateinit var repository: CountdownRepository
    private lateinit var editorRoot: View
    private lateinit var titleInput: EditText
    private lateinit var oversizedTitleNotice: TextView
    private lateinit var replaceOversizedTitleButton: Button
    private var preservedLargeTitle: String? = null
    private lateinit var dateButton: Button
    private lateinit var timeButton: Button
    private lateinit var removeTimeButton: Button
    private lateinit var modeButton: Button
    private lateinit var dialogFocus: EditorDialogFocus
    private lateinit var saveButton: Button
    private lateinit var shareButton: Button
    private lateinit var deleteButton: Button
    private lateinit var scheduleSummary: TextView
    private lateinit var temporalInvalidationController: TemporalInvalidationController
    private var existingEvent: CountdownEvent? = null
    private var selectedDate: LocalDate = CountdownTime.snapshot().today.plusDays(1)
    private var selectedTime: LocalTime? = null
    private var selectedTimeZone: ZoneId? = null
    private var selectedType: EventType = EventType.TRIP
    private var selectedIcon: EventIcon = EventIcon.defaultFor(EventType.TRIP)
    private var selectedRepeatRule: RepeatRule = RepeatRule.NONE
    private var selectedReminder: ReminderOption = ReminderOption.OFF
    private var selectedCountMode: CountMode = CountMode.COUNT_DOWN
    private var selectedPreset: CountUpPreset? = null
    private var dateChosen = false
    private var modeDialog: AlertDialog? = null
    private var dateDialog: DatePickerDialog? = null
    private var timeDialog: TimePickerDialog? = null
    private var editorInitialized = false
    private var editorBusy = true
    private lateinit var session: EditorSession
    private var backCallback: OnBackInvokedCallback? = null
    private var loadGeneration = 0
    private var pendingEditorState: Bundle? = null
    private var largeTitleToken: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_editor)
        editorRoot = findViewById(R.id.editorRoot)
        InsetUtils.applySystemBarPadding(editorRoot)

        repository = CountdownRepository(applicationContext)
        session = lastNonConfigurationInstance as? EditorSession ?: EditorSession(savedInstanceState)
        session.operation.onChanged = { consumeOperation() }
        titleInput = findViewById(R.id.titleInput)
        oversizedTitleNotice = findViewById(R.id.oversizedTitleNotice)
        replaceOversizedTitleButton = findViewById(R.id.replaceOversizedTitleButton)
        replaceOversizedTitleButton.setOnClickListener {
            if (editorBusy || preservedLargeTitle == null) return@setOnClickListener
            preservedLargeTitle = null
            titleInput.setText("")
            renderOversizedTitleState()
            titleInput.requestFocus()
        }
        dateButton = findViewById(R.id.dateButton)
        timeButton = findViewById(R.id.timeButton)
        removeTimeButton = findViewById(R.id.removeTimeButton)
        modeButton = findViewById(R.id.modeButton)
        dialogFocus = EditorDialogFocus(this)
        saveButton = findViewById(R.id.saveButton)
        shareButton = findViewById(R.id.shareButton)
        deleteButton = findViewById(R.id.deleteButton)
        scheduleSummary = findViewById(R.id.editorScheduleSummary)
        val editorScale = HomeFontScale.overall(this).coerceAtMost(1.4f)
        HomeFontScale.apply(titleInput, 22f, editorScale)
        HomeFontScale.apply(oversizedTitleNotice, 22f, editorScale)
        registerBackCallback()
        temporalInvalidationController = TemporalInvalidationController(this) { snapshot ->
            if (editorInitialized) renderScheduleSummary(snapshot)
        }
        temporalInvalidationController.setNextPresentationBoundary { snapshot ->
            if (!editorInitialized || selectedCountMode != CountMode.COUNT_DOWN) null
            else EditorSchedulePolicy.nextRefreshBoundary(
                selectedDate, selectedRepeatRule, selectedTime, selectedTimeZone, snapshot.now,
            )
        }

        pendingEditorState = savedInstanceState
        largeTitleToken = savedInstanceState?.getString(STATE_TITLE_FILE)
        setEditorBusy(true)
        loadEditorData(savedInstanceState)
    }

    private fun loadEditorData(savedInstanceState: Bundle?) {
        val generation = ++loadGeneration
        val repository = repository
        CountdownIo.submit(
            task = { repository.loadResult() },
            onComplete = { result ->
                if (generation != loadGeneration || isFinishing || isDestroyed) return@submit
                when (val loaded = result.getOrElse {
                    CountdownLoadResult.Failure(CountdownDataProblem.CORRUPT)
                }) {
                    is CountdownLoadResult.Success -> initializeEditor(loaded.events, savedInstanceState)
                    is CountdownLoadResult.Failure -> {
                        val message = if (loaded.problem == CountdownDataProblem.UNSUPPORTED_SCHEMA) {
                            R.string.data_newer_version_edit_blocked
                        } else {
                            R.string.data_error_edit_blocked
                        }
                        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                        finish()
                    }
                }
            },
        )
    }

    private fun initializeEditor(loadedEvents: List<CountdownEvent>, savedInstanceState: Bundle?) {
        val requestedEventId = intent.getStringExtra(EXTRA_EVENT_ID)
        val duplicateEventId = intent.getStringExtra(EXTRA_DUPLICATE_EVENT_ID)
        if (requestedEventId != null && duplicateEventId != null) {
            finish()
            return
        }
        if (requestedEventId == null && loadedEvents.any { it.id == session.id }) {
            finish()
            return
        }
        existingEvent = EventTransport.resolve(loadedEvents, requestedEventId)
        if (requestedEventId != null && existingEvent == null) {
            finish()
            return
        }
        val copy = if (duplicateEventId != null && !session.initialized) {
            val source = EventTransport.resolve(loadedEvents, duplicateEventId)
            if (source == null || EventRevision.of(source) != intent.getStringExtra(EXTRA_SOURCE_REVISION)) {
                Toast.makeText(this, R.string.copy_source_changed, Toast.LENGTH_LONG).show()
                finish()
                return
            }
            EventCopyDraft.create(source, session.id, session.createdAt)
        } else null
        findViewById<TextView>(R.id.editorHeading).setText(
            when {
                existingEvent != null -> R.string.event_edit_title
                duplicateEventId != null -> R.string.event_copy_title
                else -> R.string.event_new_title
            },
        )
        dateChosen = existingEvent != null || duplicateEventId != null
        selectedPreset = null
        (existingEvent ?: copy)?.let { event ->
            setEditorTitle(event.title)
            selectedDate = event.date
            selectedTime = event.eventTime
            selectedTimeZone = event.eventZone
            selectedType = event.type
            selectedIcon = event.icon
            selectedRepeatRule = event.repeatRule
            selectedReminder = event.reminder
            selectedCountMode = event.countMode
        }
        if (selectedCountMode == CountMode.COUNT_UP) selectedPreset = CountUpPreset.forStoredType(selectedType)
        if (!session.initialized) {
            session.originalRevision = existingEvent?.let(EventRevision::of)
            session.baselineRevision = if (duplicateEventId == null) currentDraft().revision() else null
            session.initialized = true
        }
        savedInstanceState?.let(::restoreEditorState)
        titleInput.filters = titleInput.filters + titleByteLimitFilter()

        renderMode()
        renderDate()
        renderTime()
        modeButton.setOnClickListener { showModePicker() }
        dateButton.setOnClickListener { showDatePicker() }
        timeButton.setOnClickListener { showTimePicker() }
        removeTimeButton.setOnClickListener {
            selectedTime = null
            selectedTimeZone = null
            renderTime()
            renderScheduleSummary(CountdownTime.snapshot())
        }
        saveButton.setOnClickListener { save() }
        shareButton.setOnClickListener { share() }
        deleteButton.visibility = if (existingEvent == null) View.GONE else View.VISIBLE
        deleteButton.setOnClickListener { confirmDelete() }
        pendingEditorState = null
        editorInitialized = true
        temporalInvalidationController.reschedule()
        consumeOperation()
    }

    override fun onRetainNonConfigurationInstance(): Any = session

    override fun onResume() {
        super.onResume()
        val snapshot = CountdownTime.snapshot()
        temporalInvalidationController.start(snapshot)
        if (editorInitialized) renderScheduleSummary(snapshot)
    }

    override fun onPause() {
        temporalInvalidationController.stop()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (!editorInitialized) pendingEditorState?.let { pending ->
            val carried = Bundle(pending)
            val inherited = carried.getString(STATE_TITLE)
            if (inherited != null && inherited.length > EditorDraftStore.INLINE_CHAR_LIMIT) {
                val token = EditorDraftStore.save(this, largeTitleToken, inherited)
                largeTitleToken = token
                carried.remove(STATE_TITLE)
                carried.putString(STATE_TITLE_FILE, token)
            }
            outState.putAll(carried)
        }
        if (editorInitialized) {
            val draftTitle = fullEditorTitle()
            if (draftTitle.length > EditorDraftStore.INLINE_CHAR_LIMIT) {
                val token = EditorDraftStore.save(this, largeTitleToken, draftTitle)
                largeTitleToken = token
                outState.putString(STATE_TITLE_FILE, token)
            } else {
                outState.putString(STATE_TITLE, draftTitle)
                EditorDraftStore.delete(this, largeTitleToken)
                largeTitleToken = null
            }
            outState.putInt(STATE_TITLE_SELECTION_START, titleInput.selectionStart)
            outState.putInt(STATE_TITLE_SELECTION_END, titleInput.selectionEnd)
            outState.putString(STATE_DATE, selectedDate.toString())
            outState.putString(STATE_TIME, selectedTime?.toString())
            outState.putString(STATE_TIME_ZONE, selectedTimeZone?.id)
            outState.putString(STATE_TYPE, selectedType.name)
            outState.putString(STATE_ICON, selectedIcon.name)
            outState.putString(STATE_REPEAT_RULE, selectedRepeatRule.name)
            outState.putString(STATE_REMINDER, selectedReminder.name)
            outState.putString(STATE_COUNT_MODE, selectedCountMode.name)
            outState.putString(STATE_PRESET, selectedPreset?.name)
            outState.putBoolean(STATE_DATE_CHOSEN, dateChosen)
        }
        session.writeState(outState)
        super.onSaveInstanceState(outState)
    }

    @SuppressLint("GestureBackNavigation")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) super.onBackPressed() else handleBackRequest()
    }

    override fun onDestroy() {
        listOfNotNull(modeDialog, dateDialog, timeDialog).forEach {
            it.setOnDismissListener(null)
            it.dismiss()
        }
        modeDialog = null
        dateDialog = null
        timeDialog = null
        dialogFocus.clear()
        session.operation.onChanged = null
        if (isFinishing) EditorDraftStore.delete(this, largeTitleToken)
        temporalInvalidationController.stop()
        unregisterBackCallback()
        loadGeneration += 1
        super.onDestroy()
    }

    private fun renderMode() {
        modeButton.setText(EventCountText.modeLabel(selectedCountMode))
        modeButton.contentDescription = getString(R.string.count_mode_label) + ": " + modeButton.text
        EditorControlIcons.apply(modeButton, if (selectedCountMode == CountMode.COUNT_UP)
            R.drawable.editor_count_up else R.drawable.editor_count_down)
        findViewById<TextView>(R.id.dateLabel).setText(
            if (selectedCountMode == CountMode.COUNT_UP) R.string.count_up_start_date else R.string.field_date,
        )
    }

    private fun showModePicker() {
        if (editorBusy || modeDialog?.isShowing == true) return
        dialogFocus.capture(modeButton)
        val modes = CountMode.entries
        var choice: CountMode? = null
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_single_choice,
            modes.map { getString(EventCountText.modeLabel(it)) }) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).also {
                    EditorControlIcons.apply(it, if (modes[position] == CountMode.COUNT_UP)
                        R.drawable.editor_count_up else R.drawable.editor_count_down, false)
                }
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.count_mode_label)
            .setSingleChoiceItems(adapter, modes.indexOf(selectedCountMode)) { picker, which ->
                choice = modes[which]
                picker.dismiss()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .create()
        modeDialog = dialog
        dialog.setOnDismissListener {
            if (modeDialog === dialog) modeDialog = null
            if (isFinishing || isDestroyed) return@setOnDismissListener
            choice?.let(::applyCountMode)
            dialogFocus.restore(modeButton)
        }
        dialog.show()
    }

    private fun applyCountMode(mode: CountMode) {
        if (editorBusy || mode == selectedCountMode) return
        val snapshot = CountdownTime.snapshot()
        val nextType = EventCreationDefaults.typeForMode(selectedType, mode, existingEvent == null, false)
        if (nextType != selectedType) {
            selectedType = nextType
            selectedIcon = EventIcon.defaultFor(nextType)
        }
        selectedDate = EventCreationDefaults.dateForMode(selectedDate, mode, snapshot.today,
            existingEvent == null, dateChosen)
        selectedCountMode = mode
        if (mode == CountMode.COUNT_UP) {
            selectedPreset = CountUpPreset.forStoredType(selectedType)
            selectedRepeatRule = RepeatRule.NONE
            selectedReminder = ReminderOption.OFF
        }
        renderMode()
        renderDate()
        renderScheduleSummary(snapshot)
        temporalInvalidationController.reschedule(snapshot)
    }

    private fun showDatePicker() {
        if (editorBusy || dateDialog?.isShowing == true) return
        dialogFocus.capture(dateButton)
        val pickerSnapshot = CountdownTime.snapshot()
        val dialog = DatePickerDialog(this, { _, year, month, dayOfMonth ->
            selectedDate = LocalDate.of(year, month + 1, dayOfMonth)
            dateChosen = true
            renderDate()
            renderScheduleSummary(CountdownTime.snapshot())
        }, selectedDate.year, selectedDate.monthValue - 1, selectedDate.dayOfMonth)
        dateDialog = dialog
        dialog.setOnDismissListener {
            if (dateDialog === dialog) dateDialog = null
            dialogFocus.restore(dateButton)
        }
        dialog.datePicker.minDate = CountdownDateDomain.MIN_DATE.atStartOfDay(pickerSnapshot.zone).toInstant().toEpochMilli()
        dialog.datePicker.maxDate = CountdownDateDomain.MAX_DATE.atStartOfDay(pickerSnapshot.zone).toInstant().toEpochMilli()
        dialog.show()
    }

    private fun renderDate() {
        val locale = resources.configuration.locales[0]
        val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
        dateButton.text = selectedDate.format(formatter)
        val fullDate = selectedDate.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(locale))
        dateButton.contentDescription = getString(if (selectedCountMode == CountMode.COUNT_UP)
            R.string.count_up_start_date else R.string.field_date) + ": " + fullDate
        EditorControlIcons.apply(dateButton, EventIconPresentation.drawableRes(EventIcon.CALENDAR))
    }

    private fun showTimePicker() {
        if (editorBusy || timeDialog?.isShowing == true) return
        dialogFocus.capture(timeButton)
        val now = CountdownTime.snapshot()
        val starting = selectedTime ?: now.now.toLocalTime()
        fun accept(hour: Int, minute: Int) {
            selectedTime = LocalTime.of(hour, minute)
            selectedTimeZone = selectedTimeZone ?: now.zone
            renderTime()
            renderScheduleSummary(CountdownTime.snapshot())
        }
        val dialog = TimePickerDialog(this, { _, hour, minute ->
            accept(hour, minute)
        }, starting.hour, starting.minute,
            android.text.format.DateFormat.is24HourFormat(this))
        timeDialog = dialog
        dialog.setOnDismissListener {
            if (timeDialog === dialog) timeDialog = null
            dialogFocus.restore(timeButton)
        }
        dialog.show()

        val picker = dialog.window?.decorView?.let(::findTimePicker)
        if (picker != null) {
            val positiveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            positiveButton?.isFocusableInTouchMode = true
            positiveButton?.requestFocus()
            dialog.updateTime(starting.hour, starting.minute)
            val validatedInitialTime = picker.validateInput()
            positiveButton?.isEnabled = validatedInitialTime
            var textEdited = false
            fun watchTimeInput(view: View) {
                if (view is EditText) {
                    view.addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(
                            text: CharSequence?, start: Int, count: Int, after: Int,
                        ) = Unit
                        override fun onTextChanged(
                            text: CharSequence?, start: Int, before: Int, count: Int,
                        ) {
                            if (view.hasFocus()) textEdited = true
                        }
                        override fun afterTextChanged(text: Editable?) = Unit
                    })
                } else if (view is ViewGroup) {
                    for (index in 0 until view.childCount) {
                        watchTimeInput(view.getChildAt(index))
                    }
                }
            }
            watchTimeInput(picker)
            positiveButton?.isFocusableInTouchMode = false
            positiveButton?.setOnClickListener {
                val validBeforeFocusLoss = picker.validateInput()
                val proposed = LocalTime.of(picker.hour, picker.minute)
                if (picker.findFocus() is EditText) picker.clearFocus()
                val validAfterFocusLoss = picker.validateInput()
                if (!TimePickerCommitPolicy.canAccept(
                        proposed = proposed,
                        starting = starting,
                        initiallyValid = validatedInitialTime,
                        validBeforeFocusLoss = validBeforeFocusLoss,
                        validAfterFocusLoss = validAfterFocusLoss,
                        textEdited = textEdited,
                    )
                ) return@setOnClickListener
                accept(proposed.hour, proposed.minute)
                dialog.dismiss()
            }
        }
    }

    private fun findTimePicker(view: View): TimePicker? {
        if (view is TimePicker) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findTimePicker(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun renderTime() {
        val value = selectedTime
        if (value == null) {
            timeButton.setText(R.string.editor_add_time)
            timeButton.contentDescription = getString(R.string.editor_add_time)
            removeTimeButton.visibility = View.GONE
            return
        }
        val formatted = EventTimeText.time(this, value)
        timeButton.text = getString(R.string.editor_selected_time, formatted)
        val zone = selectedTimeZone
        val currentZone = CountdownTime.snapshot().zone
        timeButton.contentDescription = if (zone != null && zone != currentZone) {
            getString(R.string.editor_time_zone, formatted, zone.id)
        } else getString(R.string.editor_selected_time, formatted)
        removeTimeButton.visibility = View.VISIBLE
    }

    private fun share() {
        val time = selectedTime
        val zone = selectedTimeZone
        if (time != null && zone != null &&
            !CountdownValidation.isSelectableTimedOccurrence(selectedDate, time, zone)) {
            Toast.makeText(this, R.string.editor_time_dst_gap, Toast.LENGTH_LONG).show()
            return
        }
        val title = fullEditorTitle().trim()
        if (title.isEmpty()) {
            titleInput.error = getString(R.string.title_required)
            return
        }
        shareButton.isEnabled = false
        EventShareLauncher.share(
            activity = this, title = title, date = selectedDate, icon = selectedIcon,
            repeatRule = selectedRepeatRule, countMode = selectedCountMode,
            eventTime = time, eventZone = zone,
            onFinished = { shareButton.isEnabled = true },
        )
    }

    private fun remindToday(now: ZonedDateTime): LocalDate =
        selectedTimeZone?.takeIf { selectedTime != null }
            ?.let { now.withZoneSameInstant(it).toLocalDate() } ?: now.toLocalDate()

    private fun repeatLabel(repeatRule: RepeatRule): String = when (repeatRule) {
        RepeatRule.NONE -> getString(R.string.repeat_never)
        RepeatRule.WEEKLY -> getString(R.string.repeat_weekly)
        RepeatRule.MONTHLY -> getString(R.string.repeat_monthly)
        RepeatRule.YEARLY -> getString(R.string.repeat_yearly)
    }

    private fun reminderLabel(reminder: ReminderOption): String = when (reminder) {
        ReminderOption.OFF -> getString(R.string.reminder_off)
        ReminderOption.ON_DAY -> getString(R.string.reminder_on_day)
        ReminderOption.ONE_DAY -> getString(R.string.reminder_one_day)
        ReminderOption.THREE_DAYS -> getString(R.string.reminder_three_days)
        ReminderOption.SEVEN_DAYS -> getString(R.string.reminder_seven_days)
    }

    private fun save() {
        if (editorBusy) return
        if (existingEvent?.let(EventRevision::of) != session.originalRevision) {
            showDataConflict()
            return
        }
        val snapshot = CountdownTime.snapshot()
        val title = preservedLargeTitle ?: fullEditorTitle().trim()
        if (title.isEmpty()) {
            titleInput.error = getString(R.string.title_required)
            return
        }
        val previousTitle = existingEvent?.title?.trim()
        if (!CountdownValidation.isTitleWithinLimit(title) && title != previousTitle &&
            title != preservedLargeTitle?.trim()) {
            titleInput.error = getString(R.string.title_too_long, CountdownValidation.MAX_TITLE_BYTES)
            return
        }
        val chosenTime = selectedTime
        val chosenZone = selectedTimeZone
        if (chosenTime != null && chosenZone != null &&
            !CountdownValidation.isSelectableTimedOccurrence(selectedDate, chosenTime, chosenZone)) {
            Toast.makeText(this, R.string.editor_time_dst_gap, Toast.LENGTH_LONG).show()
            return
        }
        val event = CountdownEvent(
            id = existingEvent?.id ?: session.id,
            title = title,
            date = selectedDate,
            type = selectedType,
            icon = selectedIcon,
            reminder = selectedReminder,
            createdAt = existingEvent?.createdAt ?: session.createdAt,
            repeatRule = selectedRepeatRule,
            countMode = selectedCountMode,
            eventTime = selectedTime,
            eventZone = selectedTimeZone,
            subtitle = existingEvent?.subtitle.orEmpty(),
            body = existingEvent?.body.orEmpty(),
            space = existingEvent?.space
                ?: CountdownEvent.normalizeSpace(intent.getStringExtra(EXTRA_SPACE)),
        )
        val previous = existingEvent
        val revision = session.originalRevision
        val mutations = CountdownMutations(applicationContext)
        session.deleting = false
        setEditorBusy(true)
        session.operation.start { mutations.save(revision, previous, event) }
    }

    private fun confirmDelete() {
        if (editorBusy) return
        val event = existingEvent ?: return
        val revision = session.originalRevision ?: return
        AlertDialog.Builder(this)
            .setTitle(R.string.delete_title)
            .setMessage(getString(R.string.delete_message, event.title))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                val mutations = CountdownMutations(applicationContext)
                session.deleting = true
                setEditorBusy(true)
                session.operation.start { mutations.delete(event.id, revision) }
            }
            .show().also { DialogPresentation.polish(it, DialogPresentation.PositiveTone.DANGER) }
    }

    private fun consumeOperation() {
        if (!editorInitialized || isFinishing || isDestroyed) return
        setEditorBusy(session.operation.running)
        val result = session.operation.takeResult() ?: return
        result.onSuccess { mutation ->
            when (mutation) {
                CountdownMutationResult.APPLIED -> finish()
                CountdownMutationResult.CONFLICT -> showDataConflict()
            }
        }.onFailure {
            Toast.makeText(this, if (session.deleting) R.string.data_delete_failed else R.string.data_save_failed,
                Toast.LENGTH_LONG).show()
        }
    }

    private fun restoreEditorState(state: Bundle) {
        val title = state.getString(STATE_TITLE)
            ?: EditorDraftStore.read(this, state.getString(STATE_TITLE_FILE))
        title?.let(::setEditorTitle)
        if (title == null && state.containsKey(STATE_TITLE_FILE)) {
            Toast.makeText(this, R.string.data_error_title, Toast.LENGTH_LONG).show()
        }
        if (state.containsKey(STATE_TITLE_SELECTION_START)) {
            titleInput.setSelection(state.getInt(STATE_TITLE_SELECTION_START).coerceIn(0, titleInput.length()),
                state.getInt(STATE_TITLE_SELECTION_END).coerceIn(0, titleInput.length()))
        }
        state.getString(STATE_DATE)?.let { raw ->
            runCatching { LocalDate.parse(raw) }.getOrNull()?.let { selectedDate = it }
        }
        selectedTime = state.getString(STATE_TIME)?.let { value ->
            runCatching { LocalTime.parse(value) }.getOrNull()
        }
        selectedTimeZone = state.getString(STATE_TIME_ZONE)?.let { value ->
            runCatching { ZoneId.of(value) }.getOrNull()
        }
        if (selectedTime == null || selectedTimeZone == null) {
            selectedTime = null
            selectedTimeZone = null
        }
        renderTime()
        state.getString(STATE_TYPE)?.let { raw ->
            EventType.entries.firstOrNull { it.name == raw }?.let { selectedType = it }
        }
        state.getString(STATE_ICON)?.let { raw ->
            EventIcon.entries.firstOrNull { it.name == raw }?.let { selectedIcon = it }
        }
        state.getString(STATE_REPEAT_RULE)?.let { raw ->
            RepeatRule.entries.firstOrNull { it.name == raw }?.let { selectedRepeatRule = it }
        }
        state.getString(STATE_REMINDER)?.let { raw ->
            ReminderOption.entries.firstOrNull { it.name == raw }?.let { selectedReminder = it }
        }
        state.getString(STATE_COUNT_MODE)?.let { raw ->
            CountMode.entries.firstOrNull { it.name == raw }?.let { selectedCountMode = it }
        }
        selectedPreset = state.getString(STATE_PRESET)?.let { raw ->
            CountUpPreset.entries.firstOrNull { it.name == raw && it.type == selectedType }
        } ?: CountUpPreset.forStoredType(selectedType)
        dateChosen = state.getBoolean(STATE_DATE_CHOSEN, state.containsKey(STATE_DATE))
    }

    private fun showDataConflict() {
        AlertDialog.Builder(this)
            .setTitle(R.string.data_conflict_title)
            .setMessage(R.string.data_conflict_message)
            .setNegativeButton(R.string.data_conflict_keep_editing, null)
            .setPositiveButton(R.string.data_conflict_reload) { _, _ ->
                pendingEditorState = null
                session.initialized = false
                editorInitialized = false
                titleInput.filters = emptyArray()
                setEditorBusy(true)
                loadEditorData(null)
            }
            .show().also { DialogPresentation.polish(it) }
    }

    /** Limits newly entered title text by UTF-8 bytes, without splitting surrogate pairs. */
    private fun titleByteLimitFilter(): InputFilter = InputFilter { source, start, end, dest, dstart, dend ->
        val remaining = CountdownValidation.MAX_TITLE_BYTES -
            dest.subSequence(0, dstart).toString().toByteArray(Charsets.UTF_8).size -
            dest.subSequence(dend, dest.length).toString().toByteArray(Charsets.UTF_8).size
        if (remaining < 0) return@InputFilter ""

        var usedBytes = 0
        var index = start
        while (index < end) {
            val next = index + Character.charCount(Character.codePointAt(source, index))
            val bytes = source.subSequence(index, next).toString().toByteArray(Charsets.UTF_8).size
            if (usedBytes + bytes > remaining) break
            usedBytes += bytes
            index = next
        }
        if (index == end) null else source.subSequence(start, index)
    }

    /**
     * Android text layout cannot safely render historical megabyte-scale titles.
     * Keep the original outside EditText and make replacement an explicit action.
     */
    internal fun setEditorTitle(value: String) {
        preservedLargeTitle = value.takeIf {
            it.toByteArray(Charsets.UTF_8).size > CountdownValidation.MAX_TITLE_BYTES
        }
        titleInput.setText(
            if (preservedLargeTitle != null) EventTransport.preview(value, minOf(160, CountdownValidation.MAX_TITLE_LENGTH))
            else value,
        )
        renderOversizedTitleState()
    }

    internal fun fullEditorTitle(): String = preservedLargeTitle ?: titleInput.text.toString()

    private fun renderOversizedTitleState() {
        if (!::oversizedTitleNotice.isInitialized || !::replaceOversizedTitleButton.isInitialized) return
        val isOversized = preservedLargeTitle != null
        oversizedTitleNotice.visibility = if (isOversized) View.VISIBLE else View.GONE
        replaceOversizedTitleButton.visibility = if (isOversized) View.VISIBLE else View.GONE
        titleInput.isEnabled = !editorBusy && !isOversized
        replaceOversizedTitleButton.isEnabled = !editorBusy
    }

    private fun setEditorBusy(busy: Boolean) {
        editorBusy = busy
        setViewTreeEnabled(editorRoot, !busy)
        if (::titleInput.isInitialized) renderOversizedTitleState()
    }

    private fun setViewTreeEnabled(view: View, enabled: Boolean) {
        view.isEnabled = enabled
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) setViewTreeEnabled(view.getChildAt(index), enabled)
        }
    }

    private fun renderScheduleSummary(snapshot: CountdownTimeSnapshot) {
        if (selectedCountMode == CountMode.COUNT_UP) {
            scheduleSummary.setText(R.string.count_up_explanation)
            scheduleSummary.visibility = View.VISIBLE
            return
        }
        val lines = mutableListOf<String>()
        val locale = resources.configuration.locales[0]
        val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
        if (selectedRepeatRule != RepeatRule.NONE) {
            val occurrence = EditorSchedulePolicy.nextOccurrenceDate(
                selectedDate, selectedRepeatRule, selectedTime, selectedTimeZone, snapshot.now,
            )
            lines += getString(R.string.schedule_next_occurrence, occurrence.format(formatter),
                repeatLabel(selectedRepeatRule).lowercase(locale))
        }
        val time = selectedTime
        val zone = selectedTimeZone
        if (selectedReminder != ReminderOption.OFF && time != null && zone != null) {
            lines += getString(R.string.schedule_reminder_rule_timed,
                reminderLabel(selectedReminder), EventTimeText.time(this, time), zone.id)
        } else {
            val today = remindToday(snapshot.now)
            ArrivalNotificationPolicy.scheduledDate(
                selectedDate, selectedRepeatRule, selectedReminder, today,
            )?.let { date ->
                lines += getString(R.string.schedule_next_reminder, date.format(formatter))
            }
        }
        if (selectedRepeatRule == RepeatRule.MONTHLY && selectedDate.dayOfMonth >= 29) {
            lines += getString(R.string.schedule_month_end_note)
        }
        if (selectedRepeatRule == RepeatRule.YEARLY && selectedDate.monthValue == 2 && selectedDate.dayOfMonth == 29) {
            lines += getString(R.string.schedule_leap_day_note)
        }
        scheduleSummary.text = lines.joinToString("\n")
        scheduleSummary.visibility = if (lines.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun registerBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || backCallback != null) return
        val callback = OnBackInvokedCallback { handleBackRequest() }
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        backCallback = callback
    }

    private fun unregisterBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        backCallback?.let(onBackInvokedDispatcher::unregisterOnBackInvokedCallback)
        backCallback = null
    }

    private fun handleBackRequest() {
        if (editorBusy) return
        if (!editorInitialized || session.baselineRevision == currentDraft().revision()) {
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.unsaved_changes_title)
            .setMessage(R.string.unsaved_changes_message)
            .setNegativeButton(R.string.data_conflict_keep_editing, null)
            .setPositiveButton(R.string.unsaved_changes_discard) { _, _ -> finish() }
            .show().also { DialogPresentation.polish(it, DialogPresentation.PositiveTone.DANGER) }
    }

    private fun currentDraft(): EditorDraft = EditorDraft(
        title = fullEditorTitle(), date = selectedDate, type = selectedType, icon = selectedIcon,
        repeatRule = selectedRepeatRule, reminder = selectedReminder, countMode = selectedCountMode,
        time = selectedTime, zone = selectedTimeZone,
    )

    private data class EditorDraft(
        val title: String, val date: LocalDate, val type: EventType, val icon: EventIcon,
        val repeatRule: RepeatRule, val reminder: ReminderOption, val countMode: CountMode,
        val time: LocalTime?, val zone: ZoneId?,
    ) {
        fun revision(): String = EventRevision.ofFields(title, date.toString(), type.name,
            icon.name, repeatRule.name, reminder.name, countMode.name,
            time?.toString() ?: "", zone?.id ?: "")
    }

    private class EditorSession(state: Bundle?) {
        val id: String = state?.getString("draft_id") ?: UUID.randomUUID().toString()
        val createdAt: Instant = state?.getString("draft_created")?.let(Instant::parse) ?: Instant.now()
        var initialized = state?.getBoolean("basis_initialized") ?: false
        var originalRevision = state?.getString("original_revision")
        var baselineRevision = state?.getString("baseline_revision")
        var deleting = state?.getBoolean("deleting") ?: false
        val operation = RetainedOperation<CountdownMutationResult>()
        fun writeState(state: Bundle) {
            state.putString("draft_id", id)
            state.putString("draft_created", createdAt.toString())
            state.putBoolean("basis_initialized", initialized)
            state.putString("original_revision", originalRevision)
            state.putString("baseline_revision", baselineRevision)
            state.putBoolean("deleting", deleting)
        }
    }

    companion object {
        const val EXTRA_EVENT_ID = "event_id"
        const val EXTRA_DUPLICATE_EVENT_ID = "duplicate_event_id"
        const val EXTRA_SOURCE_REVISION = "source_revision"
        const val EXTRA_SPACE = "event_space"
        private const val STATE_TITLE = "editor_title"
        private const val STATE_TITLE_FILE = "editor_title_file"
        private const val STATE_TITLE_SELECTION_START = "editor_title_selection_start"
        private const val STATE_TITLE_SELECTION_END = "editor_title_selection_end"
        private const val STATE_DATE = "editor_date"
        private const val STATE_TIME = "editor_time"
        private const val STATE_TIME_ZONE = "editor_time_zone"
        private const val STATE_TYPE = "editor_type"
        private const val STATE_ICON = "editor_icon"
        private const val STATE_REPEAT_RULE = "editor_repeat_rule"
        private const val STATE_REMINDER = "editor_reminder"
        private const val STATE_COUNT_MODE = "editor_count_mode"
        private const val STATE_PRESET = "editor_creation_preset"
        private const val STATE_DATE_CHOSEN = "editor_date_chosen"
    }
}
