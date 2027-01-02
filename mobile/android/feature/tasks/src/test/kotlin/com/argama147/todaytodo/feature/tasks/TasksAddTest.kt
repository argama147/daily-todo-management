package com.argama147.todaytodo.feature.tasks

import com.argama147.todaytodo.core.testing.FakeSettingsRepository
import com.argama147.todaytodo.core.testing.FakeTaskRepository
import com.argama147.todaytodo.core.testing.MainDispatcherExtension
import com.argama147.todaytodo.core.testing.TEST_LIST
import com.argama147.todaytodo.core.testing.TaskCall
import com.argama147.todaytodo.core.testing.testSnapshot
import com.argama147.todaytodo.core.testing.testTask
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppSettings
import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.ViewMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

/** ＋からの追加（U3）。はじめの値、送る、結果の伝え方、通知が重なったとき */
class TasksAddTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    private val today = LocalDate(2026, 12, 24)
    private val deviceDate = DeviceDate(today, TimeZoneContext.System.get("Asia/Tokyo"))
    private val garden = TaskList(TaskListId("garden"), "庭")
    private val milk = testTask("milk", due = today)
    private val library = testTask("library", due = today)
    private val seeds = testTask("seeds", due = today)

    private val tasks = FakeTaskRepository(testSnapshot(milk, seeds, library, lists = listOf(TEST_LIST, garden)))
    private val settings = FakeSettingsRepository()

    private fun input(title: String = "新しい", listId: TaskListId = TEST_LIST.id, due: LocalDate? = today) =
        NewTask(title, notes = null, due = due, listId = listId)

    // --- はじめの値 ---

    /** 9つの区分ごとの期限。一週間は3日後、一ヶ月は8日後、一ヶ月以上は31日後 */
    @Test
    fun startDue_perCategory() {
        val expected = mapOf(
            DueCategory.EXPIRED to today,
            DueCategory.TODAY to today,
            DueCategory.COMPLETED_TODAY to today,
            DueCategory.TOMORROW to LocalDate(2026, 12, 25),
            DueCategory.DAY_AFTER_TOMORROW to LocalDate(2026, 12, 26),
            DueCategory.WITHIN_WEEK to LocalDate(2026, 12, 27),
            DueCategory.WITHIN_MONTH to LocalDate(2027, 1, 1),
            DueCategory.LONG_TERM to LocalDate(2027, 1, 24),
            DueCategory.NO_DEADLINE to null,
        )
        assertEquals(DueCategory.entries.toSet(), expected.keys)
        val tabs = TasksTabs.ByDue(DueCategory.entries.map { DueTab(it) }, initialTab = DueCategory.TODAY)
        DueCategory.entries.forEachIndexed { page, category ->
            val start = addStartOf(stateOf(tabs, last = garden.id), page)
            assertEquals(expected.getValue(category), start?.due, category.name)
            // 期限別では、前回追加したリスト
            assertEquals(garden.id, start?.listId, category.name)
        }
    }

    /** 前回のリストがないか、なくなったときは、一番上のリスト。タブが1つも出ていなければ、期限は今日 */
    @Test
    fun startList_fallsBackToTop_andNoTabsMeansToday() {
        val noTabs = TasksTabs.ByDue(emptyList(), initialTab = null)

        assertEquals(AddStart(today, TEST_LIST.id), addStartOf(stateOf(noTabs, last = null), 0))
        assertEquals(AddStart(today, TEST_LIST.id), addStartOf(stateOf(noTabs, last = TaskListId("gone")), 0))
        assertEquals(AddStart(today, garden.id), addStartOf(stateOf(noTabs, last = garden.id), 0))
    }

    /** リスト別では、期限なしで、見えているタブのリスト。追加できるリストがなければ＋は出さない */
    @Test
    fun startByList_usesShownListWithoutDue() {
        val tabs = TasksTabs.ByList(
            listOf(
                ListTab(TEST_LIST, sortOrderOf(), emptyList(), emptyList()),
                ListTab(garden, sortOrderOf(), emptyList(), emptyList()),
            ),
            initialTab = TEST_LIST.id,
        )

        assertEquals(AddStart(null, garden.id), addStartOf(stateOf(tabs, last = TEST_LIST.id), 1))
        assertNull(addStartOf(stateOf(tabs, lists = emptyList()), 0))
    }

    private fun sortOrderOf() = com.argama147.todo.shared.model.ListSortOrder.MANUAL

    private fun stateOf(
        tabs: TasksTabs,
        last: TaskListId? = null,
        lists: List<TaskList> = listOf(TEST_LIST, garden),
    ) = TasksUiState.Content(tabs = tabs, today = today, addLists = lists, lastAddedList = last)

    // --- 送る ---

    /** 受け付けられたら、追加したリストを覚え、区分の名前で伝える。続けて追加したら最後の1件だけ */
    @Test
    fun create_success_remembersListAndTellsCategory() = runTest {
        val viewModel = viewModel()

        viewModel.onCreateRequested(input(listId = garden.id))

        assertEquals(
            listOf(TaskCall.Create(garden.id, "新しい", null, today)),
            tasks.calls.filterIsInstance<TaskCall.Create>(),
        )
        assertEquals(garden.id, settings.settings.value.lastAddedList)
        assertEquals(
            TasksMessage.Added(TaskId("created-1"), AddedPlace.Category(DueCategory.TODAY)),
            content(viewModel).message,
        )
        viewModel.onCreateRequested(input(title = "2件目", due = null))
        assertEquals(
            TasksMessage.Added(TaskId("created-2"), AddedPlace.Category(DueCategory.NO_DEADLINE)),
            content(viewModel).message,
        )
        viewModel.onMessageShown()
        assertNull(content(viewModel).message)
    }

    /** リスト別では、リスト名で伝える */
    @Test
    fun create_success_inListMode_tellsListName() = runTest {
        settings.settings.value = AppSettings(viewMode = ViewMode.BY_LIST)
        val viewModel = viewModel()

        viewModel.onCreateRequested(input(listId = garden.id, due = null))

        assertEquals(AddedPlace.ListName("庭"), (content(viewModel).message as TasksMessage.Added).place)
    }

    /** 失敗したら、前回のリストは変えず、入力した中身を持つ通知を出す。2件続けたら、失敗した順に1件ずつ */
    @Test
    fun create_failures_keepInputInOrder_andKeepLastList() = runTest {
        settings.settings.value = AppSettings(lastAddedList = TEST_LIST.id)
        val viewModel = viewModel()
        tasks.failure = AppError.Network
        val first = NewTask("一つ目", "メモ1", LocalDate(2026, 12, 30), garden.id)
        val second = NewTask("二つ目", null, null, TEST_LIST.id)

        viewModel.onCreateRequested(first)
        viewModel.onCreateRequested(second)

        assertEquals(TEST_LIST.id, settings.settings.value.lastAddedList)
        assertEquals(TasksMessage.AddFailed(first, AppError.Network, 1), content(viewModel).message)
        viewModel.onMessageShown()
        assertEquals(TasksMessage.AddFailed(second, AppError.Network, 2), content(viewModel).message)
        viewModel.onMessageShown()
        assertNull(content(viewModel).message)
    }

    /** 同じ中身の追加が2件続けて失敗したら、通知は番号で見分ける。1件目を閉じた後に、2件目が出る */
    @Test
    fun create_sameInputFailsTwice_noticesAreDistinct() = runTest {
        val viewModel = viewModel()
        tasks.failure = AppError.Network
        val same = input(title = "同じ")

        viewModel.onCreateRequested(same)
        viewModel.onCreateRequested(same)

        val first = content(viewModel).message
        assertNotEquals(first, TasksMessage.AddFailed(same, AppError.Network, 2))
        viewModel.onMessageShown()
        assertEquals(TasksMessage.AddFailed(same, AppError.Network, 2), content(viewModel).message)
    }

    /** 押すまで残る文字の保存の失敗も、閉じた後に同じ中身が来たら、また出る */
    @Test
    fun editFailure_sameContentAgainAfterClose_showsAgain() = runTest {
        val viewModel = viewModel()
        tasks.failure = AppError.Network

        viewModel.onEditSubmitted(seeds.id, TaskEdit.Notes("2本"))
        assertInstanceOf(TasksMessage.EditFailed::class.java, content(viewModel).message)
        viewModel.onMessageShown()
        assertNull(content(viewModel).message)
        viewModel.onEditSubmitted(seeds.id, TaskEdit.Notes("2本"))

        assertInstanceOf(TasksMessage.EditFailed::class.java, content(viewModel).message)
    }

    /** 片方だけ失敗したとき（前だけ、後だけ）、失敗した入力は残り、成功は伝わる */
    @Test
    fun create_oneFails_otherSucceeds() = runTest {
        val viewModel = viewModel()
        val gate = CompletableDeferred<AppError?>()
        val failing = input(title = "前")
        tasks.createGate = gate
        viewModel.onCreateRequested(failing)
        tasks.createGate = null
        viewModel.onCreateRequested(input(title = "後"))
        gate.complete(AppError.Unavailable)

        // 後の成功は「追加しました」、前の失敗は押すまで残る。成功を先に出し、閉じた後に失敗を出す
        assertInstanceOf(TasksMessage.Added::class.java, content(viewModel).message)
        viewModel.onMessageShown()
        assertEquals(TasksMessage.AddFailed(failing, AppError.Unavailable, 1), content(viewModel).message)
    }

    /** 追加を待つ間に別の操作があっても、結果は一覧が伝える */
    @Test
    fun create_resultArrivesWhileOtherThingsHappen() = runTest {
        val viewModel = viewModel()
        val gate = CompletableDeferred<AppError?>()
        tasks.createGate = gate

        viewModel.onCreateRequested(input())
        assertNull(content(viewModel).message)
        assertEquals(1, tasks.snapshot.value!!.creatingTaskIds.size)
        gate.complete(null)

        assertInstanceOf(TasksMessage.Added::class.java, content(viewModel).message)
        assertTrue(tasks.snapshot.value!!.creatingTaskIds.isEmpty())
    }

    // --- 通知が重なったとき ---

    /** 追加の失敗と、削除・完了の「元に戻す」、文字の保存の失敗が重なっても、どれも失われない */
    @Test
    fun overlap_noNoticeIsLost() = runTest {
        val viewModel = viewModel()
        tasks.failure = AppError.Network
        val failed = input(title = "失敗")
        viewModel.onCreateRequested(failed)
        viewModel.onEditSubmitted(seeds.id, TaskEdit.Notes("2本"))
        tasks.failure = null
        viewModel.onCompletedChanged(milk.id, completed = true)
        viewModel.onDeleteRequested(library.id, "library", subtaskCount = 0)

        // 削除の「元に戻す」 → 完了の「元に戻す」 → 文字 → 追加の失敗。押すまで残る2つは最後
        assertInstanceOf(TasksMessage.Deleted::class.java, content(viewModel).message)
        viewModel.onMessageShown()
        assertInstanceOf(TasksMessage.Completed::class.java, content(viewModel).message)
        viewModel.onMessageShown()
        assertInstanceOf(TasksMessage.EditFailed::class.java, content(viewModel).message)
        viewModel.onMessageShown()
        assertEquals(TasksMessage.AddFailed(failed, AppError.Network, 1), content(viewModel).message)
    }

    /** 「追加しました」は、完了の「元に戻す」と操作の失敗を上書きせず、その後に出る */
    @Test
    fun added_waitsBehindCompletionAndFailure() = runTest {
        val viewModel = viewModel()
        viewModel.onCompletedChanged(seeds.id, completed = true)
        viewModel.onCreateRequested(input())

        assertInstanceOf(TasksMessage.Completed::class.java, content(viewModel).message)
        viewModel.onMessageShown()
        assertInstanceOf(TasksMessage.Added::class.java, content(viewModel).message)
    }

    private fun TestScope.viewModel(): TasksViewModel = TasksViewModel(tasks, settings) { deviceDate }
        .also { viewModel -> backgroundScope.launch(mainDispatcher.dispatcher) { viewModel.uiState.collect {} } }

    private fun content(viewModel: TasksViewModel): TasksUiState.Content =
        assertInstanceOf(TasksUiState.Content::class.java, viewModel.uiState.value)
}
