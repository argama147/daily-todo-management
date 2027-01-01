package com.argama147.todo.shared.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime

/**
 * BFF が返すリストと未整列のタスクを、期限別・リスト別に並べ分ける。
 *
 * どちらの関数も、渡したリストに入っているタスクだけを、渡したリストの順で並べる。
 * 表示するリストを絞るときは、絞ったリストを渡す。
 */
object TaskCategorizer {
    /** 「一週間」と「一ヶ月」に入る、今日から数えた最後の日 */
    private const val WITHIN_WEEK_DAYS = 7
    private const val WITHIN_MONTH_DAYS = 30

    /**
     * タスクが入る期限別の区分。期限別に出ないタスク（今日より前に完了したものなど）は null。
     *
     * @param today [timeZone] での今日
     * @param timeZone 端末のタイムゾーン。完了した時刻を日付にするときに使う
     */
    fun categoryOf(task: Task, today: LocalDate, timeZone: TimeZone): DueCategory? {
        if (task.status == TaskStatus.COMPLETED) {
            val completedOn = task.completedAt?.toLocalDateTime(timeZone)?.date
            return if (completedOn == today) DueCategory.COMPLETED_TODAY else null
        }
        val due = task.due ?: return DueCategory.NO_DEADLINE
        val days = today.daysUntil(due)
        return when {
            days < 0 -> DueCategory.EXPIRED
            days == 0 -> DueCategory.TODAY
            days == 1 -> DueCategory.TOMORROW
            days == 2 -> DueCategory.DAY_AFTER_TOMORROW
            days <= WITHIN_WEEK_DAYS -> DueCategory.WITHIN_WEEK
            days <= WITHIN_MONTH_DAYS -> DueCategory.WITHIN_MONTH
            else -> DueCategory.LONG_TERM
        }
    }

    /** 期限別に分ける。タスクのない区分も含めて、9区分をタブの順で返す。 */
    fun groupByDue(
        lists: List<TaskList>,
        tasks: List<Task>,
        today: LocalDate,
        timeZone: TimeZone,
    ): List<DueGroup> {
        val tasksByList = tasks.groupBy { it.listId }
        val byCategory = lists
            .flatMap { list -> manualOrder(tasksByList[list.id].orEmpty()) }
            .groupBy({ categoryOf(it.task, today, timeZone) }, { it.task })
        return DueCategory.entries.map { category ->
            val inManualOrder = byCategory[category].orEmpty()
            DueGroup(
                category = category,
                tasks = when (category) {
                    // 期限が同じものは手動順のまま残る（sortedBy は安定ソート）
                    DueCategory.WITHIN_WEEK, DueCategory.WITHIN_MONTH, DueCategory.LONG_TERM ->
                        inManualOrder.sortedBy { it.due }

                    else -> inManualOrder
                },
            )
        }
    }

    /**
     * リスト別に分ける。タスクのないリストも含めて返す。
     *
     * @param sortOrders リストごとに選んだ並び順。ここにないリストは手動順
     */
    fun groupByList(
        lists: List<TaskList>,
        tasks: List<Task>,
        sortOrders: Map<TaskListId, ListSortOrder> = emptyMap(),
    ): List<ListGroup> {
        val tasksByList = tasks.groupBy { it.listId }
        return lists.map { list ->
            val sortOrder = sortOrders[list.id] ?: ListSortOrder.MANUAL
            val (completed, active) = manualOrder(tasksByList[list.id].orEmpty())
                .partition { it.task.status == TaskStatus.COMPLETED }
            ListGroup(
                list = list,
                sortOrder = sortOrder,
                activeTasks = when (sortOrder) {
                    ListSortOrder.MANUAL -> active

                    // 完了した親を外してから組み直す。残ったサブタスクは、親ではなく自分の期限で並ぶ
                    ListSortOrder.DUE_DATE -> treeOrder(active.map { it.task }, DueDateOrder)
                },
                completedTasks = completed.map { it.task }.sortedByDescending { it.completedAt },
            )
        }
    }

    /** 1つのリストのタスクを手動順に並べる。 */
    private fun manualOrder(tasksInList: List<Task>): List<ListedTask> = treeOrder(tasksInList, ManualOrder)

    /**
     * 同じ階層のタスクを [siblingOrder] で並べる。サブタスクは親のすぐ下に続く。
     * 完了した親は未完了の側に出ないので、その下のタスクは字下げを1つ浅くする。
     */
    private fun treeOrder(tasksInList: List<Task>, siblingOrder: Comparator<Task>): List<ListedTask> {
        val ids = tasksInList.mapTo(HashSet()) { it.id }
        // 親が手元にないサブタスク（親が何日も前に完了したときなど）は、消えないように一番上の階層に出す
        val childrenOf = tasksInList.groupBy { task -> task.parentId?.takeIf { it in ids } }
        return buildList {
            fun addChildren(parentId: TaskId?, depth: Int) {
                for (task in childrenOf[parentId].orEmpty().sortedWith(siblingOrder)) {
                    add(ListedTask(task, depth))
                    addChildren(task.id, if (task.status == TaskStatus.COMPLETED) depth else depth + 1)
                }
            }
            addChildren(parentId = null, depth = 0)
        }
    }

    /**
     * position は同じ親の中でしか比べられないので、親が手元にないサブタスクは最後に回す。
     * 同じ position のときは ID で決め、取得のたびに順番が変わらないようにする。
     */
    internal val ManualOrder: Comparator<Task> =
        compareBy({ it.parentId != null }, { it.position }, { it.id.value })

    /** 期限なしは最後。同じ期限のものは、渡した順（手動順）のまま残る（sortedWith は安定ソート） */
    private val DueDateOrder: Comparator<Task> = compareBy(nullsLast()) { it.due }
}
