package com.argama147.todaytodo.feature.taskdetail

import com.argama147.todo.shared.model.TaskListId
import kotlinx.datetime.LocalDate

/** 詳細画面から出る操作 */
internal data class TaskDetailActions(
    val back: () -> Unit = {},
    val toggleCompletion: () -> Unit = {},
    val startEdit: (TextField) -> Unit = {},
    val textChange: (String) -> Unit = {},
    /** 欄を離れた。「保存」も同じ */
    val commit: () -> Unit = {},
    val cancel: () -> Unit = {},
    /** 保存に失敗して残している欄の「やめる」 */
    val cancelRetained: (TextField) -> Unit = {},
    val selectDue: (LocalDate?) -> Unit = {},
    /** 移す先のリストを選んだ。今のリストでも呼ぶ（何も送らない） */
    val moveToList: (TaskListId) -> Unit = {},
    /** ごみ箱 */
    val delete: () -> Unit = {},
)
