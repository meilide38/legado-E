package io.legado.app.countdown.ui

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ListView
import android.widget.TextView
import io.legado.app.R
import io.legado.app.countdown.countdown.CountdownEventOrder
import io.legado.app.countdown.data.CountdownDataProblem
import io.legado.app.countdown.model.CountdownEvent
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * 绑定一个页面空间的主页列表。
 * @author AI-Generated
 */
class HomePageController(
    context: Context,
    private val root: View,
    val space: String,
    onOpenEvent: (CountdownEvent) -> Unit,
    onAddWidget: (CountdownEvent) -> Unit,
    onEventActions: (CountdownEvent, View) -> Unit,
    onAdd: (String) -> Unit,
    onQueryChanged: (String) -> Unit,
) {
    private val mAdapter = CountdownEventAdapter(context, onAddWidget, onOpenEvent, onEventActions)
    private val mList: ListView = root.findViewById(R.id.countdownList)
    private val mSearchInput: EditText = root.findViewById(R.id.homeSearchInput)
    private val mEmptyState: View = root.findViewById(R.id.emptyState)
    private val mEmptyStateIcon: View = root.findViewById(R.id.emptyStateIcon)
    private val mEmptyTitle: TextView = root.findViewById(R.id.emptyTitle)
    private val mEmptyDescription: TextView = root.findViewById(R.id.emptyDescription)
    private val mAddButton: Button = root.findViewById(R.id.addCountdownButton)
    private val mIsTodo = space == CountdownEvent.SPACE_TODO

    init {
        mList.adapter = mAdapter
        mList.emptyView = mEmptyState
        mList.setOnItemClickListener { _, _, position, _ -> onOpenEvent(mAdapter.getItem(position)) }
        mList.setOnItemLongClickListener { _, _, position, _ ->
            onAddWidget(mAdapter.getItem(position))
            true
        }
        mAddButton.setOnClickListener { onAdd(space) }
        mSearchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: Editable?) {
                onQueryChanged(text?.toString().orEmpty())
            }
        })
        mSearchInput.hint = context.getString(
            if (mIsTodo) R.string.todo_search_hint else R.string.home_search_hint,
        )
        mAddButton.setText(if (mIsTodo) R.string.todo_add_event else R.string.action_add_countdown)
        showEmptyLabels()
    }

    fun hasTimedEvents(): Boolean = mAdapter.hasTimedEvents()

    fun setFontScale(overall: Float, body: Float) {
        mAdapter.setFontScale(overall, body)
        val chrome = overall.coerceAtMost(1.5f)
        HomeFontScale.apply(mSearchInput, 16f, chrome)
        HomeFontScale.apply(mAddButton, 16f, chrome)
        HomeFontScale.apply(mEmptyTitle, 31f, chrome)
        HomeFontScale.apply(mEmptyDescription, 24f, chrome)
        HomeFontScale.apply(root.findViewById(R.id.homeTimeAxisNote), 11f, chrome)
        HomeFontScale.apply(root.findViewById(R.id.homeTimeAxisArrow), 10f, chrome)
    }

    fun setEnabled(enabled: Boolean) {
        mList.isEnabled = enabled
        mAddButton.isEnabled = enabled
        mAddButton.alpha = if (enabled) 1f else 0.45f
    }

    fun tick(now: ZonedDateTime) {
        mAdapter.tickVisible(mList, now)
    }

    fun submit(
        allEvents: List<CountdownEvent>,
        today: LocalDate,
        now: ZonedDateTime,
        query: String,
    ) {
        val inSpace = allEvents.filter { it.space == space }
        val needle = query.trim()
        val visible = inSpace.filter { event ->
            needle.isEmpty() ||
                event.title.contains(needle, ignoreCase = true) ||
                event.subtitle.contains(needle, ignoreCase = true)
        }
        mAdapter.submit(CountdownEventOrder.sortedForDisplay(visible, today, now), today, now)
        if (inSpace.isNotEmpty()) {
            if (visible.isEmpty() && needle.isNotEmpty()) {
                mEmptyStateIcon.visibility = View.GONE
                mEmptyTitle.setText(R.string.home_no_match_title)
                mEmptyDescription.setText(R.string.home_no_match_description)
            } else {
                showEmptyLabels()
            }
        }
    }

    fun showEmptyLabels() {
        mEmptyStateIcon.visibility = View.VISIBLE
        mEmptyTitle.setText(if (mIsTodo) R.string.todo_empty else R.string.empty_title)
        mEmptyDescription.setText(
            if (mIsTodo) R.string.todo_empty_description else R.string.empty_description,
        )
    }

    fun showError(problem: CountdownDataProblem) {
        mAdapter.submit(emptyList(), LocalDate.now())
        mEmptyStateIcon.visibility = View.GONE
        if (problem == CountdownDataProblem.UNSUPPORTED_SCHEMA) {
            mEmptyTitle.setText(R.string.data_newer_version_title)
            mEmptyDescription.setText(R.string.data_newer_version_description)
        } else {
            mEmptyTitle.setText(R.string.data_error_title)
            mEmptyDescription.setText(R.string.data_error_description)
        }
    }
}
