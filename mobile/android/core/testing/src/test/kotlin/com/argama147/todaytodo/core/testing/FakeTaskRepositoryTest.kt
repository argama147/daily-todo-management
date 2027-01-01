package com.argama147.todaytodo.core.testing

import app.cash.turbine.test
import com.argama147.todo.shared.data.DeleteOutcome
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.TaskStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/** ViewModel のテストの書き方の見本を兼ねる（JUnit 5、Turbine、仮想時間）。 */
class FakeTaskRepositoryTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val milk = testTask("milk")
    private val seeds = testTask("seeds")
    private val repository = FakeTaskRepository(testSnapshot(milk, seeds))

    /** 変更は、購読している側にすぐ届く */
    @Test
    fun editTask_emitsChangedSnapshot() = runTest {
        repository.snapshot.test {
            assertEquals(listOf(milk, seeds), awaitItem()?.tasks)

            repository.editTask(milk.id, TaskEdit.Completion(completed = true))

            val edited = awaitItem()?.tasks?.first()
            assertEquals(TaskStatus.COMPLETED, edited?.status)
            assertEquals(TEST_NOW, edited?.completedAt)
        }
        assertEquals(listOf(TaskCall.Edit(milk.id, TaskEdit.Completion(completed = true))), repository.calls)
    }

    /** 失敗させると一覧は変わらず、理由が返る */
    @Test
    fun failure_keepsSnapshotAndReturnsReason() = runTest {
        repository.failure = AppError.Network

        val result = repository.editTask(milk.id, TaskEdit.Title("牛乳"))

        assertEquals(AppError.Network, (result.exceptionOrNull() as? AppException)?.error)
        assertEquals(listOf(milk, seeds), repository.snapshot.value?.tasks)
    }

    /** 削除は、取り消すか送るまで待つ */
    @Test
    fun deleteTask_waitsUntilUndoneOrSent() = runTest(mainDispatcher.dispatcher) {
        val undone = async { repository.deleteTask(milk.id) }
        assertEquals(listOf(milk), repository.snapshot.value?.undoableDeletes)
        assertTrue(repository.undoDelete(milk.id))
        assertEquals(DeleteOutcome.UNDONE, undone.await().getOrThrow())
        assertEquals(setOf(milk, seeds), repository.snapshot.value?.tasks?.toSet())

        val deleted = async { repository.deleteTask(milk.id) }
        repository.sendPendingDeletes()
        assertEquals(DeleteOutcome.DELETED, deleted.await().getOrThrow())
        assertEquals(listOf(seeds), repository.snapshot.value?.tasks)
        assertFalse(repository.undoDelete(milk.id))
    }

    /** 送った削除が失敗したら、一覧に戻る */
    @Test
    fun deleteTask_returnsToListWhenSendingFails() = runTest(mainDispatcher.dispatcher) {
        val deleted = async { repository.deleteTask(milk.id) }
        repository.failure = AppError.Unavailable
        repository.sendPendingDeletes()

        assertTrue(deleted.await().isFailure)
        assertEquals(setOf(milk, seeds), repository.snapshot.value?.tasks?.toSet())
    }

    /** 削除を [FakeTaskRepository.failPendingDelete] で失敗させると、カードが一覧に戻る */
    @Test
    fun failPendingDelete_returnsCardWithReason() = runTest(mainDispatcher.dispatcher) {
        val deleted = async { repository.deleteTask(milk.id) }

        repository.failPendingDelete(milk.id, AppError.Network)

        assertEquals(AppError.Network, (deleted.await().exceptionOrNull() as? AppException)?.error)
        assertEquals(setOf(milk, seeds), repository.snapshot.value?.tasks?.toSet())
    }

    /** 親を削除すると、サブタスクも一覧から外れ、取り消すと一緒に戻る */
    @Test
    fun deleteParent_removesSubtasksAndUndoRestoresThem() = runTest(mainDispatcher.dispatcher) {
        val child = testTask("child", parentId = "milk")
        val parentRepository = FakeTaskRepository(testSnapshot(milk, child))

        val deleted = async { parentRepository.deleteTask(milk.id) }
        assertEquals(emptyList<Task>(), parentRepository.snapshot.value?.tasks)
        assertEquals(listOf(milk), parentRepository.snapshot.value?.undoableDeletes)
        parentRepository.undoDelete(milk.id)
        deleted.await()

        assertEquals(setOf(milk, child), parentRepository.snapshot.value?.tasks?.toSet())
    }

    /** 移動を途中で止められる。失敗したら元のリストに戻る。サブタスクも一緒に動く */
    @Test
    fun moveGate_failureRestoresList_successMovesSubtasks() = runTest(mainDispatcher.dispatcher) {
        val child = testTask("child", parentId = "milk")
        val garden = TaskListId("garden")
        val movingRepository = FakeTaskRepository(testSnapshot(milk, child))
        val gate = CompletableDeferred<AppError?>()
        movingRepository.moveGate = gate

        val failed = async { movingRepository.moveTask(milk.id, null, garden) }
        assertEquals(garden, movingRepository.snapshot.value?.tasks?.first { it.id == child.id }?.listId)
        gate.complete(AppError.Network)
        assertTrue(failed.await().isFailure)
        assertEquals(setOf(milk, child), movingRepository.snapshot.value?.tasks?.toSet())

        movingRepository.moveGate = null
        movingRepository.moveTask(milk.id, null, garden)
        assertEquals(setOf(garden), movingRepository.snapshot.value?.tasks?.map { it.listId }?.toSet())
    }
}
