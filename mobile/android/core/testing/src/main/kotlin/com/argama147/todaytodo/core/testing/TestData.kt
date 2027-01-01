package com.argama147.todaytodo.core.testing

import com.argama147.todo.shared.data.TaskSnapshot
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.TaskStatus
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/** テストでの「いま」 */
val TEST_NOW: Instant = Instant.parse("2026-12-24T03:00:00Z")

val TEST_LIST = TaskList(id = TaskListId("list"), title = "マイタスク")

/** 未完了のタスク。テストで見たい項目だけを渡す */
fun testTask(
    id: String,
    title: String = id,
    listId: TaskListId = TEST_LIST.id,
    due: LocalDate? = null,
    position: String = id,
    parentId: String? = null,
): Task = Task(
    id = TaskId(id),
    listId = listId,
    title = title,
    notes = null,
    status = TaskStatus.NEEDS_ACTION,
    due = due,
    completedAt = null,
    parentId = parentId?.let(::TaskId),
    position = position,
    updatedAt = TEST_NOW,
)

fun testSnapshot(vararg tasks: Task, lists: List<TaskList> = listOf(TEST_LIST)): TaskSnapshot = TaskSnapshot(
    lists = lists,
    tasks = tasks.toList(),
    fetchedAt = TEST_NOW,
    truncated = false,
    savingTaskIds = emptySet(),
    undoableDeletes = emptyList(),
)
