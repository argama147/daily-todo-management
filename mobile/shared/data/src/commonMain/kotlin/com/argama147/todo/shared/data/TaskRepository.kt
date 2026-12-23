package com.argama147.todo.shared.data

import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import kotlinx.coroutines.flow.StateFlow
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/**
 * タスクの一覧と、一覧への操作。アプリの中で1つだけ作って使い回す。
 *
 * 操作は BFF の応答を待たずに [snapshot] へ反映し、失敗したらその操作だけを元に戻す。
 * 呼び出し元の画面が閉じても、始めた操作は最後まで続ける。
 *
 * 失敗した [Result] の例外は、いつも [com.argama147.todo.shared.model.AppException]。
 */
interface TaskRepository {
    /** いま見せる一覧。null は、まだ見せるものがない（前回の一覧がなく、取得も済んでいない） */
    val snapshot: StateFlow<TaskSnapshot?>

    /** 取り直して [snapshot] を上書きする。失敗したら今の一覧のまま（D6） */
    suspend fun refresh(): Result<Unit>

    /** リストの先頭に追加する。応答が来るまでは仮の ID で [snapshot] に出る */
    suspend fun createTask(listId: TaskListId, title: String, notes: String?, due: LocalDate?): Result<Task>

    suspend fun editTask(taskId: TaskId, edit: TaskEdit): Result<Task>

    /**
     * 並べ替えと、リストの移動。
     *
     * @param previousId このタスクの直後に置く。null なら先頭
     * @param destinationListId 移す先のリスト。null なら同じリストの中での並べ替え
     */
    suspend fun moveTask(
        taskId: TaskId,
        previousId: TaskId?,
        destinationListId: TaskListId? = null,
    ): Result<Task>

    /**
     * 一覧からすぐ外し、取り消せる時間（数秒）が過ぎたら BFF に送る（Q8）。
     * 削除か取り消しが済むまで戻らない。待っている間にアプリが終わったら、次に起動したときに送る。
     */
    suspend fun deleteTask(taskId: TaskId): Result<DeleteOutcome>

    /** 削除を取り消す。もう送り始めていて間に合わなければ false */
    fun undoDelete(taskId: TaskId): Boolean

    /** 取り消しを待っている削除を今すぐ送り、済むまで待つ。サインアウトの前に呼ぶ */
    suspend fun sendPendingDeletes()

    /**
     * 端末にある一覧と、済んでいない操作をすべて消す。
     * 別のアカウントに前の一覧を見せないために、サインアウトの後と、サインインの直前に必ず呼ぶ。
     * 保存した一覧を消せなかったら例外を投げる。そのときはサインインへ進まない。
     */
    suspend fun clear()
}

/** 見せる一覧。操作はもう反映してある。並べ分けは TaskCategorizer に渡して行う。 */
data class TaskSnapshot(
    val lists: List<TaskList>,
    /** 未完了の全件と、直近7日に完了したもの（D5）。順番に意味はない */
    val tasks: List<Task>,
    /** 最後に取得した時刻。前回の一覧を出している間は古い */
    val fetchedAt: Instant,
    /** どれかのリストが1,000件を超えて打ち切られた（D4） */
    val truncated: Boolean,
    /** 追加・変更・移動の応答を待っているタスク */
    val savingTaskIds: Set<TaskId>,
    /** 取り消せる削除。後から消したものが最後。「元に戻す」は、ここにある間だけ出す */
    val undoableDeletes: List<Task>,
)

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

enum class DeleteOutcome {
    DELETED,

    /** [TaskRepository.undoDelete] で取り消した。BFF には何も送っていない */
    UNDONE,
}
