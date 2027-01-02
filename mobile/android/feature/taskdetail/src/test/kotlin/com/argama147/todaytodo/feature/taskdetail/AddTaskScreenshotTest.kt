package com.argama147.todaytodo.feature.taskdetail

import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.findViewTreeOnBackPressedDispatcherOwner
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import com.argama147.todaytodo.core.designsystem.TodoTheme
import com.argama147.todaytodo.core.testing.FakeSettingsRepository
import com.argama147.todaytodo.core.testing.FakeTaskRepository
import com.argama147.todaytodo.core.testing.TEST_LIST
import com.argama147.todaytodo.core.testing.testSnapshot
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 追加のシートの中身の見た目を、ライトとダークで確かめる。 */
@RunWith(RobolectricTestRunner::class)
class AddTaskScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val today = LocalDate(2026, 12, 29)
    private val home = TaskList(TaskListId("home"), "家のこと")

    /** 期限別の本日から開いたとき。空のうちは「追加」を押せない */
    @Test
    fun fromToday() = capture("add_from_today", AddTaskInput(due = today, listId = home.id))

    /** 一週間のタブから開いたとき。3日後の日付が「日付を選ぶ」の代わりに出る */
    @Test
    fun fromWithinWeek() = capture(
        "add_from_within_week",
        AddTaskInput(title = "年賀状を書く", notes = "住所録を先に確かめる", due = LocalDate(2027, 1, 1), listId = home.id),
    )

    /** リスト別から開いたとき。期限はなし */
    @Test
    fun fromList() = capture("add_from_list", AddTaskInput(title = "電球を買う", due = null, listId = home.id))

    /** リストが21個あるとき。見出しは上に残り、行だけがスクロールし、いまのリスト（13番目）が見える */
    @Test
    fun listSheetManyLists() {
        val lists = (1..21).map { TaskList(TaskListId("list$it"), "リスト$it") }
        captureContent("add_list_sheet_many") {
            ListChoiceContent(
                title = "追加するリスト",
                note = null,
                lists = lists,
                currentId = TaskListId("list13"),
                onSelect = {},
            )
        }
    }

    /** 書きかけで閉じようとしたときの確認。ウィンドウが別なので、ダイアログだけを撮る */
    @Test
    fun discardConfirm() {
        var dark by mutableStateOf(false)
        val repository = FakeTaskRepository(testSnapshot(lists = listOf(TEST_LIST)))
        val viewModel = AddTaskViewModel(repository, FakeSettingsRepository()) { DetailDate(today, TimeZone.UTC) }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            TodoTheme(darkTheme = dark, dynamicColor = false) {
                AddTaskSheet(
                    AddTaskInput(title = "年賀状を書く", due = today, listId = TEST_LIST.id),
                    onSubmit = {},
                    onClose = {},
                    viewModel = viewModel,
                )
            }
        }
        compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
        val view = compose.onNodeWithText("年賀状を書く").fetchSemanticsNode().root as View
        compose.runOnIdle { view.findViewTreeOnBackPressedDispatcherOwner()!!.onBackPressedDispatcher.onBackPressed() }
        compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
        val options = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.5))
        for (isDark in listOf(false, true)) {
            dark = isDark
            Snapshot.sendApplyNotifications()
            compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
            compose.onNode(isDialog()).captureRoboImage(
                "add_discard_confirm_${if (isDark) "dark" else "light"}.png",
                roborazziOptions = options,
            )
        }
    }

    private fun capture(name: String, input: AddTaskInput) = captureContent(name) {
        AddTaskForm(
            input = input,
            list = home,
            today = today,
            onInputChange = {},
            onSubmit = {},
            onPickDate = {},
            onPickList = {},
        )
    }

    /** 入力欄のカーソルの点滅が撮る時刻で変わらないよう、時計を止めて、決まった数のフレームだけ進めてから撮る */
    private fun captureContent(name: String, content: @Composable () -> Unit) {
        val options = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.5))
        var dark by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        compose.setContent { TodoTheme(darkTheme = dark, dynamicColor = false) { Surface(content = content) } }
        for (isDark in listOf(false, true)) {
            dark = isDark
            Snapshot.sendApplyNotifications()
            compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
            compose.onRoot().captureRoboImage(
                "${name}_${if (isDark) "dark" else "light"}.png",
                roborazziOptions = options,
            )
        }
    }

    private companion object {
        const val SETTLE_MILLIS = 400L
    }
}
