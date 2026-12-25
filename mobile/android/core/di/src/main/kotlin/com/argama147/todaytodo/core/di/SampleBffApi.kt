package com.argama147.todaytodo.core.di

import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.network.BffApi
import com.argama147.todo.shared.network.CreateTaskRequest
import com.argama147.todo.shared.network.MoveTaskRequest
import com.argama147.todo.shared.network.SnapshotDto
import com.argama147.todo.shared.network.TaskDto
import com.argama147.todo.shared.network.TaskListDto
import com.argama147.todo.shared.network.TaskStatusDto
import com.argama147.todo.shared.network.UpdateTaskRequest
import com.argama147.todo.shared.network.UserDto
import kotlinx.coroutines.delay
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
 * 本物の BffApi をつないだら消す。操作（追加や変更）は、画面を作るときに足す。
 */
internal class SampleBffApi(private val clock: Clock = Clock.System) : BffApi {
    override suspend fun getSnapshot(completedMin: Instant?): SnapshotDto {
        delay(RESPONSE_TIME)
        val now = clock.now()
        return SnapshotDto(
            lists = sampleLists.map { TaskListDto(TaskListId(it), it, now) },
            tasks = sampleTasks.mapIndexed { index, task -> task.toDto(index, now) },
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
        position = "$index".padStart(POSITION_LENGTH, '0'),
        updatedAt = now,
        etag = "",
        webViewLink = null,
    )

    override suspend fun getTaskLists(): List<TaskListDto> = notReady()

    override suspend fun createTask(listId: TaskListId, request: CreateTaskRequest): TaskDto = notReady()

    override suspend fun updateTask(listId: TaskListId, taskId: TaskId, request: UpdateTaskRequest): TaskDto =
        notReady()

    override suspend fun moveTask(listId: TaskListId, taskId: TaskId, request: MoveTaskRequest): TaskDto = notReady()

    override suspend fun deleteTask(listId: TaskListId, taskId: TaskId): Unit = notReady()

    override suspend fun signIn(serverAuthCode: String): UserDto = notReady()

    override suspend fun signOut(): Unit = notReady()

    private fun notReady(): Nothing = throw AppException(AppError.Unavailable)

    private companion object {
        /** 読み込み中や更新中の見た目が分かるくらいの長さ */
        val RESPONSE_TIME = 800.milliseconds

        /** Google の position と同じ桁数 */
        const val POSITION_LENGTH = 20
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
