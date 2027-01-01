package com.argama147.todaytodo.feature.tasks

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.argama147.todaytodo.core.designsystem.TodoTheme
import com.argama147.todaytodo.core.testing.TEST_LIST
import com.argama147.todaytodo.core.testing.testTask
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

/** 指の動きで決まる操作を確かめる。 */
@RunWith(RobolectricTestRunner::class)
class ListPageTest {
    @get:Rule
    val compose = createComposeRule()

    private val moves = mutableListOf<Pair<TaskId, TaskId?>>()
    private var refreshCount = 0
    private val opened = mutableListOf<TaskId>()
    private val completions = mutableListOf<Pair<TaskId, Boolean>>()

    /** 画面に収まらず、送れる長さにする */
    private val cards = listOf(
        card("大掃除"),
        card("換気扇を洗う", parent = "大掃除"),
        card("図書館の本を返す"),
        card("電球を替える"),
    ) + List(20) { card("その後の用事$it") }

    /** 長押しでつかんで隣を過ぎると、放した所の1つ前のタスクが届く */
    @Test
    fun dragDown_reportsPreviousTask() {
        show()

        drag("図書館の本を返す", rows = 1f)

        assertEquals(listOf(TaskId("図書館の本を返す") to TaskId("電球を替える")), moves)
        assertEquals(0, refreshCount)
    }

    /** 下の端で止めておくと、一覧が送られて先へ進む */
    @Test
    fun holdAtBottomEdge_scrollsList() {
        show()

        startDrag("図書館の本を返す", rows = 10f)
        compose.mainClock.advanceTimeBy(5_000)
        list().performTouchInput { up() }
        compose.mainClock.advanceTimeBy(FRAME_MILLIS)

        assertEquals(listOf(TaskId("図書館の本を返す") to TaskId("その後の用事19")), moves)
    }

    /** 先頭まで動かすと、1つ前のタスクはない。サブタスクのある親は、まとめて越える */
    @Test
    fun dragToTop_reportsNull() {
        show()

        drag("電球を替える", rows = -3f)

        assertEquals(listOf(TaskId("電球を替える") to null), moves)
    }

    /** 元の場所で放したときと、期限順のときは、何も起きない */
    @Test
    fun dropAtSamePlace_doesNothing() {
        show()

        drag("図書館の本を返す", rows = 0.2f)

        assertEquals(emptyList<Any>(), moves)
    }

    @Test
    fun dueDateOrder_cannotDrag() {
        show(sortOrder = ListSortOrder.DUE_DATE)

        drag("図書館の本を返す", rows = 1f)

        assertEquals(emptyList<Any>(), moves)
    }

    @Test
    fun completionButton_reportsCompleted() {
        show()

        compose.onNodeWithContentDescription("電球を替えるを完了にする").performClick()

        assertEquals(listOf(TaskId("電球を替える") to true), completions)
    }

    /** カードをタップすると、詳細を開く。丸ボタンは完了にするだけで、開かない */
    @Test
    fun tapCard_opensDetail() {
        show()

        compose.onNodeWithText("図書館の本を返す").performClick()

        assertEquals(listOf(TaskId("図書館の本を返す")), opened)
        assertEquals(emptyList<Any>(), completions)
    }

    @Test
    fun completionButton_doesNotOpenDetail() {
        show()

        compose.onNodeWithContentDescription("電球を替えるを完了にする").performClick()

        assertEquals(emptyList<TaskId>(), opened)
    }

    /** 長押しでつかんで動かしても、詳細は開かない */
    @Test
    fun dragCard_doesNotOpenDetail() {
        show()

        drag("図書館の本を返す", rows = 1f)

        assertEquals(emptyList<TaskId>(), opened)
    }

    /** サブタスクも一緒に浮く */
    @Test
    fun dragging_light() = captureDragging("tasks_list_dragging_light.png", darkTheme = false)

    @Test
    fun dragging_dark() = captureDragging("tasks_list_dragging_dark.png", darkTheme = true)

    private fun captureDragging(name: String, darkTheme: Boolean) {
        show(darkTheme = darkTheme)
        startDrag("大掃除", rows = 0.4f)
        compose.onRoot().captureRoboImage(
            name,
            roborazziOptions = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.5)),
        )
        list().performTouchInput { up() }
    }

    private fun show(sortOrder: ListSortOrder = ListSortOrder.MANUAL, darkTheme: Boolean = false) {
        val tab = ListTab(TEST_LIST, sortOrder, active = cards, completed = emptyList())
        val actions = TasksActions(
            setCompleted = { id, completed -> completions += id to completed },
            moveTask = { id, previousId -> moves += id to previousId },
            pullToRefresh = { refreshCount++ },
            openTask = { opened += it },
        )
        // 一覧の送り、引っ張って更新、横スワイプと取り合うので、画面ごと出す
        val state = TasksUiState.Content(TasksTabs.ByList(listOf(tab), tab.list.id), LocalDate(2026, 12, 25))
        compose.setContent {
            TodoTheme(darkTheme = darkTheme, dynamicColor = false) { TasksScreen(state, actions) }
        }
    }

    private fun drag(title: String, rows: Float) {
        startDrag(title, rows)
        list().performTouchInput { up() }
        compose.mainClock.advanceTimeBy(FRAME_MILLIS)
    }

    /** つかんで [rows] 行分だけ動かす。つかんでいる間は画面がずっと動くので、時計は手で進める */
    private fun startDrag(title: String, rows: Float) {
        val row = compose.onNodeWithText(title).getBoundsInRoot()
        val density = compose.density
        val y = with(density) { (row.top - list().getBoundsInRoot().top + 12.dp).toPx() }
        val distance = with(density) { ROW_HEIGHT.toPx() } * rows
        compose.mainClock.autoAdvance = false
        list().performTouchInput { down(Offset(centerX, y)) }
        compose.mainClock.advanceTimeBy(LONG_PRESS_MILLIS)
        repeat(STEPS) {
            list().performTouchInput { moveBy(Offset(0f, distance / STEPS)) }
            compose.mainClock.advanceTimeBy(FRAME_MILLIS)
        }
    }

    /** 横スワイプのページも番号で送れるので、その中にある一覧のほうを選ぶ */
    private fun list(): SemanticsNodeInteraction =
        compose.onNode(hasScrollToIndexAction() and !hasAnyDescendant(hasScrollToIndexAction()))

    private fun card(title: String, parent: String? = null) = TaskCardState(
        testTask(title).copy(parentId = parent?.let(::TaskId)),
        depth = if (parent == null) 0 else 1,
    )

    private companion object {
        /** 1行のカードの高さと、カードの間 */
        val ROW_HEIGHT = 56.dp
        const val STEPS = 20
        const val FRAME_MILLIS = 32L
        const val LONG_PRESS_MILLIS = 1_000L
    }
}
