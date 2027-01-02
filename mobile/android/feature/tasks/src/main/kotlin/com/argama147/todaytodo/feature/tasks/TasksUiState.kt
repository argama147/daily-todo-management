package com.argama147.todaytodo.feature.tasks

import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.ListSortOrder
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.ViewMode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/** 一覧画面の状態。表示方式と、分かっているタブは、一覧がまだないときも出す。 */
sealed interface TasksUiState {
    /** 選んでいる表示方式と、そのタブ。設定を読み終わるまでは null */
    val tabs: TasksTabs?

    /** 前回の一覧がなく、取得を待っている */
    data class Loading(override val tabs: TasksTabs? = null) : TasksUiState

    /** 前回の一覧がなく、取得もできなかった */
    data class Failed(override val tabs: TasksTabs) : TasksUiState

    data class Content(
        override val tabs: TasksTabs,
        val today: LocalDate,
        /** 前回の内容を出している間だけ、その取得した時刻 */
        val staleSince: LocalDateTime? = null,
        /** 1,000件を超えて打ち切られたリストがある（D4） */
        val truncated: Boolean = false,
        val refreshing: RefreshTrigger? = null,
        val message: TasksMessage? = null,
        /** ＋で追加できるリスト。選択中のフィルターセットで絞ったもの */
        val addLists: List<TaskList> = emptyList(),
        /** 前回追加したリスト（S4）。期限別で追加するときの、はじめのリスト */
        val lastAddedList: TaskListId? = null,
    ) : TasksUiState
}

/** 表示方式ごとのタブ。はじめに開くタブだけを決め、その後にどのタブを見ているかは画面が持つ。 */
sealed interface TasksTabs {
    val viewMode: ViewMode

    /** 期限別 */
    data class ByDue(
        val tabs: List<DueTab>,
        val initialTab: DueCategory?,
        /** 本日・期限切れ・完了のどれにもタスクがない（W10） */
        val nothingForToday: Boolean = false,
    ) : TasksTabs {
        override val viewMode get() = ViewMode.BY_DUE
    }

    /** リスト別。一覧を取得するまでは [tabs] が空 */
    data class ByList(
        val tabs: List<ListTab> = emptyList(),
        val initialTab: TaskListId? = null,
    ) : TasksTabs {
        override val viewMode get() = ViewMode.BY_LIST
    }
}

/** 期限別の1区分と、そこに並べるカード */
data class DueTab(val category: DueCategory, val cards: List<TaskCardState> = emptyList()) {
    /** タブの件数。「99+」にするのは画面側 */
    val count: Int get() = cards.size
}

/** リスト別の1リストと、そこに並べるカード */
data class ListTab(
    val list: TaskList,
    val sortOrder: ListSortOrder,
    /** 未完了。サブタスクは親のすぐ下に続く */
    val active: List<TaskCardState>,
    /** 「完了（N件）」に畳んでおくもの */
    val completed: List<TaskCardState>,
) {
    /** タブの件数。未完了だけを数える */
    val count: Int get() = active.size
}

data class TaskCardState(
    val task: Task,
    /** リスト別ではタブで分かるので null */
    val listTitle: String? = null,
    /** 期限の札に出す区分。札を出さないときは null */
    val dueLabel: DueCategory? = null,
    /** 完了した日。リスト別の「完了」に畳んだカードだけに出す */
    val completedOn: LocalDate? = null,
    /** 字下げの深さ。サブタスクは 1 から */
    val depth: Int = 0,
    /** 追加の応答を待っている仮のカード。タップも丸ボタンも並べ替えも効かない */
    val pending: Boolean = false,
)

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

    /** 完了にした。タスク名と行き先「完了」を伝え、5秒だけ「元に戻す」を出す（L3・L6） */
    data class Completed(val taskId: TaskId, val title: String) : TasksMessage

    /**
     * 完了を取り消した。5秒だけ、戻り先を伝える。「元に戻す」は出さない（L7）。
     *
     * @param destination 期限別での戻り先の区分。リスト別は区分のタブがないので null
     */
    data class Reopened(val taskId: TaskId, val title: String, val destination: DueCategory?) : TasksMessage

    /**
     * 詳細から戻るときに送った文字が、保存できなかった。「入力に戻る」で、入力した文字のまま詳細を開き直す。
     * タイトルとメモの両方が失敗したときは、1つにまとめて [edits] に両方を持つ
     */
    data class EditFailed(
        val taskId: TaskId,
        val title: String,
        val edits: List<TaskEdit>,
        val reason: AppError,
    ) : TasksMessage

    /**
     * 詳細から削除した。「元に戻す」は [com.argama147.todo.shared.data.TaskSnapshot.undoableDeletes] にある間だけ出す。
     * 5秒を数えるのは TaskRepository で、ここでは数えない。[subtaskCount] は削除する前に数えたサブタスクの数
     */
    data class Deleted(val taskId: TaskId, val title: String, val subtaskCount: Int) : TasksMessage

    /**
     * 追加できた。5秒だけ、どこにあるかを伝え、「開く」を出す（S5）。
     * 続けて追加したら、最後の1件だけ出す
     */
    data class Added(val taskId: TaskId, val place: AddedPlace) : TasksMessage

    /**
     * 追加できなかった。押すまで残し、「入力に戻る」で、入力した中身のままシートを開き直す。
     * 続けて失敗したら、失敗した順に1件ずつ出す。
     *
     * @param number 失敗ごとの番号。同じ中身の失敗が続いても、通知を見分けて、2件目も出す（data class の等しさでは見分けられない）
     */
    data class AddFailed(val input: NewTask, val reason: AppError, val number: Int) : TasksMessage

    /** 操作が失敗し、一覧は元に戻った */
    data class OperationFailed(val operation: TaskAction, val reason: AppError) : TasksMessage
}

/** 一覧画面でタスクにできる操作 */
enum class TaskAction { COMPLETE, REOPEN, REORDER, DELETE, MOVE_LIST, CHANGE_DUE, REVERT }

/** 追加したタスクがある所。期限別では区分、リスト別ではリスト名 */
sealed interface AddedPlace {
    data class Category(val category: DueCategory) : AddedPlace

    data class ListName(val title: String) : AddedPlace
}

/** 追加のシートに入力した中身。送るとき、失敗して開き直すときに持ち回る */
data class NewTask(val title: String, val notes: String?, val due: LocalDate?, val listId: TaskListId)
