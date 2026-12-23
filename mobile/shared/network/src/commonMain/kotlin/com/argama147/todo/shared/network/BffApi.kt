package com.argama147.todo.shared.network

import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskListId
import io.ktor.client.engine.HttpClientEngine
import kotlin.time.Instant

/**
 * BFF の /api/v1（api/openapi.yaml）。
 *
 * どの関数も、失敗したら [com.argama147.todo.shared.model.AppException] を投げる。
 * accessToken の期限切れは中で更新して1回だけやり直すので、呼び出し側は気にしなくてよい。
 * それ以外の自動の再送はしない（D8）。
 */
interface BffApi {
    /** A1 サインイン。受け取ったトークンは [AuthTokenProvider] に保存し、利用者だけを返す */
    suspend fun signIn(serverAuthCode: String): UserDto

    /** A3 サインアウト。BFF が受け付けたら [AuthTokenProvider] のトークンも消す。失敗したら残す */
    suspend fun signOut()

    /** T1 一覧。[completedMin] 以降に完了したタスクも返す。null なら未完了だけ */
    suspend fun getSnapshot(completedMin: Instant?): SnapshotDto

    /** T2 リスト一覧だけ */
    suspend fun getTaskLists(): List<TaskListDto>

    /** T3 追加。作られたタスクを返す */
    suspend fun createTask(listId: TaskListId, request: CreateTaskRequest): TaskDto

    /** T4 変更、完了と取消。変更後のタスクを返す */
    suspend fun updateTask(listId: TaskListId, taskId: TaskId, request: UpdateTaskRequest): TaskDto

    /** T5 別のリストへの移動と並べ替え。[listId] は今のリスト。移動後のタスクを返す */
    suspend fun moveTask(listId: TaskListId, taskId: TaskId, request: MoveTaskRequest): TaskDto

    /** T6 削除。既に消えていても成功する */
    suspend fun deleteTask(listId: TaskListId, taskId: TaskId)
}

data class BffConfig(
    /** BFF のオリジン（例: https://bff.example.com）。/api/v1 は付けない */
    val baseUrl: String,
    /** X-App-Version で毎回送る版。versionName と versionCode を + でつなぐ（例: 1.0.0+1、D11） */
    val appVersion: String,
)

/**
 * [BffApi] を作る。セッションの更新を1本にまとめるため、アプリの中で1つだけ作って使い回す。
 * [engine] は Android では OkHttp、テストでは MockEngine を渡す。閉じるのは渡した側。
 */
fun BffApi(engine: HttpClientEngine, config: BffConfig, tokenProvider: AuthTokenProvider): BffApi =
    KtorBffApi(engine, config, tokenProvider)
