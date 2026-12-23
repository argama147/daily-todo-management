package com.argama147.todo.shared.network

import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.TaskStatus
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.time.Instant

// api/openapi.yaml の schemas を手で写したもの（D13）。項目を足し忘れると FixtureContractTest が落ちる。
// 応答では値がない項目も null で届く決まりなので、null になる項目にも既定値を付けない。

@Serializable
data class SnapshotDto(
    val lists: List<TaskListDto>,
    /** リストをまたいだ1つの配列。順番に意味はない */
    val tasks: List<TaskDto>,
    val completedMin: Instant?,
    val fetchedAt: Instant,
    /** どれかのリストが1,000件を超えて打ち切られた（D4） */
    val truncated: Boolean,
)

@Serializable
data class TaskListDto(
    val id: TaskListId,
    val title: String,
    val updatedAt: Instant,
)

@Serializable
data class TaskDto(
    val id: TaskId,
    val listId: TaskListId,
    val title: String,
    val notes: String?,
    val status: TaskStatusDto,
    val due: LocalDate?,
    val completedAt: Instant?,
    val parentId: TaskId?,
    val position: String,
    val updatedAt: Instant,
    /** 初版は使わない（D7） */
    val etag: String,
    /** 初版は使わない */
    val webViewLink: String?,
)

@Serializable
enum class TaskStatusDto {
    @SerialName("needsAction")
    NEEDS_ACTION,

    @SerialName("completed")
    COMPLETED,
}

@Serializable
data class UserDto(
    /** Google の sub */
    val id: String,
    val email: String,
    val name: String?,
    val pictureUrl: String?,
)

@Serializable
data class CreateTaskRequest(
    val title: String,
    val notes: String?,
    val due: LocalDate?,
)

/** 変える項目だけを [FieldChange.To] にする。1つも変えないと BFF が 400 を返す */
@Serializable
data class UpdateTaskRequest(
    val title: FieldChange<String> = FieldChange.Keep,
    val notes: FieldChange<String?> = FieldChange.Keep,
    val due: FieldChange<LocalDate?> = FieldChange.Keep,
    val status: FieldChange<TaskStatusDto> = FieldChange.Keep,
)

@Serializable
data class MoveTaskRequest(
    /** このタスクの直後に置く。null なら先頭 */
    val previousId: TaskId?,
    /** 移す先のリスト。null なら同じリストの中での並べ替え（項目ごと省いて送る） */
    val destinationListId: TaskListId? = null,
)

@Serializable
internal data class TaskListsResponseDto(val lists: List<TaskListDto>)

@Serializable
internal data class TaskResponseDto(val task: TaskDto)

@Serializable
internal data class AuthGoogleRequestDto(val serverAuthCode: SecretString, val platform: String)

@Serializable
internal data class AuthSessionDto(
    val accessToken: SecretString,
    val accessTokenExpiresAt: Instant,
    val refreshToken: SecretString,
    val user: UserDto,
) {
    fun toTokens() = SessionTokens(accessToken, accessTokenExpiresAt, refreshToken)
}

@Serializable
internal data class AuthRefreshRequestDto(val refreshToken: SecretString)

@Serializable
internal data class ErrorResponseDto(val error: ErrorBodyDto)

@Serializable
internal data class ErrorBodyDto(
    /** 後から増えることがあるので、enum にせず文字列で受ける */
    val code: String,
    val message: String,
    val field: String?,
    val retryable: Boolean,
    val requestId: String,
)

fun TaskListDto.toModel() = TaskList(id = id, title = title)

fun TaskDto.toModel() = Task(
    id = id,
    listId = listId,
    title = title,
    notes = notes,
    status = status.toModel(),
    due = due,
    completedAt = completedAt,
    parentId = parentId,
    position = position,
    updatedAt = updatedAt,
)

fun TaskStatusDto.toModel(): TaskStatus = when (this) {
    TaskStatusDto.NEEDS_ACTION -> TaskStatus.NEEDS_ACTION
    TaskStatusDto.COMPLETED -> TaskStatus.COMPLETED
}

fun TaskStatus.toDto(): TaskStatusDto = when (this) {
    TaskStatus.NEEDS_ACTION -> TaskStatusDto.NEEDS_ACTION
    TaskStatus.COMPLETED -> TaskStatusDto.COMPLETED
}
