package com.argama147.todaytodo.feature.taskdetail

import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskList
import kotlinx.coroutines.Deferred
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/** 詳細画面の状態 */
sealed interface TaskDetailUiState {
    /** 一覧がまだない */
    data object Loading : TaskDetailUiState

    /** 開いているタスクが一覧にない。別の端末で削除された */
    data object NotFound : TaskDetailUiState

    data class Content(
        val task: Task,
        val listTitle: String,
        /** 移す先に選べる、すべてのリスト。フィルターセットでは絞らない */
        val lists: List<TaskList> = emptyList(),
        val today: LocalDate,
        /** 「来週へ」の日付 */
        val nextWeek: LocalDate,
        val updatedAt: LocalDateTime,
        val completedAt: LocalDateTime?,
        val parent: RelatedTask?,
        val subtasks: List<RelatedTask>,
        /** 入力中の欄。一度に1つだけ */
        val editing: TextEdit?,
        /** 保存に失敗して、入力した文字と理由を出したまま残している欄。タップすると、その文字から直せる */
        val retained: List<TextEdit> = emptyList(),
        /** 項目ごとの、保存している最中と失敗 */
        val due: FieldStatus = FieldStatus.Idle,
        val completion: FieldStatus = FieldStatus.Idle,
        /** リストを移している最中と失敗。移している間は、移すことも削除もできない */
        val listMove: FieldStatus = FieldStatus.Idle,
    ) : TaskDetailUiState
}

/** 親とサブタスクの、表示だけの1行 */
data class RelatedTask(val title: String, val due: LocalDate?, val completed: Boolean)

enum class TextField { TITLE, NOTES }

/**
 * 入力中の文字。
 *
 * @param original 直し始める前の文字。「やめる」で戻す先
 * @param saved 背面に回ったときに保存した文字。まだ保存していなければ null
 */
data class TextEdit(
    val field: TextField,
    val text: String,
    val original: String,
    val status: FieldStatus = FieldStatus.Idle,
    val saved: String? = null,
)

sealed interface FieldStatus {
    data object Idle : FieldStatus

    data object Saving : FieldStatus

    data class Failed(val reason: AppError) : FieldStatus
}

/** 入力した文字のまま詳細を開き直すための、書きかけ */
data class DetailDraft(val field: TextField, val text: String)

/** 詳細を閉じるときに、一覧へ渡すもの */
data class DetailResult(
    /** 書きかけのまま戻ったときの、保存する文字。欄ごと */
    val pendingEdits: List<TaskEdit> = emptyList(),
    /** 丸ボタンで完了にした */
    val completed: Boolean = false,
    /** 閉じた時点で、まだ保存が終わっていない文字。一覧が結果を見て、失敗したら伝える */
    val savingEdits: List<SavingEdit> = emptyList(),
    /** 閉じた時点で送っている最中の操作（リストの移動、期限、未完了に戻す）と、失敗した元の文字への戻し */
    val operations: List<SavingOperation> = emptyList(),
    /** この画面で保存できた文字。一覧は、同じ欄の古い失敗の通知を出さない */
    val savedEdits: List<TaskEdit> = emptyList(),
    /** ごみ箱で削除した。一覧が削除を送り、「元に戻す」を出す */
    val delete: DeletedTask? = null,
)

/** 削除したタスク。通知の文に使う。サブタスクの数は、削除する前の詳細と同じ数え方 */
data class DeletedTask(val title: String, val subtaskCount: Int)

/** 詳細で送る、文字の保存以外の操作 */
enum class DetailOperation { MOVE_LIST, DUE, REOPEN, REVERT }

/** 送っている途中の操作。[outcome] は終わると出る。送り直さず、結果だけを見る */
data class SavingOperation(val operation: DetailOperation, val outcome: Deferred<Result<Task>>)

/** 保存している途中の文字。[outcome] は保存が終わると出る。送り直さず、結果だけを見る */
data class SavingEdit(val edit: TaskEdit, val outcome: Deferred<Result<Task>>)
