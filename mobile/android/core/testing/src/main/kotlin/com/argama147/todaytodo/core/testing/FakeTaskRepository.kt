package com.argama147.todaytodo.core.testing

import com.argama147.todo.shared.data.DeleteOutcome
import com.argama147.todo.shared.data.TaskRepository
import com.argama147.todo.shared.data.TaskSnapshot
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskHistory
import com.argama147.todo.shared.model.TaskHistoryItemId
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.TaskStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.datetime.LocalDate

/**
 * ViewModel のテストに渡す [TaskRepository]。操作はすぐ [snapshot] に反映する。
 *
 * 楽観的更新や手動順の付け直しは、本物のテスト（mobile/shared の :data）が見るので、ここではまねない。
 */
class FakeTaskRepository(initial: TaskSnapshot? = null) : TaskRepository {
    override val snapshot = MutableStateFlow(initial)
    override val history = MutableStateFlow(TaskHistory())

    /** 呼ばれた操作。した順 */
    val calls = mutableListOf<TaskCall>()

    /** 入れておくと、null に戻すまで、操作がこの理由で失敗する */
    var failure: AppError? = null

    /** 入れておくと、complete するまで [refresh] が終わらない。更新している間の状態を確かめるときに使う */
    var refreshGate: CompletableDeferred<Unit>? = null

    /**
     * 入れておくと、complete するまで [editTask] が終わらない。complete に渡した理由で失敗し、null なら成功する。
     * 保存している途中の画面を確かめるときに使う
     */
    var editGate: CompletableDeferred<AppError?>? = null

    /**
     * 入れておくと、complete するまで [moveTask] が終わらない。complete に渡した理由で失敗し、null なら成功する。
     * 失敗したときは、一覧を元のリストに戻す。移している途中の画面を確かめるときに使う
     */
    var moveGate: CompletableDeferred<AppError?>? = null

    /**
     * 入れておくと、complete するまで [createTask] が終わらない。待つ間は仮のカード（local-N）が先頭に出て、
     * [TaskSnapshot.creatingTaskIds] に入る。complete に渡した理由で失敗し、null なら本物（created-N）に替わる。
     * gate は呼ばれた時点のものを使うので、続けて2件頼むときは、間に入れ替えられる
     */
    var createGate: CompletableDeferred<AppError?>? = null

    /** false にすると、削除したタスクを [TaskSnapshot.undoableDeletes] に入れない（取り消せる間がなかった場合） */
    var listDeletesAsUndoable = true

    private val pendingDeletes = mutableMapOf<TaskId, CompletableDeferred<Result<DeleteOutcome>>>()
    private var createdCount = 0

    /** 追加を頼まれた回数。仮の ID に使う。成功した数とは別に数えるので、2件を同時に待たせても重ならない */
    private var createRequests = 0

    override suspend fun refresh(): Result<Unit> {
        calls += TaskCall.Refresh
        refreshGate?.await()
        return result { }
    }

    override suspend fun createTask(
        listId: TaskListId,
        title: String,
        notes: String?,
        due: LocalDate?,
    ): Result<Task> {
        val gate = createGate
        if (gate == null) {
            return call(TaskCall.Create(listId, title, notes, due)) { created(listId, title, notes, due) }
        }
        calls += TaskCall.Create(listId, title, notes, due)
        createRequests++
        val draft = testTask(id = "local-$createRequests", title = title, listId = listId, due = due)
            .copy(notes = notes)
        updateSnapshot { it.copy(tasks = listOf(draft) + it.tasks, creatingTaskIds = it.creatingTaskIds + draft.id) }
        val reason = gate.await()
        updateSnapshot { it.copy(tasks = it.tasks - draft, creatingTaskIds = it.creatingTaskIds - draft.id) }
        return if (reason == null) {
            Result.success(created(listId, title, notes, due))
        } else {
            Result.failure(AppException(reason))
        }
    }

    private fun created(listId: TaskListId, title: String, notes: String?, due: LocalDate?): Task {
        createdCount++
        return testTask(id = "created-$createdCount", title = title, listId = listId, due = due)
            .copy(notes = notes)
            .also { task -> updateSnapshot { it.copy(tasks = listOf(task) + it.tasks) } }
    }

    override suspend fun editTask(taskId: TaskId, edit: TaskEdit): Result<Task> {
        val gate = editGate ?: return call(TaskCall.Edit(taskId, edit)) { replace(taskId) { it.edited(edit) } }
        calls += TaskCall.Edit(taskId, edit)
        val reason = gate.await()
        return if (reason == null) {
            Result.success(replace(taskId) { it.edited(edit) })
        } else {
            Result.failure(AppException(reason))
        }
    }

    override suspend fun moveTask(
        taskId: TaskId,
        previousId: TaskId?,
        destinationListId: TaskListId?,
    ): Result<Task> {
        val gate = moveGate ?: return call(TaskCall.Move(taskId, previousId, destinationListId)) {
            moved(taskId, destinationListId)
        }
        calls += TaskCall.Move(taskId, previousId, destinationListId)
        val before = snapshot.value
        moved(taskId, destinationListId)
        val reason = gate.await()
        return if (reason == null) {
            Result.success(find(taskId))
        } else {
            snapshot.value = before
            Result.failure(AppException(reason))
        }
    }

    /** 別のリストへ移すと、サブタスクも一緒に動き、移した先の一番上の階層になる。先頭への並べ替えまではまねない */
    private fun moved(taskId: TaskId, destinationListId: TaskListId?): Task {
        val task = find(taskId)
        if (destinationListId == null || destinationListId == task.listId) return task
        val moving = mutableSetOf(taskId)
        do {
            val added = moving.addAll(allTasks().filter { it.parentId in moving }.map { it.id })
        } while (added)
        updateSnapshot { current ->
            current.copy(
                tasks = current.tasks.map {
                    when (it.id) {
                        taskId -> it.copy(listId = destinationListId, parentId = null)
                        in moving -> it.copy(listId = destinationListId)
                        else -> it
                    }
                },
            )
        }
        return find(taskId)
    }

    /**
     * 一覧から外し、[undoDelete]、[sendPendingDeletes]、[failPendingDelete] のどれかが呼ばれるまで待つ。
     * 時間がたっても自分では進まない。サブタスクも一緒に外す。[TaskSnapshot.undoableDeletes] に入れるのは親だけ
     */
    override suspend fun deleteTask(taskId: TaskId): Result<DeleteOutcome> {
        calls += TaskCall.Delete(taskId)
        val task = find(taskId)
        val pending = CompletableDeferred<Result<DeleteOutcome>>()
        pendingDeletes[taskId] = pending
        val subtasks = allTasks().filter { it.parentId == taskId }
        updateSnapshot {
            val undoable = if (listDeletesAsUndoable) it.undoableDeletes + task else it.undoableDeletes
            it.copy(tasks = it.tasks - task - subtasks.toSet(), undoableDeletes = undoable)
        }

        val result = pending.await()
        updateSnapshot { it.copy(undoableDeletes = it.undoableDeletes - task) }
        if (result.getOrNull() != DeleteOutcome.DELETED) updateSnapshot { it.copy(tasks = it.tasks + task + subtasks) }
        return result
    }

    override fun undoDelete(taskId: TaskId): Boolean =
        pendingDeletes.remove(taskId)?.complete(Result.success(DeleteOutcome.UNDONE)) ?: false

    override suspend fun sendPendingDeletes() {
        val pending = pendingDeletes.values.toList()
        pendingDeletes.clear()
        pending.forEach { it.complete(result { DeleteOutcome.DELETED }) }
    }

    /** 待っている削除を、[reason] で失敗させる。カードは一覧に戻る。送り始めた後の失敗をまねる */
    fun failPendingDelete(taskId: TaskId, reason: AppError) {
        pendingDeletes.remove(taskId)?.complete(Result.failure(AppException(reason)))
    }

    override suspend fun undo(id: TaskHistoryItemId): Result<Unit> = call(TaskCall.Undo(id)) {
        history.update { it.remove(id) }
    }

    override suspend fun clear() {
        calls += TaskCall.Clear
        snapshot.value = null
        history.value = TaskHistory()
    }

    private fun <T> call(call: TaskCall, block: () -> T): Result<T> {
        calls += call
        return result(block)
    }

    private fun <T> result(block: () -> T): Result<T> =
        failure?.let { Result.failure(AppException(it)) } ?: Result.success(block())

    private fun allTasks(): List<Task> = snapshot.value?.tasks.orEmpty()

    private fun find(taskId: TaskId): Task = checkNotNull(allTasks().find { it.id == taskId }) {
        "一覧に $taskId がない。testSnapshot で先に入れておく"
    }

    private fun replace(taskId: TaskId, transform: (Task) -> Task): Task {
        val changed = transform(find(taskId))
        updateSnapshot { current -> current.copy(tasks = current.tasks.map { if (it.id == taskId) changed else it }) }
        return changed
    }

    private fun updateSnapshot(transform: (TaskSnapshot) -> TaskSnapshot) =
        snapshot.update { transform(it ?: testSnapshot()) }
}

/** [FakeTaskRepository] に届いた操作 */
sealed interface TaskCall {
    data object Refresh : TaskCall
    data class Create(val listId: TaskListId, val title: String, val notes: String?, val due: LocalDate?) : TaskCall
    data class Edit(val taskId: TaskId, val edit: TaskEdit) : TaskCall
    data class Move(val taskId: TaskId, val previousId: TaskId?, val destinationListId: TaskListId?) : TaskCall
    data class Delete(val taskId: TaskId) : TaskCall
    data class Undo(val id: TaskHistoryItemId) : TaskCall
    data object Clear : TaskCall
}

private fun Task.edited(edit: TaskEdit): Task = when (edit) {
    is TaskEdit.Title -> copy(title = edit.title)

    is TaskEdit.Notes -> copy(notes = edit.notes)

    is TaskEdit.Due -> copy(due = edit.due)

    is TaskEdit.Completion -> copy(
        status = if (edit.completed) TaskStatus.COMPLETED else TaskStatus.NEEDS_ACTION,
        completedAt = if (edit.completed) TEST_NOW else null,
    )
}
