package com.argama147.todo.shared.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

/** 並び順と件数を確かめる。区分の境は CategorizeFixtureTest（jvmTest）で共通テストケースを回す。 */
class TaskCategorizerTest {
    private val today = LocalDate(2026, 12, 17)
    private val tokyo = TimeZoneContext.System.get("Asia/Tokyo")
    private val field = TaskList(TaskListId("field"), "畑")
    private val shopping = TaskList(TaskListId("shopping"), "買い物")

    // --- 期限別 ---

    /** タスクがなくても、9区分がタブの順にそろう */
    @Test
    fun groupByDue_returnsAllCategoriesInTabOrder() {
        val groups = groupByDue(lists = listOf(field), tasks = emptyList())

        assertEquals(DueCategory.entries.toList(), groups.map { it.category })
        assertEquals(List(9) { 0 }, groups.map { it.count })
    }

    /** 一週間・一ヶ月・一ヶ月以上は期限の昇順。同じ期限ならリストの順と手動順（W6） */
    @Test
    fun groupByDue_sortsLaterCategoriesByDueDate() {
        val tasks = listOf(
            task("shopping-20", shopping, due = LocalDate(2026, 12, 20), position = "0"),
            task("field-22", field, due = LocalDate(2026, 12, 22), position = "0"),
            task("field-20-second", field, due = LocalDate(2026, 12, 20), position = "2"),
            task("field-20-first", field, due = LocalDate(2026, 12, 20), position = "1"),
            task("month-late", field, due = LocalDate(2027, 1, 10), position = "3"),
            task("month-early", field, due = LocalDate(2026, 12, 30), position = "4"),
            task("long-late", field, due = LocalDate(2028, 1, 1), position = "5"),
            task("long-early", field, due = LocalDate(2027, 6, 1), position = "6"),
        )

        val groups = groupByDue(listOf(field, shopping), tasks)

        assertEquals(
            listOf("field-20-first", "field-20-second", "shopping-20", "field-22"),
            groups.idsOf(DueCategory.WITHIN_WEEK),
        )
        assertEquals(listOf("month-early", "month-late"), groups.idsOf(DueCategory.WITHIN_MONTH))
        assertEquals(listOf("long-early", "long-late"), groups.idsOf(DueCategory.LONG_TERM))
    }

    /** 期限切れは期限の順にせず、リストの順と手動順にする（W6）。サブタスクも1件として数える */
    @Test
    fun groupByDue_keepsListAndManualOrderInOtherCategories() {
        val tasks = listOf(
            task("shopping", shopping, due = LocalDate(2026, 12, 1), position = "0"),
            task("field-second", field, due = LocalDate(2026, 12, 2), position = "2"),
            task("field-first", field, due = LocalDate(2026, 12, 16), position = "1"),
            task("child-of-first", field, due = LocalDate(2026, 12, 10), position = "9", parent = "field-first"),
        )

        val expired = groupByDue(listOf(field, shopping), tasks).first { it.category == DueCategory.EXPIRED }

        assertEquals(
            listOf("field-first", "child-of-first", "field-second", "shopping"),
            expired.tasks.map { it.id.value },
        )
        assertEquals(4, expired.count)
    }

    /** 渡さなかったリストのタスクは並べない */
    @Test
    fun groupByDue_ignoresTasksOfListsNotGiven() {
        val tasks = listOf(task("field", field, due = today), task("shopping", shopping, due = today))

        val groups = groupByDue(listOf(shopping), tasks)

        assertEquals(listOf("shopping"), groups.idsOf(DueCategory.TODAY))
        assertEquals(1, groups.sumOf { it.count })
    }

    // --- リスト別 ---

    /** 渡したリストの順で、タスクのないリストも返す */
    @Test
    fun groupByList_keepsListOrderAndEmptyLists() {
        val groups = TaskCategorizer.groupByList(listOf(shopping, field), listOf(task("a", field)))

        assertEquals(listOf(shopping, field), groups.map { it.list })
        assertEquals(listOf(0, 1), groups.map { it.count })
    }

    /** position は数値ではなく文字列として比べる。同じなら ID の順 */
    @Test
    fun groupByList_comparesPositionAsText() {
        val tasks = listOf(
            task("c", field, position = "9"),
            task("b", field, position = "10"),
            task("a", field, position = "10"),
        )

        assertEquals(listOf("a" to 0, "b" to 0, "c" to 0), activeOf(tasks))
    }

    /** サブタスクは親のすぐ下に、字下げして並べる */
    @Test
    fun groupByList_putsSubtasksUnderParent() {
        val tasks = listOf(
            task("child-2", field, position = "1", parent = "parent"),
            task("next", field, position = "2"),
            task("child-1", field, position = "0", parent = "parent"),
            task("parent", field, position = "1"),
        )

        assertEquals(listOf("parent" to 0, "child-1" to 1, "child-2" to 1, "next" to 0), activeOf(tasks))
    }

    /** 親だけ完了したサブタスクは、親のあった場所に字下げなしで残す */
    @Test
    fun groupByList_keepsActiveSubtaskOfCompletedParentInPlace() {
        val tasks = listOf(
            task("before", field, position = "1"),
            task("parent", field, position = "2", completedAt = Instant.parse("2026-12-17T01:00:00Z")),
            task("child", field, position = "0", parent = "parent"),
            task("after", field, position = "3"),
        )

        assertEquals(listOf("before" to 0, "child" to 0, "after" to 0), activeOf(tasks))
    }

    /** 親が取得した範囲にないサブタスクは、消さずに最後に出す */
    @Test
    fun groupByList_putsSubtaskWithoutParentLast() {
        val tasks = listOf(
            task("orphan", field, position = "0", parent = "not-fetched"),
            task("top", field, position = "5"),
        )

        assertEquals(listOf("top" to 0, "orphan" to 0), activeOf(tasks))
    }

    /** 完了したタスクは分けて新しい順に並べ、件数には入れない */
    @Test
    fun groupByList_separatesCompletedTasksNewestFirst() {
        val tasks = listOf(
            task("no-time", field, position = "0", status = TaskStatus.COMPLETED),
            task("old", field, position = "1", completedAt = Instant.parse("2026-12-12T01:00:00Z")),
            task("new", field, position = "2", completedAt = Instant.parse("2026-12-17T01:00:00Z")),
            task("active", field, position = "3"),
        )

        val group = TaskCategorizer.groupByList(listOf(field), tasks).single()

        assertEquals(listOf("new", "old", "no-time"), group.completedTasks.map { it.id.value })
        assertEquals(listOf("active"), group.activeTasks.map { it.task.id.value })
        assertEquals(1, group.count)
    }

    /** 期限順を選んだリストだけが期限の昇順になる。期限なしは最後、同じ期限なら手動順 */
    @Test
    fun groupByList_sortsOnlyChosenListsByDueDate() {
        val tasks = listOf(
            task("no-due", field, position = "0"),
            task("late", field, due = LocalDate(2027, 1, 5), position = "1"),
            task("same-second", field, due = LocalDate(2026, 12, 20), position = "3"),
            task("same-first", field, due = LocalDate(2026, 12, 20), position = "2"),
            task("expired", field, due = LocalDate(2026, 12, 1), position = "4"),
            task("milk", shopping, due = LocalDate(2026, 12, 30), position = "0"),
            task("bread", shopping, due = LocalDate(2026, 12, 18), position = "1"),
        )

        val (fieldGroup, shoppingGroup) = TaskCategorizer.groupByList(
            listOf(field, shopping),
            tasks,
            sortOrders = mapOf(field.id to ListSortOrder.DUE_DATE),
        )

        assertEquals(ListSortOrder.DUE_DATE, fieldGroup.sortOrder)
        assertEquals(
            listOf("expired", "same-first", "same-second", "late", "no-due"),
            fieldGroup.activeTasks.map { it.task.id.value },
        )
        assertEquals(ListSortOrder.MANUAL, shoppingGroup.sortOrder)
        assertEquals(listOf("milk", "bread"), shoppingGroup.activeTasks.map { it.task.id.value })
    }

    /** 期限順でもサブタスクは親の下に置き、その中で期限の順にする。親の場所は親の期限で決まる */
    @Test
    fun groupByList_keepsSubtasksUnderParentInDueDateOrder() {
        val tasks = listOf(
            task("parent", field, due = LocalDate(2026, 12, 25), position = "0"),
            task("child-late", field, due = LocalDate(2026, 12, 24), position = "0", parent = "parent"),
            task("child-early", field, due = LocalDate(2026, 12, 18), position = "1", parent = "parent"),
            task("next", field, due = LocalDate(2026, 12, 20), position = "1"),
        )

        assertEquals(
            listOf("next" to 0, "parent" to 0, "child-early" to 1, "child-late" to 1),
            activeOf(tasks, ListSortOrder.DUE_DATE),
        )
    }

    /** 期限順では、親が完了したり手元になかったりするサブタスクも、自分の期限で並ぶ */
    @Test
    fun groupByList_sortsSubtasksWithoutActiveParentByOwnDueDate() {
        val tasks = listOf(
            task(
                "done",
                field,
                due = LocalDate(2026, 12, 18),
                position = "0",
                completedAt = Instant.parse("2026-12-17T01:00:00Z"),
            ),
            task("child-of-done", field, due = LocalDate(2026, 12, 22), position = "0", parent = "done"),
            task("orphan", field, due = LocalDate(2026, 12, 21), position = "0", parent = "not-fetched"),
            task("top", field, due = LocalDate(2026, 12, 21), position = "9"),
        )

        assertEquals(
            listOf("top" to 0, "orphan" to 0, "child-of-done" to 0),
            activeOf(tasks, ListSortOrder.DUE_DATE),
        )
    }

    private fun groupByDue(lists: List<TaskList>, tasks: List<Task>): List<DueGroup> =
        TaskCategorizer.groupByDue(lists, tasks, today, tokyo)

    private fun List<DueGroup>.idsOf(category: DueCategory): List<String> =
        first { it.category == category }.tasks.map { it.id.value }

    /** field の未完了のタスクを「ID と字下げの深さ」で返す */
    private fun activeOf(
        tasks: List<Task>,
        sortOrder: ListSortOrder = ListSortOrder.MANUAL,
    ): List<Pair<String, Int>> =
        TaskCategorizer.groupByList(listOf(field), tasks, mapOf(field.id to sortOrder)).single()
            .activeTasks.map { it.task.id.value to it.depth }

    private fun task(
        id: String,
        list: TaskList,
        due: LocalDate? = null,
        position: String = "0",
        parent: String? = null,
        completedAt: Instant? = null,
        status: TaskStatus = if (completedAt == null) TaskStatus.NEEDS_ACTION else TaskStatus.COMPLETED,
    ) = Task(
        id = TaskId(id),
        listId = list.id,
        title = id,
        notes = null,
        status = status,
        due = due,
        completedAt = completedAt,
        parentId = parent?.let(::TaskId),
        position = position,
        updatedAt = Instant.parse("2026-12-17T00:00:00Z"),
    )
}
