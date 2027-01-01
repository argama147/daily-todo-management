package com.argama147.todo.shared.model

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class DueNotificationsTest {
    private val today = LocalDate(2026, 12, 17)
    private val tokyo = TimeZoneContext.System.get("Asia/Tokyo")
    private val field = TaskList(TaskListId("field"), "畑")
    private val shopping = TaskList(TaskListId("shopping"), "買い物")
    private val all = TaskFilterSets().selected

    /** 6つの区分がタブの順に1件ずつ出る。区分の境は期限別のタブと同じ（Q15、Q17） */
    @Test
    fun of_returnsOneNotificationPerCategory() {
        val notifications = notify(
            listOf(-1, 0, 1, 2, 3, 7, 8, 30, 31).map { days -> task("$days", daysFromToday = days) },
        )

        assertEquals(
            listOf(
                NotificationCategory.EXPIRED to listOf("-1"),
                NotificationCategory.TODAY to listOf("0"),
                NotificationCategory.TOMORROW to listOf("1"),
                NotificationCategory.DAY_AFTER_TOMORROW to listOf("2"),
                NotificationCategory.WITHIN_WEEK to listOf("3", "7"),
                NotificationCategory.BEYOND_WEEK to listOf("8", "30", "31"),
            ),
            notifications.map { it.category to it.titles },
        )
    }

    /** 期限なしと完了は通知しない。タスクのない区分も出さない */
    @Test
    fun of_skipsNoDeadlineCompletedAndEmptyCategories() {
        val notifications = notify(
            listOf(
                task("no-deadline", daysFromToday = null),
                task("done", daysFromToday = 0, completed = true),
                task("tomorrow", daysFromToday = 1),
            ),
        )

        assertEquals(listOf(NotificationCategory.TOMORROW), notifications.map { it.category })
        assertEquals(emptyList(), notify(emptyList()))
    }

    /** タイトルは先頭5件まで。件数は全部を数え、順番は画面と同じ */
    @Test
    fun of_limitsTitlesButCountsAll() {
        val notification = notify((1..7).map { task("t$it", daysFromToday = 0) }.reversed()).single()

        assertEquals(7, notification.count)
        assertEquals(listOf("t1", "t2", "t3", "t4", "t5"), notification.titles)
    }

    /** フィルターセットで出さないリストは、期限切れも含めて通知しない。何日も前の期限切れは数える（Q18） */
    @Test
    fun of_targetsOnlyListsInFilterSet() {
        val tasks = listOf(
            task("field-old", daysFromToday = -400),
            task("shopping-old", daysFromToday = -400, list = shopping),
            task("shopping-today", daysFromToday = 0, list = shopping),
        )
        val fieldOnly = all.withLists(listOf(shopping.id), included = false)

        val notification = notify(tasks, fieldOnly).single()

        assertEquals(NotificationCategory.EXPIRED, notification.category)
        assertEquals(listOf("field-old"), notification.titles)
    }

    /** 「一週間より先」は2つのタブにまたがるので、タスクのある近いほうのタブを開く */
    @Test
    fun tab_isNearestTabWithTasks() {
        assertEquals(
            DueCategory.WITHIN_MONTH,
            notify(listOf(task("far", daysFromToday = 40), task("near", daysFromToday = 10))).single().tab,
        )
        assertEquals(DueCategory.LONG_TERM, notify(listOf(task("far", daysFromToday = 40))).single().tab)
        assertEquals(DueCategory.EXPIRED, notify(listOf(task("old", daysFromToday = -1))).single().tab)
    }

    private fun notify(tasks: List<Task>, filterSet: TaskFilterSet = all): List<DueNotification> =
        DueNotifications.of(listOf(field, shopping), tasks, filterSet, today, tokyo)

    private fun task(id: String, daysFromToday: Int?, list: TaskList = field, completed: Boolean = false) = Task(
        id = TaskId(id),
        listId = list.id,
        title = id,
        notes = null,
        status = if (completed) TaskStatus.COMPLETED else TaskStatus.NEEDS_ACTION,
        due = daysFromToday?.let { today.plus(DatePeriod(days = it)) },
        completedAt = if (completed) Instant.parse("2026-12-17T01:00:00Z") else null,
        parentId = null,
        position = id,
        updatedAt = Instant.parse("2026-12-17T00:00:00Z"),
    )
}
