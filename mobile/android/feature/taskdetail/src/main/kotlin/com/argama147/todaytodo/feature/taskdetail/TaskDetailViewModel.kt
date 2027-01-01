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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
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
    @Assisted initialDrafts: List<DetailDraft>,
    private val repository: TaskRepository,
    private val dateSource: DetailDateSource,
) : ViewModel() {
    @AssistedFactory
    interface Factory {
        fun create(taskId: String, initialDrafts: List<DetailDraft>): TaskDetailViewModel
    }

    private val taskId = TaskId(taskId)
    private val date = MutableStateFlow(dateSource.current())

    // 「入力に戻る」で開き直したとき、1つ目は入力中、残りは残した欄にする（2つの欄の文字が失敗したとき）
    private val editing = MutableStateFlow(initialDrafts.firstOrNull()?.let(::startFromDraft))

    /** 保存に失敗して、別の欄へ移った後も残している欄（S1）。入力した文字と理由を出したままにする */
    private val retained = MutableStateFlow(initialDrafts.drop(1).map(::startFromDraft))
    private val edits = combine(editing, retained, ::Edits)
    private val dueStatus = MutableStateFlow<FieldStatus>(FieldStatus.Idle)
    private val completionStatus = MutableStateFlow<FieldStatus>(FieldStatus.Idle)
    private val closeEvents = Channel<DetailResult>(Channel.BUFFERED)

    /** 送っている最中の文字の保存。閉じた後も続けたいので、閉じるときに一覧へ渡す */
    private val saving = mutableListOf<SavingEdit>()

    /** 文字の保存を走らせる場所。viewModelScope と同じ実行場所で、ViewModel が閉じても止まらない */
    private val sendingScope = CoroutineScope(SupervisorJob() + viewModelScope.coroutineContext.minusKey(Job))

    /** 閉じる操作。一覧へ渡して、画面を閉じる */
    val closes: Flow<DetailResult> = closeEvents.receiveAsFlow()

    val uiState: StateFlow<TaskDetailUiState> = combine(
        repository.snapshot,
        date,
        edits,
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
        // 保存がすぐ失敗していたら、入力した文字と理由を、その欄に残して移る
        editing.value?.takeIf { it.status is FieldStatus.Failed }?.let(::retain)
        // 失敗して残した欄は、その文字から直す
        val parked = retained.value.firstOrNull { it.field == field }
        if (parked != null) {
            retained.update { list -> list.filter { it.field != field } }
            editing.value = parked
            return
        }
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
        discard(edit)
    }

    /** 失敗して残した欄の「やめる」。元の文字に戻す */
    fun onCancelRetained(field: TextField) {
        val edit = retained.value.firstOrNull { it.field == field } ?: return
        retained.update { list -> list.filter { it.field != field } }
        discard(edit)
    }

    private fun discard(edit: TextEdit) {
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
            close(completed = true)
        }
    }

    /** 「戻る」。保存を待たずに戻り、書きかけの文字と、送っている最中の保存の結果は一覧が受け持つ */
    fun onBack() = close(completed = false)

    private fun close(completed: Boolean) {
        val result = DetailResult(
            pendingEdits = pendingEdits(),
            completed = completed,
            savingEdits = saving.filter { it.outcome.isActive },
        )
        editing.value = null
        retained.value = emptyList()
        closeEvents.trySend(result)
    }

    /**
     * 戻るときに持ち帰る、保存していない文字。入力中の欄と、失敗して残した欄の両方。
     * 変わっていないか、保存中か、空のタイトルは含めない（保存中のものは [saving] で渡す）
     */
    private fun pendingEdits(): List<TaskEdit> {
        val active = editing.value?.takeIf { it.status != FieldStatus.Saving }
        return (listOfNotNull(active) + retained.value).mapNotNull(::changeOf)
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
        val sending = startSending(change)
        viewModelScope.launch {
            val result = sending.outcome.await()
            saving.remove(sending)
            editing.update { current ->
                when {
                    // 保存している間に、別の欄へ移ったか、やめた
                    current?.field != edit.field || current.status != FieldStatus.Saving -> current

                    result.isFailure -> current.copy(status = FieldStatus.Failed(reasonOf(result)))

                    keepOpen -> current.copy(status = FieldStatus.Idle, saved = savedTextOf(change))

                    else -> null
                }
            }
            // 別の欄へ移った後に失敗したら、入力した文字と理由を、その欄に残す
            if (result.isFailure && editing.value?.field != edit.field) {
                retain(edit.copy(status = FieldStatus.Failed(reasonOf(result))))
            }
        }
    }

    private fun retain(edit: TextEdit) {
        retained.update { list -> list.filter { it.field != edit.field } + edit }
    }

    /**
     * 文字の保存を始める。詳細を閉じて ViewModel がなくなっても止まらないように、このスコープからは切り離す。
     * 閉じた後の結果は、[DetailResult.savingEdits] で渡した一覧が見る
     */
    private fun startSending(change: TaskEdit): SavingEdit {
        val outcome = sendingScope.async { repository.editTask(taskId, change) }
        return SavingEdit(change, outcome).also { saving += it }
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
        edits: Edits,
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
            editing = edits.active,
            retained = edits.retained,
            due = due,
            completion = completion,
        )
    }

    private companion object {
        val STOP_TIMEOUT = 5.seconds
    }
}

/** 入力中の欄と、失敗して残している欄 */
private data class Edits(val active: TextEdit?, val retained: List<TextEdit>)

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
