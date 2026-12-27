package io.legado.app.countdown.todo

import android.content.Context
import android.text.Spanned
import android.text.style.StrikethroughSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.TextView
import io.legado.app.R
import io.legado.app.countdown.ui.MarkdownText
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * 待办列表适配器。
 * @author AI-Generated
 */
class TodoAdapter(
    private val mContext: Context,
    private val mOnToggle: (TodoItem) -> Unit,
    private val mOnEdit: (TodoItem) -> Unit,
    private val mOnDelete: (TodoItem) -> Unit,
) : BaseAdapter() {
    private var mItems: List<TodoItem> = emptyList()
    private var mToday: LocalDate = LocalDate.now()

    fun submit(items: List<TodoItem>, today: LocalDate) {
        mItems = items.sortedWith(
            compareBy<TodoItem> { it.isDone }
                .thenByDescending { it.isImportant }
                .thenBy { it.dueDate ?: LocalDate.MAX }
                .thenByDescending { it.createdAt },
        )
        mToday = today
        notifyDataSetChanged()
    }

    override fun getCount(): Int = mItems.size
    override fun getItem(position: Int): TodoItem = mItems[position]
    override fun getItemId(position: Int): Long = getItem(position).id.hashCode().toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: LayoutInflater.from(mContext)
            .inflate(R.layout.item_countdown_todo, parent, false)
        val item = getItem(position)
        val check = view.findViewById<CheckBox>(R.id.todoCheck)
        check.setOnCheckedChangeListener(null)
        check.isChecked = item.isDone
        check.setOnCheckedChangeListener { _, _ -> mOnToggle(item) }
        val title = view.findViewById<TextView>(R.id.todoItemTitle)
        val baseColor = if (item.isDone) mContext.getColor(R.color.home_pencil)
            else mContext.getColor(R.color.home_ink)
        val rendered = MarkdownText.renderInline(mContext, item.title, baseColor, 24f)
        if (item.isDone) {
            rendered.setSpan(StrikethroughSpan(), 0, rendered.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        title.text = rendered
        title.contentDescription = item.title
        bindMeta(view, item)
        view.setOnClickListener { mOnEdit(item) }
        view.findViewById<View>(R.id.todoDelete).setOnClickListener { mOnDelete(item) }
        return view
    }

    private fun bindMeta(view: View, item: TodoItem) {
        val parts = mutableListOf<String>()
        if (item.isImportant) parts.add(mContext.getString(R.string.todo_important))
        item.dueDate?.let { due ->
            val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                .withLocale(mContext.resources.configuration.locales[0])
            val label = if (due.isBefore(mToday)) R.string.todo_overdue else R.string.todo_due
            parts.add(mContext.getString(label, due.format(formatter)))
        }
        val meta = view.findViewById<TextView>(R.id.todoItemMeta)
        meta.text = parts.joinToString(" · ")
        meta.visibility = if (parts.isEmpty()) View.GONE else View.VISIBLE
    }
}
