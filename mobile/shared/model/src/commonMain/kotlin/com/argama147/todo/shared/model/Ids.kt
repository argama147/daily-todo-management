package com.argama147.todo.shared.model

import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline

/** Google Tasks のタスクの ID。リストの ID と取り違えないように型を分ける。 */
@Serializable
@JvmInline
value class TaskId(val value: String)

/** Google Tasks のタスクリストの ID。 */
@Serializable
@JvmInline
value class TaskListId(val value: String)
