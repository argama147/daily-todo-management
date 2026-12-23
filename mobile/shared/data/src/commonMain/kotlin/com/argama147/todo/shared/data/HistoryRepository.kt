package com.argama147.todo.shared.data

import com.argama147.todo.shared.model.TaskHistory
import com.argama147.todo.shared.model.TaskHistoryItemId
import kotlinx.coroutines.flow.StateFlow

/**
 * 操作履歴と、その取り消し。操作を履歴に残すのは [TaskRepository] で、実体も同じもの。
 * 履歴の画面は、こちらだけを使う。
 */
interface HistoryRepository {
    /** 新しい順の操作履歴。起動した直後の、まだ読んでいない間は空 */
    val history: StateFlow<TaskHistory>

    /**
     * 履歴の操作を取り消す。成功したら、その1件を [history] から外す。
     * もう元の値に戻っていれば、何も送らずに外す。
     * タスクか戻す先のリストがなければ、NotFound で失敗し、履歴に残す。
     */
    suspend fun undo(id: TaskHistoryItemId): Result<Unit>
}
