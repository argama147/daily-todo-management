package com.argama147.todaytodo.feature.taskdetail

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.argama147.todaytodo.core.designsystem.TodoTheme
import com.argama147.todaytodo.core.testing.FakeTaskRepository
import com.argama147.todaytodo.core.testing.TEST_LIST
import com.argama147.todaytodo.core.testing.TaskCall
import com.argama147.todaytodo.core.testing.testSnapshot
import com.argama147.todaytodo.core.testing.testTask
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskId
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

/** 画面の操作が ViewModel まで届き、保存と閉じ方になることを確かめる。 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class TaskDetailScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val today = LocalDate(2026, 12, 29)
    private val repository = FakeTaskRepository(
        testSnapshot(testTask("cleaning", title = "大掃除", due = today).copy(notes = "窓と換気扇")),
    )
    private val closes = mutableListOf<DetailResult>()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** 「保存」を押すと、入力した文字を保存する。カーソルは文字の最後にあるので、入力は続きに入る */
    @Test
    fun saveButton_savesTitle_withCursorAtEnd() {
        show()

        compose.onNodeWithText("大掃除").performClick()
        compose.onNodeWithText("大掃除").performTextInput("の続き")
        compose.onNodeWithText("保存").performClick()
        compose.waitForIdle()

        val edits = repository.calls.filterIsInstance<TaskCall.Edit>()
        assertEquals(listOf(TaskEdit.Title("大掃除の続き")), edits.map { it.edit })
    }

    /** 「保存」を押さずに別の欄へ移ると、直していた欄を保存する（S1） */
    @Test
    fun movingToOtherField_savesWithoutSaveButton() {
        show()

        compose.onNodeWithText("大掃除").performClick()
        compose.onNodeWithText("大掃除").performTextInput("の続き")
        compose.onNodeWithText("窓と換気扇").performClick()
        compose.waitForIdle()

        val edits = repository.calls.filterIsInstance<TaskCall.Edit>()
        assertEquals(listOf(TaskEdit.Title("大掃除の続き")), edits.map { it.edit })
    }

    /** 上限に達した後に打っても、文字は増えない。画面の文字と、保存する文字が食い違わない（S1） */
    @Test
    fun typingAfterLimit_doesNotGrowText() {
        show()

        compose.onNodeWithText("窓と換気扇").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("あ".repeat(NOTES_MAX_LENGTH))
        compose.onNode(hasSetTextAction()).performTextInput("い")
        compose.waitForIdle()

        // 画面に出ている文字が上限で止まり、超えた分の「い」は入らない。保存する文字も同じ決まりで整える
        val shown = compose.onNode(hasSetTextAction()).fetchSemanticsNode()
            .config[SemanticsProperties.EditableText].text
        assertEquals(NOTES_MAX_LENGTH, shown.length)
        assertEquals(false, shown.contains("い"))
    }

    /** 「やめる」では、何も送らずに元の文字に戻る */
    @Test
    fun cancelButton_sendsNothing() {
        show()

        compose.onNodeWithText("大掃除").performClick()
        compose.onNodeWithText("大掃除").performTextInput("の続き")
        compose.onNodeWithText("やめる").performClick()
        compose.waitForIdle()

        assertEquals(emptyList<TaskCall>(), repository.calls)
        compose.onNodeWithText("大掃除").assertIsDisplayed()
    }

    /** 「戻る」は、書きかけの文字を持って閉じる */
    @Test
    fun backButton_returnsDraftText() {
        show()

        compose.onNodeWithText("窓と換気扇").performClick()
        compose.onNodeWithText("窓と換気扇").performTextInput("と床")
        compose.onNodeWithContentDescription("戻る").performClick()
        compose.waitForIdle()

        assertEquals(listOf(DetailResult(pendingEdits = listOf(TaskEdit.Notes("窓と換気扇と床")))), closes)
    }

    /** 「来週へ」は、日付も出し、押すと次の月曜に保存する */
    @Test
    fun nextWeekButton_savesNextMonday() {
        show()

        compose.onNodeWithText("来週へ・1/4(月)").performClick()
        compose.waitForIdle()

        assertEquals(
            listOf(TaskCall.Edit(TaskId("cleaning"), TaskEdit.Due(LocalDate(2027, 1, 4)))),
            repository.calls,
        )
    }

    /** 丸ボタンで完了にすると、一覧に戻って完了を頼む */
    @Test
    fun completionButton_closesWithCompletion() {
        show()

        compose.onNodeWithContentDescription("完了にする").performClick()
        compose.waitForIdle()

        assertEquals(listOf(DetailResult(completed = true)), closes)
    }

    /** ごみ箱を押すと、確認なしで閉じ、削除を一覧に頼む（U2） */
    @Test
    fun deleteButton_closesWithDelete() {
        show()

        compose.onNodeWithContentDescription("削除").performClick()
        compose.waitForIdle()

        assertEquals(listOf(DetailResult(delete = DeletedTask("大掃除", 0))), closes)
    }

    /** リストの欄を押すとシートが出て、選ぶとすぐ移す。詳細は閉じない */
    @Test
    fun listField_opensSheetAndMoves() {
        useTwoLists()
        show()

        compose.onNodeWithContentDescription("リストを移す。いまはマイタスク").performClick()
        compose.onNodeWithText("移すリストを選ぶ").assertIsDisplayed()
        compose.onNodeWithContentDescription("庭").performClick()
        compose.waitForIdle()

        assertEquals(listOf(TaskCall.Move(TaskId("cleaning"), null, TaskListId("garden"))), repository.calls)
        assertEquals(emptyList<DetailResult>(), closes)
        compose.onNodeWithText("移すリストを選ぶ").assertDoesNotExist()
    }

    /** シートでは、いまのリストに印を付ける。いまのリストを選んだら、何も送らずに閉じる */
    @Test
    fun currentList_isMarkedAndSendsNothing() {
        useTwoLists()
        show()

        compose.onNodeWithContentDescription("リストを移す。いまはマイタスク").performClick()
        compose.onNodeWithContentDescription("マイタスク、いまのリスト").performClick()
        compose.waitForIdle()

        assertEquals(emptyList<TaskCall>(), repository.calls)
        compose.onNodeWithText("移すリストを選ぶ").assertDoesNotExist()
    }

    private fun useTwoLists() {
        repository.snapshot.value = testSnapshot(
            testTask("cleaning", title = "大掃除", due = today).copy(notes = "窓と換気扇"),
            lists = listOf(TEST_LIST, TaskList(TaskListId("garden"), "庭")),
        )
    }

    private fun show() {
        val viewModel = TaskDetailViewModel(
            taskId = "cleaning",
            initialDrafts = emptyList(),
            repository = repository,
            dateSource = { DetailDate(today, TimeZone.UTC) },
        )
        compose.setContent {
            TodoTheme(dynamicColor = false) {
                TaskDetailRoute(
                    taskId = "cleaning",
                    drafts = emptyList(),
                    onClose = { closes += it },
                    viewModel = viewModel,
                )
            }
        }
    }
}
