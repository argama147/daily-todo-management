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
import com.argama147.todo.shared.model.TaskFilterSet
import com.argama147.todo.shared.model.TaskFilterSets
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZoneContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension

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

    private val tasks = FakeTaskRepository(testSnapshot(expired, milk, seeds, library))
    private val settings = FakeSettingsRepository()

    /** 区分ごとの件数とカードが、タブの順に出る */
    @Test
    fun content_groupsTasksByDue() = runTest {
        val state = content(viewModel())

        assertEquals(DueCategory.entries, state.tabs.map { it.category })
        assertEquals(listOf(1, 2, 0, 1), state.tabs.take(4).map { it.count })
        assertEquals(listOf(milk, seeds), state.cards.getValue(DueCategory.TODAY).map { it.task })
        assertEquals("マイタスク", state.cards.getValue(DueCategory.TODAY).first().listTitle)
        assertEquals(DueCategory.TODAY, state.initialTab)
        assertFalse(state.nothingForToday)
    }

    /** 出さない区分はタブに出ず、前回のタブが出ていなければ先頭を開く */
    @Test
    fun hiddenCategories_areNotShown() = runTest {
        settings.settings.value = AppSettings(
            hiddenCategories = setOf(DueCategory.EXPIRED, DueCategory.TODAY),
            lastDueTab = DueCategory.TODAY,
        )

        val state = content(viewModel())

        assertEquals(DueCategory.COMPLETED_TODAY, state.tabs.first().category)
        assertEquals(DueCategory.COMPLETED_TODAY, state.initialTab)
        // 出していなくても、期限切れと本日にタスクはある
        assertFalse(state.nothingForToday)
    }

    /** 選択中のフィルターセットにないリストのタスクは、数にも入らない */
    @Test
    fun filterSet_limitsLists() = runTest {
        val garden = TaskList(TaskListId("garden"), "庭")
        val water = testTask("water", listId = garden.id, due = today)
        tasks.snapshot.value = testSnapshot(milk, water, lists = listOf(TEST_LIST, garden))
        val gardenOnly = TaskFilterSet.create("庭だけ", listOf(garden))
        settings.settings.value = AppSettings(filterSets = TaskFilterSets().add(gardenOnly).select(gardenOnly.id))

        val state = content(viewModel())

        assertEquals(listOf(water), state.cards.getValue(DueCategory.TODAY).map { it.task })
    }

    /** 本日・期限切れ・完了のどれも空なら、本日の言葉が変わる（W10） */
    @Test
    fun nothingForToday_whenAllThreeAreEmpty() = runTest {
        tasks.snapshot.value = testSnapshot(library)

        assertTrue(content(viewModel()).nothingForToday)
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
        assertEquals(DueCategory.entries, viewModel.uiState.value.tabs.map { it.category })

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
        assertEquals(2, failed.cards.getValue(DueCategory.TODAY).size)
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
        val state = content(viewModel)
        assertEquals(listOf(library), state.cards.getValue(DueCategory.TODAY).map { it.task })
        assertEquals(3, state.cards.getValue(DueCategory.EXPIRED).size)
    }

    /** 見ていたタブを覚える（Q12） */
    @Test
    fun tabShown_isRemembered() = runTest {
        val viewModel = viewModel()

        viewModel.onTabShown(DueCategory.TOMORROW)

        assertEquals(DueCategory.TOMORROW, settings.settings.value.lastDueTab)
        assertEquals(DueCategory.TOMORROW, content(viewModel).initialTab)
    }

    /** 画面と同じように購読しておく */
    private fun TestScope.viewModel(): TasksViewModel = TasksViewModel(tasks, settings) { deviceDate }
        .also { viewModel -> backgroundScope.launch(mainDispatcher.dispatcher) { viewModel.uiState.collect {} } }

    private fun content(viewModel: TasksViewModel): TasksUiState.Content =
        assertInstanceOf(TasksUiState.Content::class.java, viewModel.uiState.value)
}
