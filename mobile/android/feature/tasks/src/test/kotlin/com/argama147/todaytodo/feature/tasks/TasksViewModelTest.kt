package com.argama147.todaytodo.feature.tasks

import com.argama147.todaytodo.core.testing.FakeSettingsRepository
import com.argama147.todaytodo.core.testing.FakeTaskRepository
import com.argama147.todaytodo.core.testing.MainDispatcherExtension
import com.argama147.todaytodo.core.testing.TEST_LIST
import com.argama147.todaytodo.core.testing.TEST_NOW
import com.argama147.todaytodo.core.testing.TaskCall
import com.argama147.todaytodo.core.testing.testSnapshot
import com.argama147.todaytodo.core.testing.testTask
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.AppSettings
import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.ListSortOrder
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskFilterSet
import com.argama147.todo.shared.model.TaskFilterSets
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.TaskStatus
import com.argama147.todo.shared.model.ViewMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.plus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import kotlin.time.Duration.Companion.minutes

class TasksViewModelTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val today = LocalDate(2026, 12, 24)
    private var deviceDate = DeviceDate(today, TimeZoneContext.System.get("Asia/Tokyo"))

    private val expired = testTask("expired", due = LocalDate(2026, 12, 20))
    private val milk = testTask("milk", due = today)
    private val seeds = testTask("seeds", due = today)
    private val library = testTask("library", due = LocalDate(2026, 12, 25))

    private val garden = TaskList(TaskListId("garden"), "庭")

    private val tasks = FakeTaskRepository(testSnapshot(expired, milk, seeds, library))
    private val settings = FakeSettingsRepository()

    /** 区分ごとの件数とカードが、タブの順に出る */
    @Test
    fun content_groupsTasksByDue() = runTest {
        val tabs = byDue(viewModel())

        assertEquals(DueCategory.entries, tabs.tabs.map { it.category })
        assertEquals(listOf(1, 2, 0, 1), tabs.tabs.take(4).map { it.count })
        assertEquals(listOf(milk, seeds), tabs.tasksIn(DueCategory.TODAY))
        assertEquals("マイタスク", tabs.cardsIn(DueCategory.TODAY).first().listTitle)
        // 本日の期限はタブで分かるので、札は出さない
        assertNull(tabs.cardsIn(DueCategory.TODAY).first().dueLabel)
        assertEquals(DueCategory.EXPIRED, tabs.cardsIn(DueCategory.EXPIRED).single().dueLabel)
        assertEquals(DueCategory.TODAY, tabs.initialTab)
        assertFalse(tabs.nothingForToday)
    }

    /** 出さない区分はタブに出ず、前回のタブが出ていなければ先頭を開く */
    @Test
    fun hiddenCategories_areNotShown() = runTest {
        settings.settings.value = AppSettings(
            hiddenCategories = setOf(DueCategory.EXPIRED, DueCategory.TODAY),
            lastDueTab = DueCategory.TODAY,
        )

        val tabs = byDue(viewModel())

        assertEquals(DueCategory.COMPLETED_TODAY, tabs.tabs.first().category)
        assertEquals(DueCategory.COMPLETED_TODAY, tabs.initialTab)
        // 出していなくても、期限切れと本日にタスクはある
        assertFalse(tabs.nothingForToday)
    }

    /** 選択中のフィルターセットにないリストのタスクは、数にも入らない */
    @Test
    fun filterSet_limitsLists() = runTest {
        val water = testTask("water", listId = garden.id, due = today)
        tasks.snapshot.value = testSnapshot(milk, water, lists = listOf(TEST_LIST, garden))
        val gardenOnly = TaskFilterSet.create("庭だけ", listOf(garden))
        settings.settings.value = AppSettings(filterSets = TaskFilterSets().add(gardenOnly).select(gardenOnly.id))

        val viewModel = viewModel()

        assertEquals(listOf(water), byDue(viewModel).tasksIn(DueCategory.TODAY))
        viewModel.onViewModeSelected(ViewMode.BY_LIST)
        assertEquals(listOf(garden), byList(viewModel).tabs.map { it.list })
    }

    /** 本日・期限切れ・完了のどれも空なら、本日の言葉が変わる（W10） */
    @Test
    fun nothingForToday_whenAllThreeAreEmpty() = runTest {
        tasks.snapshot.value = testSnapshot(library)

        assertTrue(byDue(viewModel()).nothingForToday)
    }

    /** 前回の一覧がなければ、読み込み中 → 失敗 → やり直して一覧 */
    @Test
    fun withoutCache_loadsThenFailsThenRetries() = runTest {
        tasks.snapshot.value = null
        val gate = CompletableDeferred<Unit>()
        tasks.refreshGate = gate
        tasks.failure = AppError.Network
        val viewModel = viewModel()
        assertInstanceOf(TasksUiState.Loading::class.java, viewModel.uiState.value)
        assertEquals(DueCategory.entries, byDue(viewModel).tabs.map { it.category })

        gate.complete(Unit)
        assertInstanceOf(TasksUiState.Failed::class.java, viewModel.uiState.value)

        val retry = CompletableDeferred<Unit>()
        tasks.refreshGate = retry
        tasks.failure = null
        viewModel.refresh()
        assertInstanceOf(TasksUiState.Loading::class.java, viewModel.uiState.value)

        tasks.snapshot.value = testSnapshot(milk)
        retry.complete(Unit)
        assertNull(content(viewModel).staleSince)
    }

    /** 前回の一覧は、取得できるまで「前回の内容」として出す */
    @Test
    fun cachedContent_isStaleUntilRefreshed() = runTest {
        val gate = CompletableDeferred<Unit>()
        tasks.refreshGate = gate
        val viewModel = viewModel()

        val updating = content(viewModel)
        assertEquals(LocalDateTime(2026, 12, 24, 12, 0), updating.staleSince)
        assertEquals(RefreshTrigger.AUTO, updating.refreshing)

        gate.complete(Unit)
        val updated = content(viewModel)
        assertNull(updated.staleSince)
        assertNull(updated.refreshing)
        assertNull(updated.message)
    }

    /** 更新に失敗しても一覧は残り、一度だけ知らせる（D6） */
    @Test
    fun refreshFailure_keepsContentAndShowsMessageOnce() = runTest {
        val viewModel = viewModel()
        tasks.failure = AppError.Unavailable

        viewModel.refresh(RefreshTrigger.PULL)
        val failed = content(viewModel)
        assertEquals(TasksMessage.RefreshFailed, failed.message)
        assertEquals(2, byDue(viewModel).cardsIn(DueCategory.TODAY).size)
        assertEquals(LocalDateTime(2026, 12, 24, 12, 0), failed.staleSince)

        viewModel.onMessageShown()
        assertNull(content(viewModel).message)
    }

    /** 続けて頼んだときは、最後の1回の結果だけを見る */
    @Test
    fun refreshAgain_followsLatestRequest() = runTest {
        val first = CompletableDeferred<Unit>()
        tasks.refreshGate = first
        val viewModel = viewModel()
        val second = CompletableDeferred<Unit>()
        tasks.refreshGate = second
        viewModel.refresh(RefreshTrigger.PULL)

        first.complete(Unit)
        assertEquals(RefreshTrigger.PULL, content(viewModel).refreshing)

        second.complete(Unit)
        assertNull(content(viewModel).refreshing)
    }

    /** 日付が変わったら、並べ分け直して取り直す。変わっていなければ何もしない（W12） */
    @Test
    fun dateChange_regroupsAndRefreshes() = runTest {
        val viewModel = viewModel()
        viewModel.onDateMayHaveChanged()
        assertEquals(listOf(TaskCall.Refresh), tasks.calls)

        deviceDate = deviceDate.copy(today = LocalDate(2026, 12, 25))
        viewModel.onDateMayHaveChanged()

        assertEquals(listOf(TaskCall.Refresh, TaskCall.Refresh), tasks.calls)
        val tabs = byDue(viewModel)
        assertEquals(listOf(library), tabs.tasksIn(DueCategory.TODAY))
        assertEquals(3, tabs.cardsIn(DueCategory.EXPIRED).size)
    }

    /** 表示方式を切り替えても、方式ごとに前回のタブを覚えている（Q12） */
    @Test
    fun viewModeAndTabs_areRemembered() = runTest {
        tasks.snapshot.value = testSnapshot(milk, lists = listOf(TEST_LIST, garden))
        val viewModel = viewModel()

        viewModel.onDueTabShown(DueCategory.TOMORROW)
        viewModel.onViewModeSelected(ViewMode.BY_LIST)
        // はじめて開くときは先頭のリスト
        assertEquals(TEST_LIST.id, byList(viewModel).initialTab)

        viewModel.onListTabShown(garden.id)
        assertEquals(garden.id, byList(viewModel).initialTab)

        viewModel.onViewModeSelected(ViewMode.BY_DUE)
        assertEquals(DueCategory.TOMORROW, byDue(viewModel).initialTab)
        assertEquals(garden.id, settings.settings.value.lastListTab)
    }

    /** リスト別は、サブタスクを親の下に置き、完了したタスクを分ける */
    @Test
    fun byList_groupsSubtasksAndCompletedTasks() = runTest {
        val child = testTask("child", position = "0").copy(parentId = seeds.id)
        val done = testTask("done").copy(status = TaskStatus.COMPLETED, completedAt = TEST_NOW)
        tasks.snapshot.value = testSnapshot(milk, seeds, child, done, expired)
        settings.settings.value = AppSettings(viewMode = ViewMode.BY_LIST)

        val tab = byList(viewModel()).tabs.single()

        assertEquals(listOf(expired, milk, seeds, child), tab.active.map { it.task })
        assertEquals(listOf(0, 0, 0, 1), tab.active.map { it.depth })
        assertEquals(
            listOf(DueCategory.EXPIRED, DueCategory.TODAY, DueCategory.TODAY, null),
            tab.active.map { it.dueLabel },
        )
        assertEquals(4, tab.count)
        assertEquals(today, tab.completed.single().completedOn)
    }

    /** 並び順は、選んだリストだけが変わる（Q13） */
    @Test
    fun sortOrder_isRememberedPerList() = runTest {
        val water = testTask("water", listId = garden.id, due = LocalDate(2026, 12, 30), position = "0")
        val weed = testTask("weed", listId = garden.id, due = today, position = "1")
        tasks.snapshot.value = testSnapshot(library, milk, water, weed, lists = listOf(TEST_LIST, garden))
        settings.settings.value = AppSettings(viewMode = ViewMode.BY_LIST)
        val viewModel = viewModel()
        assertEquals(listOf(water, weed), byList(viewModel).tabs.last().active.map { it.task })

        viewModel.onSortOrderSelected(garden.id, ListSortOrder.DUE_DATE)

        val (first, second) = byList(viewModel).tabs
        assertEquals(ListSortOrder.MANUAL, first.sortOrder)
        assertEquals(ListSortOrder.DUE_DATE, second.sortOrder)
        assertEquals(listOf(weed, water), second.active.map { it.task })
    }

    /** リスト別で前回の一覧がなければ、タブなしで待つ */
    @Test
    fun byListWithoutCache_hasNoTabs() = runTest {
        tasks.snapshot.value = null
        tasks.refreshGate = CompletableDeferred()
        settings.settings.value = AppSettings(viewMode = ViewMode.BY_LIST)

        assertEquals(TasksUiState.Loading(TasksTabs.ByList()), viewModel().uiState.value)
    }

    /** 完了にすると「完了」へ移り、「元に戻す」が出る。取り消すと、どちらも元に戻る（W13・W14） */
    @Test
    fun complete_canBeUndone() = runTest {
        val viewModel = viewModel()

        viewModel.onCompletedChanged(milk.id, completed = true)
        assertEquals(listOf(milk.id), byDue(viewModel).tasksIn(DueCategory.COMPLETED_TODAY).map { it.id })
        assertEquals(TasksMessage.Completed(milk.id, "milk"), content(viewModel).message)

        // 丸ボタンで取り消すと、戻り先の区分を伝える（L7）
        viewModel.onCompletedChanged(milk.id, completed = false)
        assertEquals(listOf(milk, seeds), byDue(viewModel).tasksIn(DueCategory.TODAY))
        assertEquals(TasksMessage.Reopened(milk.id, "milk", DueCategory.TODAY), content(viewModel).message)
    }

    /** 戻り先は、期限と今日の日付で決まる（期限切れ、期限なし、区分の境目の日） */
    @Test
    fun reopen_tellsDestinationCategory() = runTest {
        val noDue = testTask("noDue", due = null)
        val boundary = testTask("boundary", due = today.plus(7, DateTimeUnit.DAY))
        val beyond = testTask("beyond", due = today.plus(8, DateTimeUnit.DAY))
        tasks.snapshot.value = testSnapshot(expired, noDue, boundary, beyond)
        val viewModel = viewModel()

        fun destinationOf(task: Task): DueCategory? {
            viewModel.onCompletedChanged(task.id, completed = false)
            return (content(viewModel).message as TasksMessage.Reopened).destination
        }

        assertEquals(DueCategory.EXPIRED, destinationOf(expired))
        assertEquals(DueCategory.NO_DEADLINE, destinationOf(noDue))
        assertEquals(DueCategory.WITHIN_WEEK, destinationOf(boundary))
        assertEquals(DueCategory.WITHIN_MONTH, destinationOf(beyond))
    }

    /** リスト別では区分のタブがないので、戻り先は出さない */
    @Test
    fun reopen_byList_hasNoDestination() = runTest {
        settings.settings.value = AppSettings(viewMode = ViewMode.BY_LIST)
        val viewModel = viewModel()

        viewModel.onCompletedChanged(milk.id, completed = false)

        assertEquals(TasksMessage.Reopened(milk.id, "milk", destination = null), content(viewModel).message)
    }

    /** 通知の「元に戻す」で戻したときは、完了の通知を消すだけで、戻した通知は出さない */
    @Test
    fun undoCompleted_clearsMessageWithoutReopenedNotice() = runTest {
        val viewModel = viewModel()
        viewModel.onCompletedChanged(milk.id, completed = true)

        viewModel.onCompletedChanged(milk.id, completed = false, fromUndo = true)

        assertEquals(listOf(milk, seeds), byDue(viewModel).tasksIn(DueCategory.TODAY))
        assertNull(content(viewModel).message)
    }

    /** 取り消しに失敗したら、戻した通知でなく失敗の理由が残る */
    @Test
    fun reopenFailure_keepsReasonNotReopenedNotice() = runTest {
        val viewModel = viewModel()
        viewModel.onCompletedChanged(milk.id, completed = true)
        tasks.failure = AppError.Network

        viewModel.onCompletedChanged(milk.id, completed = false)

        assertEquals(
            TasksMessage.OperationFailed(TaskAction.REOPEN, AppError.Network),
            content(viewModel).message,
        )
    }

    /** 詳細から持ち帰った文字は、一覧が送る。成功したら通知は出さない */
    @Test
    fun submittedEdit_isSentByList() = runTest {
        val viewModel = viewModel()

        viewModel.onEditSubmitted(milk.id, TaskEdit.Title("牛乳を買う"))

        assertEquals(
            listOf(TaskCall.Edit(milk.id, TaskEdit.Title("牛乳を買う"))),
            tasks.calls.filterIsInstance<TaskCall.Edit>(),
        )
        assertNull(content(viewModel).message)
    }

    /** 送れなかったら、入力した文字を持った通知を出し、「入力に戻る」で開き直せる */
    @Test
    fun submittedEditFailure_keepsTextInMessage() = runTest {
        val viewModel = viewModel()
        tasks.failure = AppError.Network

        viewModel.onEditSubmitted(milk.id, TaskEdit.Notes("2本"))

        assertEquals(
            TasksMessage.EditFailed(milk.id, "milk", listOf(TaskEdit.Notes("2本")), AppError.Network),
            content(viewModel).message,
        )
    }

    /** 詳細を閉じたときに送っていた保存が失敗したら、送り直さず、入力した文字を持った通知を出す */
    @Test
    fun watchedEditFailure_keepsTextInMessageWithoutResending() = runTest {
        val viewModel = viewModel()
        val outcome = CompletableDeferred<Result<Task>>()

        viewModel.onEditWatched(milk.id, TaskEdit.Title("牛乳を買う"), outcome)
        assertNull(content(viewModel).message)
        outcome.complete(Result.failure(AppException(AppError.Network)))

        assertEquals(
            TasksMessage.EditFailed(milk.id, "milk", listOf(TaskEdit.Title("牛乳を買う")), AppError.Network),
            content(viewModel).message,
        )
        assertEquals(emptyList<TaskCall>(), tasks.calls.filterIsInstance<TaskCall.Edit>())
    }

    /** タイトルとメモの保存が両方とも失敗したら、通知は1つにまとめ、2つの欄の文字を持つ */
    @Test
    fun twoEditFailures_areMergedIntoOneMessage() = runTest {
        val viewModel = viewModel()
        tasks.failure = AppError.Network

        viewModel.onEditSubmitted(milk.id, TaskEdit.Title("牛乳を買う"))
        viewModel.onEditSubmitted(milk.id, TaskEdit.Notes("2本"))

        assertEquals(
            TasksMessage.EditFailed(
                milk.id,
                "milk",
                listOf(TaskEdit.Title("牛乳を買う"), TaskEdit.Notes("2本")),
                AppError.Network,
            ),
            content(viewModel).message,
        )
        // 閉じたら、待っている通知はない
        viewModel.onMessageShown()
        assertNull(content(viewModel).message)
    }

    /** 文字の保存と完了が両方とも失敗したら、操作の失敗を先に出し、閉じた後に文字の通知を出す */
    @Test
    fun editAndCompleteFailures_showCompletionFirstThenEdit() = runTest {
        val viewModel = viewModel()
        tasks.failure = AppError.Network

        viewModel.onEditSubmitted(milk.id, TaskEdit.Notes("2本"))
        viewModel.onCompletedChanged(milk.id, completed = true)

        val editFailed = TasksMessage.EditFailed(milk.id, "milk", listOf(TaskEdit.Notes("2本")), AppError.Network)
        assertEquals(TasksMessage.OperationFailed(TaskAction.COMPLETE, AppError.Network), content(viewModel).message)
        viewModel.onMessageShown()
        assertEquals(editFailed, content(viewModel).message)
    }

    /** 文字の通知が先に届いても、操作の失敗が先に出る */
    @Test
    fun editFailureFirst_stillShowsCompletionFirst() = runTest {
        val viewModel = viewModel()
        tasks.failure = AppError.Network

        viewModel.onEditSubmitted(milk.id, TaskEdit.Notes("2本"))
        viewModel.onCompletedChanged(milk.id, completed = true)

        assertEquals(TasksMessage.OperationFailed(TaskAction.COMPLETE, AppError.Network), content(viewModel).message)
    }

    /** 更新の失敗など、ほかの通知では、文字を持った通知を上書きしない */
    @Test
    fun otherMessage_doesNotOverwriteEditFailed() = runTest {
        val viewModel = viewModel()
        tasks.failure = AppError.Network
        viewModel.onEditSubmitted(milk.id, TaskEdit.Title("牛乳を買う"))
        tasks.failure = null

        viewModel.onCompletedChanged(seeds.id, completed = true)

        assertInstanceOf(TasksMessage.Completed::class.java, content(viewModel).message)
        viewModel.onMessageShown()
        assertEquals(
            TasksMessage.EditFailed(milk.id, "milk", listOf(TaskEdit.Title("牛乳を買う")), AppError.Network),
            content(viewModel).message,
        )
    }

    /** 送っていた保存が成功したら、通知は出さない */
    @Test
    fun watchedEditSuccess_showsNothing() = runTest {
        val viewModel = viewModel()

        viewModel.onEditWatched(milk.id, TaskEdit.Title("牛乳を買う"), CompletableDeferred(Result.success(milk)))

        assertNull(content(viewModel).message)
    }

    /** ほかのタスクを未完了に戻しても、「元に戻す」は残る */
    @Test
    fun reopenAnother_keepsUndo() = runTest {
        val viewModel = viewModel()
        viewModel.onCompletedChanged(milk.id, completed = true)

        viewModel.onCompletedChanged(seeds.id, completed = false, fromUndo = true)

        assertEquals(TasksMessage.Completed(milk.id, "milk"), content(viewModel).message)
    }

    /** 失敗したら、操作と理由を伝える */
    @Test
    fun operationFailure_tellsReason() = runTest {
        val viewModel = viewModel()
        tasks.failure = AppError.Network

        viewModel.onCompletedChanged(milk.id, completed = true)
        assertEquals(
            TasksMessage.OperationFailed(TaskAction.COMPLETE, AppError.Network),
            content(viewModel).message,
        )

        viewModel.onMessageShown()
        viewModel.onTaskMoved(seeds.id, previousId = null)
        assertEquals(
            TasksMessage.OperationFailed(TaskAction.REORDER, AppError.Network),
            content(viewModel).message,
        )
    }

    @Test
    fun move_isSentWithinSameList() = runTest {
        val viewModel = viewModel()

        viewModel.onTaskMoved(milk.id, previousId = seeds.id)

        assertEquals(TaskCall.Move(milk.id, seeds.id, destinationListId = null), tasks.calls.last())
    }

    /** 操作の後に一覧が取り直されたら、「前回の内容」の印が消える */
    @Test
    fun refetchAfterOperation_clearsStale() = runTest {
        val viewModel = viewModel()
        tasks.failure = AppError.Unavailable
        viewModel.refresh()
        assertEquals(LocalDateTime(2026, 12, 24, 12, 0), content(viewModel).staleSince)

        tasks.snapshot.value = testSnapshot(milk).copy(fetchedAt = TEST_NOW + 1.minutes)

        assertNull(content(viewModel).staleSince)
    }

    /** 詳細を閉じた後にリストの移動が失敗したら、送り直さず、一覧が「リストを移せませんでした」と伝える。ボタンはなし */
    @Test
    fun watchedMoveFailure_showsMoveFailed() = runTest {
        val viewModel = viewModel()
        val outcome = CompletableDeferred<Result<Task>>()

        viewModel.onOperationWatched(milk.id, WatchedOperation.MOVE_LIST, outcome)
        assertNull(content(viewModel).message)
        outcome.complete(Result.failure(AppException(AppError.Network)))

        assertEquals(TasksMessage.OperationFailed(TaskAction.MOVE_LIST, AppError.Network), content(viewModel).message)
        assertEquals(emptyList<TaskCall>(), tasks.calls.filterIsInstance<TaskCall.Move>())
    }

    /** 期限、「未完了に戻す」、元の文字への戻しの失敗も、同じ仕組みで、それぞれの言葉で伝える */
    @Test
    fun watchedFailures_useEachOperationsWords() = runTest {
        val viewModel = viewModel()
        val expected = mapOf(
            WatchedOperation.DUE to TaskAction.CHANGE_DUE,
            WatchedOperation.REOPEN to TaskAction.REOPEN,
            WatchedOperation.REVERT to TaskAction.REVERT,
        )
        expected.forEach { (operation, action) ->
            val failure = Result.failure<Task>(AppException(AppError.Unavailable))
            viewModel.onOperationWatched(milk.id, operation, CompletableDeferred(failure))

            assertEquals(TasksMessage.OperationFailed(action, AppError.Unavailable), content(viewModel).message)
            viewModel.onMessageShown()
        }
    }

    /** 成功したら、何も出さない */
    @Test
    fun watchedOperationSuccess_showsNothing() = runTest {
        val viewModel = viewModel()

        viewModel.onOperationWatched(milk.id, WatchedOperation.MOVE_LIST, CompletableDeferred(Result.success(milk)))

        assertNull(content(viewModel).message)
    }

    /** 削除したら、「元に戻す」をすぐ出す。サブタスクの数は渡されたものをそのまま使う */
    @Test
    fun delete_showsUndoImmediately() = runTest {
        val viewModel = viewModel()

        viewModel.onDeleteRequested(milk.id, "milk", subtaskCount = 2)

        assertEquals(TasksMessage.Deleted(milk.id, "milk", 2), content(viewModel).message)
        assertEquals(listOf(milk), tasks.snapshot.value?.undoableDeletes)
        assertFalse(milk in tasks.snapshot.value!!.tasks)
    }

    /** 「入力に戻る」の通知と重なっても、「元に戻す」を先に出し、文字の通知は消さずに後で出す */
    @Test
    fun deleteAndEditFailure_bothSurvive_undoFirst() = runTest {
        val viewModel = viewModel()
        tasks.failure = AppError.Network
        viewModel.onEditSubmitted(seeds.id, TaskEdit.Title("種を買う"))
        tasks.failure = null

        viewModel.onDeleteRequested(milk.id, "milk", subtaskCount = 0)

        assertEquals(TasksMessage.Deleted(milk.id, "milk", 0), content(viewModel).message)
        viewModel.onMessageShown()
        assertEquals(
            TasksMessage.EditFailed(seeds.id, "seeds", listOf(TaskEdit.Title("種を買う")), AppError.Network),
            content(viewModel).message,
        )
    }

    /** 入力に戻る通知が出ている間に、「元に戻す」が来ても、文字の通知は待っているだけで消えない */
    @Test
    fun editFailureShown_thenDelete_undoShownThenEditFailureAgain() = runTest {
        val viewModel = viewModel()
        tasks.failure = AppError.Network
        viewModel.onEditSubmitted(seeds.id, TaskEdit.Notes("袋入り"))
        tasks.failure = null
        assertInstanceOf(TasksMessage.EditFailed::class.java, content(viewModel).message)

        viewModel.onDeleteRequested(milk.id, "milk", subtaskCount = 0)
        assertInstanceOf(TasksMessage.Deleted::class.java, content(viewModel).message)
        tasks.sendPendingDeletes()

        assertInstanceOf(TasksMessage.EditFailed::class.java, content(viewModel).message)
    }

    /** そのタスクを削除したら、待っていた入力に戻る通知も、あとから失敗した保存の通知も出さない */
    @Test
    fun delete_dropsEditFailuresOfThatTask() = runTest {
        val viewModel = viewModel()
        tasks.failure = AppError.Network
        viewModel.onEditSubmitted(milk.id, TaskEdit.Title("牛乳を買う"))
        tasks.failure = null
        val late = CompletableDeferred<Result<Task>>()
        viewModel.onEditWatched(milk.id, TaskEdit.Notes("2本"), late)

        viewModel.onDeleteRequested(milk.id, "milk", subtaskCount = 0)
        late.complete(Result.failure(AppException(AppError.Network)))
        viewModel.onMessageShown()

        assertNull(content(viewModel).message)
    }

    /** 「元に戻す」で戻ったら、カードが戻り、通知は消える。書きかけの文字は戻らない */
    @Test
    fun undoDelete_restoresCardAndClearsMessage() = runTest {
        val viewModel = viewModel()
        viewModel.onDeleteRequested(milk.id, "milk", subtaskCount = 0)

        viewModel.onDeleteUndone(milk.id)

        assertNull(content(viewModel).message)
        assertTrue(milk in tasks.snapshot.value!!.tasks)
        assertEquals(emptyList<Task>(), tasks.snapshot.value!!.undoableDeletes)
    }

    /** undoableDeletes から消えたら、「元に戻す」も消える（画面では5秒を数えない） */
    @Test
    fun undoMessage_disappearsWhenLeavingUndoableDeletes() = runTest {
        val viewModel = viewModel()
        viewModel.onDeleteRequested(milk.id, "milk", subtaskCount = 0)
        assertInstanceOf(TasksMessage.Deleted::class.java, content(viewModel).message)

        tasks.sendPendingDeletes()

        assertNull(content(viewModel).message)
    }

    /** 削除が失敗したら、カードが一覧に戻り、「削除できませんでした」を出す */
    @Test
    fun deleteFailure_restoresCardAndShowsReason() = runTest {
        val viewModel = viewModel()
        viewModel.onDeleteRequested(milk.id, "milk", subtaskCount = 0)

        tasks.failPendingDelete(milk.id, AppError.Network)

        assertTrue(milk in tasks.snapshot.value!!.tasks)
        assertEquals(TasksMessage.OperationFailed(TaskAction.DELETE, AppError.Network), content(viewModel).message)
    }

    /** 2件続けて削除し、1件目が失敗しても、2件目の「元に戻す」は残って使える */
    @Test
    fun firstDeleteFails_secondUndoStillWorks() = runTest {
        val viewModel = viewModel()
        viewModel.onDeleteRequested(milk.id, "milk", subtaskCount = 0)
        viewModel.onDeleteRequested(seeds.id, "seeds", subtaskCount = 1)
        // 最後の1件だけを出す
        assertEquals(TasksMessage.Deleted(seeds.id, "seeds", 1), content(viewModel).message)

        tasks.failPendingDelete(milk.id, AppError.Network)
        assertEquals(TasksMessage.Deleted(seeds.id, "seeds", 1), content(viewModel).message)

        viewModel.onDeleteUndone(seeds.id)

        assertTrue(seeds in tasks.snapshot.value!!.tasks)
        // 残るのは、1件目の失敗の通知
        assertEquals(TasksMessage.OperationFailed(TaskAction.DELETE, AppError.Network), content(viewModel).message)
    }

    /** 同じ欄をあとから保存できたら、前の保存が失敗しても、古い文字の通知は出さない */
    @Test
    fun laterSaveSucceeded_suppressesEarlierEditFailure() = runTest {
        val viewModel = viewModel()
        val first = CompletableDeferred<Result<Task>>()
        viewModel.onEditWatched(milk.id, TaskEdit.Title("古い題名"), first)

        viewModel.onEditSaved(milk.id, TaskEdit.Title("新しい題名"))
        first.complete(Result.failure(AppException(AppError.Network)))

        assertNull(content(viewModel).message)
    }

    /** 別の欄の保存が成功しても、この欄の失敗の通知は残る。すでに出ていた同じ欄の通知は外れる */
    @Test
    fun savedEdit_removesOnlyThatFieldFromQueuedFailure() = runTest {
        val viewModel = viewModel()
        tasks.failure = AppError.Network
        viewModel.onEditSubmitted(milk.id, TaskEdit.Title("牛乳を買う"))
        viewModel.onEditSubmitted(milk.id, TaskEdit.Notes("2本"))
        tasks.failure = null

        viewModel.onEditSaved(milk.id, TaskEdit.Title("牛乳"))

        assertEquals(
            TasksMessage.EditFailed(milk.id, "milk", listOf(TaskEdit.Notes("2本")), AppError.Network),
            content(viewModel).message,
        )
        viewModel.onEditSaved(milk.id, TaskEdit.Notes("3本"))
        assertNull(content(viewModel).message)
    }

    /** 画面と同じように購読しておく */
    private fun TestScope.viewModel(): TasksViewModel = TasksViewModel(tasks, settings) { deviceDate }
        .also { viewModel -> backgroundScope.launch(mainDispatcher.dispatcher) { viewModel.uiState.collect {} } }

    private fun content(viewModel: TasksViewModel): TasksUiState.Content =
        assertInstanceOf(TasksUiState.Content::class.java, viewModel.uiState.value)

    private fun byDue(viewModel: TasksViewModel): TasksTabs.ByDue =
        assertInstanceOf(TasksTabs.ByDue::class.java, viewModel.uiState.value.tabs)

    private fun byList(viewModel: TasksViewModel): TasksTabs.ByList =
        assertInstanceOf(TasksTabs.ByList::class.java, viewModel.uiState.value.tabs)

    private fun TasksTabs.ByDue.cardsIn(category: DueCategory) = tabs.single { it.category == category }.cards

    private fun TasksTabs.ByDue.tasksIn(category: DueCategory) = cardsIn(category).map { it.task }
}
