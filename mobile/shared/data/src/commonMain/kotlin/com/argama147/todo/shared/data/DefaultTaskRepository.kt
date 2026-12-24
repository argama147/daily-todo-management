package com.argama147.todo.shared.data

import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskHistory
import com.argama147.todo.shared.model.TaskHistoryItem
import com.argama147.todo.shared.model.TaskHistoryItemId
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.TaskOperation
import com.argama147.todo.shared.model.TaskStatus
import com.argama147.todo.shared.model.UndoPlan
import com.argama147.todo.shared.network.BffApi
import com.argama147.todo.shared.network.CreateTaskRequest
import com.argama147.todo.shared.network.FieldChange
import com.argama147.todo.shared.network.MoveTaskRequest
import com.argama147.todo.shared.network.SnapshotDto
import com.argama147.todo.shared.network.UpdateTaskRequest
import com.argama147.todo.shared.network.toDto
import com.argama147.todo.shared.network.toModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.todayIn
import kotlin.concurrent.Volatile
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid

/** 削除を取り消せる時間（Q8 の「数秒」） */
internal val UNDO_WINDOW = 5.seconds

/** 完了したタスクを何日前の分まで取るか（D5） */
private val COMPLETED_PERIOD = DatePeriod(days = 7)

internal class DefaultTaskRepository(
    private val api: BffApi,
    private val cache: TaskCache,
    private val scope: CoroutineScope,
    private val clock: Clock = Clock.System,
    private val timeZone: () -> TimeZone = { TimeZoneContext.System.currentTimeZone() },
    private val undoWindow: Duration = UNDO_WINDOW,
) : TaskRepository {
    /** 唯一の状態。見せる一覧も保存する一覧も、ここから作る */
    private val ledger = MutableStateFlow(TaskLedger())

    override val snapshot: StateFlow<TaskSnapshot?> = MappedStateFlow(ledger) { it.toSnapshot() }

    override val history: StateFlow<TaskHistory>
        field = MutableStateFlow(TaskHistory())

    /** 操作の受け付けと [clear] を1つずつにする。消した後の一覧に、前の人の操作が紛れ込まない */
    private val sessionMutex = Mutex()

    @Volatile
    private var session = Session()

    override suspend fun refresh(): Result<Unit> =
        sessionMutex.withLock { session.requestFetch() }.awaitResult()

    override suspend fun createTask(
        listId: TaskListId,
        title: String,
        notes: String?,
        due: LocalDate?,
    ): Result<Task> {
        val now = clock.now()
        val draft = Task(
            id = TaskId("local-${Uuid.random()}"),
            listId = listId,
            title = title,
            notes = notes,
            status = TaskStatus.NEEDS_ACTION,
            due = due,
            completedAt = null,
            parentId = null,
            position = "",
            updatedAt = now,
        )
        return submit(TaskChange(draft.id, ChangeAction.Insert(draft))) {
            api.createTask(listId, CreateTaskRequest(title, notes, due)).toModel()
                .also { record(it, TaskOperation.Create) }
        }
    }

    override suspend fun editTask(taskId: TaskId, edit: TaskEdit): Result<Task> =
        edit(taskId, edit) { before -> record(before, TaskOperation.of(before, edit)) }

    /** [onAccepted] には、BFF が受け付ける直前のタスクを渡す */
    private suspend fun edit(taskId: TaskId, edit: TaskEdit, onAccepted: (before: Task) -> Unit): Result<Task> =
        submit(TaskChange(taskId, ChangeAction.Edit(edit, clock.now()))) { change ->
            val task = currentTask(change)
            api.updateTask(task.listId, task.id, edit.toRequest()).toModel().also { onAccepted(task) }
        }

    override suspend fun moveTask(
        taskId: TaskId,
        previousId: TaskId?,
        destinationListId: TaskListId?,
    ): Result<Task> = move(taskId, previousId, destinationListId) { before, tasksBefore ->
        record(before, TaskOperation.ofMove(before, destinationListId, tasksBefore))
    }

    private suspend fun move(
        taskId: TaskId,
        previousId: TaskId?,
        destinationListId: TaskListId?,
        onAccepted: (before: Task, tasksBefore: List<Task>) -> Unit,
    ): Result<Task> =
        submit(TaskChange(taskId, ChangeAction.Move(previousId, destinationListId))) { change ->
            val task = currentTask(change)
            val tasksBefore = ledger.value.confirmedTasks
            // 待っている間に、仮の ID が本物に替わっていることがある
            val move = change.action as ChangeAction.Move
            api.moveTask(
                task.listId,
                task.id,
                MoveTaskRequest(move.previousId, move.destinationListId.takeIf { it != task.listId }),
            ).toModel().also { onAccepted(task, tasksBefore) }
        }

    override suspend fun deleteTask(taskId: TaskId): Result<DeleteOutcome> {
        val change = TaskChange(taskId, ChangeAction.Remove, ChangePhase.UNDOABLE)
        return register(change) { earlier -> delete(change, earlier) }.awaitResult()
    }

    override fun undoDelete(taskId: TaskId): Boolean =
        ledger.value.changes
            .lastOrNull { it.taskId == taskId && it.phase == ChangePhase.UNDOABLE }
            ?.shouldSend?.complete(false)
            ?: false

    override suspend fun undo(id: TaskHistoryItemId): Result<Unit> {
        sessionMutex.withLock { session.restored.join() }
        // 続けて2回押されたときなど、もう外れていれば済んでいる
        val item = history.value.items.find { it.id == id } ?: return Result.success(Unit)
        val forget = { history.update { it.remove(id) } }
        // 応答待ちの操作は失敗するかもしれないので、BFF が受け付けたところまでの一覧で決める
        val plan = item.planUndo(ledger.value.fetched?.lists.orEmpty(), ledger.value.confirmedTasks)
        return when (plan) {
            is UndoPlan.Edit -> edit(item.taskId, plan.edit) { forget() }.map { }

            is UndoPlan.Move ->
                move(item.taskId, plan.previousId, plan.destinationListId) { _, _ -> forget() }.map { }

            UndoPlan.AlreadyUndone -> Result.success(forget())

            UndoPlan.TargetMissing -> Result.failure(AppException(AppError.NotFound))

            // 画面は取り消しのボタンを出さないので、ここには来ない
            UndoPlan.NotUndoable -> Result.failure(AppException(AppError.InvalidArgument(field = null)))
        }
    }

    /** BFF が受け付けた操作を残す。null は残さない操作 */
    private fun record(task: Task, operation: TaskOperation?) {
        if (operation == null) return
        history.update { it.add(TaskHistoryItem.of(task, operation, clock.now())) }
    }

    override suspend fun sendPendingDeletes() {
        val deletes = sessionMutex.withLock {
            session.restored.join()
            ledger.value.changes.filter { it.action == ChangeAction.Remove && it.phase != ChangePhase.APPLIED }
        }
        deletes.forEach { it.shouldSend.complete(true) }
        deletes.forEach { it.done.join() }
    }

    // 途中でやめると、一覧だけ残ったり操作だけ止まったりする
    override suspend fun clear() = withContext(NonCancellable) {
        sessionMutex.withLock {
            session.job.cancelAndJoin()
            ledger.value = TaskLedger()
            history.value = TaskHistory()
            // ここで失敗したら新しい Session を作らない。残ったものを読み込まず、操作も受け付けない
            cache.clear()
            session = Session()
        }
    }

    /** 追加・変更・移動。すぐ一覧に重ね、[send] が失敗したら外す */
    private suspend fun submit(change: TaskChange, send: suspend (TaskChange) -> Task): Result<Task> =
        register(change) { earlier ->
            appResult {
                earlier.forEach { it.done.join() }
                val result = send(ledger.value.find(change) ?: change)
                ledger.update { it.applied(change, result) }
                result
            }.onFailure { ledger.update { it.remove(change) } }
        }.awaitResult()

    private suspend fun delete(change: TaskChange, earlier: List<TaskChange>): Result<DeleteOutcome> {
        withTimeoutOrNull(undoWindow) { change.shouldSend.await() }
        change.shouldSend.complete(true)
        if (!change.shouldSend.await()) {
            ledger.update { it.remove(change) }
            return Result.success(DeleteOutcome.UNDONE)
        }
        ledger.update { it.sending(change) }
        return appResult {
            earlier.forEach { it.done.join() }
            // もう消えていれば、頼まれたとおりになっている
            val taskId = (ledger.value.find(change) ?: change).taskId
            ledger.value.confirmedTask(taskId)?.let {
                api.deleteTask(it.listId, it.id)
                record(it, TaskOperation.Delete)
            }
            ledger.update { it.applied(change, result = null) }
            DeleteOutcome.DELETED
        }.onFailure { ledger.update { it.remove(change) } }
    }

    /** 操作を一覧に重ね、先に済ませるべき操作を渡して [block] を始める */
    private suspend fun <T> register(
        change: TaskChange,
        block: suspend (earlier: List<TaskChange>) -> Result<T>,
    ): Deferred<Result<T>> = sessionMutex.withLock {
        session.restored.join()
        session.start(change, block)
    }

    /** 前の操作が済んだ今のタスク。別の端末で消えていたら、送らずに失敗にする */
    private fun currentTask(change: TaskChange): Task =
        ledger.value.confirmedTask(change.taskId) ?: throw AppException(AppError.NotFound)

    /** 1人の利用者がサインインしている間の作業。[clear] で丸ごと止める */
    private inner class Session {
        private val sessionScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        val job: Job get() = sessionScope.coroutineContext.job

        private val fetchMutex = Mutex()
        private val queueMutex = Mutex()
        private var queuedFetch: Deferred<Result<Unit>>? = null

        /** 前回の一覧を出し終えるまで。操作も取得もこれを待つ */
        val restored: Job = sessionScope.launch {
            history.value = cache.loadHistory()
            val cached = cache.load()
            if (cached != null) {
                ledger.update { it.copy(fetched = cached.fetched) }
                cached.pendingDeletes.forEach { taskId ->
                    // 取り消せる時間はもう過ぎているので、すぐ送る
                    val change = TaskChange(taskId, ChangeAction.Remove)
                    change.shouldSend.complete(true)
                    start(change) { earlier -> delete(change, earlier) }
                }
            }
            sessionScope.launch {
                ledger.map { it.toCache() }.filterNotNull().distinctUntilChanged().collect(cache::save)
            }
            sessionScope.launch { history.collect(cache::saveHistory) }
        }

        fun <T> start(
            change: TaskChange,
            block: suspend (earlier: List<TaskChange>) -> Result<T>,
        ): Deferred<Result<T>> {
            val earlier = ledger.getAndUpdate { it.add(change) }.changes.filter { change.mustFollow(it) }
            return sessionScope.async {
                block(earlier).also { result ->
                    // 済んだら取り直して合わせる（W11・W13）。操作の結果は待たせない
                    if (result.fold({ it != DeleteOutcome.UNDONE }, { it.needsRefetch })) {
                        sessionScope.launch { requestFetch() }
                    }
                }
            }.also { it.invokeOnCompletion { change.done.complete() } }
        }

        /**
         * 取り直しを頼む。取得は同時に1本だけにし、その間に頼まれた分は、終わった後の1回にまとめる（W11）。
         */
        suspend fun requestFetch(): Deferred<Result<Unit>> = queueMutex.withLock {
            queuedFetch ?: sessionScope.async {
                fetchMutex.withLock {
                    queueMutex.withLock { queuedFetch = null }
                    fetch()
                }
            }.also { queuedFetch = it }
        }

        private suspend fun fetch(): Result<Unit> = appResult {
            restored.join()
            val included = ledger.value.changes.filter { it.phase == ChangePhase.APPLIED }
            val zone = timeZone()
            val completedMin = clock.todayIn(zone).minus(COMPLETED_PERIOD).atStartOfDayIn(zone)
            val fetched = api.getSnapshot(completedMin).toFetchedTasks()
            ledger.update { it.refetched(fetched, included) }
        }
    }
}

/** [block] の失敗を [AppException] にそろえる。取り消しはそのまま通す */
@Suppress("TooGenericExceptionCaught") // どんな失敗も Result で返す。取り消しだけは上で投げ直す
private suspend fun <T> appResult(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: AppException) {
    Result.failure(e)
} catch (e: Exception) {
    Result.failure(AppException(AppError.Unexpected, cause = e))
}

/** 待っている間に [TaskRepository.clear] で止められたら、サインインしていないときと同じ失敗にする */
private suspend fun <T> Deferred<Result<T>>.awaitResult(): Result<T> = try {
    await()
} catch (_: CancellationException) {
    // 呼び出し元が取り消されたのなら、そのまま止まる
    currentCoroutineContext().ensureActive()
    Result.failure(AppException(AppError.Unauthenticated))
}

/** 失敗したが、BFF では通っていたかもしれないか、手元の一覧が古いと分かった */
private val Throwable.needsRefetch: Boolean
    get() = when ((this as? AppException)?.error) {
        AppError.NotFound,
        AppError.Conflict,
        AppError.Network,
        AppError.UpstreamError,
        AppError.Unavailable,
        AppError.Internal,
        AppError.Unexpected,
        -> true

        AppError.Unauthenticated,
        AppError.SessionExpired,
        AppError.ReauthRequired,
        AppError.AuthCodeInvalid,
        AppError.ScopeMissing,
        is AppError.InvalidArgument,
        AppError.MoveNotAllowed,
        AppError.UpgradeRequired,
        is AppError.RateLimited,
        null,
        -> false
    }

private fun TaskEdit.toRequest(): UpdateTaskRequest = when (this) {
    is TaskEdit.Title -> UpdateTaskRequest(title = FieldChange.To(title))

    is TaskEdit.Notes -> UpdateTaskRequest(notes = FieldChange.To(notes))

    is TaskEdit.Due -> UpdateTaskRequest(due = FieldChange.To(due))

    is TaskEdit.Completion -> UpdateTaskRequest(
        status = FieldChange.To((if (completed) TaskStatus.COMPLETED else TaskStatus.NEEDS_ACTION).toDto()),
    )
}

private fun SnapshotDto.toFetchedTasks() = FetchedTasks(
    lists = lists.map { it.toModel() },
    tasks = tasks.map { it.toModel() },
    fetchedAt = fetchedAt,
    truncated = truncated,
)
