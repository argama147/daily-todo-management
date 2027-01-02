package com.argama147.todaytodo.core.di

import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.network.CreateTaskRequest
import com.argama147.todo.shared.network.MoveTaskRequest
import com.argama147.todo.shared.network.TaskDto
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SampleBffApiTest {
    private val api = SampleBffApi()

    private suspend fun tasks(): List<TaskDto> = api.getSnapshot(null).tasks

    private suspend fun titled(title: String): TaskDto = tasks().first { it.title == title }

    private suspend fun subtasksOf(parent: TaskDto): List<TaskDto> = tasks().filter { it.parentId == parent.id }

    @Test
    fun moveParent_movesSubtasksToo() = runTest {
        val parent = titled("大掃除")
        val subtasksBefore = subtasksOf(parent)
        assertEquals(2, subtasksBefore.size)

        val moved = api.moveTask(parent.listId, parent.id, MoveTaskRequest(null, TaskListId("仕事")))

        assertEquals(TaskListId("仕事"), moved.listId)
        assertNull(moved.parentId)
        val subtasks = subtasksOf(titled("大掃除"))
        assertEquals(subtasksBefore.map { it.id }.toSet(), subtasks.map { it.id }.toSet())
        assertTrue(subtasks.all { it.listId == TaskListId("仕事") })
    }

    @Test
    fun moveTask_placesItFirstInDestination() = runTest {
        val task = titled("牛乳と卵を買う")
        api.moveTask(task.listId, task.id, MoveTaskRequest(null, TaskListId("仕事")))

        val destination = tasks().filter { it.listId == TaskListId("仕事") && it.parentId == null }
        assertEquals(task.id, destination.minBy { it.position }.id)
    }

    @Test
    fun moveSubtask_becomesTopLevelInDestination() = runTest {
        val subtask = titled("窓をふく")
        assertEquals(TaskId("sample-13"), subtask.parentId)

        val moved = api.moveTask(subtask.listId, subtask.id, MoveTaskRequest(null, TaskListId("買い物")))

        assertEquals(TaskListId("買い物"), moved.listId)
        assertNull(moved.parentId)
        // 親は元のリストに残り、サブタスクは1つ減る
        assertEquals(1, subtasksOf(titled("大掃除")).size)
    }

    @Test
    fun deleteParent_deletesSubtasksToo() = runTest {
        val parent = titled("大掃除")
        val before = tasks().size

        api.deleteTask(parent.listId, parent.id)

        assertEquals(before - 3, tasks().size)
        assertTrue(tasks().none { it.title in setOf("大掃除", "換気扇を洗う", "窓をふく") })
    }

    @Test
    fun deleteTask_succeedsWhenAlreadyGone() = runTest {
        val task = titled("ごみを出す")
        api.deleteTask(task.listId, task.id)
        api.deleteTask(task.listId, task.id)

        assertTrue(tasks().none { it.id == task.id })
    }

    /** 追加したタスクはリストの先頭に入り、ほかのタスクは1つずつ後ろにずれる */
    @Test
    fun createTask_goesFirstAndShiftsOthers() = runTest {
        val before = tasks().filter { it.listId == TaskListId("買い物") && it.parentId == null }.sortedBy { it.position }

        val created = api.createTask(TaskListId("買い物"), CreateTaskRequest("パンを買う", null, null))

        val after = tasks().filter { it.listId == TaskListId("買い物") && it.parentId == null }.sortedBy { it.position }
        assertEquals(listOf(created.id) + before.map { it.id }, after.map { it.id })
        assertEquals("パンを買う", after.first().title)
    }

    /** タイトルに「失敗テスト」を含む追加だけは Network で失敗し、何も増えない */
    @Test
    fun createTask_withFailingTitle_failsWithNetwork() = runTest {
        val before = tasks().size

        val failure = runCatching { api.createTask(TaskListId("仕事"), CreateTaskRequest("失敗テストです", null, null)) }
            .exceptionOrNull() as AppException

        assertEquals(AppError.Network, failure.error)
        assertEquals(before, tasks().size)
    }
}
