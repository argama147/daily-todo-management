package com.argama147.todo.shared.model

import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** 端末に残す操作履歴。新しいものが先で、最新20件だけを持つ（W21）。 */
@Serializable
data class TaskHistory(val items: List<TaskHistoryItem> = emptyList()) {
    fun add(item: TaskHistoryItem): TaskHistory = TaskHistory((listOf(item) + items).take(MAX_ITEMS))

    /** 取り消しが済んだものを外す。取り消したこと自体は履歴に残さない */
    fun remove(id: TaskHistoryItemId): TaskHistory = TaskHistory(items.filterNot { it.id == id })

    companion object {
        const val MAX_ITEMS = 20
    }
}

@Serializable
@JvmInline
value class TaskHistoryItemId(val value: String)

/** 操作履歴の1件。 */
@Serializable
data class TaskHistoryItem(
    val id: TaskHistoryItemId,
    val at: Instant,
    val taskId: TaskId,
    /** 操作したときのタイトル。タイトルを変えたときは新しいほう */
    val taskTitle: String,
    val operation: TaskOperation,
) {
    /**
     * いまの一覧で、この操作を取り消すには何をすればよいか。
     * その後に同じ項目を別の値へ変えていても、この操作の前の値に戻す（Web版と同じ）。
     */
    fun planUndo(lists: List<TaskList>, tasks: List<Task>): UndoPlan {
        if (!operation.canUndo) return UndoPlan.NotUndoable
        val task = tasks.find { it.id == taskId } ?: return UndoPlan.TargetMissing
        return when (operation) {
            is TaskOperation.ChangeTitle -> undoEdit(task, TaskEdit.Title(operation.before))
            is TaskOperation.ChangeNotes -> undoEdit(task, TaskEdit.Notes(operation.before))
            is TaskOperation.ChangeDue -> undoEdit(task, TaskEdit.Due(operation.before))
            is TaskOperation.ChangeCompletion -> undoEdit(task, TaskEdit.Completion(!operation.completed))
            is TaskOperation.MoveToList -> undoMove(task, operation, lists, tasks)
            TaskOperation.Create, TaskOperation.Delete -> UndoPlan.NotUndoable
        }
    }

    private fun undoEdit(task: Task, edit: TaskEdit): UndoPlan =
        if (edit.changes(task)) UndoPlan.Edit(edit) else UndoPlan.AlreadyUndone

    private fun undoMove(
        task: Task,
        move: TaskOperation.MoveToList,
        lists: List<TaskList>,
        tasks: List<Task>,
    ): UndoPlan {
        if (task.listId == move.from) return UndoPlan.AlreadyUndone
        if (lists.none { it.id == move.from }) return UndoPlan.TargetMissing
        val previous = tasks.find { it.id == move.previousId }
        return UndoPlan.Move(
            destinationListId = move.from,
            previousId = previous?.id?.takeIf {
                // 完了したタスクは先頭にしか置けない（Google の制限）
                task.status == TaskStatus.NEEDS_ACTION &&
                    previous.listId == move.from && previous.parentId == null
            },
        )
    }

    companion object {
        /** [task] は操作する前のタスク。追加のときは、できたタスク */
        fun of(task: Task, operation: TaskOperation, at: Instant): TaskHistoryItem = TaskHistoryItem(
            id = TaskHistoryItemId(Uuid.random().toString()),
            at = at,
            taskId = task.id,
            taskTitle = if (operation is TaskOperation.ChangeTitle) operation.after else task.title,
            operation = operation,
        )
    }
}

/** 履歴に残す操作。1項目の変更を1件にする（Q19）。手動順の並べ替えは残さない。 */
@Serializable
sealed interface TaskOperation {
    /** 取り消しのボタンを出せるか。実際に戻せるかは [TaskHistoryItem.planUndo] で決まる */
    val canUndo: Boolean get() = true

    @Serializable
    @SerialName("create")
    data object Create : TaskOperation {
        override val canUndo get() = false
    }

    @Serializable
    @SerialName("changeTitle")
    data class ChangeTitle(val before: String, val after: String) : TaskOperation

    @Serializable
    @SerialName("changeNotes")
    data class ChangeNotes(val before: String?, val after: String?) : TaskOperation

    @Serializable
    @SerialName("changeDue")
    data class ChangeDue(val before: LocalDate?, val after: LocalDate?) : TaskOperation

    /** 完了（true）か、完了の取消（false） */
    @Serializable
    @SerialName("changeCompletion")
    data class ChangeCompletion(val completed: Boolean) : TaskOperation

    /** 別のリストへの移動 */
    @Serializable
    @SerialName("moveToList")
    data class MoveToList(
        val from: TaskListId,
        val to: TaskListId,
        /** 移動する前に、すぐ上にあったタスク。null なら先頭にあった */
        val previousId: TaskId?,
    ) : TaskOperation

    @Serializable
    @SerialName("delete")
    data object Delete : TaskOperation {
        override val canUndo get() = false
    }

    companion object {
        /** [task] に [edit] をしたときに残す操作。中身が変わらないなら null */
        fun of(task: Task, edit: TaskEdit): TaskOperation? = when {
            !edit.changes(task) -> null

            else -> when (edit) {
                is TaskEdit.Title -> ChangeTitle(before = task.title, after = edit.title)
                is TaskEdit.Notes -> ChangeNotes(before = task.notes, after = edit.notes)
                is TaskEdit.Due -> ChangeDue(before = task.due, after = edit.due)
                is TaskEdit.Completion -> ChangeCompletion(edit.completed)
            }
        }

        /**
         * [task] を [destinationListId] へ移したときに残す操作。同じリストの中での並べ替えなら null。
         *
         * @param tasks 移動する前の一覧。戻す場所を覚えるのに使う
         */
        fun ofMove(task: Task, destinationListId: TaskListId?, tasks: List<Task>): TaskOperation? {
            if (destinationListId == null || destinationListId == task.listId) return null
            return MoveToList(from = task.listId, to = destinationListId, previousId = placeOf(task, tasks))
        }

        /**
         * 戻すときに、どのタスクのすぐ下に置くか。
         * 移動の API は親を指定できず、サブタスクも一番上の階層に戻るので、親のすぐ下を覚える。
         */
        private fun placeOf(task: Task, tasks: List<Task>): TaskId? = task.parentId ?: tasks
            .filter { it.listId == task.listId && it.parentId == null && it.status == TaskStatus.NEEDS_ACTION }
            .filter { TaskCategorizer.ManualOrder.compare(it, task) < 0 }
            .maxWithOrNull(TaskCategorizer.ManualOrder)
            ?.id
    }
}

/** 取り消すためにすること。 */
sealed interface UndoPlan {
    /** TaskRepository.editTask に渡す */
    data class Edit(val edit: TaskEdit) : UndoPlan

    /** TaskRepository.moveTask に渡す */
    data class Move(val destinationListId: TaskListId, val previousId: TaskId?) : UndoPlan

    /** もう元の値に戻っている。何も送らず、履歴から外す */
    data object AlreadyUndone : UndoPlan

    /** タスクか、戻す先のリストが手元の一覧にない */
    data object TargetMissing : UndoPlan

    /** 追加と削除。取り消せない（W21） */
    data object NotUndoable : UndoPlan
}

private fun TaskEdit.changes(task: Task): Boolean = when (this) {
    is TaskEdit.Title -> title != task.title
    is TaskEdit.Notes -> notes != task.notes
    is TaskEdit.Due -> due != task.due
    is TaskEdit.Completion -> completed != (task.status == TaskStatus.COMPLETED)
}
