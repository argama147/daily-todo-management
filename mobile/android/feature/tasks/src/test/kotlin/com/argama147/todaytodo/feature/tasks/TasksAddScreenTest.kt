package com.argama147.todaytodo.feature.tasks

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.argama147.todaytodo.core.designsystem.TodoTheme
import com.argama147.todaytodo.core.testing.TEST_LIST
import com.argama147.todaytodo.core.testing.testTask
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.TaskId
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ＋ボタンと、応答を待つ仮のカード（U3）の操作を確かめる。 */
@RunWith(RobolectricTestRunner::class)
class TasksAddScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate(2026, 12, 25)
    private val starts = mutableListOf<AddStart>()
    private val opened = mutableListOf<TaskId>()
    private val completions = mutableListOf<Pair<TaskId, Boolean>>()

    private fun card(title: String, pending: Boolean = false) =
        TaskCardState(testTask(title, title = title, due = today), pending = pending)

    private fun state(vararg cards: TaskCardState, tab: DueCategory = DueCategory.TODAY) = TasksUiState.Content(
        tabs = TasksTabs.ByDue(
            DueCategory.entries.map { DueTab(it, if (it == DueCategory.TODAY) cards.toList() else emptyList()) },
            initialTab = tab,
        ),
        today = today,
        addLists = listOf(TEST_LIST),
    )

    private fun show(state: TasksUiState) {
        val actions = TasksActions(
            addTask = { starts += it },
            openTask = { opened += it },
            setCompleted = { id, completed -> completions += id to completed },
        )
        compose.setContent { TodoTheme(dynamicColor = false) { TasksScreen(state, actions) } }
    }

    /** ＋を押すと、見えているタブで決めたはじめの値が届く */
    @Test
    fun addButton_reportsStartOfShownTab() {
        show(state(card("牛乳")))

        compose.onNodeWithContentDescription("タスクを追加").performClick()

        assertEquals(listOf(AddStart(today, TEST_LIST.id)), starts)
    }

    /** 追加できるリストがなければ、＋は出さない */
    @Test
    fun addButton_hiddenWithoutLists() {
        show(state(card("牛乳")).copy(addLists = emptyList()))

        compose.onNodeWithContentDescription("タスクを追加").assertDoesNotExist()
    }

    /** 応答を待つ仮のカードは、タップしても開かず、丸ボタンも効かない。ふつうのカードは効く */
    @Test
    fun pendingCard_ignoresTapAndCompletion() {
        show(state(card("追加中", pending = true), card("牛乳")))

        compose.onNodeWithText("追加中").performClick()
        compose.onNodeWithContentDescription("追加中を完了にする").performClick()
        assertTrue(opened.isEmpty())
        assertTrue(completions.isEmpty())

        compose.onNodeWithText("牛乳").performClick()
        compose.onNodeWithContentDescription("牛乳を完了にする").performClick()
        assertEquals(listOf(TaskId("牛乳")), opened)
        assertEquals(listOf(TaskId("牛乳") to true), completions)
    }

    /** 一番上を見ているときに先頭へ新しいカードが入ったら、見える位置に戻る */
    @Test
    fun newFirstCard_isVisibleWhenAtTop() {
        var current by mutableStateOf(state(*Array(20) { card("既存$it") }))
        compose.setContent { TodoTheme(dynamicColor = false) { TasksScreen(current, TasksActions()) } }

        current = state(card("新しい"), *Array(20) { card("既存$it") })
        compose.waitForIdle()

        compose.onNodeWithText("新しい").assertExists()
        compose.onNodeWithText("新しい").assertIsDisplayed()
    }

    /**
     * 同じ中身の追加が2件続けて失敗したとき、1件目を「閉じる」（×）で閉じた後に、2件目の通知が出る。
     * ViewModel と同じに、閉じたら待っている次の通知に入れ替える
     */
    @Test
    fun addFailedTwice_secondNoticeAppearsAfterFirstIsClosed() {
        val input = NewTask("牛乳を買う", null, today, TEST_LIST.id)
        val waiting = ArrayDeque(listOf(TasksMessage.AddFailed(input, AppError.Network, number = 2)))
        var message by mutableStateOf<TasksMessage?>(TasksMessage.AddFailed(input, AppError.Network, number = 1))
        val reopened = mutableListOf<NewTask>()
        val actions = TasksActions(
            messageShown = { message = waiting.removeFirstOrNull() },
            reopenAdd = { reopened += it },
        )
        compose.mainClock.autoAdvance = false
        compose.setContent {
            TodoTheme(dynamicColor = false) { TasksScreen(state(card("牛乳")).copy(message = message), actions) }
        }
        compose.mainClock.advanceTimeBy(400)
        compose.onNodeWithText("追加できませんでした。電波の届くところで、もう一度試してください").assertIsDisplayed()

        compose.onNodeWithContentDescription("閉じる").performClick()
        compose.mainClock.advanceTimeBy(1_000)

        // 1件目は閉じた。同じ言葉の2件目が出て、「入力に戻る」が使える
        compose.onNodeWithText("追加できませんでした。電波の届くところで、もう一度試してください").assertIsDisplayed()
        compose.onNodeWithText("入力に戻る").performClick()
        compose.mainClock.advanceTimeBy(500)
        assertEquals(listOf(input), reopened)
    }
}
