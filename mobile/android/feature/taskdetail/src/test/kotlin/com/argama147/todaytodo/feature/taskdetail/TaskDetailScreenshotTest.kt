package com.argama147.todaytodo.feature.taskdetail

import androidx.activity.ComponentActivity
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.argama147.todaytodo.core.designsystem.TodoTheme
import com.argama147.todaytodo.core.testing.testTask
import com.argama147.todaytodo.feature.taskdetail.TaskDetailUiState.Content
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.TaskStatus
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 詳細画面の見た目を、ライトとダークで確かめる。 */
@RunWith(RobolectricTestRunner::class)
class TaskDetailScreenshotTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val today = LocalDate(2026, 12, 29)

    private val cleaning = testTask("cleaning", title = "大掃除", due = today).copy(
        notes = "窓と換気扇と床。業者の見積もりは https://example.com/estimate を見る",
    )

    @Test
    fun normal() = capture("taskdetail_normal", content(cleaning))

    /** サブタスクには親が出る。親には、サブタスクの件数と期限が出る */
    @Test
    fun subtask() = capture(
        "taskdetail_subtask",
        content(
            testTask("fan", title = "換気扇を洗う", due = LocalDate(2027, 1, 4)),
            parent = RelatedTask("大掃除", today, completed = false),
        ),
    )

    @Test
    fun parent() = capture(
        "taskdetail_parent",
        content(
            cleaning,
            subtasks = listOf(
                RelatedTask("換気扇を洗う", LocalDate(2027, 1, 4), completed = false),
                RelatedTask("窓をふく", null, completed = true),
            ),
        ),
    )

    /** 期限が過ぎているときは赤で経過日数を出す。メモがなければ「メモを足す」 */
    @Test
    fun expiredWithoutNotes() = capture(
        "taskdetail_expired",
        content(testTask("bill", title = "交通費の領収書を提出する", due = LocalDate(2026, 12, 27))),
    )

    @Test
    fun completed() = capture(
        "taskdetail_completed",
        content(
            cleaning.copy(status = TaskStatus.COMPLETED),
            completedAt = LocalDateTime(2026, 12, 29, 21, 10),
        ),
    )

    @Test
    fun editingNotes() = capture(
        "taskdetail_editing_notes",
        content(cleaning, editing = TextEdit(TextField.NOTES, "窓と換気扇と床と玄関", original = cleaning.notes.orEmpty())),
    )

    @Test
    fun saveFailed() = capture(
        "taskdetail_save_failed",
        content(
            cleaning,
            editing = TextEdit(
                TextField.TITLE,
                "年末の大掃除",
                original = "大掃除",
                status = FieldStatus.Failed(AppError.Network),
            ),
        ),
    )

    /** 別の欄へ移った後に失敗したタイトルは、入力した文字と理由を出したまま残す。メモを直している */
    @Test
    fun retainedTitle() = capture(
        "taskdetail_retained_title",
        content(
            cleaning,
            editing = TextEdit(TextField.NOTES, "窓と換気扇と床", original = cleaning.notes.orEmpty()),
            retained = listOf(
                TextEdit(
                    TextField.TITLE,
                    "年末の大掃除",
                    original = "大掃除",
                    status = FieldStatus.Failed(AppError.Network),
                ),
            ),
        ),
    )

    @Test
    fun calendar() = capture("taskdetail_calendar", content(cleaning), datePickerOpen = true)

    /** リストを選ぶシートの中身。いまのリストに印が付く */
    @Test
    fun listSheet() = captureSheet("taskdetail_list_sheet", content(cleaning, subtasks = twoSubtasks))

    /** サブタスクを移すときは、親から外れることを伝える */
    @Test
    fun listSheetForSubtask() = captureSheet(
        "taskdetail_list_sheet_subtask",
        content(
            testTask("fan", title = "換気扇を洗う", due = LocalDate(2027, 1, 4)),
            parent = RelatedTask("大掃除", today, completed = false),
        ),
    )

    /** リストが21個あるとき。見出しは上に残り、行だけがスクロールし、いまのリスト（13番目）が見える */
    @Test
    fun listSheetManyLists() {
        val lists = (1..21).map { TaskList(TaskListId("list$it"), "リスト$it") }
        captureSheet(
            "taskdetail_list_sheet_many",
            content(cleaning.copy(listId = TaskListId("list13")), lists = lists),
        )
    }

    private val twoSubtasks = listOf(
        RelatedTask("換気扇を洗う", LocalDate(2027, 1, 4), completed = false),
        RelatedTask("窓をふく", null, completed = true),
    )

    private fun content(
        task: Task,
        parent: RelatedTask? = null,
        subtasks: List<RelatedTask> = emptyList(),
        editing: TextEdit? = null,
        retained: List<TextEdit> = emptyList(),
        completedAt: LocalDateTime? = null,
        lists: List<TaskList> = listOf(
            TaskList(TaskListId("work"), "仕事"),
            TaskList(task.listId, "家のこと"),
            TaskList(TaskListId("shopping"), "買い物"),
        ),
    ) = Content(
        task = task,
        listTitle = "家のこと",
        lists = lists,
        today = today,
        nextWeek = LocalDate(2027, 1, 4),
        updatedAt = LocalDateTime(2026, 12, 28, 21, 40),
        completedAt = completedAt,
        parent = parent,
        subtasks = subtasks,
        editing = editing,
        retained = retained,
    )

    /**
     * ライトとダークを撮る。入力欄のカーソルの点滅が撮る時刻で変わらないよう、
     * 時計を止めて、決まった数のフレームだけ進めてから撮る
     */
    private fun capture(name: String, state: Content, datePickerOpen: Boolean = false) {
        var dark by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            TodoTheme(darkTheme = dark, dynamicColor = false) {
                Surface {
                    TaskDetailScreen(state, TaskDetailActions(), datePickerInitiallyOpen = datePickerOpen)
                }
            }
        }
        for (isDark in listOf(false, true)) {
            dark = isDark
            Snapshot.sendApplyNotifications()
            // 色の切り替えの動きが終わるまで進める
            compose.mainClock.advanceTimeBy(SETTLE_MILLIS)
            compose.onRoot().captureRoboImage(
                "${name}_${if (isDark) "dark" else "light"}.png",
                roborazziOptions = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.5)),
            )
        }
    }

    private fun captureSheet(name: String, state: Content) {
        val options = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.5))
        var dark by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            TodoTheme(darkTheme = dark, dynamicColor = false) {
                Surface { ListSheetContent(state, onSelect = {}) }
            }
        }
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
