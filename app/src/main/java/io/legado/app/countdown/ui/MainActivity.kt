package io.legado.app.countdown.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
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
import io.legado.app.countdown.data.BackupFlow
import io.legado.app.countdown.countdown.CountdownEventOrder
import io.legado.app.countdown.countdown.CountdownTime
import io.legado.app.countdown.countdown.CountdownTimeSnapshot
import io.legado.app.countdown.data.CountdownDataProblem
import io.legado.app.countdown.sync.CountdownSync
import io.legado.app.countdown.webdav.WebDavBackupEngine
import io.legado.app.countdown.webdav.WebDavBackupScheduler
import io.legado.app.countdown.webdav.WebDavStore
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.widget.Toast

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
    private lateinit var renderedLanguage: String
    private var restoreLanguageFocus = false
    private var restoreLanguageAccessibilityFocus = false
    private lateinit var temporalInvalidationController: TemporalInvalidationController
    private lateinit var searchInput: EditText
    private var allEvents: List<CountdownEvent> = emptyList()
    private var renderedToday: LocalDate = LocalDate.now()
    private var searchQuery: String = ""
    private var webDavActionBusy = false
    private lateinit var backupFlow: BackupFlow
    private var backupConfirmation: AlertDialog? = null
    private var activityResumed = false
    private var lastBackPressedAt = 0L
    private var birthdayScreenShown = false
    private var birthdayCheckDate: LocalDate = LocalDate.now()

    private data class RetainedState(
        val eventActionsSession: HomeEventActions.Session,
        val backupFlow: BackupFlow,
    )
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

    /** Keep an active countdown screen fresh when another device changes the WebDAV snapshot. */
    private val syncPoll = object : Runnable {
        override fun run() {
            if (!activityResumed || isFinishing || isDestroyed) return
            if (!webDavActionBusy && CountdownSync.isAvailable()) {
                CountdownSync.requestSync(this@MainActivity) { result ->
                    if (!activityResumed || isFinishing || isDestroyed) return@requestSync
                    if (result?.getOrNull()?.appliedLocally == true) {
                        refreshTemporalState(CountdownTime.snapshot())
                        maybeOpenBirthdayScreen()
                    }
                }
            }
            clockHandler.postDelayed(this, SYNC_POLL_INTERVAL_MS)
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
        val retained = lastNonConfigurationInstance as? RetainedState
        backupFlow = retained?.backupFlow ?: BackupFlow(applicationContext, savedInstanceState)
        backupFlow.onChanged = ::renderBackupFlow
        eventActions = HomeEventActions(this,
            retained?.eventActionsSession ?: HomeEventActions.Session(),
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
        findViewById<View>(R.id.themeButton).setOnClickListener { showThemePicker() }
        findViewById<View>(R.id.homeExportButton).setOnClickListener { exportBackup() }
        findViewById<View>(R.id.homeImportButton).setOnClickListener { importBackup() }
        val upload = findViewById<View>(R.id.homeWebDavUploadButton)
        val restore = findViewById<View>(R.id.homeWebDavRestoreButton)
        upload.setOnClickListener { uploadWebDavBackup() }
        restore.setOnClickListener { restoreWebDavBackup() }
        upload.setOnLongClickListener { openReaderWebDavSettings(); true }
        restore.setOnLongClickListener { openReaderWebDavSettings(); true }
        upload.contentDescription = getString(R.string.countdown_webdav_upload) + "，" + getString(R.string.countdown_backup_long_press)
        restore.contentDescription = getString(R.string.countdown_webdav_restore) + "，" + getString(R.string.countdown_backup_long_press)
        renderHomeBackupTimes()
        findViewById<View>(R.id.birthdayCounterButton).setOnClickListener { startActivity(Intent(this, BirthdayActivity::class.java)) }
    }

    override fun onRetainNonConfigurationInstance(): Any = RetainedState(eventActions.session, backupFlow)

    override fun onResume() {
        super.onResume()
        activityResumed = true
        clockVisible = true
        maybeOpenBirthdayScreen()
        if (LanguageManager.currentLanguageTag(this) != renderedLanguage) {
            recreate()
            return
        }
        val snapshot = CountdownTime.snapshot()
        temporalInvalidationController.start(snapshot)
        refreshTemporalState(snapshot)
        CountdownIo.execute { runCatching { WebDavBackupScheduler.ensureScheduled(applicationContext) } }
        eventActions.resume()
        languageChooser.render()
        renderThemeButton()
        // 每次回到倒数日页面静默拉取一次，保证换设备后立刻看到最新数据。
        renderHomeBackupTimes()
        renderBackupFlow()
        clockHandler.removeCallbacks(syncPoll)
        clockHandler.post(syncPoll)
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
        backupFlow.saveState(outState)
        outState.putBoolean(STATE_LANGUAGE_FOCUS, languageButton.hasFocus())
        outState.putBoolean(STATE_LANGUAGE_ACCESSIBILITY_FOCUS, languageButton.isAccessibilityFocused)
        super.onSaveInstanceState(outState)
    }

    override fun onPause() {
        activityResumed = false
        backupConfirmation?.dismiss()
        backupConfirmation = null
        clockVisible = false
        clockHandler.removeCallbacks(clockTick)
        clockHandler.removeCallbacks(syncPoll)
        eventActions.pause()
        temporalInvalidationController.stop()
        loadGeneration += 1
        super.onPause()
    }

    override fun onDestroy() {
        backupFlow.onChanged = null
        if (!isChangingConfigurations) backupFlow.abandon()
        eventActions.close()
        languageChooser.dismiss()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_EXPORT || requestCode == REQUEST_IMPORT) {
            backupFlow.pickerResult(if (resultCode == Activity.RESULT_OK) data?.data else null)
        }
    }

    private fun exportBackup(first: Boolean = false) {
        backupFlow.pickExport(first)
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/markdown")
            .putExtra(Intent.EXTRA_TITLE, "CountAway-backup.md")
        runCatching { startActivityForResult(intent, REQUEST_EXPORT) }
            .onFailure { backupFlow.providerUnavailable() }
    }

    private fun importBackup() {
        backupFlow.pickImport()
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf(
                    "text/markdown",
                    "text/x-markdown",
                    "text/plain",
                    "application/json",
                    "application/octet-stream",
                ),
            )
        runCatching { startActivityForResult(intent, REQUEST_IMPORT) }
            .onFailure { backupFlow.providerUnavailable() }
    }

    private fun renderBackupFlow() {
        val idle = backupFlow.stage == BackupFlow.Stage.IDLE && !webDavActionBusy
        findViewById<View>(R.id.homeExportButton).isEnabled = idle
        findViewById<View>(R.id.homeImportButton).isEnabled = idle
        if (!activityResumed || isFinishing || isDestroyed) return
        val notice = backupFlow.takeNotice()
        if (notice != null) {
            Toast.makeText(this, notice, Toast.LENGTH_LONG).show()
            if (notice == R.string.backup_import_success) refreshTemporalState(CountdownTime.snapshot())
        }
        if (backupFlow.stage != BackupFlow.Stage.CONFIRM) {
            backupConfirmation?.dismiss()
            backupConfirmation = null
            return
        }
        if (backupConfirmation != null) return
        val message = backupFlow.currentCount?.let {
            getString(R.string.backup_import_confirm_details, backupFlow.incomingCount, it)
        } ?: getString(R.string.backup_import_confirm_details_unknown, backupFlow.incomingCount)
        backupConfirmation = AlertDialog.Builder(this)
            .setTitle(R.string.backup_import_confirm_title)
            .setMessage(message)
            .setNegativeButton(R.string.action_cancel) { _, _ -> backupFlow.cancelConfirmation() }
            .setNeutralButton(R.string.backup_export_current_first) { _, _ -> exportBackup(true) }
            .setPositiveButton(R.string.backup_import_action) { _, _ -> backupFlow.confirmImport() }
            .setOnCancelListener { backupFlow.cancelConfirmation() }
            .show().also { dialog ->
                DialogPresentation.polish(dialog)
                dialog.setOnDismissListener {
                    if (backupConfirmation === dialog) backupConfirmation = null
                    if (activityResumed) window.decorView.post { renderBackupFlow() }
                }
            }
    }

    private fun maybeOpenBirthdayScreen() {
        val today = LocalDate.now()
        if (today != birthdayCheckDate) {
            birthdayCheckDate = today
            birthdayScreenShown = false
        }
        if (birthdayScreenShown || isFinishing || isDestroyed) return
        birthdayScreenShown = true
        CountdownIo.submit(
            task = { repository.loadSnapshot().birthday },
            onComplete = { result ->
                if (!activityResumed || isFinishing || isDestroyed) {
                    birthdayScreenShown = false
                    return@submit
                }
                val birthday = result.getOrNull()
                if (birthday != null && birthday.birthAt.monthValue == today.monthValue && birthday.birthAt.dayOfMonth == today.dayOfMonth) {
                    startActivity(Intent(this, BirthdayActivity::class.java).putExtra(BirthdayActivity.EXTRA_BIRTHDAY_CELEBRATION, true))
                } else birthdayScreenShown = false
            },
        )
    }

    private fun refreshTemporalState(snapshot: CountdownTimeSnapshot) {
        val generation = ++loadGeneration
        setAddEnabled(false)
        countdownList.isEnabled = false
        val context = applicationContext

        CountdownIo.submit(
            task = {
                repository.loadResult()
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
            val current = repository.loadResult()
            if (current is CountdownLoadResult.Success) {
                runCatching {
                    ArrivalNotifier.reconcileVisibleNotifications(context, current.events, snapshot)
                }
            }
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

    private fun openEditor(event: CountdownEvent) {
        startActivity(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_EVENT_ID, EventTransport.wireId(event.id)))
    }

    private fun openWidgetPinSetup(event: CountdownEvent) {
        startActivity(
            Intent(this, WidgetPinSetupActivity::class.java)
                .putExtra(WidgetPinSetupActivity.EXTRA_EVENT_ID, EventTransport.wireId(event.id)),
        )
    }

    private fun renderHomeBackupTimes() {
        val state = runCatching { WebDavStore.read(applicationContext) }.getOrNull()
        val formatter = SimpleDateFormat("yyyy/MM/dd h:mm a", Locale.getDefault())
        val uploadedTime = state?.lastUploadedAt?.takeIf { it > 0L }?.let { formatter.format(Date(it)) }
            ?: getString(R.string.countdown_backup_never_uploaded)
        val restoredTime = state?.lastRestored?.takeIf { it > 0L }?.let { formatter.format(Date(it)) }
            ?: getString(R.string.countdown_backup_never_restored)
        val uploaded = getString(R.string.countdown_backup_uploaded, uploadedTime)
        val restored = getString(R.string.countdown_backup_restored, restoredTime)
        findViewById<TextView>(R.id.homeBackupTimes).text =
            getString(R.string.countdown_backup_times, uploaded, restored)
    }

    private fun openReaderWebDavSettings() {
        runCatching {
            startActivity(
                Intent(this, io.legado.app.ui.config.ConfigActivity::class.java)
                    .putExtra("configTag", io.legado.app.ui.config.ConfigTag.BACKUP_CONFIG),
            )
        }.onFailure {
            Toast.makeText(this, R.string.countdown_sync_need_webdav, Toast.LENGTH_LONG).show()
        }
    }

    private fun ensureWebDavReady(): Boolean {
        val configured = runCatching { WebDavStore.read(applicationContext).config != null }
            .getOrDefault(false)
        if (configured) return true
        Toast.makeText(this, R.string.countdown_sync_need_webdav, Toast.LENGTH_LONG).show()
        return false
    }

    private fun uploadWebDavBackup() {
        if (webDavActionBusy || !ensureWebDavReady()) return
        if (!CountdownSync.tryBeginExternalOperation()) {
            Toast.makeText(this, R.string.countdown_backup_working, Toast.LENGTH_SHORT).show()
            return
        }
        webDavActionBusy = true
        setHomeBackupActionsEnabled(false)
        CountdownIo.submitDocument(
            task = { WebDavBackupEngine.backupNow(applicationContext) },
            onComplete = { result ->
                CountdownSync.endExternalOperation()
                webDavActionBusy = false
                if (isFinishing || isDestroyed) return@submitDocument
                setHomeBackupActionsEnabled(true)
                result.fold(
                    onSuccess = {
                        Toast.makeText(this, R.string.countdown_backup_upload_done, Toast.LENGTH_SHORT).show()
                        renderHomeBackupTimes()
                    },
                    onFailure = {
                        Toast.makeText(this, it.localizedMessage ?: getString(R.string.webdav_error_failed), Toast.LENGTH_LONG).show()
                    },
                )
            },
        )
    }

    private fun restoreWebDavBackup() {
        if (webDavActionBusy || !ensureWebDavReady()) return
        if (!CountdownSync.tryBeginExternalOperation()) {
            Toast.makeText(this, R.string.countdown_backup_working, Toast.LENGTH_SHORT).show()
            return
        }
        webDavActionBusy = true
        setHomeBackupActionsEnabled(false)
        CountdownIo.submitDocument(
            task = {
                val payload = WebDavBackupEngine.fetchPayload(applicationContext)
                payload to WebDavBackupEngine.previewCount(applicationContext, payload)
            },
            onComplete = { result ->
                if (isFinishing || isDestroyed) {
                    finishWebDavRestore()
                    return@submitDocument
                }
                result.fold(
                    onSuccess = { (payload, count) ->
                        AlertDialog.Builder(this)
                            .setTitle(R.string.countdown_backup_restore_confirm_title)
                            .setMessage(getString(R.string.countdown_backup_restore_confirm_message, count))
                            .setNegativeButton(R.string.action_cancel) { _, _ -> finishWebDavRestore() }
                            .setPositiveButton(R.string.backup_import_action) { _, _ ->
                                CountdownIo.submit(
                                    task = { WebDavBackupEngine.applyRestore(applicationContext, payload) },
                                    onComplete = { applied ->
                                        finishWebDavRestore()
                                        if (isFinishing || isDestroyed) return@submit
                                        applied.fold(
                                            onSuccess = {
                                                Toast.makeText(this, R.string.countdown_backup_restore_done, Toast.LENGTH_SHORT).show()
                                                refreshTemporalState(CountdownTime.snapshot())
                                                renderHomeBackupTimes()
                                            },
                                            onFailure = {
                                                Toast.makeText(this, it.localizedMessage ?: getString(R.string.webdav_error_failed), Toast.LENGTH_LONG).show()
                                            },
                                        )
                                    },
                                )
                            }
                            .setOnCancelListener { finishWebDavRestore() }
                            .show()
                    },
                    onFailure = {
                        finishWebDavRestore()
                        Toast.makeText(this, it.localizedMessage ?: getString(R.string.webdav_error_failed), Toast.LENGTH_LONG).show()
                    },
                )
            },
        )
    }

    private fun setHomeBackupActionsEnabled(enabled: Boolean) {
        val localEnabled = enabled && backupFlow.stage == BackupFlow.Stage.IDLE
        findViewById<View>(R.id.homeExportButton).isEnabled = localEnabled
        findViewById<View>(R.id.homeImportButton).isEnabled = localEnabled
        findViewById<View>(R.id.homeWebDavUploadButton).isEnabled = enabled
        findViewById<View>(R.id.homeWebDavRestoreButton).isEnabled = enabled
    }

    private fun finishWebDavRestore() {
        if (!webDavActionBusy) return
        webDavActionBusy = false
        CountdownSync.endExternalOperation()
        if (!isFinishing && !isDestroyed) {
            setHomeBackupActionsEnabled(true)
        }
    }

    private fun setAddEnabled(enabled: Boolean) {
        addCountdownButton.isEnabled = enabled
        addCountdownButton.alpha = if (enabled) 1f else 0.45f
    }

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

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val now = SystemClock.elapsedRealtime()
        if (lastBackPressedAt != 0L && now - lastBackPressedAt <= BACK_EXIT_WINDOW_MS) {
            lastBackPressedAt = 0L
            finish()
        } else {
            lastBackPressedAt = now
            Toast.makeText(this, R.string.countdown_press_back_again_to_exit, Toast.LENGTH_SHORT).show()
        }
    }

    private companion object {
        const val REQUEST_EXPORT = 5101
        const val REQUEST_IMPORT = 5102
        const val BACK_EXIT_WINDOW_MS = 2_000L
        const val SYNC_POLL_INTERVAL_MS = 200L
        const val STATE_LANGUAGE_FOCUS = "language_focus"
        const val STATE_LANGUAGE_ACCESSIBILITY_FOCUS = "language_accessibility_focus"
    }
}
