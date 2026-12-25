package com.argama147.todaytodo.feature.tasks

import com.argama147.todaytodo.core.designsystem.TodoTheme
import com.argama147.todaytodo.core.testing.testTask
import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskStatus
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 一覧画面の見た目を、ライトとダークで確かめる。 */
@RunWith(RobolectricTestRunner::class)
class TasksScreenshotTest {
    private val today = LocalDate(2026, 12, 25)

    private val tasks = mapOf(
        DueCategory.EXPIRED to listOf(
            card("交通費の領収書を提出する", "仕事", due = LocalDate(2026, 12, 20)),
            card("再配達を頼む", "家のこと", due = LocalDate(2026, 12, 23)),
        ),
        DueCategory.TODAY to listOf(
            card("週報を書く", "仕事", notes = "今週の進み具合と、来週の予定を3行で"),
            card("年末の打ち合わせの議事録をまとめて、来られなかった人にも共有する。資料の置き場所も書いておく", "仕事"),
            card("牛乳と卵を買う", "買い物", notes = "卵は10個入り\n牛乳は2本"),
            card("", "とても長い名前のリストを作ったときに、札が画面からはみ出さないかを確かめるためのリスト"),
        ),
        DueCategory.COMPLETED_TODAY to listOf(
            card("ごみを出す", "家のこと").let { it.copy(task = it.task.copy(status = TaskStatus.COMPLETED)) },
        ),
        DueCategory.TOMORROW to listOf(card("図書館の本を返す", "家のこと", due = LocalDate(2026, 12, 26))),
        DueCategory.WITHIN_WEEK to List(120) { card("$it", "仕事", due = LocalDate(2026, 12, 28)) },
    )

    @Test
    fun today() = capture("tasks_due_today", content(DueCategory.TODAY))

    @Test
    fun expired() = capture("tasks_due_expired", content(DueCategory.EXPIRED))

    @Test
    fun completed() = capture("tasks_due_completed", content(DueCategory.COMPLETED_TODAY))

    @Test
    fun tomorrow() = capture("tasks_due_tomorrow", content(DueCategory.TOMORROW))

    /** 右のほうのタブを開いたとき、タブが見える所まで動く。件数は「99+」 */
    @Test
    fun withinWeek() = capture("tasks_due_within_week", content(DueCategory.WITHIN_WEEK))

    @Test
    fun staleAndTruncated() = capture(
        "tasks_due_stale",
        content(DueCategory.TODAY).copy(staleSince = LocalDateTime(2026, 12, 24, 21, 5), truncated = true),
    )

    @Test
    fun nothingForToday() = capture(
        "tasks_due_empty",
        TasksUiState.Content(
            tabs = DueCategory.entries.map { DueTab(it) },
            initialTab = DueCategory.TODAY,
            cards = DueCategory.entries.associateWith { emptyList() },
            today = today,
            nothingForToday = true,
        ),
    )

    @Test
    fun loading() = capture(
        "tasks_due_loading",
        TasksUiState.Loading(DueCategory.entries.map { DueTab(it) }, DueCategory.TODAY),
    )

    @Test
    fun failed() = capture(
        "tasks_due_failed",
        TasksUiState.Failed(DueCategory.entries.map { DueTab(it) }, DueCategory.TODAY),
    )

    private fun content(tab: DueCategory) = TasksUiState.Content(
        tabs = DueCategory.entries.map { DueTab(it, tasks[it].orEmpty().size) },
        initialTab = tab,
        cards = DueCategory.entries.associateWith { tasks[it].orEmpty() },
        today = today,
        nothingForToday = false,
    )

    private fun card(title: String, listTitle: String, due: LocalDate = today, notes: String? = null): TaskCardState {
        val task: Task = testTask("$listTitle/$title", title = title, due = due).copy(notes = notes)
        return TaskCardState(task, listTitle)
    }

    private fun capture(name: String, state: TasksUiState) {
        // 画面全体の画像は大きいので、半分の大きさで残す
        val options = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.5))
        for (darkTheme in listOf(false, true)) {
            captureRoboImage("${name}_${if (darkTheme) "dark" else "light"}.png", roborazziOptions = options) {
                TodoTheme(darkTheme = darkTheme, dynamicColor = false) { TasksScreen(state, TasksActions()) }
            }
        }
    }
}
