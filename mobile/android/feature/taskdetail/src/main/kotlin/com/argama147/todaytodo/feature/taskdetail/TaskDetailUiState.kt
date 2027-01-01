package com.argama147.todaytodo.feature.taskdetail

import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskEdit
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
        val today: LocalDate,
        /** 「来週へ」の日付 */
        val nextWeek: LocalDate,
        val updatedAt: LocalDateTime,
        val completedAt: LocalDateTime?,
        val parent: RelatedTask?,
        val subtasks: List<RelatedTask>,
        /** 入力中の欄。一度に1つだけ */
        val editing: TextEdit?,
        /** 項目ごとの、保存している最中と失敗 */
        val due: FieldStatus = FieldStatus.Idle,
        val completion: FieldStatus = FieldStatus.Idle,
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
    /** 書きかけのまま戻ったときの、保存する文字 */
    val pendingEdit: TaskEdit? = null,
    /** 丸ボタンで完了にした */
    val completed: Boolean = false,
)
