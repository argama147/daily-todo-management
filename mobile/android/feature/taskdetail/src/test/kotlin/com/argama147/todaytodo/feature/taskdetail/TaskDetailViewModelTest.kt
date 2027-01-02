package com.argama147.todaytodo.feature.taskdetail

import com.argama147.todaytodo.core.testing.FakeTaskRepository
import com.argama147.todaytodo.core.testing.MainDispatcherExtension
import com.argama147.todaytodo.core.testing.TEST_LIST
import com.argama147.todaytodo.core.testing.TaskCall
import com.argama147.todaytodo.core.testing.testSnapshot
import com.argama147.todaytodo.core.testing.testTask
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.TaskStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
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

    private val garden = TaskList(TaskListId("garden"), "庭")

    private fun useTwoLists() {
        repository.snapshot.value = testSnapshot(cleaning, fan, lists = listOf(TEST_LIST, garden))
    }

    /** 移す先は、すべてのリスト */
    @Test
    fun content_offersAllLists() = runTest {
        useTwoLists()

        assertEquals(listOf(TEST_LIST, garden), viewModel().content().lists)
    }

    /** 選ぶとすぐ移し、詳細のまま。サブタスクも一緒に動く */
    @Test
    fun moveToList_movesAndStaysOpen() = runTest {
        useTwoLists()
        val viewModel = viewModel()

        viewModel.onMoveToList(garden.id)

        assertEquals(TaskCall.Move(cleaning.id, null, garden.id), repository.calls.last())
        assertEquals("庭", viewModel.content().listTitle)
        assertEquals(garden.id, repository.snapshot.value!!.tasks.first { it.id == fan.id }.listId)
        assertEquals(FieldStatus.Idle, viewModel.content().listMove)
    }

    /** 今のリストを選んだら、何も送らない */
    @Test
    fun moveToCurrentList_sendsNothing() = runTest {
        useTwoLists()
        val viewModel = viewModel()

        viewModel.onMoveToList(TEST_LIST.id)

        assertEquals(emptyList<TaskCall>(), repository.calls.filterIsInstance<TaskCall.Move>())
    }

    /** 移している間は、二重に移せず、削除もできない */
    @Test
    fun whileMoving_cannotMoveOrDeleteAgain() = runTest {
        useTwoLists()
        val viewModel = viewModel()
        val gate = CompletableDeferred<AppError?>()
        repository.moveGate = gate

        viewModel.onMoveToList(garden.id)
        viewModel.onMoveToList(TEST_LIST.id)
        viewModel.onDelete()

        assertEquals(FieldStatus.Saving, viewModel.content().listMove)
        assertEquals(1, repository.calls.count { it is TaskCall.Move })
        gate.complete(null)
        assertEquals(FieldStatus.Idle, viewModel.content().listMove)
    }

    /** 移せなかったら、元のリストに戻り、欄の下に理由を出す */
    @Test
    fun moveFailure_revertsAndShowsReason() = runTest {
        useTwoLists()
        val viewModel = viewModel()
        repository.failure = AppError.Network

        viewModel.onMoveToList(garden.id)

        assertEquals(FieldStatus.Failed(AppError.Network), viewModel.content().listMove)
        assertEquals("マイタスク", viewModel.content().listTitle)
    }

    /** リストを選ぶ前に、入力中の文字を先に保存する */
    @Test
    fun moveToList_savesTypedTextFirst() = runTest {
        useTwoLists()
        val viewModel = viewModel()
        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("年末の大掃除")

        viewModel.onMoveToList(garden.id)

        val calls = repository.calls.filter { it is TaskCall.Edit || it is TaskCall.Move }
        assertEquals(TaskCall.Edit(cleaning.id, TaskEdit.Title("年末の大掃除")), calls.first())
        assertEquals(TaskCall.Move(cleaning.id, null, garden.id), calls.last())
    }

    /** 移す途中で「戻る」を押したら、送り直さず、送っている最中の移動を一覧へ渡す。失敗は一覧が伝える */
    @Test
    fun backWhileMoving_handsOverOperation() = runTest {
        useTwoLists()
        val viewModel = viewModel()
        val gate = CompletableDeferred<AppError?>()
        repository.moveGate = gate
        viewModel.onMoveToList(garden.id)

        viewModel.onBack()
        val operation = viewModel.closes.first().operations.single()

        assertEquals(DetailOperation.MOVE_LIST, operation.operation)
        assertEquals(false, operation.outcome.isCompleted)
        gate.complete(AppError.Network)
        assertTrue(operation.outcome.await().isFailure)
        assertEquals(1, repository.calls.count { it is TaskCall.Move })
    }

    /** 期限も、送っている途中で閉じたら一覧が結果を見る。終わった後は何も渡さない */
    @Test
    fun backWhileSavingDue_handsOverOperation() = runTest {
        val viewModel = viewModel()
        val gate = CompletableDeferred<AppError?>()
        repository.editGate = gate
        viewModel.onDueSelected(today.plus(DatePeriod(days = 1)))

        viewModel.onBack()

        assertEquals(DetailOperation.DUE, viewModel.closes.first().operations.single().operation)
    }

    @Test
    fun backAfterDueSaved_handsOverNoOperation() = runTest {
        val viewModel = viewModel()
        viewModel.onDueSelected(today.plus(DatePeriod(days = 1)))

        viewModel.onBack()

        assertEquals(emptyList<SavingOperation>(), viewModel.closes.first().operations)
    }

    /** 「未完了に戻す」を送っている途中で閉じたときも、一覧が結果を見る */
    @Test
    fun backWhileReopening_handsOverOperation() = runTest {
        val completed = cleaning.copy(status = TaskStatus.COMPLETED)
        repository.snapshot.value = testSnapshot(completed, fan)
        val viewModel = viewModel()
        repository.editGate = CompletableDeferred()
        viewModel.onToggleCompletion()

        viewModel.onBack()

        assertEquals(DetailOperation.REOPEN, viewModel.closes.first().operations.single().operation)
    }

    /** 背面で保存した後の「やめる」で、元の文字に戻す保存が失敗したら、閉じるときに一覧へ渡す */
    @Test
    fun revertFailureAfterBackground_isHandedOverOnClose() = runTest {
        val viewModel = viewModel()
        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("年末の大掃除")
        viewModel.onBackground()
        repository.failure = AppError.Network

        viewModel.onCancel()
        viewModel.onBack()

        val operation = viewModel.closes.first().operations.single()
        assertEquals(DetailOperation.REVERT, operation.operation)
        assertTrue(operation.outcome.await().isFailure)
    }

    /** ごみ箱。確認なしで閉じ、タイトルと、削除する前に数えたサブタスクの数を渡す。書きかけは渡さない */
    @Test
    fun delete_closesWithTitleAndSubtaskCount() = runTest {
        val viewModel = viewModel()
        viewModel.onStartEdit(TextField.NOTES)
        viewModel.onTextChange("書きかけ")

        viewModel.onDelete()

        assertEquals(DetailResult(delete = DeletedTask("大掃除", 1)), viewModel.closes.first())
        assertEquals(emptyList<TaskCall>(), repository.calls)
    }

    /** 閉じ始めた後の操作は受け付けない。閉じる結果は1回だけで、未完了に戻す操作も送らない */
    @Test
    fun delete_twice_closesOnce() = runTest {
        val viewModel = viewModel()
        val closes = collectCloses(viewModel)

        viewModel.onDelete()
        viewModel.onDelete()

        assertEquals(listOf(DetailResult(delete = DeletedTask("大掃除", 1))), closes)
        assertEquals(emptyList<TaskCall>(), repository.calls)
    }

    @Test
    fun toggleCompletion_twice_closesOnce() = runTest {
        val viewModel = viewModel()
        val closes = collectCloses(viewModel)

        viewModel.onToggleCompletion()
        viewModel.onToggleCompletion()

        assertEquals(listOf(DetailResult(completed = true)), closes)
        assertEquals(emptyList<TaskCall>(), repository.calls)
    }

    @Test
    fun back_twice_closesOnce() = runTest {
        val viewModel = viewModel()
        val closes = collectCloses(viewModel)

        viewModel.onBack()
        viewModel.onBack()

        assertEquals(listOf(DetailResult()), closes)
        assertEquals(emptyList<TaskCall>(), repository.calls)
    }

    @Test
    fun toggleCompletion_afterDelete_closesOnceAndSendsNothing() = runTest {
        val viewModel = viewModel()
        val closes = collectCloses(viewModel)

        viewModel.onDelete()
        viewModel.onToggleCompletion()

        assertEquals(listOf(DetailResult(delete = DeletedTask("大掃除", 1))), closes)
        assertEquals(emptyList<TaskCall>(), repository.calls)
    }

    /** 閉じ始めた後は、期限、リストの移動、入力も受け付けない（前の画面が残っている間に押されても送らない） */
    @Test
    fun afterClosing_dueMoveAndInputSendNothing() = runTest {
        useTwoLists()
        val viewModel = viewModel()
        val closes = collectCloses(viewModel)

        viewModel.onBack()
        viewModel.onDueSelected(today.plus(DatePeriod(days = 1)))
        viewModel.onMoveToList(TaskListId("other"))
        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("変えた")
        viewModel.onCommit()

        assertEquals(1, closes.size)
        assertEquals(emptyList<TaskCall>(), repository.calls)
        assertNull(viewModel.content().editing)
    }

    /** 未完了に戻している間は、丸ボタンをもう一度押しても受け付けない（一覧に未完了に見えても「完了」にしない） */
    @Test
    fun toggleCompletion_whileReopening_ignoresSecondPress() = runTest {
        repository.snapshot.value = testSnapshot(cleaning.copy(status = TaskStatus.COMPLETED))
        repository.editGate = CompletableDeferred()
        val viewModel = viewModel()
        val closes = collectCloses(viewModel)

        viewModel.onToggleCompletion()
        viewModel.onToggleCompletion()

        assertEquals(listOf(TaskCall.Edit(TaskId("cleaning"), TaskEdit.Completion(false))), repository.calls)
        assertEquals(emptyList<DetailResult>(), closes)
    }

    /** 閉じる結果を、出た順にすべて集める */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.collectCloses(viewModel: TaskDetailViewModel): List<DetailResult> {
        val results = mutableListOf<DetailResult>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.closes.toList(results) }
        return results
    }

    /** サブタスクの数は、詳細の「サブタスク（N件）」と同じ数え方。孫は数えない */
    @Test
    fun delete_countsSubtasksLikeTheDetail() = runTest {
        val grandchild = testTask("grand", title = "網戸").copy(parentId = fan.id)
        repository.snapshot.value = testSnapshot(cleaning, fan, grandchild)
        val viewModel = viewModel()

        assertEquals(1, viewModel.content().subtasks.size)
        viewModel.onDelete()

        assertEquals(1, viewModel.closes.first().delete?.subtaskCount)
    }

    /** タスクが見つからないときは、削除もリストの移動もできない */
    @Test
    fun notFound_cannotDeleteOrMove() = runTest {
        useTwoLists()
        val viewModel = viewModel()
        repository.snapshot.value = testSnapshot(fan, lists = listOf(TEST_LIST, garden))

        viewModel.onDelete()
        viewModel.onMoveToList(garden.id)

        assertEquals(emptyList<TaskCall>(), repository.calls)
        assertEquals(TaskDetailUiState.NotFound, viewModel.uiState.value)
    }

    /**
     * タイトルの保存が終わる前にメモへ移り、またタイトルをタップした後で、最初の保存が失敗した。
     * 何も変えずに離れても、入力した文字は消えず、その欄に理由を出す
     */
    @Test
    fun firstSaveFailsAfterReopeningField_keepsTextAndShowsReason() = runTest {
        val viewModel = viewModel()
        val gate = CompletableDeferred<AppError?>()
        repository.editGate = gate
        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("年末の大掃除")
        viewModel.onStartEdit(TextField.NOTES)
        viewModel.onStartEdit(TextField.TITLE)

        gate.complete(AppError.Network)

        val editing = viewModel.content().editing
        assertEquals(TextField.TITLE, editing?.field)
        assertEquals("年末の大掃除", editing?.text)
        assertEquals(FieldStatus.Failed(AppError.Network), editing?.status)
        // 何も変えずに離れると、入力した文字は消えず、もう一度保存する
        repository.editGate = null
        viewModel.onCommit()
        assertEquals(TaskCall.Edit(cleaning.id, TaskEdit.Title("年末の大掃除")), repository.calls.last())
    }

    /** 失敗の後に同じ欄を保存できたら、閉じるときに「保存できた文字」として渡し、古い通知を出させない */
    @Test
    fun saveAfterFailure_isHandedOverAsSaved() = runTest {
        val viewModel = viewModel()
        repository.failure = AppError.Network
        viewModel.onStartEdit(TextField.TITLE)
        viewModel.onTextChange("年末の大掃除")
        viewModel.onCommit()
        repository.failure = null
        viewModel.onCommit()

        viewModel.onBack()

        val result = viewModel.closes.first()
        assertEquals(listOf(TaskEdit.Title("年末の大掃除")), result.savedEdits)
        assertEquals(emptyList<TaskEdit>(), result.pendingEdits)
    }
}
