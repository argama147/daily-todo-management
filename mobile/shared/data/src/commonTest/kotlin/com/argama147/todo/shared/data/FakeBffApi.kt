package com.argama147.todo.shared.data

import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.TaskHistory
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.network.BffApi
import com.argama147.todo.shared.network.CreateTaskRequest
import com.argama147.todo.shared.network.FieldChange
import com.argama147.todo.shared.network.MoveTaskRequest
import com.argama147.todo.shared.network.SnapshotDto
import com.argama147.todo.shared.network.TaskDto
import com.argama147.todo.shared.network.TaskListDto
import com.argama147.todo.shared.network.TaskStatusDto
import com.argama147.todo.shared.network.UpdateTaskRequest
import com.argama147.todo.shared.network.UserDto
import kotlinx.coroutines.CompletableDeferred
import kotlin.time.Instant

internal val NOW = Instant.parse("2026-12-23T03:00:00Z")
internal val FARM = TaskListId("farm")
internal val SHOPPING = TaskListId("shopping")

/**
 * サーバー側の一覧を持つ BFF。応答を返す時刻を、テストが [hold] で決められる。
 * 仮想時間で動かすため、Ktor は通さない（通すテストは TaskRepositoryHttpTest）。
 */
internal class FakeBffApi(vararg tasks: TaskDto) : BffApi {
    /** サーバーにあるタスク。並びが手動順 */
    val tasks = tasks.toMutableList()

    /** 届いた要求。始まった順 */
    val calls = mutableListOf<String>()

    val completedMins = mutableListOf<Instant?>()

    /** 次に来る [name] の要求を失敗させる */
    val failures = mutableMapOf<String, AppError>()

    private val held = mutableMapOf<String, CompletableDeferred<Unit>>()
    private var created = 0

    /** [name] の要求を、サーバーで処理した後、[release] するまで返さない */
    fun hold(name: String) {
        held[name] = CompletableDeferred()
    }

    fun release(name: String) {
        held.remove(name)?.complete(Unit)
    }

    private suspend fun <T> call(name: String, detail: String = "", process: () -> T): T {
        calls += "$name $detail".trim()
        val failure = failures.remove(name)
        val result = if (failure == null) process() else null
        held[name]?.await()
        if (failure != null) throw AppException(failure)
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    override suspend fun getSnapshot(completedMin: Instant?): SnapshotDto = call("snapshot") {
        completedMins += completedMin
        SnapshotDto(
            lists = listOf(FARM, SHOPPING).map { TaskListDto(it, it.value, NOW) },
            tasks = tasks.map(::numbered),
            completedMin = completedMin,
            fetchedAt = NOW,
            truncated = false,
        )
    }

    override suspend fun createTask(listId: TaskListId, request: CreateTaskRequest): TaskDto =
        call("create", request.title) {
            taskDto("new${++created}", listId, title = request.title).copy(notes = request.notes, due = request.due)
                .also { tasks.add(0, it) }
                .let(::numbered)
        }

    override suspend fun updateTask(listId: TaskListId, taskId: TaskId, request: UpdateTaskRequest): TaskDto =
        call("update", "${taskId.value} ${request.title.orKeep("title")}${request.status.orKeep("status")}".trim()) {
            val index = indexOf(listId, taskId)
            val before = tasks[index]
            val status = request.status.or(before.status)
            before.copy(
                title = request.title.or(before.title),
                notes = request.notes.or(before.notes),
                due = request.due.or(before.due),
                status = status,
                completedAt = if (status == TaskStatusDto.COMPLETED) SERVER_COMPLETED_AT else null,
            ).also { tasks[index] = it }.let(::numbered)
        }

    override suspend fun moveTask(listId: TaskListId, taskId: TaskId, request: MoveTaskRequest): TaskDto =
        call("move", "${taskId.value} after ${request.previousId?.value}") {
            val task = tasks.removeAt(indexOf(listId, taskId)).copy(listId = request.destinationListId ?: listId)
            tasks.add(tasks.indexOfFirst { it.id == request.previousId } + 1, task)
            numbered(task)
        }

    override suspend fun deleteTask(listId: TaskListId, taskId: TaskId) = call("delete", taskId.value) {
        tasks.removeAll { it.id == taskId || it.parentId == taskId }
        Unit
    }

    override suspend fun signIn(serverAuthCode: String): UserDto = error("使わない")
    override suspend fun signOut() = error("使わない")
    override suspend fun getTaskLists(): List<TaskListDto> = error("使わない")

    /** Google と同じで、position は並びから決まる */
    private fun numbered(task: TaskDto): TaskDto =
        task.copy(position = "${tasks.indexOf(task)}".padStart(20, '0'))

    private fun indexOf(listId: TaskListId, taskId: TaskId): Int =
        tasks.indexOfFirst { it.id == taskId && it.listId == listId }
            .also { if (it < 0) throw AppException(AppError.NotFound) }

    companion object {
        /** 端末の時計と違う時刻にして、応答の中身が使われたことを見分ける */
        val SERVER_COMPLETED_AT = Instant.parse("2026-12-23T03:00:07Z")
    }
}

private fun <T> FieldChange<T>.or(current: T): T = when (this) {
    FieldChange.Keep -> current
    is FieldChange.To -> value
}

private fun FieldChange<*>.orKeep(name: String): String = if (this is FieldChange.To) "$name=$value " else ""

internal fun taskDto(id: String, listId: TaskListId = FARM, title: String = id, parentId: String? = null) = TaskDto(
    id = TaskId(id),
    listId = listId,
    title = title,
    notes = null,
    status = TaskStatusDto.NEEDS_ACTION,
    due = null,
    completedAt = null,
    parentId = parentId?.let(::TaskId),
    position = "",
    updatedAt = NOW,
    etag = "",
    webViewLink = null,
)

/** DataStore の代わり。保存した回数も分かる */
internal class InMemoryTaskCache(var saved: CachedTasks? = null) : TaskCache {
    var savedHistory = TaskHistory()
    var failOnClear = false

    override suspend fun load(): CachedTasks? = saved

    override suspend fun save(tasks: CachedTasks) {
        saved = tasks
    }

    override suspend fun loadHistory(): TaskHistory = savedHistory

    override suspend fun saveHistory(history: TaskHistory) {
        savedHistory = history
    }

    override suspend fun clear() {
        check(!failOnClear) { "消せない" }
        saved = null
        savedHistory = TaskHistory()
    }
}
