package com.argama147.todaytodo.feature.tasks

import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.ListSortOrder
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.ViewMode

/** 一覧画面から出る操作 */
internal data class TasksActions(
    val refresh: () -> Unit = {},
    val pullToRefresh: () -> Unit = {},
    val selectViewMode: (ViewMode) -> Unit = {},
    val dueTabShown: (DueCategory) -> Unit = {},
    val listTabShown: (TaskListId) -> Unit = {},
    val selectSortOrder: (TaskListId, ListSortOrder) -> Unit = { _, _ -> },
    val messageShown: () -> Unit = {},
)
