package com.argama147.todo.shared.data

import com.argama147.todo.shared.model.TaskHistory
import com.argama147.todo.shared.model.TaskId
import kotlinx.serialization.Serializable

/**
 * 前回の一覧と操作履歴の保存先。どちらもサインインしている人のもので、[clear] で一度に消す。
 * 読めない・書けないときも、一覧は BFF から取り直せるので、消すとき以外は失敗を知らせない。
 */
internal interface TaskCache {
    /** 前回の一覧。ないか、壊れていて読めなければ null */
    suspend fun load(): CachedTasks?

    suspend fun save(tasks: CachedTasks)

    /** 操作履歴。壊れていて読めなければ空 */
    suspend fun loadHistory(): TaskHistory

    suspend fun saveHistory(history: TaskHistory)

    /** 消せなかったら例外を投げる。残ったまま進むと、次の人に見えてしまう */
    suspend fun clear()
}

@Serializable
internal data class CachedTasks(
    val fetched: FetchedTasks,
    /** 一覧から外したが、BFF にまだ届いていない削除。次に起動したときに送る */
    val pendingDeletes: List<TaskId>,
)
