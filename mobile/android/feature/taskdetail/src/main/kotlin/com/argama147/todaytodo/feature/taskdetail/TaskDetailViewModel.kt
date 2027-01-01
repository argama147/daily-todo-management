package com.argama147.todaytodo.feature.taskdetail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.argama147.todo.shared.data.TaskRepository
import com.argama147.todo.shared.data.TaskSnapshot
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskStatus
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.seconds

/**
 * タスクの詳細。タイトル・メモ・期限を項目ごとに直す（S1・S2・S3）。
 * 楽観的更新と失敗したときの戻しは TaskRepository がする。ここでは入力中の文字と、項目ごとの保存の様子を持つ
 */
// 画面の操作ごとに関数が1つ要るので、ViewModel の関数の数は上限を超える。分けると操作の流れが追いにくくなる
@Suppress("TooManyFunctions")
@HiltViewModel(assistedFactory = TaskDetailViewModel.Factory::class)
class TaskDetailViewModel @AssistedInject constructor(
    @Assisted taskId: String,
    @Assisted initialDraft: DetailDraft?,
    private val repository: TaskRepository,
    private val dateSource: DetailDateSource,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(taskId: String, initialDraft: DetailDraft?): TaskDetailViewModel
    }

    private val taskId = TaskId(taskId)
    private val date = MutableStateFlow(dateSource.current())
    private val editing = MutableStateFlow(initialDraft?.let(::startFromDraft))
    private val dueStatus = MutableStateFlow<FieldStatus>(FieldStatus.Idle)
    private val completionStatus = MutableStateFlow<FieldStatus>(FieldStatus.Idle)
    private val closeEvents = Channel<DetailResult>(Channel.BUFFERED)

    /** 閉じる操作。一覧へ渡して、画面を閉じる */
    val closes: Flow<DetailResult> = closeEvents.receiveAsFlow()

    val uiState: StateFlow<TaskDetailUiState> = combine(
        repository.snapshot,
        date,
        editing,
        dueStatus,
        completionStatus,
        ::toUiState,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), TaskDetailUiState.Loading)

    /** 前面に戻ったときと、日付・タイムゾーンが変わったときに呼ぶ */
    fun onDateMayHaveChanged() {
        date.value = dateSource.current()
    }

    /** 欄をタップして入力に変える。ほかの欄を直していたら、先にそちらを保存する */
    fun onStartEdit(field: TextField) {
        val current = editing.value
        if (current?.field == field) return
        current?.let { leave(it, keepOpen = false) }
        val task = currentTask() ?: return
        val text = task.valueOf(field)
        editing.value = TextEdit(field, text, original = text)
    }

    fun onTextChange(text: String) {
        editing.update { edit ->
            if (edit == null || edit.status == FieldStatus.Saving) {
                edit
            } else {
                val sanitized = if (edit.field ==
                    TextField.TITLE
                ) {
                    sanitizeTitleInput(text)
                } else {
                    sanitizeNotesInput(text)
                }
                edit.copy(text = sanitized, status = FieldStatus.Idle)
            }
        }
    }

    /** 欄を離れた。「保存」、キーボードの「完了」、別の欄やボタンを押すときも同じ（S1） */
    fun onCommit() {
        editing.value?.let { leave(it, keepOpen = false) }
    }

    /** アプリが背面に回った。保存し、入力欄は開いたままにする（S1） */
    fun onBackground() {
        editing.value?.let { leave(it, keepOpen = true) }
    }

    /** 「やめる」。直し始める前の文字に戻す */
    fun onCancel() {
        val edit = editing.value ?: return
        editing.value = null
        // 背面に回ったときに保存していたら、元の文字で上書きして戻す
        val saved = edit.saved
        if (saved != null && saved != edit.original) {
            viewModelScope.launch { repository.editTask(taskId, editOf(edit.field, edit.original)) }
        }
    }

    /** 期限のボタンとカレンダー。null は期限なし。押すとすぐ保存する */
    fun onDueSelected(due: LocalDate?) {
        onCommit()
        val task = currentTask() ?: return
        if (task.due == due || dueStatus.value == FieldStatus.Saving) return
        save(dueStatus, TaskEdit.Due(due))
    }

    /** 丸ボタン。未完了なら、一覧に戻って完了にする。完了済みなら、未完了に戻して詳細のまま（S3） */
    fun onToggleCompletion() {
        val task = currentTask() ?: return
        if (task.status == TaskStatus.COMPLETED) {
            if (completionStatus.value != FieldStatus.Saving) save(completionStatus, TaskEdit.Completion(false))
        } else {
            close(DetailResult(pendingEdit = pendingEdit(), completed = true))
        }
    }

    /** 「戻る」。保存を待たずに戻り、書きかけの文字は一覧が送る */
    fun onBack() = close(DetailResult(pendingEdit = pendingEdit()))

    private fun close(result: DetailResult) {
        editing.value = null
        closeEvents.trySend(result)
    }

    /** 戻るときに持ち帰る、保存していない文字。変わっていないか、保存中か、空のタイトルなら null */
    private fun pendingEdit(): TaskEdit? {
        val edit = editing.value ?: return null
        if (edit.status == FieldStatus.Saving) return null
        return changeOf(edit)
    }

    private fun leave(edit: TextEdit, keepOpen: Boolean) {
        if (edit.status == FieldStatus.Saving) return
        val change = changeOf(edit)
        when {
            edit.field == TextField.TITLE && normalizeTitle(edit.text).isEmpty() -> editing.value = null
            change == null -> if (!keepOpen) editing.value = null
            else -> saveText(edit, change, keepOpen)
        }
    }

    /** 保存する中身。いまの値や、背面で保存した値と同じなら null。空のタイトルも null */
    private fun changeOf(edit: TextEdit): TaskEdit? {
        val baseline = edit.saved ?: edit.original
        return when (edit.field) {
            TextField.TITLE -> normalizeTitle(edit.text).takeIf { it.isNotEmpty() && it != normalizeTitle(baseline) }
                ?.let(TaskEdit::Title)

            TextField.NOTES -> {
                val notes = normalizeNotes(edit.text)
                if (notes != normalizeNotes(baseline)) TaskEdit.Notes(notes) else null
            }
        }
    }

    private fun saveText(edit: TextEdit, change: TaskEdit, keepOpen: Boolean) {
        editing.update { it?.copy(status = FieldStatus.Saving) }
        viewModelScope.launch {
            val result = repository.editTask(taskId, change)
            editing.update { current ->
                when {
                    // 保存している間に、別の欄へ移ったか、やめた
                    current?.field != edit.field -> current

                    result.isFailure -> current.copy(status = FieldStatus.Failed(reasonOf(result)))

                    keepOpen -> current.copy(status = FieldStatus.Idle, saved = savedTextOf(change))

                    else -> null
                }
            }
        }
    }

    private fun save(status: MutableStateFlow<FieldStatus>, change: TaskEdit) {
        status.value = FieldStatus.Saving
        viewModelScope.launch {
            val result = repository.editTask(taskId, change)
            status.value = if (result.isSuccess) FieldStatus.Idle else FieldStatus.Failed(reasonOf(result))
        }
    }

    private fun currentTask(): Task? = repository.snapshot.value?.tasks?.firstOrNull { it.id == taskId }

    private fun startFromDraft(draft: DetailDraft): TextEdit {
        val original = currentTask()?.valueOf(draft.field).orEmpty()
        return TextEdit(draft.field, draft.text, original)
    }

    private fun toUiState(
        snapshot: TaskSnapshot?,
        date: DetailDate,
        editing: TextEdit?,
        due: FieldStatus,
        completion: FieldStatus,
    ): TaskDetailUiState {
        if (snapshot == null) return TaskDetailUiState.Loading
        val task = snapshot.tasks.firstOrNull { it.id == taskId } ?: return TaskDetailUiState.NotFound
        return TaskDetailUiState.Content(
            task = task,
            listTitle = snapshot.lists.firstOrNull { it.id == task.listId }?.title.orEmpty(),
            today = date.today,
            nextWeek = nextWeekStart(date.today),
            updatedAt = task.updatedAt.toLocalDateTime(date.timeZone),
            completedAt = task.completedAt?.toLocalDateTime(date.timeZone),
            parent = task.parentId?.let { id -> snapshot.tasks.firstOrNull { it.id == id }?.toRelated() },
            subtasks = snapshot.tasks.filter { it.parentId == task.id }.sortedBy { it.position }.map { it.toRelated() },
            editing = editing,
            due = due,
            completion = completion,
        )
    }

    private companion object {
        val STOP_TIMEOUT = 5.seconds
    }
}

private fun Task.toRelated() = RelatedTask(title, due, completed = status == TaskStatus.COMPLETED)

private fun Task.valueOf(field: TextField): String = when (field) {
    TextField.TITLE -> title
    TextField.NOTES -> notes.orEmpty()
}

private fun editOf(field: TextField, text: String): TaskEdit = when (field) {
    TextField.TITLE -> TaskEdit.Title(text)
    TextField.NOTES -> TaskEdit.Notes(normalizeNotes(text))
}

private fun savedTextOf(change: TaskEdit): String = when (change) {
    is TaskEdit.Title -> change.title
    is TaskEdit.Notes -> change.notes.orEmpty()
    else -> ""
}

private fun reasonOf(result: Result<Task>): AppError =
    (result.exceptionOrNull() as? AppException)?.error ?: AppError.Unexpected
