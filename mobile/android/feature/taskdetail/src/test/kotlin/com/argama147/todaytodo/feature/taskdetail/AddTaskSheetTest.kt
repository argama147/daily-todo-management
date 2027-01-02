package com.argama147.todaytodo.feature.taskdetail

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import com.argama147.todaytodo.core.designsystem.TodoTheme
import com.argama147.todaytodo.core.testing.FakeSettingsRepository
import com.argama147.todaytodo.core.testing.FakeTaskRepository
import com.argama147.todaytodo.core.testing.TEST_LIST
import com.argama147.todaytodo.core.testing.testSnapshot
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 追加のシートの操作（U3）。空では追加できない、送るのは1回だけ、リストが21個でも最後まで選べる */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AddTaskSheetTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val today = LocalDate(2026, 12, 29)
    private val repository =
        FakeTaskRepository(testSnapshot(lists = listOf(TEST_LIST, TaskList(TaskListId("garden"), "庭"))))
    private val submitted = mutableListOf<AddedTask>()
    private var closed = 0

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** タイトルが空のうちは「追加」を押せない。空白だけでも押せない */
    @Test
    fun emptyTitle_cannotSubmit() {
        show()

        compose.onNodeWithText("追加").assertIsNotEnabled()
        compose.onNodeWithText("やること").performTextInput("   ")
        compose.onNodeWithText("追加").assertIsNotEnabled()
        compose.onNodeWithText("やること").performTextInput("牛乳")
        compose.onNodeWithText("追加").assertIsEnabled()
    }

    /** 「追加」を2回押しても、キーボードの「完了」と続けても、送るのは1回だけ。タイトルは整えて渡す */
    @Test
    fun submit_sendsOnce_evenWithDoneKey() {
        show(initial = AddTaskInput(due = today, listId = TaskListId("garden")))

        compose.onNodeWithText("やること").performTextInput("  牛乳を買う  ")
        compose.onNodeWithText("追加").performClick()
        compose.onNodeWithText("追加").performClick()
        compose.onNodeWithText("やること").performImeAction()
        compose.waitForIdle()

        assertEquals(listOf(AddedTask("牛乳を買う", null, today, TaskListId("garden"))), submitted)
    }

    /** キーボードの「完了」は「追加」と同じ。空のときは何もしない */
    @Test
    fun doneKey_submitsLikeButton_andDoesNothingWhenEmpty() {
        show()

        compose.onNodeWithText("やること").performImeAction()
        compose.waitForIdle()
        assertEquals(emptyList<AddedTask>(), submitted)

        compose.onNodeWithText("やること").performTextInput("パン")
        compose.onNodeWithText("やること").performImeAction()
        compose.waitForIdle()
        assertEquals(1, submitted.size)
    }

    /** 期限のボタンで、期限を日付で選べる。選んでいた期限は、今日が変わっても動かない */
    @Test
    fun dueButtons_selectDates() {
        show(initial = AddTaskInput(due = today))

        compose.onNodeWithContentDescription("期限、明日").performClick()
        compose.onNodeWithText("やること").performTextInput("a")
        compose.onNodeWithText("追加").performClick()
        compose.waitForIdle()

        assertEquals(LocalDate(2026, 12, 30), submitted.single().due)
    }

    /** リストが21個あっても、最後のリストまでスクロールして選べる */
    @Test
    fun manyLists_canScrollToLastAndSelect() {
        repository.snapshot.value = testSnapshot(lists = (1..21).map { TaskList(TaskListId("list$it"), "リスト$it") })
        show(initial = AddTaskInput(listId = TaskListId("list1")))

        compose.onNodeWithContentDescription("追加するリスト。いまはリスト1").performClick()
        compose.onNodeWithContentDescription("リスト21").assertDoesNotExist()
        compose.onNodeWithTag(LIST_SHEET_ROWS_TAG).performScrollToNode(hasContentDescription("リスト21"))
        compose.onNodeWithContentDescription("リスト21").performClick()
        // リストのシートを閉じても、追加のシートは開いたまま
        compose.onNodeWithText("やること").assertIsDisplayed()
        compose.onNodeWithText("やること").performTextInput("a")
        compose.onNodeWithText("追加").performClick()
        compose.waitForIdle()

        assertEquals(TaskListId("list21"), submitted.single().listId)
        assertEquals(0, closed)
    }

    /** 選んでいたリストがなくなっていたら、一番上のリストに替える */
    @Test
    fun missingList_fallsBackToTop() {
        show(initial = AddTaskInput(listId = TaskListId("gone")))

        compose.onNodeWithText("やること").performTextInput("a")
        compose.onNodeWithText("追加").performClick()
        compose.waitForIdle()

        assertEquals(TEST_LIST.id, submitted.single().listId)
    }

    /** 画面を作り直しても（ダークの切り替え、文字の大きさ）、入力した文字、期限、リストが残る */
    @Test
    fun recreation_keepsTitleDueAndList() {
        val restoration = StateRestorationTester(compose)
        val viewModel = AddTaskViewModel(repository, FakeSettingsRepository()) { DetailDate(today, TimeZone.UTC) }
        restoration.setContent {
            TodoTheme(dynamicColor = false) {
                AddTaskSheet(
                    AddTaskInput(due = today, listId = TEST_LIST.id),
                    onSubmit = { submitted += it },
                    onClose = { closed++ },
                    viewModel = viewModel,
                )
            }
        }
        compose.onNodeWithText("やること").performTextInput("牛乳を買う")
        compose.onNodeWithContentDescription("期限、明日").performClick()
        compose.onNodeWithContentDescription("追加するリスト。いまはマイタスク").performClick()
        compose.onNodeWithContentDescription("庭").performClick()

        restoration.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("追加").performClick()
        compose.waitForIdle()

        assertEquals(listOf(AddedTask("牛乳を買う", null, LocalDate(2026, 12, 30), TaskListId("garden"))), submitted)
        assertEquals(0, closed)
    }

    private fun show(initial: AddTaskInput = AddTaskInput(listId = TEST_LIST.id)) {
        val viewModel = AddTaskViewModel(repository, FakeSettingsRepository()) { DetailDate(today, TimeZone.UTC) }
        compose.setContent {
            TodoTheme(dynamicColor = false) {
                AddTaskSheet(initial, onSubmit = { submitted += it }, onClose = { closed++ }, viewModel = viewModel)
            }
        }
    }
}
