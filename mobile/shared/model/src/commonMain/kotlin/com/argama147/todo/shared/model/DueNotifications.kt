package com.argama147.todo.shared.model

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone

/** 通知の区分。1つが Android の通知チャンネル1つに当たる（Q17）。並びはタブの順。 */
enum class NotificationCategory {
    /** 期限切れ */
    EXPIRED,

    /** 本日 */
    TODAY,

    /** 明日 */
    TOMORROW,

    /** 明後日 */
    DAY_AFTER_TOMORROW,

    /** 一週間（3〜7日後） */
    WITHIN_WEEK,

    /** 一週間より先（8日後から）。一ヶ月と一ヶ月以上をまとめたもの */
    BEYOND_WEEK,
}

/** 1つの区分の通知の中身。文言は Android 側で作る。 */
data class DueNotification(
    val category: NotificationCategory,
    /** その区分のタスクの数。[titles] より多いことがある */
    val count: Int,
    /** 先頭数件のタイトル。空のこともあり、「(タイトルなし)」は Android 側で出す */
    val titles: List<String>,
    /** 通知をタップしたときに開くタブ */
    val tab: DueCategory,
)

/** 毎日1回の通知の中身を決める。区分も並び順も件数も、期限別のタブと同じになる。 */
object DueNotifications {
    /** 通知に出すタイトルの数 */
    const val MAX_TITLES = 5

    /**
     * 区分ごとに1件の通知を、タブの順で返す（Q15）。タスクのない区分は返さない。
     *
     * @param filterSet 選択中のフィルターセット。ここで表示しないリストは通知しない（Q18）
     * @param today [timeZone] での今日
     */
    fun of(
        lists: List<TaskList>,
        tasks: List<Task>,
        filterSet: TaskFilterSet,
        today: LocalDate,
        timeZone: TimeZone,
    ): List<DueNotification> =
        TaskCategorizer.groupByDue(filterSet.filter(lists), tasks, today, timeZone)
            .filter { it.tasks.isNotEmpty() }
            .groupBy { it.category.notificationCategory }
            .mapNotNull { (category, groups) ->
                category ?: return@mapNotNull null
                DueNotification(
                    category = category,
                    count = groups.sumOf { it.count },
                    titles = groups.flatMap { it.tasks }.take(MAX_TITLES).map { it.title },
                    tab = groups.first().category,
                )
            }

    /** null は通知しない区分 */
    private val DueCategory.notificationCategory: NotificationCategory?
        get() = when (this) {
            DueCategory.EXPIRED -> NotificationCategory.EXPIRED
            DueCategory.TODAY -> NotificationCategory.TODAY
            DueCategory.TOMORROW -> NotificationCategory.TOMORROW
            DueCategory.DAY_AFTER_TOMORROW -> NotificationCategory.DAY_AFTER_TOMORROW
            DueCategory.WITHIN_WEEK -> NotificationCategory.WITHIN_WEEK
            DueCategory.WITHIN_MONTH, DueCategory.LONG_TERM -> NotificationCategory.BEYOND_WEEK
            DueCategory.COMPLETED_TODAY, DueCategory.NO_DEADLINE -> null
        }
}
