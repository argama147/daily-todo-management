package com.argama147.todaytodo.feature.taskdetail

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
)
