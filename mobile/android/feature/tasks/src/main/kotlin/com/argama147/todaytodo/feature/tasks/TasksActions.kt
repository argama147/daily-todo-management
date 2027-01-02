package com.argama147.todaytodo.feature.tasks

import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.ListSortOrder
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskId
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
    /** 完了にするか、未完了に戻す */
    val setCompleted: (TaskId, completed: Boolean) -> Unit = { _, _ -> },
    /** 完了にした通知の「元に戻す」。未完了に戻し、戻した通知は出さない */
    val undoCompleted: (TaskId) -> Unit = {},
    /** 削除の通知の「元に戻す」 */
    val undoDeleted: (TaskId) -> Unit = {},
    /** 同じ親の中で、previousId の直後に置く。null なら先頭 */
    val moveTask: (TaskId, previousId: TaskId?) -> Unit = { _, _ -> },
    val messageShown: () -> Unit = {},
    /** カードのタップで、詳細を開く */
    val openTask: (TaskId) -> Unit = {},
    /** ＋。見えているタブから決めた、はじめの期限とリストで、追加のシートを開く */
    val addTask: (AddStart) -> Unit = {},
    /** 追加の失敗の通知の「入力に戻る」。入力した中身のまま、シートを開き直す */
    val reopenAdd: (NewTask) -> Unit = {},
    /** 保存できなかった文字の通知の「入力に戻る」。入力した文字のまま、詳細を開き直す */
    val reopenDetail: (TaskId, List<TaskEdit>) -> Unit = { _, _ -> },
)
