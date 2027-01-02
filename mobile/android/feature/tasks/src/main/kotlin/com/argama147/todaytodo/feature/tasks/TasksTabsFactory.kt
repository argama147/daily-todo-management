package com.argama147.todaytodo.feature.tasks

import com.argama147.todo.shared.data.TaskSnapshot
import com.argama147.todo.shared.model.AppSettings
import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskCategorizer
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.ViewMode
import kotlinx.datetime.toLocalDateTime

/** 一覧がまだないときのタブ。リスト別は、取得するまでリストが分からない */
internal fun tabsWithoutTasks(settings: AppSettings): TasksTabs = when (settings.viewMode) {
    ViewMode.BY_DUE -> TasksTabs.ByDue(settings.dueTabs.map { DueTab(it) }, settings.dueTab)
    ViewMode.BY_LIST -> TasksTabs.ByList()
}

/** 選択中のフィルターセットで絞り、選んでいる表示方式で並べ分ける */
internal fun tabsOf(settings: AppSettings, snapshot: TaskSnapshot, date: DeviceDate): TasksTabs {
    val lists = settings.filterSets.selected.filter(snapshot.lists)
    return when (settings.viewMode) {
        ViewMode.BY_DUE -> dueTabs(settings, lists, snapshot.tasks, date, snapshot.creatingTaskIds)
        ViewMode.BY_LIST -> listTabs(settings, lists, snapshot.tasks, date, snapshot.creatingTaskIds)
    }
}

private fun dueTabs(
    settings: AppSettings,
    lists: List<TaskList>,
    tasks: List<Task>,
    date: DeviceDate,
    creating: Set<TaskId>,
): TasksTabs {
    val listTitles = lists.associate { it.id to it.title }
    val groups = TaskCategorizer.groupByDue(lists, tasks, date.today, date.timeZone)
        .associate { it.category to it.tasks }
    return TasksTabs.ByDue(
        tabs = settings.dueTabs.map { category ->
            val dueLabel = category.takeUnless { it in CATEGORIES_WITHOUT_LABEL }
            DueTab(
                category = category,
                cards = groups.getValue(category).map { task ->
                    TaskCardState(
                        task,
                        listTitle = listTitles.getValue(task.listId),
                        dueLabel = dueLabel,
                        pending = task.id in creating,
                    )
                },
            )
        },
        initialTab = settings.dueTab,
        nothingForToday = TODAY_CATEGORIES.all { groups.getValue(it).isEmpty() },
    )
}

private fun listTabs(
    settings: AppSettings,
    lists: List<TaskList>,
    tasks: List<Task>,
    date: DeviceDate,
    creating: Set<TaskId>,
): TasksTabs =
    TasksTabs.ByList(
        tabs = TaskCategorizer.groupByList(lists, tasks, settings.sortOrders).map { group ->
            ListTab(
                list = group.list,
                sortOrder = group.sortOrder,
                active = group.activeTasks.map { (task, depth) ->
                    val category = TaskCategorizer.categoryOf(task, date.today, date.timeZone)
                    TaskCardState(
                        task,
                        dueLabel = category.takeUnless { it == DueCategory.NO_DEADLINE },
                        depth = depth,
                        pending = task.id in creating,
                    )
                },
                completed = group.completedTasks.map { task ->
                    TaskCardState(task, completedOn = task.completedAt?.toLocalDateTime(date.timeZone)?.date)
                },
            )
        },
        initialTab = settings.listTab(lists),
    )

private val TODAY_CATEGORIES = listOf(DueCategory.EXPIRED, DueCategory.TODAY, DueCategory.COMPLETED_TODAY)

/** 期限別で、タブの名前から期限が分かる区分 */
private val CATEGORIES_WITHOUT_LABEL = setOf(DueCategory.TODAY, DueCategory.COMPLETED_TODAY, DueCategory.NO_DEADLINE)
