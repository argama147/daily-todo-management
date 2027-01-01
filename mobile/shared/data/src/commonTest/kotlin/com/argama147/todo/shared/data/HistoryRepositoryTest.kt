package com.argama147.todo.shared.data

import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskHistory
import com.argama147.todo.shared.model.TaskHistoryItem
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskOperation
import com.argama147.todo.shared.network.TaskStatusDto
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/** 操作を履歴に残すことと、履歴からの取り消し。何をすれば戻るかの計算は TaskHistoryTest（:model）で確かめる。 */
@OptIn(ExperimentalCoroutinesApi::class)
class HistoryRepositoryTest {
    private val cache = InMemoryTaskCache()
    private val a = TaskId("a")

    // --- 残す ---

    /** BFF が受け付けた操作を、新しい順に残す */
    @Test
    fun acceptedOperations_areRecordedNewestFirst() = runTest {
        val repository = refreshedRepository(FakeBffApi(taskDto("top"), taskDto("a")))

        repository.createTask(FARM, "new", null, null)
        repository.editTask(a, TaskEdit.Title("b"))
        repository.moveTask(a, previousId = null, destinationListId = SHOPPING)
        repository.deleteTask(a)

        assertEquals(
            listOf(
                TaskOperation.Delete,
                TaskOperation.MoveToList(FARM, SHOPPING, previousId = TaskId("top")),
                TaskOperation.ChangeTitle("a", "b"),
                TaskOperation.Create,
            ),
            repository.operations(),
        )
        assertEquals(listOf("b", "b", "b", "new"), repository.history.value.items.map { it.taskTitle })
    }

    /** 失敗した操作、取り消した削除、並べ替え、値の変わらない変更は残さない */
    @Test
    fun otherOperations_areNotRecorded() = runTest {
        val bff = FakeBffApi(taskDto("a"), taskDto("b"))
        val repository = refreshedRepository(bff)

        bff.failures["update"] = AppError.UpstreamError
        repository.editTask(a, TaskEdit.Title("x"))
        val delete = async { repository.deleteTask(a) }
        runCurrent()
        repository.undoDelete(a)
        delete.await()
        repository.moveTask(a, previousId = TaskId("b"))
        repository.editTask(a, TaskEdit.Title("a"))

        assertEquals(emptyList(), repository.operations())
    }

    /** 続けて変えたときは、それぞれの直前の値を覚える */
    @Test
    fun consecutiveEdits_keepEachPreviousValue() = runTest {
        val repository = refreshedRepository(FakeBffApi(taskDto("a")))

        val edits = listOf("b", "c").map { async { repository.editTask(a, TaskEdit.Title(it)) } }
        edits.forEach { it.await() }

        assertEquals(
            listOf(TaskOperation.ChangeTitle("b", "c"), TaskOperation.ChangeTitle("a", "b")),
            repository.operations(),
        )
    }

    /** 起動し直しても、前回の履歴の続きに残す */
    @Test
    fun history_survivesRestart() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val firstRun = TestScope(testScheduler)
        val before = newRepository(bff, firstRun)
        before.refresh()
        before.editTask(a, TaskEdit.Title("b"))
        runCurrent()
        firstRun.backgroundScope.cancel()

        val after = refreshedRepository(bff)
        after.editTask(a, TaskEdit.Title("c"))
        runCurrent()

        val expected = listOf(TaskOperation.ChangeTitle("b", "c"), TaskOperation.ChangeTitle("a", "b"))
        assertEquals(expected, after.operations())
        assertEquals(expected, cache.savedHistory.items.map { it.operation })
    }

    /** 保留中にアプリが終わって、次の起動で送った削除も残る */
    @Test
    fun deleteSentOnNextStart_isRecorded() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val firstRun = TestScope(testScheduler)
        val before = newRepository(bff, firstRun)
        before.refresh()
        firstRun.launch { before.deleteTask(a) }
        advanceTimeBy(1.seconds)
        firstRun.backgroundScope.cancel()

        val after = newRepository(bff)
        runCurrent()

        assertEquals(listOf<TaskOperation>(TaskOperation.Delete), after.operations())
    }

    // --- 取り消す ---

    /** 前の値を BFF に送り、その1件を外す。取り消したことは残さない */
    @Test
    fun undo_restoresValueAndRemovesItem() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)
        repository.editTask(a, TaskEdit.Completion(true))
        repository.editTask(a, TaskEdit.Title("b"))

        repository.undoLast { it is TaskOperation.ChangeCompletion }.getOrThrow()

        assertEquals(TaskStatusDto.NEEDS_ACTION, bff.tasks.single().status)
        assertEquals("b", bff.tasks.single().title)
        assertEquals(listOf<TaskOperation>(TaskOperation.ChangeTitle("a", "b")), repository.operations())
    }

    /** 別のリストへの移動は、元のリストの元の場所に戻す */
    @Test
    fun undo_movesTaskBack() = runTest {
        val bff = FakeBffApi(taskDto("top"), taskDto("a"), taskDto("bottom"))
        val repository = refreshedRepository(bff)
        repository.moveTask(a, previousId = null, destinationListId = SHOPPING)

        repository.undoLast().getOrThrow()

        assertEquals(listOf("top" to FARM, "a" to FARM, "bottom" to FARM), bff.tasks.map { it.title to it.listId })
        assertEquals(emptyList(), repository.operations())
    }

    /** 取り消しが失敗したら、履歴に残して、もう一度押せるようにする */
    @Test
    fun undo_failure_keepsItem() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)
        repository.editTask(a, TaskEdit.Title("b"))
        bff.failures["update"] = AppError.Network

        assertEquals(AppError.Network, repository.undoLast().appError())
        assertEquals(1, repository.operations().size)

        assertTrue(repository.undoLast().isSuccess)
        assertEquals("a", bff.tasks.single().title)
        assertEquals(emptyList(), repository.operations())
    }

    /** 応答を待つ間にもう一度押されても、最初の取り消しが失敗したら履歴に残る */
    @Test
    fun undo_pressedTwice_doesNotLoseItemOnFailure() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)
        repository.editTask(a, TaskEdit.Title("b"))
        val id = repository.history.value.items.single().id
        bff.failures["update"] = AppError.Network
        bff.hold("update")

        val first = async { repository.undo(id) }
        runCurrent()
        val second = async { repository.undo(id) }
        runCurrent()
        assertEquals(listOf<TaskOperation>(TaskOperation.ChangeTitle("a", "b")), repository.operations())
        bff.release("update")

        assertEquals(AppError.Network, first.await().appError())
        assertTrue(second.await().isSuccess)
        assertEquals("a", bff.tasks.single().title)
        assertTrue(repository.undo(id).isSuccess)
    }

    /** もう元の値に戻っていれば、何も送らずに外す */
    @Test
    fun undo_alreadyBack_onlyRemovesItem() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)
        repository.editTask(a, TaskEdit.Completion(true))
        repository.editTask(a, TaskEdit.Completion(false))
        val sent = bff.calls.count { it.startsWith("update") }

        repository.undoLast { it == TaskOperation.ChangeCompletion(true) }.getOrThrow()

        assertEquals(sent, bff.calls.count { it.startsWith("update") })
        assertEquals(listOf<TaskOperation>(TaskOperation.ChangeCompletion(false)), repository.operations())
    }

    /** タスクが消えていたら失敗にし、履歴には残す。追加と削除は取り消せない */
    @Test
    fun undo_impossible_isFailure() = runTest {
        val repository = refreshedRepository(FakeBffApi(taskDto("a")))
        repository.editTask(a, TaskEdit.Title("b"))
        repository.deleteTask(a)

        assertIs<AppError.InvalidArgument>(repository.undoLast { it == TaskOperation.Delete }.appError())
        assertEquals(AppError.NotFound, repository.undoLast { it is TaskOperation.ChangeTitle }.appError())
        assertEquals(2, repository.operations().size)
    }

    /** 押した画面を閉じても、取り消しは最後まで進む */
    @Test
    fun undo_continuesAfterCallerIsCancelled() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)
        repository.editTask(a, TaskEdit.Title("b"))
        bff.hold("update")
        val screen = launch { repository.undoLast() }
        runCurrent()

        screen.cancel()
        bff.release("update")
        runCurrent()

        assertEquals("a", bff.tasks.single().title)
        assertEquals(emptyList(), repository.operations())
    }

    // --- サインアウト ---

    /** 履歴も一覧と一緒に消える。途中だった操作は、次の人の履歴に混ざらない */
    @Test
    fun clear_removesHistory() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)
        repository.editTask(a, TaskEdit.Title("b"))
        bff.hold("update")
        val edit = async { repository.editTask(a, TaskEdit.Title("c")) }
        runCurrent()

        repository.clear()
        bff.release("update")
        edit.await()
        runCurrent()

        assertEquals(emptyList(), repository.operations())
        assertEquals(TaskHistory(), cache.savedHistory)
    }

    /** 保存した履歴を消せなかったときも、画面には残さない */
    @Test
    fun clear_failure_hidesHistory() = runTest {
        val repository = refreshedRepository(FakeBffApi(taskDto("a")))
        repository.editTask(a, TaskEdit.Title("b"))
        cache.failOnClear = true

        assertFailsWith<IllegalStateException> { repository.clear() }

        assertEquals(emptyList(), repository.operations())
    }

    private fun HistoryRepository.operations(): List<TaskOperation> = history.value.items.map { it.operation }

    private suspend fun HistoryRepository.undoLast(matching: (TaskOperation) -> Boolean = { true }): Result<Unit> =
        undo(history.value.items.first { item: TaskHistoryItem -> matching(item.operation) }.id)

    private fun Result<*>.appError(): AppError = assertIs<AppException>(exceptionOrNull()).error

    private fun TestScope.newRepository(bff: FakeBffApi, scope: TestScope = this): TaskRepository =
        DefaultTaskRepository(
            api = bff,
            cache = cache,
            scope = scope.backgroundScope,
            clock = object : Clock {
                override fun now() = NOW
            },
        )

    private suspend fun TestScope.refreshedRepository(bff: FakeBffApi): TaskRepository =
        newRepository(bff).also {
            it.refresh().getOrThrow()
            runCurrent()
        }
}
