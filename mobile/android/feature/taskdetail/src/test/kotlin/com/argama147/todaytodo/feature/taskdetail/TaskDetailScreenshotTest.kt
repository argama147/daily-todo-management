package com.argama147.todaytodo.feature.taskdetail

import androidx.compose.material3.Surface
import com.argama147.todaytodo.core.designsystem.TodoTheme
import com.argama147.todaytodo.core.testing.testTask
import com.argama147.todaytodo.feature.taskdetail.TaskDetailUiState.Content
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskStatus
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 詳細画面の見た目を、ライトとダークで確かめる。 */
@RunWith(RobolectricTestRunner::class)
class TaskDetailScreenshotTest {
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

    private fun content(
        task: Task,
        parent: RelatedTask? = null,
        subtasks: List<RelatedTask> = emptyList(),
        editing: TextEdit? = null,
        retained: List<TextEdit> = emptyList(),
        completedAt: LocalDateTime? = null,
    ) = Content(
        task = task,
        listTitle = "家のこと",
        today = today,
        nextWeek = LocalDate(2027, 1, 4),
        updatedAt = LocalDateTime(2026, 12, 28, 21, 40),
        completedAt = completedAt,
        parent = parent,
        subtasks = subtasks,
        editing = editing,
        retained = retained,
    )

    private fun capture(name: String, state: Content, datePickerOpen: Boolean = false) {
        for (dark in listOf(false, true)) {
            captureRoboImage(
                "${name}_${if (dark) "dark" else "light"}.png",
                roborazziOptions = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.5)),
            ) {
                TodoTheme(darkTheme = dark, dynamicColor = false) {
                    Surface {
                        TaskDetailScreen(state, TaskDetailActions(), datePickerInitiallyOpen = datePickerOpen)
                    }
                }
            }
        }
    }
}
