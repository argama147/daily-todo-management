package com.argama147.todaytodo.feature.tasks

import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskId
import kotlinx.coroutines.Deferred

/**
 * 詳細から戻るときに、一覧へ頼む操作。詳細の ViewModel は閉じると結果を受け取れないので、一覧が代わりに送る。
 * 一覧が画面にない間に届いた分は、一覧が戻ってきたときに受け取る
 */
sealed interface TasksCommand {
    /** 書きかけの文字を保存する。失敗したら、一覧の通知の「入力に戻る」で詳細を開き直す */
    data class SaveEdit(val taskId: TaskId, val edit: TaskEdit) : TasksCommand

    /**
     * 詳細を閉じたときに送っている最中だった保存。もう一度送らず、[outcome] を待って、失敗したら
     * 一覧の通知の「入力に戻る」で伝える。成功したら何も出さない
     */
    data class WatchEdit(
        val taskId: TaskId,
        val edit: TaskEdit,
        val outcome: Deferred<Result<Task>>,
    ) : TasksCommand

    /** 完了にする。一覧で完了にしたときと同じ通知を出す */
    data class Complete(val taskId: TaskId) : TasksCommand
}
