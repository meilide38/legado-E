package io.legado.app.countdown.ui

import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.Button
import android.widget.ListView
import android.widget.TextView
import io.legado.app.R
import io.legado.app.constant.PreferKey
import io.legado.app.service.WebService
import io.legado.app.ui.browser.WebViewActivity
import io.legado.app.utils.getPrefInt
import splitties.init.appCtx
import io.legado.app.countdown.backup.AutoBackupScheduler
import io.legado.app.countdown.countdown.CountdownEventOrder
import io.legado.app.countdown.countdown.CountdownTime
import io.legado.app.countdown.countdown.CountdownTimeSnapshot
import io.legado.app.countdown.data.CountdownDataProblem
import io.legado.app.countdown.sync.CountdownSync
import io.legado.app.countdown.data.CountdownIo
import io.legado.app.countdown.data.CountdownLoadResult
import io.legado.app.countdown.data.CountdownRepository
import io.legado.app.countdown.data.EventTransport
import io.legado.app.countdown.model.CountdownEvent
import io.legado.app.countdown.notification.ArrivalNotificationScheduler
import io.legado.app.countdown.notification.ArrivalNotifier
import io.legado.app.countdown.widget.CountdownWidgetProvider
import io.legado.app.countdown.widget.TimeWidgetProvider
import io.legado.app.countdown.widget.WidgetPinSetupActivity
import io.legado.app.countdown.widget.WidgetUpdateScheduler
import java.time.LocalDate
import android.widget.Toast
import io.legado.app.countdown.webdav.WebDavBackupEngine
import io.legado.app.countdown.webdav.WebDavClient
import io.legado.app.countdown.webdav.WebDavStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : BaseActivity() {
    private lateinit var repository: CountdownRepository
    private lateinit var adapter: CountdownEventAdapter
    private lateinit var eventActions: HomeEventActions
    private lateinit var countdownList: ListView
    private lateinit var emptyState: View
    private lateinit var emptyStateIcon: View
    private lateinit var emptyTitle: TextView
    private lateinit var emptyDescription: TextView
    private lateinit var addCountdownButton: Button
    private lateinit var languageButton: Button
    private lateinit var languageChooser: LanguageChooser
    private var webDavBusy = false
    private lateinit var renderedLanguage: String
    private var restoreLanguageFocus = false
    private var restoreLanguageAccessibilityFocus = false
    private lateinit var temporalInvalidationController: TemporalInvalidationController
    private lateinit var searchInput: EditText
    private var allEvents: List<CountdownEvent> = emptyList()
    private var renderedToday: LocalDate = LocalDate.now()
    private var searchQuery: String = ""
    private var loadGeneration = 0
    private val clockHandler = Handler(Looper.getMainLooper())
    private var clockVisible = false
    private val clockTick = object : Runnable {
        override fun run() {
            if (!clockVisible || isFinishing || isDestroyed) return
            if (adapter.hasTimedEvents()) {
                adapter.tickVisible(countdownList, CountdownTime.snapshot().now)
                clockHandler.postDelayed(this, 1_000L)
            }
        }
    }

    private fun scheduleClockTick() {
        clockHandler.removeCallbacks(clockTick)
        if (clockVisible && adapter.hasTimedEvents()) {
            clockHandler.postDelayed(clockTick, 1_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.countdown_activity_main)
        InsetUtils.applySystemBarPadding(findViewById(R.id.mainRoot))

        repository = CountdownRepository(this)
        eventActions = HomeEventActions(this,
            lastNonConfigurationInstance as? HomeEventActions.Session ?: HomeEventActions.Session(),
            ::openEditor, ::openWidgetPinSetup,
        ) { refreshTemporalState(CountdownTime.snapshot()) }
        adapter = CountdownEventAdapter(this, ::openWidgetPinSetup, ::openEditor, eventActions::show)
        countdownList = findViewById(R.id.countdownList)
        emptyState = findViewById(R.id.emptyState)
        emptyStateIcon = findViewById(R.id.emptyStateIcon)
        emptyTitle = findViewById(R.id.emptyTitle)
        emptyDescription = findViewById(R.id.emptyDescription)
        addCountdownButton = findViewById(R.id.addCountdownButton)
        languageButton = findViewById(R.id.languageButton)
        languageChooser = LanguageChooser(this, languageButton)
        renderedLanguage = LanguageManager.currentLanguageTag(this)
        restoreLanguageFocus = savedInstanceState?.getBoolean(STATE_LANGUAGE_FOCUS) ?: false
        restoreLanguageAccessibilityFocus = savedInstanceState?.getBoolean(STATE_LANGUAGE_ACCESSIBILITY_FOCUS) ?: false
        temporalInvalidationController = TemporalInvalidationController(this, ::refreshTemporalState)

        searchInput = findViewById(R.id.homeSearchInput)
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: Editable?) {
                searchQuery = text?.toString().orEmpty()
                applyView()
            }
        })
        countdownList.adapter = adapter
        countdownList.emptyView = emptyState
        countdownList.setOnItemClickListener { _, _, position, _ -> openEditor(adapter.getItem(position)) }
        countdownList.setOnItemLongClickListener { _, _, position, _ ->
            openWidgetPinSetup(adapter.getItem(position))
            true
        }
        addCountdownButton.setOnClickListener {
            startActivity(Intent(this, EditorActivity::class.java))
        }
        findViewById<Button>(R.id.openDiaryButton).setOnClickListener { openDiary() }
        findViewById<View>(R.id.themeButton).setOnClickListener { showThemePicker() }
        findViewById<View>(R.id.aboutButton).setOnClickListener {
            startActivity(Intent(this, AboutActivity::class.java))
        }
        findViewById<View>(R.id.webdavHomeUpload).setOnClickListener { uploadWebDavBackup() }
        findViewById<View>(R.id.webdavHomeRestore).setOnClickListener { restoreWebDavBackup() }
    }

    override fun onRetainNonConfigurationInstance(): Any = eventActions.session

    override fun onResume() {
        super.onResume()
        clockVisible = true
        if (LanguageManager.currentLanguageTag(this) != renderedLanguage) {
            recreate()
            return
        }
        runCatching { AutoBackupScheduler.ensureScheduled(applicationContext) }
        val snapshot = CountdownTime.snapshot()
        temporalInvalidationController.start(snapshot)
        refreshTemporalState(snapshot)
        eventActions.resume()
        languageChooser.render()
        renderThemeButton()
        renderWebDavHome()
        // 每次回到倒数日页面静默拉取一次，保证换设备后立刻看到最新数据。
        if (CountdownSync.isAvailable() && !CountdownSync.isBusy()) {
            webDavBusy = true
            renderWebDavHome()
            CountdownSync.requestSync(this) { result ->
                webDavBusy = false
                if (isFinishing || isDestroyed) return@requestSync
                if (result?.isSuccess == true) {
                    refreshTemporalState(CountdownTime.snapshot())
                }
                renderWebDavHome()
            }
        }
        if (restoreLanguageFocus || restoreLanguageAccessibilityFocus) {
            languageButton.requestFocus()
            if (restoreLanguageAccessibilityFocus) {
                languageButton.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
            }
            restoreLanguageFocus = false
            restoreLanguageAccessibilityFocus = false
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_LANGUAGE_FOCUS, languageButton.hasFocus())
        outState.putBoolean(STATE_LANGUAGE_ACCESSIBILITY_FOCUS, languageButton.isAccessibilityFocused)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        clockVisible = false
        clockHandler.removeCallbacks(clockTick)
        eventActions.pause()
        temporalInvalidationController.stop()
        loadGeneration += 1
        super.onPause()
    }

    override fun onDestroy() {
        eventActions.close()
        languageChooser.dismiss()
        super.onDestroy()
    }

    private fun refreshTemporalState(snapshot: CountdownTimeSnapshot) {
        val generation = ++loadGeneration
        setAddEnabled(false)
        countdownList.isEnabled = false
        val context = applicationContext

        CountdownIo.submit(
            task = {
                val result = repository.loadResult()
                if (result is CountdownLoadResult.Success) {
                    ArrivalNotifier.reconcileVisibleNotifications(context, result.events, snapshot)
                }
                result
            },
            onComplete = { result ->
                if (generation != loadGeneration || isFinishing || isDestroyed) return@submit
                renderData(
                    result.getOrElse { CountdownLoadResult.Failure(CountdownDataProblem.CORRUPT) },
                    snapshot.today,
                )
            },
        )

        CountdownIo.execute {
            runCatching { CountdownWidgetProvider.updateAllWidgets(context, snapshot) }
            runCatching { TimeWidgetProvider.updateAllWidgets(context, snapshot) }
            runCatching { WidgetUpdateScheduler.ensureScheduled(context, snapshot) }
            runCatching { ArrivalNotificationScheduler.ensureScheduled(context, snapshot) }
        }
    }

    private fun renderData(result: CountdownLoadResult, today: LocalDate) {
        when (result) {
            is CountdownLoadResult.Success -> {
                eventActions.reconcileUndo(result.events)
                allEvents = result.events
                renderedToday = today
                countdownList.isEnabled = true
                setAddEnabled(true)
                applyView()
            }
            is CountdownLoadResult.Failure -> {
                allEvents = emptyList()
                renderedToday = today
                adapter.submit(emptyList(), today)
                clockHandler.removeCallbacks(clockTick)
                emptyStateIcon.visibility = View.GONE
                if (result.problem == CountdownDataProblem.UNSUPPORTED_SCHEMA) {
                    emptyTitle.setText(R.string.data_newer_version_title)
                    emptyDescription.setText(R.string.data_newer_version_description)
                } else {
                    emptyTitle.setText(R.string.data_error_title)
                    emptyDescription.setText(R.string.data_error_description)
                }
                countdownList.isEnabled = false
                setAddEnabled(false)
            }
        }
    }

    /** Re-applies the active search text to the loaded events. */
    private fun applyView() {
        val needle = searchQuery.trim()
        val visible = allEvents.filter { event ->
            needle.isEmpty() || event.title.contains(needle, ignoreCase = true)
        }
        adapter.submit(CountdownEventOrder.sortedForDisplay(visible, renderedToday), renderedToday)
        if (allEvents.isNotEmpty()) {
            if (visible.isEmpty() && needle.isNotEmpty()) {
                emptyStateIcon.visibility = View.GONE
                emptyTitle.setText(R.string.home_no_match_title)
                emptyDescription.setText(R.string.home_no_match_description)
            } else {
                emptyStateIcon.visibility = View.VISIBLE
                emptyTitle.setText(R.string.empty_title)
                emptyDescription.setText(R.string.empty_description)
            }
        }
        scheduleClockTick()
    }

    private fun openDiary() {
        val configuredPort = appCtx.getPrefInt(PreferKey.webPort, 1122)
        val port = configuredPort.takeIf { it in 1024..65530 } ?: 1122
        val openPage = {
            if (!isFinishing && !isDestroyed) {
                startActivity(
                    Intent(this, WebViewActivity::class.java)
                        .putExtra("url", "http://127.0.0.1:$port/vue/index.html#/diary")
                        .putExtra("title", "笔记"),
                )
            }
        }
        if (WebService.isRun) {
            openPage()
        } else {
            WebService.start(this)
            clockHandler.postDelayed(openPage, 600L)
        }
    }

    private fun openEditor(event: CountdownEvent) {
        startActivity(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_EVENT_ID, EventTransport.wireId(event.id)))
    }

    private fun openWidgetPinSetup(event: CountdownEvent) {
        startActivity(
            Intent(this, WidgetPinSetupActivity::class.java)
                .putExtra(WidgetPinSetupActivity.EXTRA_EVENT_ID, EventTransport.wireId(event.id)),
        )
    }

    private fun setAddEnabled(enabled: Boolean) {
        addCountdownButton.isEnabled = enabled
        addCountdownButton.alpha = if (enabled) 1f else 0.45f
    }

    private fun openWebDavSettings() {
        startActivity(
            Intent(this, io.legado.app.ui.config.ConfigActivity::class.java)
                .putExtra("configTag", io.legado.app.ui.config.ConfigTag.BACKUP_CONFIG),
        )
    }

    /** Upload only: never pull or overwrite local data as a side effect. */
    private fun uploadWebDavBackup() {
        if (webDavBusy) return
        if (runCatching { WebDavStore.read(applicationContext).config == null }.getOrDefault(true)) {
            Toast.makeText(this, R.string.countdown_sync_need_webdav, Toast.LENGTH_LONG).show()
            return
        }
        webDavBusy = true
        renderWebDavHome()
        CountdownIo.submitDocument(
            task = { WebDavBackupEngine.backupNow(applicationContext) },
            onComplete = { result ->
                webDavBusy = false
                if (isFinishing || isDestroyed) return@submitDocument
                result.fold(
                    onSuccess = { Toast.makeText(this, R.string.webdav_uploaded, Toast.LENGTH_SHORT).show() },
                    onFailure = { error -> Toast.makeText(this, webDavErrorMessage(error), Toast.LENGTH_LONG).show() },
                )
                renderWebDavHome()
            },
        )
    }

    /** Download and validate first; replace local events only after explicit confirmation. */
    private fun restoreWebDavBackup() {
        if (webDavBusy) return
        if (runCatching { WebDavStore.read(applicationContext).config == null }.getOrDefault(true)) {
            Toast.makeText(this, R.string.countdown_sync_need_webdav, Toast.LENGTH_LONG).show()
            return
        }
        webDavBusy = true
        renderWebDavHome()
        CountdownIo.submitDocument(
            task = {
                val payload = WebDavBackupEngine.fetchPayload(applicationContext)
                payload to WebDavBackupEngine.previewCount(applicationContext, payload)
            },
            onComplete = { result ->
                webDavBusy = false
                if (isFinishing || isDestroyed) return@submitDocument
                result.fold(
                    onSuccess = { (payload, count) -> confirmHomeRestore(payload, count) },
                    onFailure = { error -> Toast.makeText(this, webDavErrorMessage(error), Toast.LENGTH_LONG).show() },
                )
                renderWebDavHome()
            },
        )
    }

    private fun confirmHomeRestore(payload: String, count: Int) {
        AlertDialog.Builder(this)
            .setTitle(R.string.webdav_restore_confirm_title)
            .setMessage(getString(R.string.webdav_restore_confirm_message, count))
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.webdav_restore_action) { _, _ -> applyHomeRestore(payload) }
            .show()
    }

    private fun applyHomeRestore(payload: String) {
        if (webDavBusy) return
        webDavBusy = true
        renderWebDavHome()
        CountdownIo.submitDocument(
            task = { WebDavBackupEngine.applyRestore(applicationContext, payload) },
            onComplete = { result ->
                webDavBusy = false
                if (isFinishing || isDestroyed) return@submitDocument
                result.fold(
                    onSuccess = {
                        Toast.makeText(this, R.string.webdav_restored, Toast.LENGTH_SHORT).show()
                        refreshTemporalState(CountdownTime.snapshot())
                    },
                    onFailure = { error -> Toast.makeText(this, webDavErrorMessage(error), Toast.LENGTH_LONG).show() },
                )
                renderWebDavHome()
            },
        )
    }

    private fun renderWebDavHome() {
        if (!::countdownList.isInitialized || isFinishing || isDestroyed) return
        val status = findViewById<TextView>(R.id.webdavHomeStatus)
        val error = findViewById<TextView>(R.id.webdavHomeError)
        val state = runCatching { WebDavStore.read(applicationContext) }.getOrNull()
        if (state?.config == null) {
            status.setText(R.string.countdown_sync_need_webdav)
            error.visibility = View.GONE
        } else {
            val uploaded = if (state.lastVerified > 0L)
                getString(R.string.webdav_home_last_upload, formatWebDavDate(state.lastVerified))
            else getString(R.string.webdav_never)
            val restored = if (state.lastRestored > 0L)
                getString(R.string.webdav_home_last_restore, formatWebDavDate(state.lastRestored))
            else getString(R.string.webdav_restore_never)
            status.text = "$uploaded\n$restored"
            val reason = state.lastError
            error.visibility = if (reason == null) View.GONE else View.VISIBLE
            error.text = reason?.let { getString(R.string.webdav_home_error, webDavErrorText(it)) }.orEmpty()
        }
        findViewById<View>(R.id.webdavHomeUpload).isEnabled = !webDavBusy
        findViewById<View>(R.id.webdavHomeRestore).isEnabled = !webDavBusy
    }

    private fun formatWebDavDate(timestamp: Long): String =
        SimpleDateFormat("yyyy-MM-dd hh:mm a", Locale.getDefault()).format(Date(timestamp))

    private fun webDavFailureName(error: Throwable): String =
        (error as? WebDavClient.WebDavException)?.failure?.name ?: "FAILED"

    private fun webDavErrorText(code: String): String = when (code) {
        "CONFIG" -> getString(R.string.webdav_error_config)
        "AUTH" -> getString(R.string.webdav_error_auth)
        "NOT_FOUND" -> getString(R.string.webdav_error_not_found)
        "NETWORK" -> getString(R.string.webdav_error_network)
        "TLS" -> getString(R.string.webdav_error_tls)
        "SERVER" -> getString(R.string.webdav_error_server)
        "RETENTION" -> getString(R.string.webdav_error_retention)
        "BUSY" -> getString(R.string.webdav_error_busy)
        else -> getString(R.string.webdav_error_failed)
    }

    private fun webDavErrorMessage(error: Throwable): String =
        webDavErrorText(webDavFailureName(error))

    private fun showThemePicker() {
        val anchor = findViewById<View>(R.id.themeButton)
        val focus = EditorDialogFocus(this).apply { capture(anchor) }
        val themes = ThemeManager.AppTheme.entries
        // An explicit app theme overrides the Activity; the application keeps the system night mode.
        val systemIsDark = (applicationContext.resources.configuration.uiMode and
            Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val systemMode = if (systemIsDark) R.string.widget_appearance_dark
            else R.string.widget_appearance_light
        val choices = listOf(
            DialogChoice(
                title = getString(R.string.widget_appearance_system),
                iconRes = R.drawable.ic_theme_device,
                subtitle = getString(R.string.theme_system_current, getString(systemMode)),
            ),
            DialogChoice(getString(R.string.widget_appearance_light), R.drawable.ic_theme_sun),
            DialogChoice(getString(R.string.widget_appearance_dark), R.drawable.ic_theme_moon),
        )
        val picker = AlertDialog.Builder(this)
            .setTitle(R.string.widget_appearance_label)
            .setSingleChoiceItems(DialogChoiceAdapter(this, choices), themes.indexOf(ThemeManager.currentTheme(this))) { dialog, which ->
                dialog.dismiss()
                ThemeManager.setTheme(this, themes[which])
            }
            .setNegativeButton(R.string.action_cancel, null)
            .create()
        picker.setOnDismissListener { focus.restore(anchor) }
        picker.show()
    }

    private fun renderThemeButton() {
        val button = findViewById<TextView>(R.id.themeButton)
        when (ThemeManager.currentTheme(this)) {
            ThemeManager.AppTheme.SYSTEM -> {
                button.text = "◐"
                button.contentDescription = getString(R.string.theme_follow_system)
            }
            ThemeManager.AppTheme.LIGHT -> {
                button.text = "☀"
                button.contentDescription = getString(R.string.widget_appearance_light)
            }
            ThemeManager.AppTheme.DARK -> {
                button.text = "☾"
                button.contentDescription = getString(R.string.widget_appearance_dark)
            }
        }
    }

    private companion object {
        const val STATE_LANGUAGE_FOCUS = "language_focus"
        const val STATE_LANGUAGE_ACCESSIBILITY_FOCUS = "language_accessibility_focus"
    }
}
