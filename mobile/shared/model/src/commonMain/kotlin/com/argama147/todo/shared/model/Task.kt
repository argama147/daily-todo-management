package com.argama147.todo.shared.model

import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/**
 * 1件のタスク。項目の意味は api/openapi.yaml の Task と同じ。
 * [Serializable] は端末のキャッシュ用（:data）。BFF とのやりとりには :network の DTO を使う。
 */
@Serializable
data class Task(
    val id: TaskId,
    val listId: TaskListId,
    /** 空のこともある。「(タイトルなし)」は画面側で出す。 */
    val title: String,
    val notes: String?,
    val status: TaskStatus,
    /** 期限の日付。null は期限なし。時刻は持たない（Q1）。 */
    val due: LocalDate?,
    val completedAt: Instant?,
    val parentId: TaskId?,
    /** 同じ親の中での並び順。数値にせず、文字列のまま辞書順に比べる。 */
    val position: String,
    val updatedAt: Instant,
)

@Serializable
enum class TaskStatus {
    NEEDS_ACTION,
    COMPLETED,
}

/** Google Tasks のタスクリスト。 */
@Serializable
data class TaskList(
    val id: TaskListId,
    /** 空のこともある。「(無題のリスト)」は画面側で出す。 */
    val title: String,
)
