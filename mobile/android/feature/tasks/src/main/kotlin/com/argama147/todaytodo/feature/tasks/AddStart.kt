package com.argama147.todaytodo.feature.tasks

import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.TaskListId
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** 追加のシートを開くときの、期限とリストのはじめの値 */
internal data class AddStart(val due: LocalDate?, val listId: TaskListId)

/**
 * ＋を押したときに見えているタブ（[page]）から、はじめの値を決める（S4、Q6）。
 * 追加できるリストがなければ null
 */
internal fun addStartOf(state: TasksUiState.Content, page: Int): AddStart? {
    val lists = state.addLists
    if (lists.isEmpty()) return null
    val lastOrTop = state.lastAddedList?.takeIf { last -> lists.any { it.id == last } } ?: lists.first().id
    return when (val tabs = state.tabs) {
        is TasksTabs.ByDue -> AddStart(initialDue(tabs.tabs.getOrNull(page)?.category, state.today), lastOrTop)
        is TasksTabs.ByList -> AddStart(due = null, listId = tabs.tabs.getOrNull(page)?.list?.id ?: lastOrTop)
    }
}

/** 区分のいちばん早い日。タブが1つも出ていないときは今日 */
private fun initialDue(category: DueCategory?, today: LocalDate): LocalDate? = when (category) {
    null, DueCategory.EXPIRED, DueCategory.TODAY, DueCategory.COMPLETED_TODAY -> today
    DueCategory.TOMORROW -> today + DatePeriod(days = 1)
    DueCategory.DAY_AFTER_TOMORROW -> today + DatePeriod(days = 2)
    DueCategory.WITHIN_WEEK -> today + DatePeriod(days = 3)
    DueCategory.WITHIN_MONTH -> today + DatePeriod(days = 8)
    DueCategory.LONG_TERM -> today + DatePeriod(days = 31)
    DueCategory.NO_DEADLINE -> null
}
