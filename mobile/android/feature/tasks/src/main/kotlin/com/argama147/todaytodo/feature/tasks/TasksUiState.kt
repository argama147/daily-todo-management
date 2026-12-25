package com.argama147.todaytodo.feature.tasks

import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.Task
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/** 一覧画面の状態。タブは、一覧がまだないときも出す。 */
sealed interface TasksUiState {
    /** 出す区分。タブの順 */
    val tabs: List<DueTab>

    /** はじめに開くタブ。その後にどのタブを見ているかは、画面が持つ */
    val initialTab: DueCategory?

    /** 前回の一覧がなく、取得を待っている。設定を読み終わるまでは [tabs] も空 */
    data class Loading(
        override val tabs: List<DueTab> = emptyList(),
        override val initialTab: DueCategory? = null,
    ) : TasksUiState

    /** 前回の一覧がなく、取得もできなかった */
    data class Failed(
        override val tabs: List<DueTab>,
        override val initialTab: DueCategory?,
    ) : TasksUiState

    data class Content(
        override val tabs: List<DueTab>,
        override val initialTab: DueCategory?,
        /** [tabs] の区分ごとに並べるカード */
        val cards: Map<DueCategory, List<TaskCardState>>,
        val today: LocalDate,
        /** 本日・期限切れ・完了のどれにもタスクがない（W10） */
        val nothingForToday: Boolean,
        /** 前回の内容を出している間だけ、その取得した時刻 */
        val staleSince: LocalDateTime? = null,
        /** 1,000件を超えて打ち切られたリストがある（D4） */
        val truncated: Boolean = false,
        val refreshing: RefreshTrigger? = null,
        val message: TasksMessage? = null,
    ) : TasksUiState
}

/** 期限別のタブと件数。「99+」にするのは画面側 */
data class DueTab(val category: DueCategory, val count: Int = 0)

data class TaskCardState(val task: Task, val listTitle: String)

/** 更新を始めたきっかけ。見せ方が変わる */
enum class RefreshTrigger {
    /** 起動、日付の変更、メニュー、再試行。タブの下に線を出す */
    AUTO,

    /** 引っ張って更新。引っ張った所に丸い印を出す */
    PULL,
}

/** Snackbar で一度だけ伝えること */
sealed interface TasksMessage {
    /** 更新できず、今の一覧のまま（D6） */
    data object RefreshFailed : TasksMessage
}
