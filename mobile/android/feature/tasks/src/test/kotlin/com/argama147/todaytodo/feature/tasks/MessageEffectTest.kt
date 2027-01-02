package com.argama147.todaytodo.feature.tasks

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.argama147.todaytodo.core.designsystem.TodoTheme
import com.argama147.todaytodo.core.testing.TEST_LIST
import com.argama147.todaytodo.core.testing.testTask
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.ListSortOrder
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskId
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Snackbar の言葉と、出している時間を確かめる。 */
@RunWith(RobolectricTestRunner::class)
class MessageEffectTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val completed = TasksMessage.Completed(TaskId("milk"), "牛乳と卵を買う")
    private val reopened = TasksMessage.Reopened(TaskId("trash"), "ごみを出す", DueCategory.TODAY)
    private val reopenedInList = TasksMessage.Reopened(TaskId("trash"), "ごみを出す", destination = null)
    private val longTitle = TasksMessage.Completed(TaskId("minutes"), "年末の打ち合わせの議事録をまとめて、来週の会議の資料も作る")
    private val failed = TasksMessage.OperationFailed(TaskAction.COMPLETE, AppError.Network)
    private val deleted = TasksMessage.Deleted(TaskId("milk"), "牛乳と卵を買う", subtaskCount = 0)
    private val deletedWithSubtasks = TasksMessage.Deleted(TaskId("cleaning"), "大掃除", subtaskCount = 2)

    /** 完了の「元に戻す」は、5秒で消える（L3） */
    @Test
    fun completed_disappearsAfterFiveSeconds() {
        show(completed)

        compose.mainClock.advanceTimeBy(4_500)
        assertEquals(emptyList<String>(), calls)

        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(listOf("messageShown"), calls)
    }

    @Test
    fun undo_reopensTask() {
        show(completed)

        compose.onNodeWithText("元に戻す").performClick()
        compose.mainClock.advanceTimeBy(500)

        assertEquals(listOf("undoCompleted milk"), calls)
    }

    /** 完了は、タスク名と行き先を出す（L6） */
    @Test
    fun completed_showsTitleAndDestination() {
        show(completed)

        compose.onNodeWithText("「牛乳と卵を買う」を「完了」に移しました").assertIsDisplayed()
    }

    /** 長いタスク名は20文字で縮め、行き先の「完了」まで出す */
    @Test
    fun completed_longTitleKeepsDestination() {
        show(longTitle)

        compose.onNodeWithText("「年末の打ち合わせの議事録をまとめて、来週…」を「完了」に移しました").assertIsDisplayed()
    }

    /** 取り消しは戻り先を出し、「元に戻す」は出さず、5秒で消える（L7） */
    @Test
    fun reopened_showsDestinationWithoutUndoAndDisappears() {
        show(reopened)

        compose.onNodeWithText("「ごみを出す」を「本日」に戻しました").assertIsDisplayed()
        compose.onNodeWithText("元に戻す").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(4_500)
        assertEquals(emptyList<String>(), calls)
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(listOf("messageShown"), calls)
    }

    @Test
    fun reopened_byListSaysUncompleted() {
        show(reopenedInList)

        compose.onNodeWithText("「ごみを出す」を未完了に戻しました").assertIsDisplayed()
    }

    /** 削除は、タスク名を出す。サブタスクがあれば、その数も出す（U2） */
    @Test
    fun deleted_showsTitleAndSubtaskCount() {
        show(deleted)
        compose.onNodeWithText("「牛乳と卵を買う」を削除しました").assertIsDisplayed()
    }

    @Test
    fun deletedWithSubtasks_showsCount() {
        show(deletedWithSubtasks)
        compose.onNodeWithText("「大掃除」とサブタスク2件を削除しました").assertIsDisplayed()
    }

    /** 削除の「元に戻す」は、画面では5秒を数えない。消すのは、元に戻せなくなったときの ViewModel（U2） */
    @Test
    fun deleted_staysPastFiveSecondsAndUndoes() {
        show(deleted)

        compose.mainClock.advanceTimeBy(10_000)
        assertEquals(emptyList<String>(), calls)
        compose.onNodeWithText("元に戻す").performClick()
        compose.mainClock.advanceTimeBy(500)

        assertEquals(listOf("undoDeleted milk"), calls)
    }

    /** 削除の失敗は、理由を添えて伝える。ボタンはない（U2） */
    @Test
    fun deleteFailed_showsReasonWithoutButton() {
        show(TasksMessage.OperationFailed(TaskAction.DELETE, AppError.Network))

        compose.onNodeWithText("削除できませんでした。電波の届くところで、もう一度試してください").assertIsDisplayed()
        compose.onNodeWithText("元に戻す").assertDoesNotExist()
    }

    @Test
    fun moveListFailed_showsReasonWithoutButton() {
        show(TasksMessage.OperationFailed(TaskAction.MOVE_LIST, AppError.Network))

        compose.onNodeWithText("リストを移せませんでした。電波の届くところで、もう一度試してください").assertIsDisplayed()
        compose.onNodeWithText("入力に戻る").assertDoesNotExist()
    }

    @Test
    fun dueFailed_showsReason() {
        show(TasksMessage.OperationFailed(TaskAction.CHANGE_DUE, AppError.Network))

        compose.onNodeWithText("期限を変えられませんでした。電波の届くところで、もう一度試してください").assertIsDisplayed()
    }

    @Test
    fun revertFailed_showsReason() {
        show(TasksMessage.OperationFailed(TaskAction.REVERT, AppError.Network))

        compose.onNodeWithText("元に戻せませんでした。電波の届くところで、もう一度試してください").assertIsDisplayed()
    }

    @Test
    fun deleted_light() = capture("tasks_message_deleted_light.png", deletedWithSubtasks, darkTheme = false)

    @Test
    fun deleted_dark() = capture("tasks_message_deleted_dark.png", deletedWithSubtasks, darkTheme = true)

    @Test
    fun completed_light() = capture("tasks_message_completed_light.png", completed, darkTheme = false)

    @Test
    fun completed_dark() = capture("tasks_message_completed_dark.png", completed, darkTheme = true)

    @Test
    fun completedLongTitle_light() = capture("tasks_message_completed_long_light.png", longTitle, darkTheme = false)

    @Test
    fun completedLongTitle_dark() = capture("tasks_message_completed_long_dark.png", longTitle, darkTheme = true)

    @Test
    fun reopened_light() = capture("tasks_message_reopened_light.png", reopened, darkTheme = false)

    @Test
    fun reopened_dark() = capture("tasks_message_reopened_dark.png", reopened, darkTheme = true)

    /** 操作の失敗は、理由と次にすることを伝える（W13） */
    @Test
    fun failed_light() = capture("tasks_message_failed_light.png", failed, darkTheme = false)

    @Test
    fun failed_dark() = capture("tasks_message_failed_dark.png", failed, darkTheme = true)

    private val added = TasksMessage.Added(TaskId("new"), AddedPlace.Category(DueCategory.TODAY))

    /** 追加した直後。置いた所を伝え、「開く」を出す */
    @Test
    fun added_light() = capture("tasks_message_added_light.png", added, darkTheme = false)

    @Test
    fun added_dark() = capture("tasks_message_added_dark.png", added, darkTheme = true)

    /** 追加の失敗。言葉と「入力に戻る」と × が重ならずに読める */
    @Test
    fun addFailed_light() = capture("tasks_message_add_failed_light.png", addFailed, darkTheme = false)

    @Test
    fun addFailed_dark() = capture("tasks_message_add_failed_dark.png", addFailed, darkTheme = true)

    /** 幅 360dp でも、言葉と「入力に戻る」と × が重ならない */
    @Test
    @Config(qualifiers = "+w360dp")
    fun addFailedNarrow_light() = capture("tasks_message_add_failed_narrow_light.png", addFailed, darkTheme = false)

    @Test
    @Config(qualifiers = "+w360dp")
    fun addFailedNarrow_dark() = capture("tasks_message_add_failed_narrow_dark.png", addFailed, darkTheme = true)

    private fun capture(name: String, message: TasksMessage, darkTheme: Boolean) {
        show(message, darkTheme)
        compose.onRoot().captureRoboImage(
            name,
            roborazziOptions = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.5)),
        )
    }

    /** 戻るときの保存に失敗したら、理由を出し、「入力に戻る」で入力した文字のまま詳細を開き直す（U1） */
    @Test
    fun editFailed_offersBackToInput() {
        val edit = TaskEdit.Title("牛乳と卵を買う（2本）")
        show(TasksMessage.EditFailed(TaskId("milk"), "牛乳と卵を買う", listOf(edit), AppError.Network))

        compose.onNodeWithText("「牛乳と卵を買う」を保存できませんでした。電波の届くところで、もう一度試してください").assertIsDisplayed()
        compose.onNodeWithText("入力に戻る").performClick()
        compose.mainClock.advanceTimeBy(500)

        assertEquals(listOf("reopenDetail milk $edit"), calls)
    }

    private val newTask = NewTask("牛乳を買う", "2本", LocalDate(2026, 12, 26), TEST_LIST.id)
    private val addFailed = TasksMessage.AddFailed(newTask, AppError.Network, number = 1)

    /** 追加の失敗は、10秒たっても残り、「入力に戻る」で入力した中身のままシートを開き直す（U3） */
    @Test
    fun addFailed_staysUntilBackToInput() {
        show(addFailed)

        compose.onNodeWithText("追加できませんでした。電波の届くところで、もう一度試してください").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(10_000)
        assertEquals(emptyList<String>(), calls)
        compose.onNodeWithText("入力に戻る").performClick()
        compose.mainClock.advanceTimeBy(500)

        assertEquals(listOf("reopenAdd $newTask"), calls)
    }

    /** 追加の失敗は、「閉じる」（×）を押すまで残る。押したら、シートは開かず、通知だけが消える */
    @Test
    fun addFailed_dismissButtonClosesOnly() {
        show(addFailed)

        compose.mainClock.advanceTimeBy(10_000)
        compose.onNodeWithContentDescription("閉じる").performClick()
        compose.mainClock.advanceTimeBy(500)

        assertEquals(listOf("messageShown"), calls)
    }

    /** 追加が NotFound で失敗したときは、リストがなくなったことを伝える。タスクが消えたときの言葉は使わない */
    @Test
    fun addFailed_notFoundSaysListIsGone() {
        show(TasksMessage.AddFailed(newTask, AppError.NotFound, number = 1))

        compose.onNodeWithText("追加できませんでした。リストが見つかりません。ほかのリストを選んでください").assertIsDisplayed()
    }

    /** 「追加しました」は、置いた所を伝えて、5秒で消える */
    @Test
    fun added_showsPlaceAndDisappearsAfterFiveSeconds() {
        show(TasksMessage.Added(TaskId("new"), AddedPlace.Category(DueCategory.TODAY)))

        compose.onNodeWithText("「本日」に追加しました").assertIsDisplayed()
        compose.mainClock.advanceTimeBy(4_500)
        assertEquals(emptyList<String>(), calls)
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(listOf("messageShown"), calls)
    }

    /** 「開く」で、追加したタスクの詳細を開く。通知は閉じる */
    @Test
    fun added_openButtonOpensTask() {
        show(TasksMessage.Added(TaskId("new"), AddedPlace.ListName("家のこと")))

        compose.onNodeWithText("「家のこと」に追加しました").assertIsDisplayed()
        compose.onNodeWithText("開く").performClick()
        compose.mainClock.advanceTimeBy(500)

        assertEquals(listOf("messageShown", "openTask new"), calls)
    }

    /** 時間で消えるので、時計は手で進める */
    private fun show(message: TasksMessage, darkTheme: Boolean = false) {
        val card = TaskCardState(testTask("牛乳と卵を買う"))
        val tab = ListTab(TEST_LIST, ListSortOrder.MANUAL, active = listOf(card), completed = emptyList())
        val state = TasksUiState.Content(
            TasksTabs.ByList(listOf(tab), TEST_LIST.id),
            today = LocalDate(2026, 12, 25),
            message = message,
        )
        val actions = TasksActions(
            undoCompleted = { id -> calls += "undoCompleted ${id.value}" },
            undoDeleted = { id -> calls += "undoDeleted ${id.value}" },
            messageShown = { calls += "messageShown" },
            reopenDetail = { id, edits -> calls += "reopenDetail ${id.value} ${edits.single()}" },
            reopenAdd = { calls += "reopenAdd $it" },
            openTask = { calls += "openTask ${it.value}" },
        )
        compose.mainClock.autoAdvance = false
        compose.setContent {
            TodoTheme(darkTheme = darkTheme, dynamicColor = false) { TasksScreen(state, actions) }
        }
        compose.mainClock.advanceTimeBy(APPEAR_MILLIS)
    }

    private companion object {
        /** Snackbar が出終わるまで */
        const val APPEAR_MILLIS = 400L
    }
}
