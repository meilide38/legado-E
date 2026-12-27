package io.legado.app.countdown.todo

import java.time.LocalDate

/**
 * 待办事项。
 * @author AI-Generated
 */
data class TodoItem(
    val id: String,
    val title: String,
    val isDone: Boolean = false,
    val dueDate: LocalDate? = null,
    val isImportant: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = createdAt,
)
