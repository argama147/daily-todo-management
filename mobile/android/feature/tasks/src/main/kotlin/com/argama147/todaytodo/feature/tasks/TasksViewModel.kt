package com.argama147.todaytodo.feature.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.argama147.todo.shared.data.DeleteOutcome
import com.argama147.todo.shared.data.SettingsRepository
import com.argama147.todo.shared.data.TaskRepository
import com.argama147.todo.shared.data.TaskSnapshot
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.AppSettings
import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.ListSortOrder
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskCategorizer
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.TaskStatus
import com.argama147.todo.shared.model.ViewMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import javax.inject.Inject
import kotlin.reflect.KClass
import kotlin.time.Duration.Companion.seconds

/** 一覧画面。並べ分けは共通ビルドの TaskCategorizer がし、ここでは設定・日付・更新の様子と合わせる。 */
// 画面の操作ごとに関数が1つ要るので、ViewModel の関数の数は上限を超える
@Suppress("TooManyFunctions")
@HiltViewModel
class TasksViewModel @Inject constructor(
    private val taskRepository: TaskRepository,
    private val settingsRepository: SettingsRepository,
    private val dateSource: DeviceDateSource,
) : ViewModel() {
    private val date = MutableStateFlow(dateSource.current())
    private val refreshState = MutableStateFlow(RefreshState())
    private val notices = MutableStateFlow(Notices())
    private var refreshJob: Job? = null

    /** 文字の保存の順番。あとの保存が成功したら、前の保存の失敗は伝えない */
    private var editCount = 0

    /** 追加の失敗の番号。同じ中身の失敗が続いても、通知を見分ける */
    private var addFailureCount = 0
    private val savedAt = mutableMapOf<Pair<TaskId, KClass<out TaskEdit>>, Int>()

    /** 削除した、または削除を頼まれたタスク。書きかけの文字は保存せずに捨てるので、入力に戻る通知を出さない */
    private val deleted = mutableSetOf<TaskId>()

    /** 削除を待つ間に、詳細から渡された操作が失敗した。「元に戻す」で戻ったときだけ伝える */
    private val heldFailures = mutableMapOf<TaskId, MutableList<TasksMessage.OperationFailed>>()

    val uiState: StateFlow<TasksUiState> = combine(
        settingsRepository.settings,
        taskRepository.snapshot,
        date,
        refreshState,
        notices,
        ::toUiState,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), TasksUiState.Loading())

    init {
        refresh()
        viewModelScope.launch {
            // 操作の後に TaskRepository が取り直したときも、もう前回の内容ではない。最初の1つは前回の一覧
            taskRepository.snapshot.mapNotNull { it?.fetchedAt }.distinctUntilChanged().drop(1).collect {
                refreshState.update { it.copy(upToDate = true) }
            }
        }
        viewModelScope.launch {
            // 取り消せる間だけ「元に戻す」を出す。5秒を数えるのは TaskRepository で、ここでは数えない
            var previous = emptySet<TaskId>()
            taskRepository.snapshot.filterNotNull().collect { snapshot ->
                val now = snapshot.undoableDeletes.map { it.id }.toSet()
                (previous - now).forEach { id -> notices.update { it.withoutDeleted(id) } }
                previous = now
            }
        }
    }

    fun refresh(trigger: RefreshTrigger = RefreshTrigger.AUTO) {
        // 前の結果を待つのをやめるだけで、取得は止まらない。同時に頼んだ分は TaskRepository がまとめる
        refreshJob?.cancel()
        refreshState.update { it.copy(running = trigger, failed = false) }
        notices.update { it.copy(other = it.other.takeUnless { shown -> shown == TasksMessage.RefreshFailed }) }
        refreshJob = viewModelScope.launch {
            val succeeded = taskRepository.refresh().isSuccess
            refreshState.value = RefreshState(upToDate = succeeded, failed = !succeeded)
            if (!succeeded) notices.update { it.showing(TasksMessage.RefreshFailed) }
        }
    }

    /** 前面に戻ったときと、端末の日付・時刻・タイムゾーンが変わったときに呼ぶ（W12） */
    fun onDateMayHaveChanged() {
        val current = dateSource.current()
        if (current == date.value) return
        date.value = current
        refreshState.update { it.copy(upToDate = false) }
        refresh()
    }

    /** 表示方式と、方式ごとのタブは、次に起動したときも同じにする（Q12） */
    fun onViewModeSelected(viewMode: ViewMode) = updateSettings { it.copy(viewMode = viewMode) }

    fun onDueTabShown(category: DueCategory) = updateSettings { it.copy(lastDueTab = category) }

    fun onListTabShown(listId: TaskListId) = updateSettings { it.copy(lastListTab = listId) }

    /** 並び順はリストごとに覚える（Q13） */
    fun onSortOrderSelected(listId: TaskListId, sortOrder: ListSortOrder) =
        updateSettings { it.copy(sortOrders = it.sortOrders + (listId to sortOrder)) }

    /**
     * 完了と、その取消（W13・W14）。一覧にはすぐ反映され、タスク名と行き先を伝える（L6・L7）。
     * 完了の通知の「元に戻す」から呼ぶときは [fromUndo] を true にする。通知を消すだけで、戻した通知は出さない
     */
    fun onCompletedChanged(taskId: TaskId, completed: Boolean, fromUndo: Boolean = false) {
        val task = taskRepository.snapshot.value?.tasks?.firstOrNull { it.id == taskId }
        viewModelScope.launch {
            when {
                fromUndo -> notices.update {
                    it.copy(other = it.other.takeUnless { shown -> shown.isCompletedOf(taskId) })
                }

                completed && task != null -> notices.update { it.showing(TasksMessage.Completed(taskId, task.title)) }

                task != null -> {
                    val viewMode = settingsRepository.settings.first().viewMode
                    val reopened = reopenedMessage(task, viewMode, date.value)
                    notices.update { it.showing(reopened) }
                }
            }
            operate(if (completed) TaskAction.COMPLETE else TaskAction.REOPEN, resultOf = taskId) {
                taskRepository.editTask(taskId, TaskEdit.Completion(completed))
            }
        }
    }

    /** 手動順の並べ替え（Q21）。同じ親の中で、[previousId] の直後に置く。null なら先頭 */
    fun onTaskMoved(taskId: TaskId, previousId: TaskId?) =
        operate(TaskAction.REORDER) { taskRepository.moveTask(taskId, previousId) }

    /**
     * 詳細の「戻る」で持ち帰った文字を送る。詳細はもう閉じているので、失敗は一覧の通知で伝える（U1）。
     * 失敗したときは、入力した文字のまま詳細を開き直せるように、文字を通知に持たせる
     */
    fun onEditSubmitted(taskId: TaskId, edit: TaskEdit) {
        val title = titleOf(taskId)
        val order = ++editCount
        viewModelScope.launch { editResult(taskId, title, edit, order, taskRepository.editTask(taskId, edit)) }
    }

    /** 詳細を閉じたときに送っていた保存の結果を待つ。送り直さず、失敗したときだけ通知で伝える（U1） */
    fun onEditWatched(taskId: TaskId, edit: TaskEdit, outcome: Deferred<Result<Task>>) {
        val title = titleOf(taskId)
        val order = ++editCount
        viewModelScope.launch { editResult(taskId, title, edit, order, outcome.await()) }
    }

    /** 詳細で保存できた文字。これより前に始めた同じ欄の保存が失敗しても、古い文字の通知は出さない */
    fun onEditSaved(taskId: TaskId, edit: TaskEdit) {
        supersede(taskId, edit, ++editCount)
    }

    /**
     * 詳細を閉じたときに送っていた、リストの移動・期限・「未完了に戻す」・元の文字への戻しの結果を待つ。
     * 送り直さず、失敗したときだけ通知で伝える（U2）
     */
    fun onOperationWatched(taskId: TaskId, operation: WatchedOperation, outcome: Deferred<Result<Task>>) {
        viewModelScope.launch {
            outcome.await().onFailure { cause ->
                val failure = operationFailed(operation.action, cause)
                if (taskId in deleted) {
                    // 削除の「元に戻す」を待っている間の失敗。戻したときに伝える。削除が終われば捨てる
                    heldFailures.getOrPut(taskId) { mutableListOf() } += failure
                } else {
                    notices.update { it.failing(failure) }
                }
            }
        }
    }

    /**
     * 詳細のごみ箱。確認なしで送り、「元に戻す」をすぐ出す。そのタスクの入力に戻る通知は出さない（U2）。
     * サブタスクの数は、詳細が削除する前に数えて渡す。undoableDeletes に入るのは親だけのため
     */
    fun onDeleteRequested(taskId: TaskId, title: String, subtaskCount: Int) {
        // 同じタスクの削除を待っている間は、2つ目を頼まない
        if (!deleted.add(taskId)) return
        notices.update { it.withoutEditsOf(taskId).showingDeleted(TasksMessage.Deleted(taskId, title, subtaskCount)) }
        viewModelScope.launch {
            taskRepository.deleteTask(taskId)
                .onSuccess { outcome ->
                    // 終わった。undoableDeletes に一度も入らなかったときも、「元に戻す」を消す
                    notices.update { it.withoutDeleted(taskId) }
                    if (outcome == DeleteOutcome.DELETED) heldFailures -= taskId else releaseHeld(taskId)
                }
                .onFailure { cause ->
                    // カードは TaskRepository が一覧に戻す。この削除の「元に戻す」だけを消し、ほかの削除には触れない
                    deleted -= taskId
                    notices.update { it.withoutDeleted(taskId).failing(operationFailed(TaskAction.DELETE, cause)) }
                    releaseHeld(taskId)
                }
        }
    }

    /**
     * ＋のシートで「追加」を押した。シートはもう閉じているので、送るのも結果を伝えるのも一覧がする（U3）。
     * 受け付けられたときだけ、追加したリストを覚える（S4）。失敗したら、入力した中身を通知に持たせる
     */
    fun onCreateRequested(input: NewTask) {
        viewModelScope.launch {
            taskRepository.createTask(input.listId, input.title, input.notes, input.due)
                .onSuccess { task ->
                    settingsRepository.update { it.copy(lastAddedList = input.listId) }
                    val place = addedPlace(task)
                    notices.update { it.withAdded(TasksMessage.Added(task.id, place)) }
                }
                .onFailure { cause ->
                    val reason = (cause as? AppException)?.error ?: AppError.Unexpected
                    notices.update { it.withAddFailure(TasksMessage.AddFailed(input, reason, ++addFailureCount)) }
                }
        }
    }

    /** 追加したタスクがある所。期限別なら区分、リスト別ならリスト名 */
    private suspend fun addedPlace(task: Task): AddedPlace {
        if (settingsRepository.settings.first().viewMode == ViewMode.BY_DUE) {
            val today = date.value
            TaskCategorizer.categoryOf(task, today.today, today.timeZone)?.let { return AddedPlace.Category(it) }
        }
        val listTitle = taskRepository.snapshot.value?.lists?.firstOrNull { it.id == task.listId }?.title.orEmpty()
        return AddedPlace.ListName(listTitle)
    }

    /** 削除の通知の「元に戻す」。書きかけの文字は戻らない */
    fun onDeleteUndone(taskId: TaskId) {
        val restored = taskRepository.undoDelete(taskId)
        notices.update { it.withoutDeleted(taskId) }
        // 間に合わなかったら、タスクは消えるので、deleted と取っておいた失敗は変えない
        if (restored) releaseHeld(taskId)
    }

    /** 削除を待つ間に届いた失敗を、タスクが戻ったので伝える */
    private fun releaseHeld(taskId: TaskId) {
        deleted -= taskId
        val held = heldFailures.remove(taskId).orEmpty()
        if (held.isNotEmpty()) notices.update { held.fold(it) { notices, failure -> notices.failing(failure) } }
    }

    private fun titleOf(taskId: TaskId) =
        taskRepository.snapshot.value?.tasks?.firstOrNull { it.id == taskId }?.title.orEmpty()

    private fun editResult(taskId: TaskId, title: String, edit: TaskEdit, order: Int, result: Result<Task>) {
        result.onSuccess { supersede(taskId, edit, order) }
        result.onFailure { cause ->
            val newerSaved = (savedAt[taskId to edit::class] ?: 0) > order
            if (taskId in deleted || newerSaved) return@onFailure
            val reason = (cause as? AppException)?.error ?: AppError.Unexpected
            notices.update { it.withEditFailure(TasksMessage.EditFailed(taskId, title, listOf(edit), reason)) }
        }
    }

    private fun supersede(taskId: TaskId, edit: TaskEdit, order: Int) {
        savedAt[taskId to edit::class] = order
        notices.update { it.withoutEditOf(taskId, edit) }
    }

    /** 出していた通知を閉じる。まだ待っている通知があれば、次にそれが出る */
    fun onMessageShown() {
        notices.update { it.dismissed() }
    }

    /** 失敗したら TaskRepository が一覧を元に戻すので、理由だけを伝える */
    private fun operate(action: TaskAction, resultOf: TaskId? = null, block: suspend () -> Result<Task>) {
        viewModelScope.launch {
            block().onFailure { cause ->
                // 完了と未完了に戻すは、失敗したら「完了しました」「戻しました」を出さず、失敗だけを伝える
                val failure = operationFailed(action, cause)
                notices.update { (if (resultOf != null) it.withoutResultOf(resultOf) else it).failing(failure) }
            }
        }
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { settingsRepository.update(transform) }
    }

    private companion object {
        /** 画面の作り直しでは購読を続け、離れたら止める */
        val STOP_TIMEOUT = 5.seconds
    }
}

private fun operationFailed(action: TaskAction, cause: Throwable): TasksMessage.OperationFailed {
    val reason = (cause as? AppException)?.error ?: AppError.Unexpected
    return TasksMessage.OperationFailed(action, reason)
}

private val WatchedOperation.action: TaskAction
    get() = when (this) {
        WatchedOperation.MOVE_LIST -> TaskAction.MOVE_LIST
        WatchedOperation.DUE -> TaskAction.CHANGE_DUE
        WatchedOperation.REOPEN -> TaskAction.REOPEN
        WatchedOperation.REVERT -> TaskAction.REVERT
    }

private fun TasksMessage?.isCompletedOf(taskId: TaskId) = this is TasksMessage.Completed && this.taskId == taskId

/** 完了を取り消した通知。期限別では戻り先の区分、リスト別では区分のタブがないので null（L7） */
private fun reopenedMessage(task: Task, viewMode: ViewMode, date: DeviceDate): TasksMessage.Reopened {
    val destination = if (viewMode == ViewMode.BY_DUE) {
        val reopened = task.copy(status = TaskStatus.NEEDS_ACTION, completedAt = null)
        TaskCategorizer.categoryOf(reopened, date.today, date.timeZone)
    } else {
        null
    }
    return TasksMessage.Reopened(task.id, task.title, destination)
}

/**
 * 出す通知と、待っている通知。順番は次のとおり（2027-01-02 に変更）。
 * 1. 削除の「元に戻す」（[urgent]）。5秒しかないので、すぐ出す
 * 2. 操作の失敗（[TasksMessage.OperationFailed]）。消さずに、来た順に出す。同じ失敗が続いたら1つ
 * 3. ほかの通知（完了、更新の失敗など）。あとから来たものに入れ替わる
 * 4. 追加できた（[added]）。最後の1件だけ。2. と 3. を上書きせず、その後に出す
 * 5. 入力した中身を持つ通知。押すまで残し、1〜4 が来たらそちらを先に出して、終わった後にまた出す。
 *    文字の保存の失敗（[edits]）は、タスクごとに1つにまとめる。追加の失敗（[addFailures]）は、失敗した順に1件ずつ
 */
private data class Notices(
    val urgent: TasksMessage.Deleted? = null,
    val failures: List<TasksMessage.OperationFailed> = emptyList(),
    val other: TasksMessage? = null,
    val added: TasksMessage.Added? = null,
    val edits: List<TasksMessage.EditFailed> = emptyList(),
    val addFailures: List<TasksMessage.AddFailed> = emptyList(),
) {
    val shown: TasksMessage?
        get() = urgent ?: failures.firstOrNull() ?: other ?: added ?: edits.firstOrNull() ?: addFailures.firstOrNull()

    fun showing(message: TasksMessage) = copy(other = message)

    /** 操作の失敗。後から来た通知で消さず、順に出す。待っている最後と同じ失敗は足さない */
    fun failing(message: TasksMessage.OperationFailed) =
        if (failures.lastOrNull() == message) this else copy(failures = failures + message)

    /** 追加できた。続けて追加したら、最後の1件だけにする */
    fun withAdded(message: TasksMessage.Added) = copy(added = message)

    /** 追加できなかった。消さずに、失敗した順に出す */
    fun withAddFailure(message: TasksMessage.AddFailed) = copy(addFailures = addFailures + message)

    /** 完了・未完了に戻すが失敗した。成功の通知は出さない */
    fun withoutResultOf(taskId: TaskId) = copy(
        other = other.takeUnless {
            (it is TasksMessage.Completed && it.taskId == taskId) ||
                (it is TasksMessage.Reopened && it.taskId == taskId)
        },
    )

    /** 続けて削除したときは、最後の1件だけを出す */
    fun showingDeleted(message: TasksMessage.Deleted) = copy(urgent = message)

    /** 「元に戻す」が使えなくなったか、取り消した。別の削除の通知は消さない */
    fun withoutDeleted(taskId: TaskId) = if (urgent?.taskId == taskId) copy(urgent = null) else this

    /** そのタスクを削除したので、入力に戻る通知は出さない */
    fun withoutEditsOf(taskId: TaskId) = copy(edits = edits.filterNot { it.taskId == taskId })

    /** 同じ欄を、あとから保存できた。古い文字の通知から、その欄を外す */
    fun withoutEditOf(taskId: TaskId, saved: TaskEdit) = copy(
        edits = edits.mapNotNull { failure ->
            if (failure.taskId != taskId) {
                failure
            } else {
                failure.copy(edits = failure.edits.filterNot { it.sameFieldAs(saved) })
                    .takeIf { it.edits.isNotEmpty() }
            }
        },
    )

    /** 同じタスクの失敗があれば、文字を足して1つにする。同じ欄の文字は新しいほうにする */
    fun withEditFailure(failure: TasksMessage.EditFailed): Notices {
        val existing = edits.firstOrNull { it.taskId == failure.taskId }
            ?: return copy(edits = edits + failure)
        val merged = existing.copy(
            edits = existing.edits.filterNot { old -> failure.edits.any { it.sameFieldAs(old) } } + failure.edits,
        )
        return copy(edits = edits.map { if (it === existing) merged else it })
    }

    /** いま出ている通知だけを消す。待っているものは残す */
    fun dismissed() = when {
        urgent != null -> copy(urgent = null)
        failures.isNotEmpty() -> copy(failures = failures.drop(1))
        other != null -> copy(other = null)
        added != null -> copy(added = null)
        edits.isNotEmpty() -> copy(edits = edits.drop(1))
        else -> copy(addFailures = addFailures.drop(1))
    }
}

private fun TaskEdit.sameFieldAs(other: TaskEdit) = when (this) {
    is TaskEdit.Title -> other is TaskEdit.Title
    is TaskEdit.Notes -> other is TaskEdit.Notes
    else -> this == other
}

private data class RefreshState(
    val running: RefreshTrigger? = null,
    /** 起動か日付の変更の後に、取得できた */
    val upToDate: Boolean = false,
    /** 最後の取得が失敗した */
    val failed: Boolean = false,
)

private fun toUiState(
    settings: AppSettings,
    snapshot: TaskSnapshot?,
    date: DeviceDate,
    refresh: RefreshState,
    notices: Notices,
): TasksUiState {
    if (snapshot == null) {
        val tabs = tabsWithoutTasks(settings)
        return if (refresh.failed) TasksUiState.Failed(tabs) else TasksUiState.Loading(tabs)
    }
    return TasksUiState.Content(
        tabs = tabsOf(settings, snapshot, date),
        today = date.today,
        staleSince = snapshot.fetchedAt.toLocalDateTime(date.timeZone).takeUnless { refresh.upToDate },
        truncated = snapshot.truncated,
        refreshing = refresh.running,
        message = notices.shown,
        addLists = settings.filterSets.selected.filter(snapshot.lists),
        lastAddedList = settings.lastAddedList,
    )
}
