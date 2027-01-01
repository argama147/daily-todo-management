package com.argama147.todaytodo.feature.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import javax.inject.Inject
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
            operate(if (completed) TaskAction.COMPLETE else TaskAction.REOPEN) {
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
        val title = taskRepository.snapshot.value?.tasks?.firstOrNull { it.id == taskId }?.title.orEmpty()
        viewModelScope.launch { editFailure(taskId, title, edit, taskRepository.editTask(taskId, edit)) }
    }

    /** 詳細を閉じたときに送っていた保存の結果を待つ。送り直さず、失敗したときだけ通知で伝える（U1） */
    fun onEditWatched(taskId: TaskId, edit: TaskEdit, outcome: Deferred<Result<Task>>) {
        val title = taskRepository.snapshot.value?.tasks?.firstOrNull { it.id == taskId }?.title.orEmpty()
        viewModelScope.launch { editFailure(taskId, title, edit, outcome.await()) }
    }

    private fun editFailure(taskId: TaskId, title: String, edit: TaskEdit, result: Result<Task>) {
        result.onFailure { cause ->
            val reason = (cause as? AppException)?.error ?: AppError.Unexpected
            notices.update { it.withEditFailure(TasksMessage.EditFailed(taskId, title, listOf(edit), reason)) }
        }
    }

    /** 出していた通知を閉じる。まだ待っている通知があれば、次にそれが出る */
    fun onMessageShown() {
        notices.update { it.dismissed() }
    }

    /** 失敗したら TaskRepository が一覧を元に戻すので、理由だけを伝える */
    private fun operate(action: TaskAction, block: suspend () -> Result<Task>) {
        viewModelScope.launch {
            block().onFailure { cause ->
                val reason = (cause as? AppException)?.error ?: AppError.Unexpected
                notices.update { it.showing(TasksMessage.OperationFailed(action, reason)) }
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
 * 出す通知と、待っている通知。文字を持った [TasksMessage.EditFailed] は、ほかの通知で上書きしない。
 * 文字の保存の失敗は、タスクごとに1つにまとめ、ほかの通知より先に出す。ほかの通知は、あとから来たものに入れ替わる
 */
private data class Notices(
    val edits: List<TasksMessage.EditFailed> = emptyList(),
    val other: TasksMessage? = null,
) {
    val shown: TasksMessage? get() = edits.firstOrNull() ?: other

    fun showing(message: TasksMessage) = copy(other = message)

    /** 同じタスクの失敗があれば、文字を足して1つにする。同じ欄の文字は新しいほうにする */
    fun withEditFailure(failure: TasksMessage.EditFailed): Notices {
        val existing = edits.firstOrNull { it.taskId == failure.taskId }
            ?: return copy(edits = edits + failure)
        val merged = existing.copy(
            edits = existing.edits.filterNot { old -> failure.edits.any { it.sameFieldAs(old) } } + failure.edits,
        )
        return copy(edits = edits.map { if (it === existing) merged else it })
    }

    fun dismissed() = if (edits.isNotEmpty()) copy(edits = edits.drop(1)) else copy(other = null)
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
    )
}
