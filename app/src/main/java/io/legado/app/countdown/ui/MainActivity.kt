package io.legado.app.countdown.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.SeekBar
import android.widget.TextView
import io.legado.app.R
import io.legado.app.countdown.data.BackupFlow
import io.legado.app.countdown.countdown.CountdownTime
import io.legado.app.countdown.countdown.CountdownTimeSnapshot
import io.legado.app.countdown.data.CountdownDataProblem
import io.legado.app.countdown.data.CountdownMarkdownCodec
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
import android.widget.Toast

class MainActivity : BaseActivity() {
    private lateinit var repository: CountdownRepository
    private lateinit var eventActions: HomeEventActions
    private lateinit var languageButton: Button
    private lateinit var languageChooser: LanguageChooser
    private lateinit var renderedLanguage: String
    private var restoreLanguageFocus = false
    private var restoreLanguageAccessibilityFocus = false
    private lateinit var temporalInvalidationController: TemporalInvalidationController
    private lateinit var mPages: List<HomePageController>
    private var mCountdownQuery = ""
    private var mTodoQuery = ""
    private var mActivePage = 0
    private var allEvents: List<CountdownEvent> = emptyList()
    private var renderedToday: LocalDate = LocalDate.now()
    private var webDavActionBusy = false
    private var compactRows = false
    private lateinit var layoutToggle: TextView
    private lateinit var backupFlow: BackupFlow
    private var backupConfirmation: AlertDialog? = null
    private var activityResumed = false
    private var lastBackPressedAt = 0L
    private lateinit var mHomePager: HomePager
    private lateinit var mTabCountdown: TextView
    private lateinit var mTabTodo: TextView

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
            if (mPages.any { it.hasTimedEvents() }) {
                val now = CountdownTime.snapshot().now
                mPages.forEach { it.tick(now) }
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
                    }
                }
            }
            clockHandler.postDelayed(this, SYNC_POLL_INTERVAL_MS)
        }
    }

    private fun scheduleClockTick() {
        clockHandler.removeCallbacks(clockTick)
        if (clockVisible && mPages.any { it.hasTimedEvents() }) {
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
        compactRows = getSharedPreferences("countaway_ui", MODE_PRIVATE).getBoolean("compact_rows", false)
        mPages = listOf(
            createPageController(findViewById(R.id.countdownPage), CountdownEvent.SPACE_COUNTDOWN) {
                mCountdownQuery = it
                applyView()
            },
            createPageController(findViewById(R.id.todoPage), CountdownEvent.SPACE_TODO) {
                mTodoQuery = it
                applyView()
            },
        )
        mPages.forEach { it.setCompactRows(compactRows) }
        languageButton = findViewById(R.id.languageButton)
        languageChooser = LanguageChooser(this, languageButton)
        renderedLanguage = LanguageManager.currentLanguageTag(this)
        restoreLanguageFocus = savedInstanceState?.getBoolean(STATE_LANGUAGE_FOCUS) ?: false
        restoreLanguageAccessibilityFocus = savedInstanceState?.getBoolean(STATE_LANGUAGE_ACCESSIBILITY_FOCUS) ?: false
        temporalInvalidationController = TemporalInvalidationController(this, ::refreshTemporalState)

        findViewById<View>(R.id.themeButton).setOnClickListener { showThemePicker() }
        findViewById<View>(R.id.homeFontButton).setOnClickListener { showFontScalePicker() }
        findViewById<View>(R.id.homeExportButton).setOnClickListener { showLocalBackupOptions(export = true) }
        findViewById<View>(R.id.homeImportButton).setOnClickListener { showLocalBackupOptions(export = false) }
        layoutToggle = findViewById(R.id.homeLayoutToggle)
        layoutToggle.setOnClickListener { toggleRowLayout() }
        renderLayoutToggle()
        val upload = findViewById<View>(R.id.homeWebDavUploadButton)
        val restore = findViewById<View>(R.id.homeWebDavRestoreButton)
        upload.setOnClickListener { uploadWebDavBackup() }
        restore.setOnClickListener { restoreWebDavBackup() }
        upload.setOnLongClickListener { openReaderWebDavSettings(); true }
        restore.setOnLongClickListener { openReaderWebDavSettings(); true }
        upload.contentDescription = getString(R.string.countdown_webdav_upload) + "，" + getString(R.string.countdown_backup_long_press)
        restore.contentDescription = getString(R.string.countdown_webdav_restore) + "，" + getString(R.string.countdown_backup_long_press)
        mHomePager = findViewById(R.id.homePager)
        mTabCountdown = findViewById(R.id.tabCountdown)
        mTabTodo = findViewById(R.id.tabTodo)
        mHomePager.onPageChanged = ::renderActiveTab
        mTabCountdown.setOnClickListener { mHomePager.setPage(0) }
        mTabTodo.setOnClickListener { mHomePager.setPage(1) }
        val savedPage = savedInstanceState?.getInt(STATE_ACTIVE_PAGE, 0) ?: 0
        mHomePager.post { mHomePager.setPage(savedPage, animate = false) }
        renderActiveTab(savedPage)
        applyHomeFontScale()
    }

    private fun createPageController(
        root: View,
        space: String,
        onQueryChanged: (String) -> Unit,
    ): HomePageController = HomePageController(
        context = this,
        root = root,
        space = space,
        onOpenEvent = ::openEditor,
        onAddWidget = ::openWidgetPinSetup,
        onEventActions = eventActions::show,
        onAdd = ::openNewEditor,
        onQueryChanged = onQueryChanged,
    )

    private fun renderActiveTab(page: Int) {
        mActivePage = page
        val isTodo = page == 1
        mTabCountdown.setTextColor(getColor(if (!isTodo) R.color.home_clay else R.color.home_ink))
        mTabTodo.setTextColor(getColor(if (isTodo) R.color.home_clay else R.color.home_ink))
        mTabCountdown.setTypeface(Typeface.DEFAULT, if (!isTodo) Typeface.BOLD else Typeface.NORMAL)
        mTabTodo.setTypeface(Typeface.DEFAULT, if (isTodo) Typeface.BOLD else Typeface.NORMAL)
    }

    override fun onRetainNonConfigurationInstance(): Any = RetainedState(eventActions.session, backupFlow)

    override fun onResume() {
        super.onResume()
        activityResumed = true
        clockVisible = true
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
        outState.putInt(STATE_ACTIVE_PAGE, mHomePager.currentPage())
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

    private fun showLocalBackupOptions(export: Boolean) {
        if (backupFlow.stage != BackupFlow.Stage.IDLE || webDavActionBusy) return
        val options = arrayOf(getString(R.string.backup_clipboard), getString(R.string.backup_markdown_file))
        AlertDialog.Builder(this)
            .setTitle(if (export) R.string.backup_choose_export else R.string.backup_choose_import)
            .setItems(options) { _, which ->
                if (export) {
                    if (which == 0) copyBackupToClipboard() else exportBackup()
                } else {
                    if (which == 0) importBackupFromClipboard() else importBackup()
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun copyBackupToClipboard() {
        if (backupFlow.stage != BackupFlow.Stage.IDLE) return
        setHomeBackupActionsEnabled(false)
        CountdownIo.submit(
            task = { CountdownMarkdownCodec.encode(repository.exportPayload()) },
            onComplete = { result ->
                if (isFinishing || isDestroyed) return@submit
                setHomeBackupActionsEnabled(true)
                result.onSuccess { document ->
                    val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("CountAway Markdown backup", document))
                    Toast.makeText(this, R.string.backup_clipboard_copied, Toast.LENGTH_SHORT).show()
                }.onFailure {
                    Toast.makeText(this, R.string.backup_export_failed, Toast.LENGTH_LONG).show()
                }
            },
        )
    }

    private fun importBackupFromClipboard() {
        if (backupFlow.stage != BackupFlow.Stage.IDLE) return
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val document = clipboard.primaryClip?.takeIf { it.itemCount > 0 }
            ?.getItemAt(0)?.coerceToText(this)?.toString()
        if (document.isNullOrBlank()) {
            Toast.makeText(this, R.string.backup_clipboard_empty, Toast.LENGTH_LONG).show()
            return
        }
        backupFlow.importText(document)
    }

    private fun toggleRowLayout() {
        compactRows = !compactRows
        getSharedPreferences("countaway_ui", MODE_PRIVATE).edit()
            .putBoolean("compact_rows", compactRows).apply()
        mPages.forEach { it.setCompactRows(compactRows) }
        renderLayoutToggle()
    }

    private fun renderLayoutToggle() {
        layoutToggle.text = if (compactRows) "↕" else "≡"
        layoutToggle.contentDescription = getString(
            if (compactRows) R.string.countdown_layout_expand else R.string.countdown_layout_compact,
        )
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

    private fun refreshTemporalState(snapshot: CountdownTimeSnapshot) {
        val generation = ++loadGeneration
        setAddEnabled(false)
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
                mPages.forEach { it.setEnabled(true) }
                setAddEnabled(true)
                applyView()
            }
            is CountdownLoadResult.Failure -> {
                allEvents = emptyList()
                renderedToday = today
                clockHandler.removeCallbacks(clockTick)
                mPages.forEach { it.showError(result.problem) }
                mPages.forEach { it.setEnabled(false) }
                setAddEnabled(false)
            }
        }
    }

    /** Re-applies each page's search text to the loaded events. */
    private fun applyView() {
        val now = CountdownTime.snapshot().now
        mPages.forEach { page ->
            val query = if (page.space == CountdownEvent.SPACE_TODO) mTodoQuery else mCountdownQuery
            page.submit(allEvents, renderedToday, now, query)
        }
        scheduleClockTick()
    }

    private fun openEditor(event: CountdownEvent) {
        startActivity(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_EVENT_ID, EventTransport.wireId(event.id)))
    }

    private fun openNewEditor(space: String) {
        startActivity(Intent(this, EditorActivity::class.java).putExtra(EditorActivity.EXTRA_SPACE, space))
    }

    private fun openWidgetPinSetup(event: CountdownEvent) {
        startActivity(
            Intent(this, WidgetPinSetupActivity::class.java)
                .putExtra(WidgetPinSetupActivity.EXTRA_EVENT_ID, EventTransport.wireId(event.id)),
        )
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
        AlertDialog.Builder(this)
            .setTitle(R.string.countdown_confirm_upload_title)
            .setMessage(R.string.countdown_confirm_upload_message)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.countdown_confirm_upload_action) { _, _ -> performWebDavUpload() }
            .show()
    }

    private fun performWebDavUpload() {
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
        AlertDialog.Builder(this)
            .setTitle(R.string.countdown_confirm_download_title)
            .setMessage(R.string.countdown_confirm_download_message)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.backup_import_action) { _, _ -> performWebDavRestore() }
            .show()
    }

    private fun performWebDavRestore() {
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
        mPages.forEach { it.setEnabled(enabled) }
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

    private fun applyHomeFontScale() {
        val overall = HomeFontScale.overall(this)
        val body = HomeFontScale.body(this)
        mPages.forEach { it.setFontScale(overall, body) }
        val chrome = overall.coerceAtMost(1.35f)
        listOf(
            R.id.homeExportButton to 20f,
            R.id.homeImportButton to 20f,
            R.id.homeWebDavUploadButton to 14f,
            R.id.homeWebDavRestoreButton to 14f,
            R.id.homeLayoutToggle to 20f,
            R.id.languageButton to 15f,
            R.id.themeButton to 22f,
            R.id.homeFontButton to 15f,
        ).forEach { (id, baseSp) ->
            HomeFontScale.apply(findViewById<TextView>(id), baseSp, chrome)
        }
        HomeFontScale.apply(mTabCountdown, 16f, chrome)
        HomeFontScale.apply(mTabTodo, 16f, chrome)
        HomeFontScale.apply(findViewById(R.id.homeResetUndoMessage), 16f, chrome)
    }

    private fun showFontScalePicker() {
        val anchor = findViewById<View>(R.id.homeFontButton)
        val focus = EditorDialogFocus(this).apply { capture(anchor) }
        val view = layoutInflater.inflate(R.layout.countdown_font_scale_dialog, null)
        val overallValue = view.findViewById<TextView>(R.id.fontOverallValue)
        val bodyValue = view.findViewById<TextView>(R.id.fontBodyValue)
        val overallSeek = view.findViewById<SeekBar>(R.id.fontOverallSeek)
        val bodySeek = view.findViewById<SeekBar>(R.id.fontBodySeek)
        overallSeek.max = (HomeFontScale.OVERALL_MAX - HomeFontScale.OVERALL_MIN) / HomeFontScale.STEP
        bodySeek.max = (HomeFontScale.BODY_MAX - HomeFontScale.BODY_MIN) / HomeFontScale.STEP

        fun commit(overallPercent: Int, bodyPercent: Int) {
            val o = overallPercent.coerceIn(HomeFontScale.OVERALL_MIN, HomeFontScale.OVERALL_MAX)
            val b = bodyPercent.coerceIn(HomeFontScale.BODY_MIN, HomeFontScale.BODY_MAX)
            HomeFontScale.save(this, o, b)
            overallValue.text = "$o%"
            bodyValue.text = "$b%"
            overallSeek.progress = (o - HomeFontScale.OVERALL_MIN) / HomeFontScale.STEP
            bodySeek.progress = (b - HomeFontScale.BODY_MIN) / HomeFontScale.STEP
            applyHomeFontScale()
        }

        val seekListener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser || seekBar == null) return
                if (seekBar === overallSeek) {
                    commit(HomeFontScale.OVERALL_MIN + progress * HomeFontScale.STEP, HomeFontScale.bodyPercent(this@MainActivity))
                } else {
                    commit(HomeFontScale.overallPercent(this@MainActivity), HomeFontScale.BODY_MIN + progress * HomeFontScale.STEP)
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        }
        overallSeek.setOnSeekBarChangeListener(seekListener)
        bodySeek.setOnSeekBarChangeListener(seekListener)
        view.findViewById<View>(R.id.fontOverallMinus).setOnClickListener {
            commit(HomeFontScale.overallPercent(this) - HomeFontScale.STEP, HomeFontScale.bodyPercent(this))
        }
        view.findViewById<View>(R.id.fontOverallPlus).setOnClickListener {
            commit(HomeFontScale.overallPercent(this) + HomeFontScale.STEP, HomeFontScale.bodyPercent(this))
        }
        view.findViewById<View>(R.id.fontBodyMinus).setOnClickListener {
            commit(HomeFontScale.overallPercent(this), HomeFontScale.bodyPercent(this) - HomeFontScale.STEP)
        }
        view.findViewById<View>(R.id.fontBodyPlus).setOnClickListener {
            commit(HomeFontScale.overallPercent(this), HomeFontScale.bodyPercent(this) + HomeFontScale.STEP)
        }
        view.findViewById<View>(R.id.fontPresetSmall).setOnClickListener { commit(80, 100) }
        view.findViewById<View>(R.id.fontPresetStandard).setOnClickListener { commit(100, 100) }
        view.findViewById<View>(R.id.fontPresetLarge).setOnClickListener { commit(125, 100) }
        view.findViewById<View>(R.id.fontPresetExtraLarge).setOnClickListener { commit(150, 100) }
        commit(HomeFontScale.overallPercent(this), HomeFontScale.bodyPercent(this))

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.font_size_title)
            .setView(view)
            .setPositiveButton(R.string.font_size_done, null)
            .create()
        dialog.setOnDismissListener { focus.restore(anchor) }
        dialog.show()
        DialogPresentation.polish(dialog)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (mHomePager.currentPage() == 1) {
            mHomePager.setPage(0)
            return
        }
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
        const val SYNC_POLL_INTERVAL_MS = 60L
        const val STATE_LANGUAGE_FOCUS = "language_focus"
        const val STATE_LANGUAGE_ACCESSIBILITY_FOCUS = "language_accessibility_focus"
        const val STATE_ACTIVE_PAGE = "active_page"
    }
}
