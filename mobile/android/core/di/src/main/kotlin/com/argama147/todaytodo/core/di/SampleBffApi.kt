package com.argama147.todaytodo.core.di

import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.plus
import kotlinx.datetime.todayIn
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/**
 * 架空のタスクを返す仮の BFF。サインインができるまで、画面を動かして確かめるために使う。
 * 変更はアプリが動いている間だけ残る。本物の BffApi をつないだら消す。
 */
internal class SampleBffApi(private val clock: Clock = Clock.System) : BffApi {
    private val mutex = Mutex()
    private var created = 0
    private var tasks: List<TaskDto> = clock.now().let { now ->
        sampleTasks.mapIndexed { index, task -> task.toDto(index, now) }
    }

    override suspend fun getSnapshot(completedMin: Instant?): SnapshotDto = respond {
        val now = clock.now()
        SnapshotDto(
            lists = sampleLists.map { TaskListDto(TaskListId(it), it, now) },
            tasks = tasks,
            completedMin = completedMin,
            fetchedAt = now,
            truncated = false,
        )
    }

    private fun SampleTask.toDto(index: Int, now: Instant) = TaskDto(
        id = TaskId("sample-$index"),
        listId = TaskListId(list),
        title = title,
        notes = notes,
        status = if (completedAgo == null) TaskStatusDto.NEEDS_ACTION else TaskStatusDto.COMPLETED,
        due = dueIn?.let { clock.todayIn(TimeZoneContext.System.currentTimeZone()) + DatePeriod(days = it) },
        completedAt = completedAgo?.let { now - it },
        parentId = parent?.let { title -> TaskId("sample-${sampleTasks.indexOfFirst { it.title == title }}") },
        position = positionOf(index),
        updatedAt = now,
        etag = "",
        webViewLink = null,
    )

    override suspend fun getTaskLists(): List<TaskListDto> = notReady()

    /**
     * リストの先頭に入れる。ほかのタスクは1つずつ後ろにずらす。
     * タイトルに「失敗テスト」を含むときだけ、Network で失敗させる（実機で追加の失敗の動きを見るため）
     */
    override suspend fun createTask(listId: TaskListId, request: CreateTaskRequest): TaskDto = respond {
        if (FAILING_TITLE in request.title) throw AppException(AppError.Network)
        if (sampleLists.none { it == listId.value }) throw AppException(AppError.NotFound)
        val now = clock.now()
        created++
        val task = TaskDto(
            id = TaskId("sample-new-$created"),
            listId = listId,
            title = request.title,
            notes = request.notes,
            status = TaskStatusDto.NEEDS_ACTION,
            due = request.due,
            completedAt = null,
            parentId = null,
            position = positionOf(0),
            updatedAt = now,
            etag = "",
            webViewLink = null,
        )
        val siblings = tasks.filter { it.listId == listId && it.parentId == null }.sortedBy { it.position }
        val shifted = siblings.withIndex().associate { (order, sibling) -> sibling.id to positionOf(order + 1) }
        tasks = listOf(task) + tasks.map { shifted[it.id]?.let { position -> it.copy(position = position) } ?: it }
        task
    }

    override suspend fun updateTask(listId: TaskListId, taskId: TaskId, request: UpdateTaskRequest): TaskDto =
        respond {
            val now = clock.now()
            val task = find(taskId)
            val status = request.status.orKeep(task.status)
            val changed = task.copy(
                title = request.title.orKeep(task.title),
                notes = request.notes.orKeep(task.notes),
                due = request.due.orKeep(task.due),
                status = status,
                completedAt = if (status == TaskStatusDto.COMPLETED) task.completedAt ?: now else null,
                updatedAt = now,
            )
            tasks = tasks.map { if (it.id == taskId) changed else it }
            changed
        }

    /**
     * 並べ替えと、別のリストへの移動。別のリストでは一番上の階層になり、サブタスクも一緒に移る（T5）。
     * 移すときは、移した先の [MoveTaskRequest.previousId] の直後に置く。null なら先頭
     */
    override suspend fun moveTask(listId: TaskListId, taskId: TaskId, request: MoveTaskRequest): TaskDto = respond {
        val task = find(taskId)
        val destination = request.destinationListId?.takeIf { it != task.listId } ?: task.listId
        val moving = withSubtasksOf(taskId)
        val moved = task.copy(listId = destination, parentId = if (destination == task.listId) task.parentId else null)
        val others = tasks
            .filter { it.listId == destination && it.parentId == moved.parentId && it.id != taskId }
            .sortedBy { it.position }
        val index = others.indexOfFirst { it.id == request.previousId } + 1
        val positions = (others.take(index) + moved + others.drop(index))
            .withIndex()
            .associate { (order, sibling) -> sibling.id to positionOf(order) }
        tasks = tasks.map {
            when {
                it.id == taskId -> moved.copy(position = positions.getValue(taskId))
                it.id in moving -> it.copy(listId = destination)
                else -> it.copy(position = positions[it.id] ?: it.position)
            }
        }
        find(taskId)
    }

    /** サブタスクも一緒に消える。もう消えていても成功する（T6） */
    override suspend fun deleteTask(listId: TaskListId, taskId: TaskId): Unit = respond {
        val deleting = withSubtasksOf(taskId)
        tasks = tasks.filterNot { it.id in deleting }
    }

    private fun withSubtasksOf(taskId: TaskId): Set<TaskId> {
        val found = mutableSetOf(taskId)
        // 孫まであっても、増えなくなるまで回せばすべて見つかる
        do {
            val added = found.addAll(tasks.filter { it.parentId in found }.map { it.id })
        } while (added)
        return found
    }

    override suspend fun signIn(serverAuthCode: String): UserDto = notReady()

    override suspend fun signOut(): Unit = notReady()

    private suspend fun <T> respond(block: () -> T): T {
        delay(RESPONSE_TIME)
        return mutex.withLock { block() }
    }

    private fun find(taskId: TaskId): TaskDto =
        tasks.find { it.id == taskId } ?: throw AppException(AppError.NotFound)

    private fun <T> FieldChange<T>.orKeep(current: T): T = when (this) {
        FieldChange.Keep -> current
        is FieldChange.To -> value
    }

    private fun positionOf(index: Int): String = "$index".padStart(POSITION_LENGTH, '0')

    private fun notReady(): Nothing = throw AppException(AppError.Unavailable)

    private companion object {
        /** 読み込み中や更新中の見た目が分かるくらいの長さ */
        val RESPONSE_TIME = 800.milliseconds

        /** Google の position と同じ桁数 */
        const val POSITION_LENGTH = 20

        /** 含むタイトルの追加は Network で失敗させる */
        const val FAILING_TITLE = "失敗テスト"
    }
}

/** [dueIn] は今日から数えた日数、[parent] は親のタイトル */
private class SampleTask(
    val list: String,
    val title: String,
    val dueIn: Int? = null,
    val notes: String? = null,
    val completedAgo: Duration? = null,
    val parent: String? = null,
)

private const val WORK = "仕事"
private const val SHOPPING = "買い物"
private const val HOME = "家のこと"

private val sampleLists = listOf(WORK, SHOPPING, HOME)

private val sampleTasks = listOf(
    SampleTask(WORK, "週報を書く", dueIn = 0, notes = "今週の進み具合と、来週の予定を3行で"),
    SampleTask(WORK, "交通費の領収書を提出する", dueIn = -5),
    SampleTask(WORK, "年末の打ち合わせの議事録をまとめて、来られなかった人にも共有する", dueIn = 0),
    SampleTask(WORK, "来月の勤務表を出す", dueIn = 14),
    SampleTask(WORK, "使っていない資料を整理する"),
    SampleTask(WORK, "見積書の内容を確かめる", dueIn = 0, completedAgo = 0.hours),
    SampleTask(SHOPPING, "牛乳と卵を買う", dueIn = 0, notes = "卵は10個入り"),
    SampleTask(SHOPPING, "ケーキを受け取る", dueIn = 0, notes = "18時まで。引換券は財布の中"),
    SampleTask(SHOPPING, "シャンプーを買う", dueIn = 1),
    SampleTask(SHOPPING, "お正月の食材を買う", dueIn = 5, notes = "おもち、かまぼこ、黒豆"),
    SampleTask(SHOPPING, "年賀はがきを買う", dueIn = 2),
    SampleTask(HOME, "玄関の電球を替える", dueIn = 0),
    SampleTask(HOME, "再配達を頼む", dueIn = -2),
    SampleTask(HOME, "大掃除", dueIn = 4, notes = "終わらなければ来月に回す"),
    SampleTask(HOME, "換気扇を洗う", dueIn = 3, parent = "大掃除"),
    SampleTask(HOME, "窓をふく", dueIn = 4, parent = "大掃除"),
    SampleTask(HOME, "図書館の本を返す", dueIn = 1),
    SampleTask(HOME, "車検の予約をする", dueIn = 200),
    SampleTask(HOME, "ごみを出す", dueIn = 0, completedAgo = 0.hours),
    SampleTask(HOME, "加湿器を掃除する", completedAgo = 72.hours),
)
