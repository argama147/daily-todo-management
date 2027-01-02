package com.argama147.todaytodo.feature.tasks

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import com.argama147.todaytodo.core.designsystem.TodoTheme
import com.argama147.todaytodo.core.testing.testTask
import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.ListSortOrder
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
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
            completedCard("ごみを出す", "家のこと"),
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
        TasksUiState.Content(emptyDueTabs.copy(nothingForToday = true), today),
    )

    @Test
    fun loading() = capture(
        "tasks_due_loading",
        TasksUiState.Loading(emptyDueTabs),
    )

    @Test
    fun failed() = capture(
        "tasks_due_failed",
        TasksUiState.Failed(emptyDueTabs),
    )

    /** 手動順。サブタスクは字下げし、完了したタスクは畳む */
    @Test
    fun listManualOrder() = capture("tasks_list_manual", listContent(house, shopping, longName))

    @Test
    fun listEmpty() = capture("tasks_list_empty", listContent(shopping.copy(active = emptyList()), house))

    @Test
    fun listNoLists() = capture("tasks_list_no_lists", listContent())

    /** リストが分かるまでは、タブを出さない */
    @Test
    fun listLoading() = capture("tasks_list_loading", TasksUiState.Loading(TasksTabs.ByList()))

    /** 期限順で、「完了」を開いたところ */
    @Test
    fun listCompletedOpen() = captureContent("tasks_list_completed_open") {
        Surface {
            ListPage(
                house.copy(sortOrder = ListSortOrder.DUE_DATE, active = house.active.take(2)),
                today,
                TasksActions(),
                completedInitiallyOpen = true,
            )
        }
    }

    /** 右下の＋。追加の応答を待っている仮のカード（「追加しています」）は、先頭に出る */
    @Test
    fun addButtonWithPendingCard() {
        val base = content(DueCategory.TODAY)
        val tabs = (base.tabs as TasksTabs.ByDue).let { due ->
            due.copy(
                tabs = due.tabs.map { tab ->
                    if (tab.category != DueCategory.TODAY) {
                        tab
                    } else {
                        tab.copy(cards = listOf(card("パンを買う", "買い物").copy(pending = true)) + tab.cards)
                    }
                },
            )
        }
        capture("tasks_due_adding", base.copy(tabs = tabs, addLists = addLists))
    }

    /** リスト別にも、＋が出る */
    @Test
    fun listWithAddButton() =
        capture("tasks_list_add_button", listContent(house, shopping).copy(addLists = addLists))

    private val addLists = listOf(TaskList(TaskListId("家のこと"), "家のこと"), TaskList(TaskListId("買い物"), "買い物"))

    private val emptyDueTabs = TasksTabs.ByDue(DueCategory.entries.map { DueTab(it) }, DueCategory.TODAY)

    private fun content(tab: DueCategory) = TasksUiState.Content(
        TasksTabs.ByDue(
            tabs = DueCategory.entries.map { category ->
                val label = category.takeUnless { it == DueCategory.TODAY || it == DueCategory.COMPLETED_TODAY }
                DueTab(category, tasks[category].orEmpty().map { it.copy(dueLabel = label) })
            },
            initialTab = tab,
        ),
        today,
    )

    private val house = listTab(
        "家のこと",
        active = listOf(
            card("再配達を頼む", due = LocalDate(2026, 12, 23)).copy(dueLabel = DueCategory.EXPIRED),
            card("玄関の電球を替える").copy(dueLabel = DueCategory.TODAY),
            card("大掃除", due = LocalDate(2026, 12, 29), notes = "終わらなければ年明けに回す")
                .copy(dueLabel = DueCategory.WITHIN_WEEK),
            card("換気扇を洗う", due = LocalDate(2026, 12, 28)).copy(dueLabel = DueCategory.WITHIN_WEEK, depth = 1),
            card("窓をふく", due = LocalDate(2026, 12, 26)).copy(dueLabel = DueCategory.TOMORROW, depth = 1),
            card("本棚を片づける", due = null),
        ),
        completed = listOf(
            completedCard("ごみを出す", completedOn = today),
            completedCard("加湿器を掃除する", completedOn = LocalDate(2026, 12, 22)),
        ),
    )

    private val shopping = listTab("買い物", active = listOf(card("牛乳と卵を買う")))

    private val longName = listTab("とても長い名前のリストを作ったときに、ほかのタブが遠くならないかを確かめるためのリスト")

    private fun listContent(vararg tabs: ListTab) =
        TasksUiState.Content(TasksTabs.ByList(tabs.toList(), tabs.firstOrNull()?.list?.id), today)

    private fun listTab(
        title: String,
        active: List<TaskCardState> = emptyList(),
        completed: List<TaskCardState> = emptyList(),
    ) = ListTab(TaskList(TaskListId(title), title), ListSortOrder.MANUAL, active, completed)

    private fun card(
        title: String,
        listTitle: String? = null,
        due: LocalDate? = today,
        notes: String? = null,
    ): TaskCardState {
        val task: Task = testTask("$listTitle/$title", title = title, due = due).copy(notes = notes)
        return TaskCardState(task, listTitle)
    }

    private fun completedCard(title: String, listTitle: String? = null, completedOn: LocalDate? = null): TaskCardState {
        val card = card(title, listTitle)
        return card.copy(task = card.task.copy(status = TaskStatus.COMPLETED), completedOn = completedOn)
    }

    private fun capture(name: String, state: TasksUiState) = captureContent(name) { TasksScreen(state, TasksActions()) }

    private fun captureContent(name: String, content: @Composable () -> Unit) {
        // 画面全体の画像は大きいので、半分の大きさで残す
        val options = RoborazziOptions(recordOptions = RoborazziOptions.RecordOptions(resizeScale = 0.5))
        for (darkTheme in listOf(false, true)) {
            captureRoboImage("${name}_${if (darkTheme) "dark" else "light"}.png", roborazziOptions = options) {
                TodoTheme(darkTheme = darkTheme, dynamicColor = false, content = content)
            }
        }
    }
}
