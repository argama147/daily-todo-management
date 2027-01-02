package com.argama147.todaytodo.feature.taskdetail

import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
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
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.text.TextRange
import com.argama147.todaytodo.core.designsystem.TodoTheme
import com.argama147.todaytodo.core.testing.FakeSettingsRepository
import com.argama147.todaytodo.core.testing.FakeTaskRepository
import com.argama147.todaytodo.core.testing.TEST_LIST
import com.argama147.todaytodo.core.testing.testSnapshot
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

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

    // --- 閉じ方3つ（下へのスワイプ、外側のタップ、「戻る」）---

    /** 閉じ方。「戻る」は、シートのウィンドウの onBackPressedDispatcher に届ける */
    private enum class CloseWay { SWIPE, OUTSIDE, BACK }

    private fun close(way: CloseWay) {
        when (way) {
            CloseWay.SWIPE -> compose.onNodeWithContentDescription("期限、今日").performTouchInput {
                swipeDown(startY = centerY, endY = centerY + 2_000f)
            }

            CloseWay.OUTSIDE -> compose.onNodeWithContentDescription("シートを閉じる").performClick()

            CloseWay.BACK -> pressBackIn("やること")
        }
        compose.waitForIdle()
    }

    /** [text] が出ているウィンドウの「戻る」を押す。ウィンドウごとの onBackPressedDispatcher を使う */
    private fun pressBackIn(text: String) {
        val view = compose.onNodeWithText(text).fetchSemanticsNode().root as View
        compose.runOnIdle { view.findViewTreeOnBackPressedDispatcherOwner()!!.onBackPressedDispatcher.onBackPressed() }
    }

    /** 書きかけなら、どの閉じ方でも確かめる。「入力に戻る」の後も、シートと入力した文字が見えたまま */
    @Test
    fun dirty_swipe_confirmsAndKeepsSheet() = assertConfirmsAndKeeps(CloseWay.SWIPE)

    @Test
    fun dirty_outsideTap_confirmsAndKeepsSheet() = assertConfirmsAndKeeps(CloseWay.OUTSIDE)

    @Test
    fun dirty_back_confirmsAndKeepsSheet() = assertConfirmsAndKeeps(CloseWay.BACK)

    private fun assertConfirmsAndKeeps(way: CloseWay) {
        show()
        compose.onNodeWithText("やること").performTextInput("牛乳")

        close(way)
        compose.onNodeWithText("入力した内容を捨てますか？").assertIsDisplayed()
        assertEquals(0, closed)

        compose.onNodeWithText("入力に戻る").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("入力した内容を捨てますか？").assertDoesNotExist()
        compose.onNodeWithText("牛乳").assertIsDisplayed()
        compose.onNodeWithText("追加").assertIsEnabled()
        assertEquals(0, closed)

        // もう一度閉じようとしても、同じように確かめる。「捨てる」で、はじめて閉じる
        close(way)
        compose.onNodeWithText("捨てる").performClick()
        assertEquals(1, closed)
    }

    /** 空のときは、確かめずに閉じる。期限とリストだけを変えたときも同じ */
    @Test
    fun empty_swipe_closesWithoutConfirm() = assertClosesWithoutConfirm(CloseWay.SWIPE)

    @Test
    fun empty_outsideTap_closesWithoutConfirm() = assertClosesWithoutConfirm(CloseWay.OUTSIDE)

    @Test
    fun empty_back_closesWithoutConfirm() = assertClosesWithoutConfirm(CloseWay.BACK)

    private fun assertClosesWithoutConfirm(way: CloseWay) {
        show()
        compose.onNodeWithContentDescription("期限、明日").performClick()

        close(way)

        compose.onNodeWithText("入力した内容を捨てますか？").assertDoesNotExist()
        assertEquals(1, closed)
    }

    /** 確かめている間の「戻る」は、確認だけを閉じる。シートは残り、入力した文字も残る */
    @Test
    fun back_whileConfirming_closesOnlyConfirm() {
        show()
        compose.onNodeWithText("やること").performTextInput("牛乳")
        close(CloseWay.BACK)
        compose.onNodeWithText("入力した内容を捨てますか？").assertIsDisplayed()

        pressBackIn("まだ追加していません")
        compose.waitForIdle()

        compose.onNodeWithText("入力した内容を捨てますか？").assertDoesNotExist()
        compose.onNodeWithText("牛乳").assertIsDisplayed()
        assertEquals(0, closed)
    }

    /** 「入力に戻る」で開き直したとき、カーソルはタイトルの文字の最後にある */
    @Test
    fun reopenedWithTitle_cursorIsAtEnd() {
        show(initial = AddTaskInput(title = "牛乳を買う", listId = TEST_LIST.id))

        val node = compose.onNodeWithText("牛乳を買う").fetchSemanticsNode()
        val selection = node.config[SemanticsProperties.TextSelectionRange]

        assertEquals(TextRange(5), selection)
    }

    /**
     * ViewModel は画面を閉じても残る。前に開いたときの古いリストが最初に届いても、選んだリストを一番上に替えない。
     * いまの一覧が届いてから確かめる
     */
    @Test
    fun staleLists_doNotReplaceChosenList() {
        val scheduler = TestCoroutineScheduler()
        Dispatchers.setMain(UnconfinedTestDispatcher(scheduler))
        val garden = TaskList(TaskListId("garden"), "庭")
        repository.snapshot.value = testSnapshot(lists = listOf(TEST_LIST))
        val viewModel = AddTaskViewModel(repository, FakeSettingsRepository()) { DetailDate(today, TimeZone.UTC) }
        var visible by mutableStateOf(true)
        compose.setContent {
            TodoTheme(dynamicColor = false) {
                if (visible) {
                    AddTaskSheet(
                        AddTaskInput(listId = garden.id),
                        onSubmit = { submitted += it },
                        onClose = {},
                        viewModel = viewModel,
                    )
                }
            }
        }
        // 1回目は、庭がまだないリストで開き、閉じる。見る人がいなくなって、前の値を捨てるまで待つ
        visible = false
        compose.waitForIdle()
        scheduler.advanceTimeBy(10_000)
        // 庭が増えた後に、庭を選んで開き直す
        repository.snapshot.value = testSnapshot(lists = listOf(TEST_LIST, garden))
        visible = true
        compose.waitForIdle()

        compose.onNodeWithText("やること").performTextInput("a")
        compose.onNodeWithText("追加").performClick()
        compose.waitForIdle()

        assertEquals(garden.id, submitted.single().listId)
    }

    // --- 期限の5つのボタン ---

    private fun dueButtonTops(): Set<Float> = listOf("今日", "明日", "来週", "日付を選ぶ", "期限なし")
        .map { compose.onNodeWithContentDescription("期限、$it").getBoundsInRoot().top.value }
        .toSet()

    /** ふつうの文字の大きさで幅 411dp なら、5つのボタンは1行に収まる */
    @Test
    fun dueButtons_fitOneRowAt411dp() {
        show()

        assertEquals(1, dueButtonTops().size)
    }

    /** 幅 360dp では折り返す */
    @Test
    @Config(qualifiers = "+w360dp")
    fun dueButtons_wrapAt360dp() {
        show()

        assertTrue(dueButtonTops().size > 1)
    }

    /** 大きい文字では折り返す */
    @Test
    @Config(fontScale = 1.5f)
    fun dueButtons_wrapWithLargeFont() {
        show()

        assertTrue(dueButtonTops().size > 1)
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
