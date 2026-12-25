package com.argama147.todaytodo.feature.tasks

import com.argama147.todo.shared.model.DueCategory

/** 一覧画面から出る操作 */
internal data class TasksActions(
    val refresh: () -> Unit = {},
    val pullToRefresh: () -> Unit = {},
    val tabShown: (DueCategory) -> Unit = {},
    val messageShown: () -> Unit = {},
)
