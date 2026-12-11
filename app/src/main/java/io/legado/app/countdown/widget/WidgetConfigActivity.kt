package io.legado.app.countdown.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ListView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import io.legado.app.R
import io.legado.app.countdown.countdown.CountdownEventOrder
import io.legado.app.countdown.countdown.EventCountResolver
import io.legado.app.countdown.countdown.CountdownTime
import io.legado.app.countdown.countdown.CountdownTimeSnapshot
import io.legado.app.countdown.data.CountdownDataProblem
import io.legado.app.countdown.data.CountdownIo
import io.legado.app.countdown.data.CountdownLoadResult
import io.legado.app.countdown.data.CountdownRepository
import io.legado.app.countdown.data.EventTransport
import io.legado.app.countdown.model.CountMode
import io.legado.app.countdown.model.CountdownEvent
import io.legado.app.countdown.ui.BaseActivity
import io.legado.app.countdown.ui.EditorActivity
import io.legado.app.countdown.ui.EventCountText
import io.legado.app.countdown.ui.InsetUtils
import io.legado.app.countdown.ui.SimpleItemSelectedListener
import io.legado.app.countdown.ui.TemporalInvalidationController
import java.time.LocalDate

class WidgetConfigActivity : BaseActivity() {
    private lateinit var repository: CountdownRepository
    private lateinit var header: View
    private lateinit var footer: View
    private var restoredListState: android.os.Parcelable? = null
    private lateinit var eventList: ListView
    private lateinit var emptyState: TextView
    private lateinit var appearanceSpinner: Spinner
    private lateinit var backgroundSpinner: Spinner
    private lateinit var previewController: WidgetPreviewController
    private lateinit var saveButton: Button
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var events: List<CountdownEvent> = emptyList()
    private var selectedEventId: String? = null
    private var selectedMode: WidgetEventSelection = WidgetEventSelection.FIXED
    private var isNewWidget = false
    private lateinit var temporalInvalidationController: TemporalInvalidationController
    private var loadGeneration = 0
    private var loading = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)

        appWidgetId = intent.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID,
        )
        val manager = AppWidgetManager.getInstance(applicationContext)
        val provider = ComponentName(applicationContext, CountdownWidgetProvider::class.java)
        if (!WidgetInstanceValidator.isOwnedBy(manager, appWidgetId, provider)) {
            finish()
            return
        }

        setContentView(R.layout.activity_widget_config)
        InsetUtils.applySystemBarPadding(findViewById(R.id.widgetConfigRoot))

        repository = CountdownRepository(this)
        temporalInvalidationController = TemporalInvalidationController(this) { snapshot ->
            reloadEvents(snapshot)
        }
        eventList = findViewById(R.id.widgetEventList)
        eventList.setItemsCanFocus(true)
        header = layoutInflater.inflate(R.layout.widget_config_header, eventList, false)
        footer = layoutInflater.inflate(R.layout.widget_config_footer, eventList, false)
        eventList.addHeaderView(header, null, false)
        eventList.addFooterView(footer, null, false)
        @Suppress("DEPRECATION")
        val listState: android.os.Parcelable? = savedInstanceState?.getParcelable(STATE_LIST)
        restoredListState = listState
        emptyState = control(R.id.widgetEmptyState)
        appearanceSpinner = control(R.id.widgetAppearanceSpinner)
        backgroundSpinner = control(R.id.widgetBackgroundSpinner)
        previewController = WidgetPreviewController(
            context = this,
            container = control(R.id.widgetPreviewContainer),
            frame = control(R.id.widgetPreviewFrame),
        )
        saveButton = control(R.id.widgetSaveButton)
        setSaveEnabled(false)

        appearanceSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            listOf(
                getString(R.string.widget_appearance_system),
                getString(R.string.widget_appearance_light),
                getString(R.string.widget_appearance_dark),
            ),
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        backgroundSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            listOf(
                getString(R.string.widget_background_classic),
                getString(R.string.widget_background_mist),
                getString(R.string.widget_background_horizon),
                getString(R.string.widget_background_forest),
                getString(R.string.widget_background_sunset),
                getString(R.string.widget_background_pulse),
                getString(R.string.widget_background_breeze),
                getString(R.string.widget_background_ember),
                getString(R.string.widget_background_six),
            ),
        ).apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        val existing = WidgetPreferences(applicationContext).get(appWidgetId)
        isNewWidget = existing == null
        val existingStyle = existing?.let { configuration ->
            WidgetStyleSelection(
                appearance = configuration.appearance,
                background = configuration.background,
            )
        }
        val defaults = WidgetDefaultsPreferences(applicationContext).get()
        val baselineStyle = WidgetStyleSelectionResolver.initial(
            existing = existingStyle,
            defaults = defaults,
        )

        if (savedInstanceState == null) {
            selectedEventId = existing?.eventId
            selectedMode = existing?.eventSelection ?: WidgetEventSelection.FIXED
        } else {
            selectedEventId = savedInstanceState.getString(STATE_EVENT_ID)
            selectedMode = enumValueOrDefault(
                savedInstanceState.getString(STATE_SELECTION_MODE),
                WidgetEventSelection.entries,
                existing?.eventSelection ?: WidgetEventSelection.FIXED,
            )
        }

        val initialStyle = if (savedInstanceState == null) {
            baselineStyle
        } else {
            WidgetStyleSelectionResolver.restore(
                baseline = baselineStyle,
                appearanceName = savedInstanceState.getString(STATE_APPEARANCE),
                backgroundName = savedInstanceState.getString(STATE_BACKGROUND),
            )
        }
        appearanceSpinner.setSelection(WidgetAppearance.entries.indexOf(initialStyle.appearance))
        backgroundSpinner.setSelection(WidgetBackground.entries.indexOf(initialStyle.background))

        val styleListener = SimpleItemSelectedListener { updateStylePreview() }
        appearanceSpinner.onItemSelectedListener = styleListener
        backgroundSpinner.onItemSelectedListener = SimpleItemSelectedListener { updateStylePreview() }
        updateStylePreview()

        eventList.choiceMode = ListView.CHOICE_MODE_SINGLE
        eventList.setOnItemClickListener { _, _, position, _ ->
            if (loading) return@setOnItemClickListener
            val index = position - eventList.headerViewsCount
            if (index !in 0..events.size) return@setOnItemClickListener
            if (index == 0) {
                selectedMode = WidgetEventSelection.NEXT
                selectedEventId = null
            } else {
                selectedMode = WidgetEventSelection.FIXED
                selectedEventId = events[index - 1].id
            }
            updateContentPreview(CountdownTime.snapshot().today)
            setSaveEnabled(true)
        }

        control<Button>(R.id.widgetCreateButton).setOnClickListener {
            startActivity(Intent(this, EditorActivity::class.java))
        }
        saveButton.setOnClickListener { saveConfiguration() }
    }

    override fun onResume() {
        super.onResume()
        if (::repository.isInitialized) {
            val snapshot = CountdownTime.snapshot()
            temporalInvalidationController.start(snapshot)
            reloadEvents(snapshot)
        }
    }

    override fun onPause() {
        if (::temporalInvalidationController.isInitialized) {
            temporalInvalidationController.stop()
        }
        loadGeneration += 1
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (!::appearanceSpinner.isInitialized) { super.onSaveInstanceState(outState); return }
        outState.putParcelable(STATE_LIST, eventList.onSaveInstanceState())
        outState.putString(STATE_EVENT_ID, selectedEventId?.let(EventTransport::wireId))
        outState.putString(STATE_SELECTION_MODE, selectedMode.name)
        WidgetAppearance.entries.getOrNull(appearanceSpinner.selectedItemPosition)?.let {
            outState.putString(STATE_APPEARANCE, it.name)
        }
        WidgetBackground.entries.getOrNull(backgroundSpinner.selectedItemPosition)?.let {
            outState.putString(STATE_BACKGROUND, it.name)
        }
        super.onSaveInstanceState(outState)
    }

    private fun reloadEvents(snapshot: CountdownTimeSnapshot = CountdownTime.snapshot()) {
        if (restoredListState == null && eventList.adapter != null) {
            restoredListState = eventList.onSaveInstanceState()
        }
        val generation = ++loadGeneration
        loading = true
        setSaveEnabled(false)

        CountdownIo.submit(
            task = { repository.loadResult() },
            onComplete = { result ->
                if (generation != loadGeneration || isFinishing || isDestroyed) return@submit
                renderEvents(
                    result.getOrElse { CountdownLoadResult.Failure(CountdownDataProblem.CORRUPT) },
                    snapshot.today,
                )
            },
        )
    }

    private fun renderEvents(result: CountdownLoadResult, today: LocalDate) {
        loading = false
        if (result is CountdownLoadResult.Failure) {
            events = emptyList()
            eventList.adapter = ArrayAdapter<String>(this, R.layout.item_widget_event, android.R.id.text1, emptyList())
            emptyState.setText(
                if (result.problem == CountdownDataProblem.UNSUPPORTED_SCHEMA) {
                    R.string.widget_data_newer_version
                } else {
                    R.string.widget_data_error
                },
            )
            emptyState.visibility = View.VISIBLE
            setSaveEnabled(false)
            updateContentPreview(today)
            return
        }

        events = CountdownEventOrder.sortedForDisplay((result as CountdownLoadResult.Success).events, today)
        selectedEventId = EventTransport.resolve(events, selectedEventId)?.id
        val labels = buildList {
            add(getString(R.string.widget_next_countdown))
            addAll(events.map { event ->
                val value = EventCountResolver.resolve(event, today)
                getString(
                    if (event.countMode == CountMode.COUNT_UP) R.string.widget_count_up_option else R.string.widget_event_option,
                    EventTransport.preview(event.title),
                    EventCountText.date(this@WidgetConfigActivity, value.displayDate, event.countMode),
                )
            })
        }
        eventList.adapter = ArrayAdapter(this, R.layout.item_widget_event, android.R.id.text1, labels)
        eventList.isEnabled = true
        emptyState.visibility = View.GONE
        eventList.visibility = View.VISIBLE
        restoredListState?.let { eventList.onRestoreInstanceState(it) }
        restoredListState = null
        // Restored row indices may refer to different events after a reload.
        eventList.clearChoices()

        val selectedIndex = when (selectedMode) {
            WidgetEventSelection.NEXT -> 0
            WidgetEventSelection.FIXED -> events.indexOfFirst { it.id == selectedEventId }.let { index ->
                if (index >= 0) index + 1 else -1
            }
        }
        if (selectedIndex >= 0) {
            eventList.setItemChecked(selectedIndex + eventList.headerViewsCount, true)
            setSaveEnabled(true)
        } else {
            selectedEventId = null
            setSaveEnabled(false)
        }
        updateContentPreview(today)
    }

    private fun <T : View> control(id: Int): T = header.findViewById<T>(id) ?: footer.findViewById(id)

    private fun updateStylePreview() {
        if (!::previewController.isInitialized) return
        val selection = WidgetStyleSelection(
            appearance = WidgetAppearance.entries.getOrElse(appearanceSpinner.selectedItemPosition) {
                WidgetAppearance.SYSTEM
            },
            background = WidgetBackground.entries.getOrElse(backgroundSpinner.selectedItemPosition) {
                WidgetBackground.CLASSIC
            },
        )
        control<TextView>(R.id.widgetStyleSummary).text = getString(
            R.string.widget_style_summary,
            getString(WidgetStyleLabels.background(selection.background)),
            getString(WidgetStyleLabels.appearance(selection.appearance)),
        )
        previewController.renderStyle(selection, previewDimensions())
        updateContentPreview(CountdownTime.snapshot().today)
    }

    private fun previewDimensions(): WidgetPreviewDimensions {
        val options = AppWidgetManager.getInstance(applicationContext).getAppWidgetOptions(appWidgetId)
        val fallback = WidgetPreviewSizing.representative(WidgetSize.STANDARD)
        val widthDp = options
            .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, fallback.widthDp)
            .takeIf { it > 0 } ?: fallback.widthDp
        val heightDp = options
            .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, fallback.heightDp)
            .takeIf { it > 0 } ?: fallback.heightDp
        return WidgetPreviewDimensions(widthDp, heightDp)
    }

    private fun updateContentPreview(today: LocalDate = CountdownTime.snapshot().today) {
        if (!::previewController.isInitialized) return
        val event = WidgetEventResolver.resolve(
            selection = selectedMode,
            eventId = selectedEventId,
            events = events,
            today = today,
        )
        if (event != null) {
            previewController.renderEvent(WidgetEventContentFactory.from(event, today))
            return
        }
        previewController.renderPlaceholder(
            title = getString(
                if (selectedMode == WidgetEventSelection.NEXT) R.string.widget_no_upcoming else R.string.widget_select_event,
            ),
            unit = getString(R.string.widget_tap_to_configure),
            countText = getString(R.string.widget_preview_value),
        )
    }

    private fun setSaveEnabled(enabled: Boolean) {
        saveButton.isEnabled = enabled
        saveButton.alpha = if (enabled) 1f else 0.45f
    }

    private fun saveConfiguration() {
        if (selectedMode == WidgetEventSelection.FIXED && selectedEventId == null) return
        val appContext = applicationContext
        val manager = AppWidgetManager.getInstance(appContext)
        val provider = ComponentName(appContext, CountdownWidgetProvider::class.java)
        if (!WidgetInstanceValidator.isOwnedBy(manager, appWidgetId, provider)) {
            Toast.makeText(this, R.string.widget_instance_unavailable, Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        val appearance = WidgetAppearance.entries[appearanceSpinner.selectedItemPosition]
        val background = WidgetBackground.entries[backgroundSpinner.selectedItemPosition]
        val style = WidgetStyleSelection(appearance = appearance, background = background)
        WidgetPreferences(applicationContext).save(
            appWidgetId = appWidgetId,
            eventId = selectedEventId,
            appearance = appearance,
            background = background,
            eventSelection = selectedMode,
        )
        if (isNewWidget) WidgetDefaultsPreferences(applicationContext).save(style)
        val snapshot = CountdownTime.snapshot()
        CountdownIo.execute {
            runCatching { CountdownWidgetProvider.updateWidget(appContext, manager, appWidgetId, snapshot) }
            runCatching { WidgetUpdateScheduler.ensureScheduled(appContext, snapshot) }
        }
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        finish()
    }

    private fun <T : Enum<T>> enumValueOrDefault(name: String?, values: List<T>, default: T): T =
        values.firstOrNull { it.name == name } ?: default

    private companion object {
        const val STATE_LIST = "event_list_state"
        const val STATE_EVENT_ID = "selected_event_id"
        const val STATE_SELECTION_MODE = "selected_mode"
        const val STATE_APPEARANCE = "selected_appearance"
        const val STATE_BACKGROUND = "selected_background"
    }
}
