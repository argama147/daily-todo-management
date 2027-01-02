package com.argama147.todaytodo.feature.tasks

import com.argama147.todaytodo.core.testing.FakeSettingsRepository
import com.argama147.todaytodo.core.testing.FakeTaskRepository
import com.argama147.todaytodo.core.testing.MainDispatcherExtension
import com.argama147.todaytodo.core.testing.TaskCall
import com.argama147.todaytodo.core.testing.testSnapshot
import com.argama147.todaytodo.core.testing.testTask
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskEdit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/** 通知が重なったときの順番と、詳細を閉じた後の保存・操作の失敗の伝え方（U2） */
class TasksNoticesTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val today = LocalDate(2026, 12, 24)
    private val deviceDate = DeviceDate(today, TimeZoneContext.System.get("Asia/Tokyo"))

    private val expired = testTask("expired", due = LocalDate(2026, 12, 20))
    private val milk = testTask("milk", due = today)
    private val seeds = testTask("seeds", due = today)
    private val library = testTask("library", due = LocalDate(2026, 12, 25))

    private val tasks = FakeTaskRepository(testSnapshot(expired, milk, seeds, library))
    private val settings = FakeSettingsRepository()

    /** 2の場面: 前の保存が成功し、後の保存が失敗したら、後の文字の「入力に戻る」を出す。渡す順が保存の順 */
    @Test
    fun earlierSaveSucceeds_laterSaveFails_showsLaterText() = runTest {
        val viewModel = viewModel()
        val failure = Result.failure<Task>(AppException(AppError.Network))

        viewModel.onEditWatched(milk.id, TaskEdit.Title("古い題名"), CompletableDeferred(Result.success(milk)))
        viewModel.onEditWatched(milk.id, TaskEdit.Title("新しい題名"), CompletableDeferred(failure))

        assertEquals(
            TasksMessage.EditFailed(milk.id, "milk", listOf(TaskEdit.Title("新しい題名")), AppError.Network),
            content(viewModel).message,
        )
    }

    /** 3の組み合わせ1: 移動が失敗し、完了が成功したら、失敗を先に出し、完了の「元に戻す」は消さずに後で出す */
    @Test
    fun moveFails_completeSucceeds_showsBoth() = runTest {
        val viewModel = viewModel()
        val move = CompletableDeferred<Result<Task>>()
        viewModel.onOperationWatched(milk.id, WatchedOperation.MOVE_LIST, move)
        viewModel.onCompletedChanged(milk.id, completed = true)

        move.complete(Result.failure(AppException(AppError.Network)))

        assertEquals(TasksMessage.OperationFailed(TaskAction.MOVE_LIST, AppError.Network), content(viewModel).message)
        viewModel.onMessageShown()
        assertEquals(TasksMessage.Completed(milk.id, "milk"), content(viewModel).message)
    }

    /** 3の組み合わせ2: 移動も完了も失敗したら、どちらも順に出し、「完了しました」は出さない */
    @Test
    fun moveAndCompleteBothFail_showsBothInOrder() = runTest {
        val viewModel = viewModel()
        val move = CompletableDeferred<Result<Task>>()
        viewModel.onOperationWatched(milk.id, WatchedOperation.MOVE_LIST, move)
        tasks.failure = AppError.Unavailable
        viewModel.onCompletedChanged(milk.id, completed = true)
        move.complete(Result.failure(AppException(AppError.Network)))

        assertEquals(
            TasksMessage.OperationFailed(TaskAction.COMPLETE, AppError.Unavailable),
            content(viewModel).message,
        )
        viewModel.onMessageShown()
        assertEquals(TasksMessage.OperationFailed(TaskAction.MOVE_LIST, AppError.Network), content(viewModel).message)
        viewModel.onMessageShown()
        assertNull(content(viewModel).message)
    }

    /** 3の組み合わせ3: 期限と移動の両方が失敗したら、どちらも順に出す。同じ失敗が続いたら1つ */
    @Test
    fun dueAndMoveBothFail_showsBothAndMergesSame() = runTest {
        val viewModel = viewModel()
        val failure = Result.failure<Task>(AppException(AppError.Network))
        viewModel.onOperationWatched(milk.id, WatchedOperation.DUE, CompletableDeferred(failure))
        viewModel.onOperationWatched(milk.id, WatchedOperation.MOVE_LIST, CompletableDeferred(failure))
        viewModel.onOperationWatched(milk.id, WatchedOperation.MOVE_LIST, CompletableDeferred(failure))

        assertEquals(TasksMessage.OperationFailed(TaskAction.CHANGE_DUE, AppError.Network), content(viewModel).message)
        viewModel.onMessageShown()
        assertEquals(TasksMessage.OperationFailed(TaskAction.MOVE_LIST, AppError.Network), content(viewModel).message)
        viewModel.onMessageShown()
        assertNull(content(viewModel).message)
    }

    /** 3: 順番は、削除の「元に戻す」、操作の失敗、ほかの通知、入力に戻る（2027-01-02 に入れ替え） */
    @Test
    fun noticeOrder_undoThenFailureThenOtherThenEdit() = runTest {
        val viewModel = viewModel()
        viewModel.onCompletedChanged(seeds.id, completed = true)
        viewModel.onOperationWatched(
            seeds.id,
            WatchedOperation.DUE,
            CompletableDeferred(Result.failure(AppException(AppError.Network))),
        )
        viewModel.onEditWatched(
            library.id,
            TaskEdit.Notes("本"),
            CompletableDeferred(Result.failure(AppException(AppError.Network))),
        )
        viewModel.onDeleteRequested(milk.id, "milk", subtaskCount = 0)

        assertInstanceOf(TasksMessage.Deleted::class.java, content(viewModel).message)
        viewModel.onMessageShown()
        assertInstanceOf(TasksMessage.OperationFailed::class.java, content(viewModel).message)
        viewModel.onMessageShown()
        assertInstanceOf(TasksMessage.Completed::class.java, content(viewModel).message)
        viewModel.onMessageShown()
        assertInstanceOf(TasksMessage.EditFailed::class.java, content(viewModel).message)
    }

    /** 4: 期限を送っている途中で削除し、「元に戻す」で戻した後に失敗したら、一覧で伝える */
    @Test
    fun dueFailsWhileDeleted_thenUndo_tellsFailure() = runTest {
        val viewModel = viewModel()
        val due = CompletableDeferred<Result<Task>>()
        viewModel.onDeleteRequested(milk.id, "milk", subtaskCount = 0)
        viewModel.onOperationWatched(milk.id, WatchedOperation.DUE, due)
        due.complete(Result.failure(AppException(AppError.Network)))
        // 削除している間は伝えない
        assertInstanceOf(TasksMessage.Deleted::class.java, content(viewModel).message)

        viewModel.onDeleteUndone(milk.id)

        assertEquals(TasksMessage.OperationFailed(TaskAction.CHANGE_DUE, AppError.Network), content(viewModel).message)
    }

    /** 4: 戻した後に失敗が届いたときも伝える。削除が終わったら、失敗は伝えない */
    @Test
    fun dueFailsAfterUndo_tellsFailure_butNotAfterDeleteFinished() = runTest {
        val viewModel = viewModel()
        val due = CompletableDeferred<Result<Task>>()
        viewModel.onDeleteRequested(milk.id, "milk", subtaskCount = 0)
        viewModel.onDeleteUndone(milk.id)
        viewModel.onOperationWatched(milk.id, WatchedOperation.DUE, due)
        due.complete(Result.failure(AppException(AppError.Network)))
        assertEquals(TasksMessage.OperationFailed(TaskAction.CHANGE_DUE, AppError.Network), content(viewModel).message)
        viewModel.onMessageShown()

        val late = CompletableDeferred<Result<Task>>()
        viewModel.onDeleteRequested(seeds.id, "seeds", subtaskCount = 0)
        viewModel.onOperationWatched(seeds.id, WatchedOperation.DUE, late)
        tasks.sendPendingDeletes()
        late.complete(Result.failure(AppException(AppError.Network)))

        assertNull(content(viewModel).message)
    }

    /** 5: 削除が undoableDeletes に一度も入らずに終わっても、「元に戻す」は消える */
    @Test
    fun deleteFinishedWithoutUndoable_clearsUndoMessage() = runTest {
        val viewModel = viewModel()
        tasks.listDeletesAsUndoable = false

        viewModel.onDeleteRequested(milk.id, "milk", subtaskCount = 0)
        assertInstanceOf(TasksMessage.Deleted::class.java, content(viewModel).message)
        tasks.sendPendingDeletes()

        assertNull(content(viewModel).message)
    }

    /** 同じタスクの削除が2回届いても、deleteTask は1回。「元に戻す」で戻る */
    @Test
    fun deleteRequestedTwice_deletesOnce_andUndoRestores() = runTest {
        val viewModel = viewModel()

        viewModel.onDeleteRequested(milk.id, "milk", subtaskCount = 0)
        viewModel.onDeleteRequested(milk.id, "milk", subtaskCount = 0)

        assertEquals(1, tasks.calls.count { it == TaskCall.Delete(milk.id) })
        viewModel.onDeleteUndone(milk.id)
        assertTrue(milk in tasks.snapshot.value!!.tasks)
        assertNull(content(viewModel).message)
    }

    /** 「元に戻す」が間に合わなかった（undoDelete が false）ら、取っておいた失敗は伝えない。通知だけ消す */
    @Test
    fun undoTooLate_doesNotTellHeldFailures() = runTest {
        val viewModel = viewModel()
        val due = CompletableDeferred<Result<Task>>()
        viewModel.onDeleteRequested(milk.id, "milk", subtaskCount = 0)
        viewModel.onOperationWatched(milk.id, WatchedOperation.DUE, due)
        due.complete(Result.failure(AppException(AppError.Network)))
        // 送り終わって、もう取り消せない
        tasks.sendPendingDeletes()

        viewModel.onDeleteUndone(milk.id)

        assertNull(content(viewModel).message)
    }

    /** 画面と同じように購読しておく */
    private fun TestScope.viewModel(): TasksViewModel = TasksViewModel(tasks, settings) { deviceDate }
        .also { viewModel -> backgroundScope.launch(mainDispatcher.dispatcher) { viewModel.uiState.collect {} } }

    private fun content(viewModel: TasksViewModel): TasksUiState.Content =
        assertInstanceOf(TasksUiState.Content::class.java, viewModel.uiState.value)
}
