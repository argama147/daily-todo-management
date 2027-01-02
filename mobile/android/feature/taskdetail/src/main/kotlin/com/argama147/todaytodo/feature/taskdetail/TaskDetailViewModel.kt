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
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.TaskStatus
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
    private val listStatus = MutableStateFlow<FieldStatus>(FieldStatus.Idle)
    private val statuses = combine(dueStatus, completionStatus, listStatus, ::Statuses)
    private val closeEvents = Channel<DetailResult>(Channel.BUFFERED)

    /** 送っている最中の文字の保存。閉じた後も続けたいので、閉じるときに一覧へ渡す */
    private val saving = mutableListOf<SavingEdit>()

    /** 送っている最中の、文字以外の操作 */
    private val operations = mutableListOf<SavingOperation>()

    /** この画面で保存できた文字。欄ごとに、あとのものが新しい */
    private val savedEdits = mutableListOf<TaskEdit>()

    /** 欄ごとに、いちばん新しく始めた文字の保存。古い保存の結果が、新しい入力を上書きしないために見分ける */
    private val latestSave = mutableMapOf<TextField, Int>()
    private var saveCount = 0

    /** 文字の保存を走らせる場所。viewModelScope と同じ実行場所で、ViewModel が閉じても止まらない */
    private val sendingScope = CoroutineScope(SupervisorJob() + viewModelScope.coroutineContext.minusKey(Job))

    /** 閉じる操作。一覧へ渡して、画面を閉じる */
    val closes: Flow<DetailResult> = closeEvents.receiveAsFlow()

    val uiState: StateFlow<TaskDetailUiState> = combine(
        repository.snapshot,
        date,
        edits,
        statuses,
        ::toUiState,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), TaskDetailUiState.Loading)

    /** 前面に戻ったときと、日付・タイムゾーンが変わったときに呼ぶ */
    fun onDateMayHaveChanged() {
        date.value = dateSource.current()
    }

    /** 欄をタップして入力に変える。ほかの欄を直していたら、先にそちらを保存する */
    fun onStartEdit(field: TextField) {
        if (closing) return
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
        if (closing) return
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
            // 閉じた後に失敗しても、一覧が「元に戻せませんでした」と伝えられるように、切り離して送る
            startOperation(DetailOperation.REVERT) { repository.editTask(taskId, editOf(edit.field, edit.original)) }
        }
    }

    /** 期限のボタンとカレンダー。null は期限なし。押すとすぐ保存する */
    fun onDueSelected(due: LocalDate?) {
        if (closing) return
        onCommit()
        val task = currentTask() ?: return
        if (task.due == due || dueStatus.value == FieldStatus.Saving) return
        save(dueStatus, DetailOperation.DUE, TaskEdit.Due(due))
    }

    /**
     * 移す先のリストを選んだ。入力中の文字を先に保存し、すぐ移す。詳細のまま。
     * 今のリストなら何も送らない。移している間と、タスクが見つからないときは、二重に移せない（U2）
     */
    fun onMoveToList(listId: TaskListId) {
        if (closing) return
        val task = currentTask() ?: return
        if (listStatus.value == FieldStatus.Saving) return
        onCommit()
        if (task.listId == listId) return
        listStatus.value = FieldStatus.Saving
        val sending = startOperation(DetailOperation.MOVE_LIST) { repository.moveTask(taskId, null, listId) }
        viewModelScope.launch { listStatus.value = statusOf(sending.outcome.await()) }
    }

    /**
     * ごみ箱。確認なしで一覧に戻り、削除と「元に戻す」は一覧が受け持つ（Q8）。入力中の文字は保存せずに捨てる。
     * 移している間と、タスクが見つからないときは押せない
     */
    fun onDelete() {
        if (closing) return
        val task = currentTask() ?: return
        if (listStatus.value == FieldStatus.Saving) return
        val subtaskCount = repository.snapshot.value?.tasks.orEmpty().count { it.parentId == task.id }
        editing.value = null
        retained.value = emptyList()
        // 送っている最中の期限などは、「元に戻す」で戻ったときに失敗が分かるよう、一覧へ渡す。文字の書きかけは捨てる
        val result = DetailResult(
            operations = operations.filter { it.outcome.isActive || it.isRevertFailure() },
            delete = DeletedTask(task.title, subtaskCount),
        )
        closing = true
        closeEvents.trySend(result)
    }

    /** 閉じ始めたら true。閉じる結果を出すのは1回だけで、その後の操作は受け付けない */
    private var closing = false

    /** 丸ボタン。未完了なら、一覧に戻って完了にする。完了済みなら、未完了に戻して詳細のまま（S3） */
    fun onToggleCompletion() {
        if (closing) return
        // 未完了に戻している間は、一覧にすぐ反映されて未完了に見える。2回目を「完了」にしない
        if (completionStatus.value == FieldStatus.Saving) return
        val task = currentTask() ?: return
        if (task.status == TaskStatus.COMPLETED) {
            save(completionStatus, DetailOperation.REOPEN, TaskEdit.Completion(false))
        } else {
            close(completed = true)
        }
    }

    /** 「戻る」。保存を待たずに戻り、書きかけの文字と、送っている最中の保存の結果は一覧が受け持つ */
    fun onBack() = close(completed = false)

    private fun close(completed: Boolean) {
        if (closing) return
        val result = DetailResult(
            pendingEdits = pendingEdits(),
            completed = completed,
            // まだ結果を反映していない保存はすべて渡す。終わっていても、渡した順が保存の順になる
            savingEdits = saving.toList(),
            operations = operations.filter { it.outcome.isActive || it.isRevertFailure() },
            savedEdits = savedEdits.toList(),
        )
        editing.value = null
        retained.value = emptyList()
        closing = true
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
        val token = ++saveCount
        latestSave[edit.field] = token
        val sending = startSending(change)
        viewModelScope.launch {
            val result = sending.outcome.await()
            saving.remove(sending)
            if (result.isSuccess) {
                savedEdits += change
                // 前の保存の失敗で残していた同じ欄の文字は、新しく保存できたので要らない
                retained.update { list -> list.filter { it.field != edit.field } }
            }
            editing.update { current -> afterSave(current, SaveAttempt(edit, change, token, keepOpen), result) }
            // 別の欄へ移った後に失敗したら、入力した文字と理由を、その欄に残す。新しい保存があれば、そちらが正しい
            val newerExists = latestSave[edit.field] != token
            if (result.isFailure && editing.value?.field != edit.field && !newerExists) {
                retain(edit.copy(status = FieldStatus.Failed(reasonOf(result))))
            }
        }
    }

    private fun afterSave(current: TextEdit?, attempt: SaveAttempt, result: Result<Task>): TextEdit? {
        val (edit, change, token, keepOpen) = attempt
        // 保存している間に、別の欄へ移ったか、やめた
        if (current?.field != edit.field) return current
        val sameSession = latestSave[edit.field] == token && current.status == FieldStatus.Saving
        return when {
            sameSession && result.isFailure -> current.copy(status = FieldStatus.Failed(reasonOf(result)))

            sameSession && keepOpen -> current.copy(status = FieldStatus.Idle, saved = savedTextOf(change))

            sameSession -> null

            // 保存が終わる前に別の欄へ移り、同じ欄をまたタップしていた。失敗したら、消さずにその欄に理由を出す
            result.isFailure && current.status != FieldStatus.Saving -> current.copy(
                text = if (current.text == current.original) edit.text else current.text,
                original = edit.original,
                status = FieldStatus.Failed(reasonOf(result)),
            )

            else -> current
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

    private fun save(status: MutableStateFlow<FieldStatus>, operation: DetailOperation, change: TaskEdit) {
        status.value = FieldStatus.Saving
        val sending = startOperation(operation) { repository.editTask(taskId, change) }
        viewModelScope.launch { status.value = statusOf(sending.outcome.await()) }
    }

    /** 文字以外の操作を始める。詳細を閉じても止まらず、閉じた後の結果は [DetailResult.operations] で一覧が見る */
    private fun startOperation(operation: DetailOperation, block: suspend () -> Result<Task>): SavingOperation {
        val outcome = sendingScope.async { block() }
        return SavingOperation(operation, outcome).also { operations += it }
    }

    private fun statusOf(result: Result<Task>): FieldStatus =
        if (result.isSuccess) FieldStatus.Idle else FieldStatus.Failed(reasonOf(result))

    /** 元の文字に戻す保存が失敗した。詳細が開いているうちは画面に出す所がないので、閉じるときに一覧へ渡す */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun SavingOperation.isRevertFailure() =
        operation == DetailOperation.REVERT && outcome.isCompleted && outcome.getCompleted().isFailure

    private fun currentTask(): Task? = repository.snapshot.value?.tasks?.firstOrNull { it.id == taskId }

    private fun startFromDraft(draft: DetailDraft): TextEdit {
        val original = currentTask()?.valueOf(draft.field).orEmpty()
        return TextEdit(draft.field, draft.text, original)
    }

    private fun toUiState(
        snapshot: TaskSnapshot?,
        date: DetailDate,
        edits: Edits,
        statuses: Statuses,
    ): TaskDetailUiState {
        if (snapshot == null) return TaskDetailUiState.Loading
        val task = snapshot.tasks.firstOrNull { it.id == taskId } ?: return TaskDetailUiState.NotFound
        return TaskDetailUiState.Content(
            task = task,
            listTitle = snapshot.lists.firstOrNull { it.id == task.listId }?.title.orEmpty(),
            lists = snapshot.lists,
            today = date.today,
            nextWeek = nextWeekStart(date.today),
            updatedAt = task.updatedAt.toLocalDateTime(date.timeZone),
            completedAt = task.completedAt?.toLocalDateTime(date.timeZone),
            parent = task.parentId?.let { id -> snapshot.tasks.firstOrNull { it.id == id }?.toRelated() },
            subtasks = snapshot.tasks.filter { it.parentId == task.id }.sortedBy { it.position }.map { it.toRelated() },
            editing = edits.active,
            retained = edits.retained,
            due = statuses.due,
            completion = statuses.completion,
            listMove = statuses.list,
        )
    }

    private companion object {
        val STOP_TIMEOUT = 5.seconds
    }
}

/** 項目ごとの、保存している最中と失敗 */
private data class Statuses(val due: FieldStatus, val completion: FieldStatus, val list: FieldStatus)

/** 文字の保存1回。[token] で、同じ欄のあとの保存と見分ける */
private data class SaveAttempt(val edit: TextEdit, val change: TaskEdit, val token: Int, val keepOpen: Boolean)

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
