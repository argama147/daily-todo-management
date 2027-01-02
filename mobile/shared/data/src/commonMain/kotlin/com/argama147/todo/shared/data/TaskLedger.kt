package com.argama147.todo.shared.data

import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.TaskStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.Job
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/**
 * BFF から取得した一覧（[fetched]）と、その後に端末でした操作（[changes]、した順）。
 *
 * 一覧そのものは書き換えず、見せるときに操作を重ねる。
 * 失敗した操作は [changes] から外すだけで元に戻り、ほかの操作には影響しない。
 */
internal data class TaskLedger(
    val fetched: FetchedTasks? = null,
    val changes: List<TaskChange> = emptyList(),
) {
    /** BFF が受け付けた操作だけを重ねた一覧 */
    val confirmedTasks: List<Task>
        get() = changes.filter { it.phase == ChangePhase.APPLIED }
            .fold(fetched?.tasks.orEmpty()) { tasks, change -> tasks.with(change) }

    fun find(change: TaskChange): TaskChange? = changes.find { it.isSameAs(change) }

    fun confirmedTask(id: TaskId): Task? = confirmedTasks.find { it.id == id }

    fun toSnapshot(): TaskSnapshot? {
        if (fetched == null) return null
        val undoableDeletes = mutableListOf<Task>()
        val tasks = changes.fold(fetched.tasks) { tasks, change ->
            if (change.phase == ChangePhase.UNDOABLE) tasks.find { it.id == change.taskId }?.let(undoableDeletes::add)
            tasks.with(change)
        }
        return TaskSnapshot(
            lists = fetched.lists,
            tasks = tasks,
            fetchedAt = fetched.fetchedAt,
            truncated = fetched.truncated,
            savingTaskIds = changes
                .filter { it.phase == ChangePhase.SENDING && it.action != ChangeAction.Remove }
                .mapTo(LinkedHashSet()) { it.taskId },
            creatingTaskIds = changes
                .filter { it.phase == ChangePhase.SENDING && it.action is ChangeAction.Insert }
                .mapTo(LinkedHashSet()) { it.taskId },
            undoableDeletes = undoableDeletes,
        )
    }

    /** 端末に残すもの。応答待ちの操作は、通ったかどうか分からないので残さない */
    fun toCache(): CachedTasks? = fetched?.let {
        CachedTasks(
            fetched = it.copy(tasks = confirmedTasks),
            pendingDeletes = changes
                .filter { change -> change.action == ChangeAction.Remove && change.phase != ChangePhase.APPLIED }
                .map { change -> change.taskId },
        )
    }

    fun add(change: TaskChange) = copy(changes = changes + change)

    fun remove(change: TaskChange) = copy(changes = changes.filterNot { it.isSameAs(change) })

    /** 取り消せる時間が過ぎた削除を、送る段階に進める */
    fun sending(change: TaskChange) = copy(
        changes = changes.map { if (it.isSameAs(change)) it.copy(phase = ChangePhase.SENDING) else it },
    )

    /** BFF が受け付けた。[result] は BFF が返したタスク */
    fun applied(change: TaskChange, result: Task?): TaskLedger = copy(
        changes = changes.map {
            when {
                it.isSameAs(change) -> it.applied(result)

                // 追加の応答を待つ間にした操作は、仮の ID を指している
                change.action is ChangeAction.Insert && result != null ->
                    it.renamed(from = change.taskId, to = result.id)

                else -> it
            }
        },
    )

    /**
     * 取り直した一覧に置き換える。
     * [included] は取り直す前に BFF が受け付けていた操作で、もう一覧に入っているので外す。
     * 取り直している間に受け付けられたものは、入っているか分からないので重ねたままにする。
     */
    fun refetched(fetched: FetchedTasks, included: List<TaskChange>): TaskLedger {
        val remaining = changes.filterNot { change -> included.any { it.isSameAs(change) } }
        return TaskLedger(fetched = fetched, changes = remaining.withShadows(this.fetched, fetched))
    }

    /**
     * 追加の応答を待つ間に取り直したとき、BFF がもう作り終えていると、本物のタスクと仮のカードが2枚並ぶ。
     * 追加を始めた後の取り直しで初めて現れた、リスト・タイトル・メモ・期限が同じタスクを、1件だけ隠す。
     * 前からある同じ内容のタスクは隠さない。隠したタスクは、応答が届くと仮のカードと入れ替わり、失敗したら出る
     */
    private fun List<TaskChange>.withShadows(before: FetchedTasks?, after: FetchedTasks): List<TaskChange> {
        val known = before?.tasks.orEmpty().mapTo(HashSet()) { it.id } + map { it.taskId }
        val claimed = mapNotNullTo(HashSet()) { (it.action as? ChangeAction.Insert)?.shadowId }
        return map { change ->
            val action = change.action
            if (change.phase != ChangePhase.SENDING || action !is ChangeAction.Insert) return@map change
            val kept = action.shadowId?.takeIf { id -> after.tasks.any { it.id == id } }
            val shadow = kept ?: after.tasks
                .firstOrNull { it.id !in known && it.id !in claimed && it.sameContentAs(action.task) }
                ?.id
                ?.also(claimed::add)
            change.copy(action = action.copy(shadowId = shadow))
        }
    }
}

private fun Task.sameContentAs(other: Task) =
    listId == other.listId && title == other.title && notes == other.notes && due == other.due

/** BFF から取得した一覧 */
@Serializable
internal data class FetchedTasks(
    val lists: List<TaskList>,
    val tasks: List<Task>,
    val fetchedAt: Instant,
    val truncated: Boolean,
)

/** 端末でした1つの操作 */
internal data class TaskChange(
    val taskId: TaskId,
    val action: ChangeAction,
    val phase: ChangePhase = ChangePhase.SENDING,
    /** 結果が決まったら完了する。操作の目印も兼ねる */
    val done: CompletableJob = Job(),
    /** 削除を送るか取り消すか。先に決めたほうが勝つ */
    val shouldSend: CompletableDeferred<Boolean> = CompletableDeferred(),
) {
    fun isSameAs(other: TaskChange) = done === other.done

    /**
     * [earlier] の結果を待ってから送る必要があるか。
     * 同じタスクの操作と、置く場所が前の結果で変わる移動どうしは、した順に送る。
     */
    fun mustFollow(earlier: TaskChange): Boolean =
        involvedTaskIds.any { it in earlier.involvedTaskIds } ||
            (action is ChangeAction.Move && earlier.action is ChangeAction.Move)

    private val involvedTaskIds: List<TaskId>
        get() = listOfNotNull(taskId, (action as? ChangeAction.Move)?.previousId)

    fun applied(result: Task?): TaskChange = when {
        result == null || action is ChangeAction.Move -> copy(phase = ChangePhase.APPLIED)

        action is ChangeAction.Insert ->
            copy(phase = ChangePhase.APPLIED, taskId = result.id, action = ChangeAction.Insert(result))

        else -> copy(phase = ChangePhase.APPLIED, action = ChangeAction.Overwrite(result))
    }

    fun renamed(from: TaskId, to: TaskId): TaskChange = copy(
        taskId = if (taskId == from) to else taskId,
        action = if (action is ChangeAction.Move && action.previousId == from) action.copy(previousId = to) else action,
    )
}

internal enum class ChangePhase {
    /** 削除だけ。まだ取り消せる */
    UNDOABLE,

    /** BFF の応答か、前の操作の結果を待っている */
    SENDING,

    /** BFF が受け付けた。次に取り直すまで重ねておく */
    APPLIED,
}

internal sealed interface ChangeAction {
    /** [shadowId] は、取り直しで先に届いていた同じ内容のタスク。応答が届くまで隠す */
    data class Insert(val task: Task, val shadowId: TaskId? = null) : ChangeAction

    data class Edit(val edit: TaskEdit, val at: Instant) : ChangeAction

    /** 変更の応答で届いた中身に置き換える */
    data class Overwrite(val task: Task) : ChangeAction

    data class Move(val previousId: TaskId?, val destinationListId: TaskListId?) : ChangeAction

    data object Remove : ChangeAction
}

private fun List<Task>.with(change: TaskChange): List<Task> = when (val action = change.action) {
    is ChangeAction.Insert -> filterNot { it.id == action.shadowId }.placed(action.task, previousId = null)

    is ChangeAction.Edit -> replaced(change.taskId) { it.edited(action.edit, action.at) }

    // 並び順は端末で付け直していることがあり、BFF の position とは比べられない。置き場所は今のままにする
    is ChangeAction.Overwrite -> replaced(change.taskId) {
        action.task.copy(listId = it.listId, parentId = it.parentId, position = it.position)
    }

    is ChangeAction.Move -> moved(change.taskId, action.previousId, action.destinationListId)

    ChangeAction.Remove -> withSubtasksOf(change.taskId).let { removed -> filterNot { it.id in removed } }
}

private fun List<Task>.replaced(id: TaskId, transform: (Task) -> Task): List<Task> =
    map { if (it.id == id) transform(it) else it }

private fun Task.edited(edit: TaskEdit, at: Instant): Task = when (edit) {
    is TaskEdit.Title -> copy(title = edit.title)

    is TaskEdit.Notes -> copy(notes = edit.notes)

    is TaskEdit.Due -> copy(due = edit.due)

    is TaskEdit.Completion -> copy(
        status = if (edit.completed) TaskStatus.COMPLETED else TaskStatus.NEEDS_ACTION,
        completedAt = if (edit.completed) at else null,
    )
}

private fun List<Task>.moved(id: TaskId, previousId: TaskId?, destinationListId: TaskListId?): List<Task> {
    val task = find { it.id == id } ?: return this
    if (destinationListId == null || destinationListId == task.listId) return placed(task, previousId)
    // 別のリストでは一番上の階層に入る。サブタスクも一緒に移して見せる
    val moving = withSubtasksOf(id)
    return map { if (it.id in moving) it.copy(listId = destinationListId) else it }
        .placed(task.copy(listId = destinationListId, parentId = null), previousId)
}

/** [task] を、同じ親を持つタスクの中で [previousId] の直後（なければ先頭）に置き、並び順を付け直す */
private fun List<Task>.placed(task: Task, previousId: TaskId?): List<Task> {
    val others = filterNot { it.id == task.id }
    val siblings = others
        .filter { it.listId == task.listId && it.parentId == task.parentId }
        .sortedWith(compareBy({ it.position }, { it.id.value }))
    val index = siblings.indexOfFirst { it.id == previousId } + 1
    val positions = (siblings.take(index) + task + siblings.drop(index))
        .withIndex()
        .associate { (order, sibling) -> sibling.id to order.toString().padStart(POSITION_LENGTH, '0') }
    return (others + task).map { positions[it.id]?.let { position -> it.copy(position = position) } ?: it }
}

private fun List<Task>.withSubtasksOf(id: TaskId): Set<TaskId> {
    val found = mutableSetOf(id)
    // 孫まであっても、増えなくなるまで回せばすべて見つかる
    do {
        val added = found.addAll(filter { it.parentId in found }.map { it.id })
    } while (added)
    return found
}

/** 数字の桁をそろえると、文字列のまま辞書順に比べられる */
private const val POSITION_LENGTH = 20
