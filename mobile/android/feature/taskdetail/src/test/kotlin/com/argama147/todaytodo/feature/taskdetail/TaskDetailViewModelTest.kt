package com.argama147.todaytodo.feature.taskdetail

import com.argama147.todaytodo.core.testing.FakeTaskRepository
import com.argama147.todaytodo.core.testing.MainDispatcherExtension
import com.argama147.todaytodo.core.testing.TaskCall
import com.argama147.todaytodo.core.testing.testSnapshot
import com.argama147.todaytodo.core.testing.testTask
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

class TaskDetailViewModelTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val today = LocalDate(2026, 12, 29)
    private val cleaning = testTask("cleaning", title = "大掃除", due = today).copy(notes = "窓と換気扇")
    private val fan = testTask("fan", title = "換気扇を洗う").copy(parentId = TaskId("cleaning"), position = "b")
    private val repository = FakeTaskRepository(testSnapshot(cleaning, fan))

    /** 入力中の文字と保存の様子は、タスクを開いた画面が持つ */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.viewModel(
        drafts: List<DetailDraft> = emptyList(),
        id: String = "cleaning",
    ): TaskDetailViewModel {
        val viewModel = TaskDetailViewModel(
            taskId = id,
            initialDrafts = drafts,
            repository = repository,
            dateSource = { DetailDate(today, TimeZone.UTC) },
        )
        viewModel.uiState.launchIn(backgroundScope + UnconfinedTestDispatcher(testScheduler))
        return viewModel
    }

    private fun TaskDetailViewModel.content() = uiState.value as TaskDetailUiState.Content

    /** タイトル、期限、リスト、メモ、サブタスクが出る。「来週へ」は次の月曜 */
    @Test
    fun content_showsTaskAndRelatedTasks() = runTest {
        val content = viewModel().content()

        assertEquals("大掃除", content.task.title)
        assertEquals("マイタスク", content.listTitle)
        assertEquals(listOf(RelatedTask("換気扇を洗う", null, completed = false)), content.subtasks)
        assertNull(content.parent)
        assertEquals(LocalDate(2027, 1, 4), content.nextWeek)
    }

    /** サブタスクの詳細には親が出る */
    @Test
    fun content_ofSubtask_showsParent() = runTest {
        val content = viewModel(id = "fan").content()

        assertEquals(RelatedTask("大掃除", today, completed = false), content.parent)
    }

    /** 一覧にないタスクは、別の端末で消えたものとして伝える */
    @Test
    fun content_whenTaskIsGone_isNotFound() = runTest {
        val viewModel = viewModel()
        repository.snapshot.value = testSnapshot(fan)

        assertEquals(TaskDetailUiState.NotFound, viewModel.uiState.value)
    }

    /** 欄を離れると保存し、成功したら表示に戻る */
    @Test
    fun commit_savesChangedTitle() = runTest {
        val viewModel = viewModel()

        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("  年末の大掃除 ")
        viewModel.onCommit()

        assertEquals(listOf(TaskCall.Edit(TaskId("cleaning"), TaskEdit.Title("年末の大掃除"))), repository.calls)
        assertNull(viewModel.content().editing)
        assertEquals("年末の大掃除", viewModel.content().task.title)
    }

    /** 値を変えずに離れたときは、何も送らない */
    @Test
    fun commit_withoutChange_sendsNothing() = runTest {
        val viewModel = viewModel()

        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onCommit()
        viewModel.onStartEdit(TextField.NOTES)
        viewModel.onTextChange("窓と換気扇  \n")
        viewModel.onCommit()

        assertEquals(emptyList<TaskCall>(), repository.calls)
        assertNull(viewModel.content().editing)
    }

    /** 空のタイトルは保存せず、元のタイトルに戻す */
    @Test
    fun commit_withEmptyTitle_revertsWithoutSaving() = runTest {
        val viewModel = viewModel()

        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("   ")
        viewModel.onCommit()

        assertEquals(emptyList<TaskCall>(), repository.calls)
        assertNull(viewModel.content().editing)
        assertEquals("大掃除", viewModel.content().task.title)
    }

    /** 空にしたメモは、メモなしとして保存する */
    @Test
    fun commit_withEmptyNotes_savesNull() = runTest {
        val viewModel = viewModel()

        viewModel.onStartEdit(TextField.NOTES)
        viewModel.onTextChange("")
        viewModel.onCommit()

        assertEquals(listOf(TaskCall.Edit(TaskId("cleaning"), TaskEdit.Notes(null))), repository.calls)
    }

    /** 保存に失敗しても入力した文字は消さず、もう一度保存できる */
    @Test
    fun commit_whenFailed_keepsTextAndCanRetry() = runTest {
        val viewModel = viewModel()
        repository.failure = AppError.Network

        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("年末の大掃除")
        viewModel.onCommit()

        val failed = viewModel.content().editing
        assertEquals("年末の大掃除", failed?.text)
        assertEquals(FieldStatus.Failed(AppError.Network), failed?.status)

        repository.failure = null
        viewModel.onCommit()

        assertNull(viewModel.content().editing)
        assertEquals("年末の大掃除", viewModel.content().task.title)
    }

    /** 「やめる」で、元の文字に戻る */
    @Test
    fun cancel_dropsEdit() = runTest {
        val viewModel = viewModel()

        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("書きかけ")
        viewModel.onCancel()

        assertNull(viewModel.content().editing)
        assertEquals("大掃除", viewModel.content().task.title)
        assertEquals(emptyList<TaskCall>(), repository.calls)
    }

    /** 背面に回ると保存し、入力欄は開いたまま。「やめる」で、直し始める前の文字に戻す */
    @Test
    fun background_savesAndKeepsOpen_thenCancelRestores() = runTest {
        val viewModel = viewModel()

        viewModel.onStartEdit(TextField.NOTES)
        viewModel.onTextChange("窓だけ")
        viewModel.onBackground()

        assertEquals("窓だけ", viewModel.content().editing?.text)
        assertEquals("窓だけ", viewModel.content().task.notes)

        viewModel.onCancel()

        assertNull(viewModel.content().editing)
        assertEquals("窓と換気扇", viewModel.content().task.notes)
    }

    /** 別の欄を押すと、直していた欄を先に保存する */
    @Test
    fun startEdit_onOtherField_savesPrevious() = runTest {
        val viewModel = viewModel()

        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("年末の大掃除")
        viewModel.onStartEdit(TextField.NOTES)

        assertEquals(listOf(TaskCall.Edit(TaskId("cleaning"), TaskEdit.Title("年末の大掃除"))), repository.calls)
        assertEquals(TextField.NOTES, viewModel.content().editing?.field)
    }

    /** 期限のボタンは、押すとすぐ保存する。同じ期限なら送らない */
    @Test
    fun selectDue_savesImmediately() = runTest {
        val viewModel = viewModel()

        viewModel.onDueSelected(today)
        viewModel.onDueSelected(null)

        assertEquals(listOf(TaskCall.Edit(TaskId("cleaning"), TaskEdit.Due(null))), repository.calls)
        assertNull(viewModel.content().task.due)
    }

    /** 期限の保存に失敗したら、その項目のところに理由を出す */
    @Test
    fun selectDue_whenFailed_showsReasonAtField() = runTest {
        val viewModel = viewModel()
        repository.failure = AppError.Network

        viewModel.onDueSelected(null)

        assertEquals(FieldStatus.Failed(AppError.Network), viewModel.content().due)
        assertEquals(today, viewModel.content().task.due)
    }

    /** 「戻る」では、書きかけの文字を持ち帰る。詳細は保存を待たない */
    @Test
    fun back_returnsPendingEdit() = runTest {
        val viewModel = viewModel()

        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("年末の大掃除")
        viewModel.onBack()

        assertEquals(DetailResult(pendingEdits = listOf(TaskEdit.Title("年末の大掃除"))), viewModel.closes.first())
        assertEquals(emptyList<TaskCall>(), repository.calls)
    }

    /** 別の欄へ移った後に前の欄の保存が失敗しても、入力した文字と理由をその欄に残す（S1） */
    @Test
    fun saveFailureAfterMovingOn_retainsTextAndReason() = runTest {
        val viewModel = viewModel()
        val gate = CompletableDeferred<AppError?>()
        repository.editGate = gate

        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("年末の大掃除")
        viewModel.onStartEdit(TextField.NOTES)
        viewModel.onTextChange("窓だけ")
        gate.complete(AppError.Network)

        val content = viewModel.content()
        assertEquals(TextField.NOTES, content.editing?.field)
        assertEquals("窓だけ", content.editing?.text)
        val retained = content.retained.single()
        assertEquals(TextField.TITLE, retained.field)
        assertEquals("年末の大掃除", retained.text)
        assertEquals(FieldStatus.Failed(AppError.Network), retained.status)
    }

    /** 残した欄をタップすると、残した文字から直せる。いま直していた欄は先に保存する */
    @Test
    fun startEdit_onRetainedField_resumesFromRetainedText() = runTest {
        val viewModel = viewModel()
        repository.failure = AppError.Network
        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("年末の大掃除")
        viewModel.onStartEdit(TextField.NOTES)
        repository.failure = null

        viewModel.onStartEdit(TextField.TITLE)

        val content = viewModel.content()
        assertEquals(emptyList<TextEdit>(), content.retained)
        assertEquals("年末の大掃除", content.editing?.text)
        assertEquals("大掃除", content.editing?.original)
        viewModel.onCommit()
        assertEquals("年末の大掃除", viewModel.content().task.title)
    }

    /** 残した欄の「やめる」で、残した文字を捨てて元の文字に戻す。何も送らない */
    @Test
    fun cancelRetained_dropsRetainedText() = runTest {
        val viewModel = viewModel()
        repository.failure = AppError.Network
        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("年末の大掃除")
        viewModel.onStartEdit(TextField.NOTES)
        repository.calls.clear()

        viewModel.onCancelRetained(TextField.TITLE)

        assertEquals(emptyList<TextEdit>(), viewModel.content().retained)
        assertEquals("大掃除", viewModel.content().task.title)
        assertEquals(emptyList<TaskCall>(), repository.calls)
    }

    /** 残した欄と入力中の欄は、「戻る」で2つとも一覧へ渡す */
    @Test
    fun back_returnsRetainedAndActiveEdits() = runTest {
        val viewModel = viewModel()
        repository.failure = AppError.Network
        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("年末の大掃除")
        viewModel.onStartEdit(TextField.NOTES)
        viewModel.onTextChange("窓だけ")

        viewModel.onBack()

        assertEquals(
            DetailResult(pendingEdits = listOf(TaskEdit.Notes("窓だけ"), TaskEdit.Title("年末の大掃除"))),
            viewModel.closes.first(),
        )
    }

    /** 丸ボタンも、残した欄と入力中の欄の文字を持って一覧に戻る */
    @Test
    fun toggleCompletion_returnsRetainedAndActiveEdits() = runTest {
        val viewModel = viewModel()
        repository.failure = AppError.Network
        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("年末の大掃除")
        viewModel.onStartEdit(TextField.NOTES)
        viewModel.onTextChange("窓だけ")

        viewModel.onToggleCompletion()

        val result = viewModel.closes.first()
        assertEquals(listOf(TaskEdit.Notes("窓だけ"), TaskEdit.Title("年末の大掃除")), result.pendingEdits)
        assertEquals(true, result.completed)
    }

    /** 保存の途中で「戻る」を押したら、送り直さず、送っている最中の保存を一覧へ渡す。失敗は一覧が伝える */
    @Test
    fun backWhileSaving_handsOverSavingEditWithoutResending() = runTest {
        val viewModel = viewModel()
        val gate = CompletableDeferred<AppError?>()
        repository.editGate = gate
        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("年末の大掃除")
        viewModel.onCommit()

        viewModel.onBack()
        val result = viewModel.closes.first()

        assertEquals(emptyList<TaskEdit>(), result.pendingEdits)
        val saving = result.savingEdits.single()
        assertEquals(TaskEdit.Title("年末の大掃除"), saving.edit)
        // まだ終わっていない。終わると、失敗した結果が出る
        assertEquals(false, saving.outcome.isCompleted)
        gate.complete(AppError.Network)
        assertEquals(true, saving.outcome.await().isFailure)
        assertEquals(1, repository.calls.count { it is TaskCall.Edit })
    }

    /** 保存が終わってから「戻る」を押したら、渡すものはない。同じ変更を二重に送らない */
    @Test
    fun backAfterSaved_handsOverNothing() = runTest {
        val viewModel = viewModel()
        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("年末の大掃除")
        viewModel.onCommit()

        viewModel.onBack()

        // 保存できた文字は、一覧が古い失敗の通知を出さないために渡す。もう一度は送らない
        assertEquals(DetailResult(savedEdits = listOf(TaskEdit.Title("年末の大掃除"))), viewModel.closes.first())
        assertEquals(1, repository.calls.count { it is TaskCall.Edit })
    }

    /** 書きかけがなければ、何も持ち帰らない */
    @Test
    fun back_withoutEdit_returnsNothing() = runTest {
        val viewModel = viewModel()

        viewModel.onBack()

        assertEquals(DetailResult(), viewModel.closes.first())
    }

    /** 未完了の丸ボタンは、書きかけの文字を持って一覧に戻り、完了は一覧がする */
    @Test
    fun toggleCompletion_onActiveTask_closesWithCompletion() = runTest {
        val viewModel = viewModel()

        viewModel.onStartEdit(TextField.NOTES)
        viewModel.onTextChange("窓だけ")
        viewModel.onToggleCompletion()

        assertEquals(
            DetailResult(pendingEdits = listOf(TaskEdit.Notes("窓だけ")), completed = true),
            viewModel.closes.first(),
        )
        assertEquals(emptyList<TaskCall>(), repository.calls)
    }

    /** 完了したタスクの丸ボタンは、未完了に戻して詳細のまま */
    @Test
    fun toggleCompletion_onCompletedTask_reopensAndStays() = runTest {
        val done = cleaning.copy(status = TaskStatus.COMPLETED)
        repository.snapshot.value = testSnapshot(done)
        val viewModel = viewModel()

        viewModel.onToggleCompletion()

        assertEquals(listOf(TaskCall.Edit(TaskId("cleaning"), TaskEdit.Completion(false))), repository.calls)
        assertEquals(TaskStatus.NEEDS_ACTION, viewModel.content().task.status)
    }

    /** 「入力に戻る」で開き直すと、入力した文字がそのまま入っている */
    @Test
    fun draft_restoresEditedText() = runTest {
        val viewModel = viewModel(drafts = listOf(DetailDraft(TextField.TITLE, "年末の大掃除")))

        val edit = viewModel.content().editing
        assertEquals("年末の大掃除", edit?.text)
        assertEquals("大掃除", edit?.original)
        assertInstanceOf(FieldStatus.Idle::class.java, edit?.status)
    }

    /** 2つの欄の文字を渡して開き直すと、1つ目は入力中、もう1つは残した欄になる。戻るとどちらも持ち帰る */
    @Test
    fun drafts_restoreEditingAndRetained() = runTest {
        val viewModel = viewModel(
            drafts = listOf(DetailDraft(TextField.TITLE, "年末の大掃除"), DetailDraft(TextField.NOTES, "窓と床")),
        )

        val content = viewModel.content()
        assertEquals("年末の大掃除", content.editing?.text)
        assertEquals(listOf("窓と床"), content.retained.map { it.text })
        assertEquals(TextField.NOTES, content.retained.single().field)
        assertEquals("窓と換気扇", content.retained.single().original)

        viewModel.onBack()

        assertEquals(
            listOf(TaskEdit.Title("年末の大掃除"), TaskEdit.Notes("窓と床")),
            viewModel.closes.first().pendingEdits,
        )
    }
}
