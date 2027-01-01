package com.argama147.todaytodo.feature.tasks

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.argama147.todaytodo.core.designsystem.TodoTheme
import com.argama147.todaytodo.core.testing.TEST_LIST
import com.argama147.todaytodo.core.testing.testTask
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.ListSortOrder
import com.argama147.todo.shared.model.TaskId
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.datetime.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Snackbar の言葉と、出している時間を確かめる。 */
@RunWith(RobolectricTestRunner::class)
class MessageEffectTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val completed = TasksMessage.Completed(TaskId("milk"))
    private val failed = TasksMessage.OperationFailed(TaskAction.COMPLETE, AppError.Network)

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

        assertEquals(listOf("setCompleted milk false"), calls)
    }

    @Test
    fun completed_light() = capture("tasks_message_completed_light.png", completed, darkTheme = false)

    @Test
    fun completed_dark() = capture("tasks_message_completed_dark.png", completed, darkTheme = true)

    /** 操作の失敗は、理由と次にすることを伝える（W13） */
    @Test
    fun failed_light() = capture("tasks_message_failed_light.png", failed, darkTheme = false)

    @Test
    fun failed_dark() = capture("tasks_message_failed_dark.png", failed, darkTheme = true)

    private fun capture(name: String, message: TasksMessage, darkTheme: Boolean) {
        show(message, darkTheme)
        compose.onRoot().captureRoboImage(
            name,
            roborazziOptions = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.5)),
        )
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
            setCompleted = { id, completed -> calls += "setCompleted ${id.value} $completed" },
            messageShown = { calls += "messageShown" },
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
