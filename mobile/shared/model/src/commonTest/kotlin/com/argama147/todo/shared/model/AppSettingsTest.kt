package com.argama147.todo.shared.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppSettingsTest {
    private val farm = TaskList(TaskListId("farm"), "畑")
    private val shopping = TaskList(TaskListId("shopping"), "買い物")

    /** はじめは9区分をすべて出し、本日のタブを開く */
    @Test
    fun initial_showsAllCategoriesAndOpensToday() {
        assertEquals(DueCategory.entries.toList(), AppSettings().dueTabs)
        assertEquals(DueCategory.TODAY, AppSettings().dueTab)
    }

    /** 前回のタブを出していなければ、残っている先頭のタブを開く */
    @Test
    fun dueTab_fallsBackToFirstShownTab() {
        val settings = AppSettings(lastDueTab = DueCategory.TOMORROW)

        assertEquals(DueCategory.TOMORROW, settings.dueTab)
        assertEquals(
            DueCategory.TODAY,
            settings.copy(hiddenCategories = setOf(DueCategory.EXPIRED, DueCategory.TOMORROW)).dueTab,
        )
        assertNull(settings.copy(hiddenCategories = DueCategory.entries.toSet()).dueTab)
    }

    /** 前回のリストが消えたか、フィルターセットで出していなければ、先頭のリストを開く */
    @Test
    fun listTab_fallsBackToFirstShownList() {
        val settings = AppSettings(lastListTab = shopping.id)

        assertEquals(shopping.id, settings.listTab(listOf(farm, shopping)))
        assertEquals(farm.id, settings.listTab(listOf(farm)))
        assertEquals(farm.id, AppSettings().listTab(listOf(farm, shopping)))
        assertNull(settings.listTab(emptyList()))
    }
}
