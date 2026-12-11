package io.legado.app.countaway.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.text.InputFilter
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import io.legado.app.R
import io.legado.app.base.BaseActivity
import io.legado.app.constant.AppLog
import io.legado.app.countaway.countdown.CountUpState
import io.legado.app.countaway.countdown.CountdownDateDomain
import io.legado.app.countaway.countdown.CountdownStatus
import io.legado.app.countaway.countdown.EventCountResolver
import io.legado.app.countaway.data.CountdownDataException
import io.legado.app.countaway.data.CountdownStorageCodec
import io.legado.app.countaway.data.CountdownStore
import io.legado.app.countaway.data.CountdownValidation
import io.legado.app.countaway.model.CountMode
import io.legado.app.countaway.model.CountdownEvent
import io.legado.app.countaway.model.EventIcon
import io.legado.app.countaway.model.EventType
import io.legado.app.countaway.model.ReminderOption
import io.legado.app.countaway.model.RepeatRule
import io.legado.app.countaway.reminder.CountdownReminder
import io.legado.app.databinding.ActivityCountdownBinding
import io.legado.app.help.AppWebDav
import io.legado.app.utils.toastOnUi
import io.legado.app.utils.viewbindingdelegate.viewBinding
import kotlinx.coroutines.Dispatchers.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import splitties.init.appCtx
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

class CountdownActivity : BaseActivity<ActivityCountdownBinding>() {

    override val binding by viewBinding(ActivityCountdownBinding::inflate)

    private val adapter = EventAdapter()
    private var events: List<CountdownEvent> = emptyList()

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri ?: return@registerForActivityResult
            lifecycleScope.launch {
                val result = withContext(IO) {
                    runCatching {
                        val payload = contentResolver.openInputStream(uri)!!.use {
                            CountdownStorageCodec.readUtf8Payload(it)
                        }
                        val count = CountdownStore.importEventsJson(payload)
                        CountdownReminder.rescheduleAll(appCtx)
                        count
                    }
                }
                result.onSuccess {
                    toastOnUi("已导入 $it 条倒数日")
                    reload()
                    syncWebDav(false)
                }.onFailure {
                    AppLog.put("导入倒数日失败\n${it.localizedMessage}", it)
                    toastOnUi(
                        if (it is CountdownDataException) "文件格式不正确或版本过新" else "导入失败：${it.localizedMessage}"
                    )
                }
            }
        }

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            uri ?: return@registerForActivityResult
            lifecycleScope.launch {
                val result = withContext(IO) {
                    runCatching {
                        contentResolver.openOutputStream(uri, "wt")!!.use {
                            it.write(CountdownStore.exportEventsJson().toByteArray(Charsets.UTF_8))
                        }
                    }
                }
                result.onSuccess { toastOnUi("已导出") }
                    .onFailure { toastOnUi("导出失败：${it.localizedMessage}") }
            }
        }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        binding.recyclerView.adapter = adapter
        binding.fabAdd.setOnClickListener { showEditor(null) }
        reload()
        syncWebDav(false)
    }

    override fun onCompatCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.countdown, menu)
        return super.onCompatCreateOptionsMenu(menu)
    }

    override fun onCompatOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.menu_sync_webdav -> syncWebDav(true)
            R.id.menu_import_json -> importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            R.id.menu_export_json -> exportLauncher.launch("countaway-backup.json")
        }
        return super.onCompatOptionsItemSelected(item)
    }

    private fun reload() {
        lifecycleScope.launch {
            val list = withContext(IO) {
                runCatching { CountdownStore.load() }.getOrElse {
                    AppLog.put("读取倒数日失败\n${it.localizedMessage}", it)
                    emptyList()
                }
            }
            val today = LocalDate.now()
            events = list.sortedBy { sortKey(it, today) }
            adapter.notifyDataSetChanged()
            binding.tvEmpty.visibility = if (events.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    private fun sortKey(event: CountdownEvent, today: LocalDate): Long {
        val value = EventCountResolver.resolve(event, today)
        return when (value.mode) {
            CountMode.COUNT_DOWN ->
                if (value.countdownStatus == CountdownStatus.DONE) 1_000_000L + value.magnitude
                else value.magnitude
            CountMode.COUNT_UP -> 2_000_000L + value.magnitude
        }
    }

    private fun syncWebDav(manual: Boolean) {
        if (!AppWebDav.isOk) {
            if (manual) toastOnUi("请先在「我的-备份与恢复」里配置 WebDav")
            return
        }
        lifecycleScope.launch {
            val result = withContext(IO) { runCatching { AppWebDav.syncCountdown() } }
            result.onSuccess { changed ->
                if (changed) {
                    withContext(IO) { CountdownReminder.rescheduleAll(appCtx) }
                    reload()
                }
                if (manual) toastOnUi("同步完成")
            }.onFailure {
                AppLog.put("同步倒数日失败\n${it.localizedMessage}", it)
                if (manual) toastOnUi("同步失败：${it.localizedMessage}")
            }
        }
    }

    private fun persist(block: () -> Unit) {
        lifecycleScope.launch {
            withContext(IO) {
                runCatching {
                    block()
                    CountdownReminder.rescheduleAll(appCtx)
                }.onFailure {
                    AppLog.put("保存倒数日失败\n${it.localizedMessage}", it)
                }
            }
            reload()
            syncWebDav(false)
        }
    }

    private fun confirmDelete(event: CountdownEvent) {
        AlertDialog.Builder(this)
            .setTitle("删除倒数日")
            .setMessage("确定删除「${event.title}」吗？")
            .setPositiveButton("删除") { _, _ -> persist { CountdownStore.delete(event.id) } }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showEditor(existing: CountdownEvent?) {
        val density = resources.displayMetrics.density
        fun px(value: Int) = (value * density).toInt()
        fun label(text: String) = TextView(this).apply {
            this.text = text
            setPadding(0, px(10), 0, 0)
        }

        fun spinner(items: List<String>, selected: Int) = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@CountdownActivity,
                android.R.layout.simple_spinner_dropdown_item,
                items
            )
            setSelection(selected)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(8), px(20), 0)
        }
        val titleEdit = EditText(this).apply {
            hint = "标题"
            setSingleLine()
            filters = arrayOf(InputFilter.LengthFilter(CountdownValidation.MAX_TITLE_LENGTH))
            setText(existing?.title.orEmpty())
        }
        var date: LocalDate = existing?.date ?: LocalDate.now()
        var time: LocalTime? = existing?.eventTime
        val dateButton = Button(this)
        val timeCheck = CheckBox(this).apply {
            text = "指定具体时间"
            isChecked = existing?.eventTime != null
        }
        val timeButton = Button(this)
        fun refresh() {
            dateButton.text = "日期：$date"
            timeButton.text = "时间：${time ?: LocalTime.of(9, 0)}"
            timeButton.visibility = if (timeCheck.isChecked) View.VISIBLE else View.GONE
        }
        dateButton.setOnClickListener {
            val zone = ZoneId.systemDefault()
            DatePickerDialog(
                this,
                { _, y, m, d ->
                    date = LocalDate.of(y, m + 1, d)
                    refresh()
                },
                date.year, date.monthValue - 1, date.dayOfMonth
            ).apply {
                datePicker.minDate =
                    CountdownDateDomain.MIN_DATE.atStartOfDay(zone).toInstant().toEpochMilli()
                datePicker.maxDate =
                    CountdownDateDomain.MAX_DATE.atStartOfDay(zone).toInstant().toEpochMilli()
            }.show()
        }
        timeCheck.setOnCheckedChangeListener { _, _ -> refresh() }
        timeButton.setOnClickListener {
            val current = time ?: LocalTime.of(9, 0)
            TimePickerDialog(this, { _, h, m ->
                time = LocalTime.of(h, m)
                refresh()
            }, current.hour, current.minute, true).show()
        }
        val modeSpinner = spinner(
            listOf("倒数日（距离某一天还有几天）", "正数日（某件事已经过了几天）"),
            if (existing?.countMode == CountMode.COUNT_UP) 1 else 0
        )
        val repeatNames = listOf("不重复", "每周", "每月", "每年")
        val repeatSpinner = spinner(
            repeatNames, RepeatRule.entries.indexOf(existing?.repeatRule ?: RepeatRule.NONE)
        )
        val reminderNames = listOf("不提醒", "当天提醒", "提前 1 天", "提前 3 天", "提前 7 天")
        val reminderSpinner = spinner(
            reminderNames, ReminderOption.entries.indexOf(existing?.reminder ?: ReminderOption.OFF)
        )
        val typeNames = listOf("旅行", "考试", "聚会", "生日", "纪念日", "演出", "截止日", "事件", "自定义")
        val typeSpinner = spinner(
            typeNames, EventType.entries.indexOf(existing?.type ?: EventType.EVENT)
        )
        refresh()
        root.addView(titleEdit)
        root.addView(dateButton)
        root.addView(timeCheck)
        root.addView(timeButton)
        root.addView(label("类型"))
        root.addView(modeSpinner)
        root.addView(label("重复"))
        root.addView(repeatSpinner)
        root.addView(label("提醒（仅倒数日，通知于当天 9:00）"))
        root.addView(reminderSpinner)
        root.addView(label("分类"))
        root.addView(typeSpinner)
        val scroll = android.widget.ScrollView(this).apply { addView(root) }

        val builder = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "添加倒数日" else "编辑倒数日")
            .setView(scroll)
            .setPositiveButton("保存", null)
            .setNegativeButton("取消", null)
        if (existing != null) builder.setNeutralButton("删除", null)
        val dialog = builder.create()
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val title = titleEdit.text.toString().trim()
            if (title.isEmpty()) {
                toastOnUi("请输入标题")
                return@setOnClickListener
            }
            val mode = if (modeSpinner.selectedItemPosition == 1) CountMode.COUNT_UP else CountMode.COUNT_DOWN
            val repeat = if (mode == CountMode.COUNT_UP) RepeatRule.NONE
            else RepeatRule.entries[repeatSpinner.selectedItemPosition]
            val reminder = if (mode == CountMode.COUNT_UP) ReminderOption.OFF
            else ReminderOption.entries[reminderSpinner.selectedItemPosition]
            val type = EventType.entries[typeSpinner.selectedItemPosition]
            val eventTime = if (timeCheck.isChecked) (time ?: LocalTime.of(9, 0)) else null
            val zone = existing?.eventZone ?: ZoneId.systemDefault()
            if (eventTime != null && !CountdownValidation.isSelectableTimedOccurrence(date, eventTime, zone)) {
                toastOnUi("该日期时间不存在（夏令时），请换一个时间")
                return@setOnClickListener
            }
            val event = CountdownEvent(
                id = existing?.id ?: UUID.randomUUID().toString(),
                title = title,
                date = date,
                type = type,
                icon = if (existing != null && existing.type == type) existing.icon else EventIcon.defaultFor(type),
                reminder = reminder,
                createdAt = existing?.createdAt ?: Instant.now(),
                repeatRule = repeat,
                countMode = mode,
                eventTime = eventTime,
                eventZone = if (eventTime != null) zone else null,
            )
            persist { CountdownStore.upsert(event) }
            dialog.dismiss()
        }
        if (existing != null) {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                dialog.dismiss()
                confirmDelete(existing)
            }
        }
    }

    private inner class EventAdapter : RecyclerView.Adapter<EventAdapter.Holder>() {

        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val title: TextView = view.findViewById(R.id.tv_title)
            val sub: TextView = view.findViewById(R.id.tv_sub)
            val count: TextView = view.findViewById(R.id.tv_count)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_countdown, parent, false))

        override fun getItemCount() = events.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val event = events[position]
            val value = EventCountResolver.resolve(event, LocalDate.now())
            holder.title.text = event.title
            holder.count.text = when (value.mode) {
                CountMode.COUNT_DOWN -> when (value.countdownStatus) {
                    CountdownStatus.TODAY -> "今天"
                    CountdownStatus.DONE -> "已过 ${value.magnitude} 天"
                    else -> "${value.magnitude} 天"
                }
                CountMode.COUNT_UP ->
                    if (value.countUpState == CountUpState.STARTS_IN) "${value.magnitude} 天后开始"
                    else "已 ${value.magnitude} 天"
            }
            val repeatText = when (event.repeatRule) {
                RepeatRule.NONE -> ""
                RepeatRule.WEEKLY -> " · 每周"
                RepeatRule.MONTHLY -> " · 每月"
                RepeatRule.YEARLY -> " · 每年"
            }
            val timeText = event.eventTime?.let { " $it" }.orEmpty()
            holder.sub.text = "${value.displayDate}$timeText$repeatText"
            holder.itemView.setOnClickListener { showEditor(event) }
            holder.itemView.setOnLongClickListener {
                confirmDelete(event)
                true
            }
        }
    }
}
