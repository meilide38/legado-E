package io.legado.app.countdown.ui

import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import io.legado.app.R
import io.legado.app.countdown.todo.TodoAdapter
import io.legado.app.countdown.todo.TodoItem
import io.legado.app.countdown.todo.TodoRepository
import java.time.LocalDate

/**
 * 管理待办页面。
 * @author AI-Generated
 */
class TodoPanel(private val mContext: Context, root: View) {
    private val mRepository = TodoRepository(mContext)
    private val mAdapter: TodoAdapter
    private val mInput: EditText
    private val mSummary: TextView
    private val mClearDone: Button
    private val mFilters: List<TextView>
    private var mFilter = FILTER_ALL

    init {
        mInput = root.findViewById(R.id.todoInput)
        mSummary = root.findViewById(R.id.todoSummary)
        mClearDone = root.findViewById(R.id.todoClearDoneButton)
        mFilters = listOf(
            root.findViewById(R.id.todoFilterAll),
            root.findViewById(R.id.todoFilterOpen),
            root.findViewById(R.id.todoFilterDone),
        )
        mAdapter = TodoAdapter(mContext, ::toggle, ::showEditor, ::showDeleteConfirm)
        val list = root.findViewById<ListView>(R.id.todoList)
        list.adapter = mAdapter
        list.emptyView = root.findViewById(R.id.todoEmpty)
        root.findViewById<View>(R.id.todoAddButton).setOnClickListener { addFromInput() }
        mInput.setOnEditorActionListener { _, _, _ ->
            addFromInput()
            true
        }
        mClearDone.setOnClickListener {
            mRepository.clearCompleted()
            refresh()
        }
        mFilters.forEachIndexed { index, view ->
            view.setOnClickListener { setFilter(index) }
        }
        setFilter(FILTER_ALL)
    }

    fun refresh() {
        val all = mRepository.load()
        val open = all.count { !it.isDone }
        val done = all.size - open
        mSummary.text = mContext.getString(R.string.todo_summary, open, done)
        mClearDone.visibility = if (done > 0) View.VISIBLE else View.GONE
        val visible = when (mFilter) {
            FILTER_OPEN -> all.filterNot { it.isDone }
            FILTER_DONE -> all.filter { it.isDone }
            else -> all
        }
        mAdapter.submit(visible, LocalDate.now())
    }

    private fun setFilter(filter: Int) {
        mFilter = filter
        mFilters.forEachIndexed { index, view ->
            val active = index == filter
            val text = view.text.toString()
            val styled = SpannableStringBuilder(text)
            if (active) {
                styled.setSpan(StyleSpan(Typeface.BOLD), 0, styled.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            view.text = styled
            view.setTextColor(mContext.getColor(if (active) R.color.home_clay else R.color.home_ink))
        }
        refresh()
    }

    private fun addFromInput() {
        val text = mInput.text.toString().trim()
        if (text.isEmpty()) return
        mRepository.add(text)
        mInput.setText("")
        refresh()
    }

    private fun toggle(item: TodoItem) {
        mRepository.toggle(item.id)
        refresh()
    }

    private fun showDeleteConfirm(item: TodoItem) {
        AlertDialog.Builder(mContext)
            .setTitle(R.string.todo_delete_confirm_title)
            .setMessage(R.string.todo_delete_confirm_message)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.todo_delete) { _, _ ->
                mRepository.delete(item.id)
                refresh()
            }
            .show()
    }

    private fun showEditor(item: TodoItem?) {
        val view = LayoutInflater.from(mContext).inflate(R.layout.countdown_todo_editor, null, false)
        val titleInput = view.findViewById<EditText>(R.id.todoEditorTitle)
        val important = view.findViewById<CheckBox>(R.id.todoEditorImportant)
        val dueLabel = view.findViewById<TextView>(R.id.todoEditorDue)
        titleInput.setText(item?.title.orEmpty())
        important.isChecked = item?.isImportant ?: false
        var dueDate = item?.dueDate
        fun renderDue() {
            dueLabel.text = mContext.getString(
                if (dueDate == null) R.string.todo_due_none else R.string.todo_due_set,
                dueDate?.toString().orEmpty(),
            )
        }
        renderDue()
        view.findViewById<View>(R.id.todoEditorPickDate).setOnClickListener {
            val initial = dueDate ?: LocalDate.now()
            DatePickerDialog(mContext, { _, year, month, day ->
                dueDate = LocalDate.of(year, month + 1, day)
                renderDue()
            }, initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
        }
        view.findViewById<View>(R.id.todoEditorClearDate).setOnClickListener {
            dueDate = null
            renderDue()
        }
        val builder = AlertDialog.Builder(mContext)
            .setTitle(if (item == null) R.string.todo_add else R.string.todo_edit)
            .setView(view)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.todo_save) { _, _ ->
                val title = titleInput.text.toString().trim()
                if (title.isEmpty()) return@setPositiveButton
                if (item == null) mRepository.add(title, dueDate, important.isChecked)
                else mRepository.update(item.id, title, dueDate, important.isChecked)
                refresh()
            }
        if (item != null) {
            builder.setNeutralButton(R.string.todo_delete) { _, _ -> showDeleteConfirm(item) }
        }
        builder.show()
    }

    private companion object {
        const val FILTER_ALL = 0
        const val FILTER_OPEN = 1
        const val FILTER_DONE = 2
    }
}
