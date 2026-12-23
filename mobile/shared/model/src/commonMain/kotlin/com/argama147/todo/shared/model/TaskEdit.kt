package com.argama147.todo.shared.model

import kotlinx.datetime.LocalDate

/** 1項目の変更（Q19）。ほかの項目は変えない。 */
sealed interface TaskEdit {
    data class Title(val title: String) : TaskEdit

    /** null でメモを消す */
    data class Notes(val notes: String?) : TaskEdit

    /** null で期限なし */
    data class Due(val due: LocalDate?) : TaskEdit

    /** 完了か、完了の取消 */
    data class Completion(val completed: Boolean) : TaskEdit
}
