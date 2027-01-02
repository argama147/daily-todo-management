package com.argama147.todo.shared.model

import kotlinx.datetime.LocalTime
import kotlinx.serialization.Serializable

/** 毎日の通知の時刻を、まだ選んでいないときの値（Q16） */
val DEFAULT_NOTIFICATION_TIME = LocalTime(8, 0)

/** 一覧の表示方式。 */
@Serializable
enum class ViewMode {
    /** 期限別 */
    BY_DUE,

    /** リスト別 */
    BY_LIST,
}

/** 端末に保存する設定。項目を足すときは、前に保存したものも読めるように既定値を付ける。 */
@Serializable
data class AppSettings(
    /** 出さない区分（W23）。後から区分が増えても出るように、出さないほうを覚える */
    val hiddenCategories: Set<DueCategory> = emptySet(),
    val filterSets: TaskFilterSets = TaskFilterSets(),
    /** リスト別の並び順。選んでいないリストは入れない */
    val sortOrders: Map<TaskListId, ListSortOrder> = emptyMap(),
    /** 前回の表示方式（Q12） */
    val viewMode: ViewMode = ViewMode.BY_DUE,
    /** 期限別で前回開いていたタブ */
    val lastDueTab: DueCategory = DueCategory.TODAY,
    /** リスト別で前回開いていたタブ。null はまだ開いていない */
    val lastListTab: TaskListId? = null,
    /** 前回追加したリスト（S4）。BFF が追加を受け付けたときだけ書き換える。null はまだ追加していない */
    val lastAddedList: TaskListId? = null,
    /** 毎日の通知の時刻。端末のタイムゾーンで決める */
    val notificationTime: LocalTime = DEFAULT_NOTIFICATION_TIME,
) {
    /** 期限別で出す区分。タブの順 */
    val dueTabs: List<DueCategory> get() = DueCategory.entries - hiddenCategories

    /** 期限別で開くタブ。前回のものを出していなければ先頭。すべて出していなければ null */
    val dueTab: DueCategory? get() = dueTabs.let { tabs -> lastDueTab.takeIf { it in tabs } ?: tabs.firstOrNull() }

    /**
     * リスト別で開くタブ。前回のリストがなければ先頭。
     *
     * @param shownLists 選択中のフィルターセットで絞ったリスト
     */
    fun listTab(shownLists: List<TaskList>): TaskListId? =
        lastListTab?.takeIf { last -> shownLists.any { it.id == last } } ?: shownLists.firstOrNull()?.id
}
