package com.argama147.todo.shared.model

import kotlinx.serialization.Serializable

/**
 * 期限別の区分。並びはタブの順。
 * 境の決まりは api/fixtures/categorize/README.md にあり、Web版の分類とそろえる。
 */
@Serializable
enum class DueCategory {
    /** 期限切れ */
    EXPIRED,

    /** 本日 */
    TODAY,

    /** 今日完了。期限は見ない */
    COMPLETED_TODAY,

    /** 明日 */
    TOMORROW,

    /** 明後日 */
    DAY_AFTER_TOMORROW,

    /** 一週間（3〜7日後） */
    WITHIN_WEEK,

    /** 一ヶ月（8〜30日後） */
    WITHIN_MONTH,

    /** 一ヶ月以上（31日後から） */
    LONG_TERM,

    /** 期限なし */
    NO_DEADLINE,
}

/** 期限別の1区分と、そこに並べるタスク。 */
data class DueGroup(
    val category: DueCategory,
    val tasks: List<Task>,
) {
    /** タブに出す件数。「99+」にするのは画面側。 */
    val count: Int get() = tasks.size
}

/** リスト別の並び順。リストごとに選ぶ。 */
@Serializable
enum class ListSortOrder {
    /** 手動順。選んでいないリストはこれ（Q13） */
    MANUAL,

    /** 期限の早い順 */
    DUE_DATE,
}

/** リスト別の1リストと、そこに並べるタスク。 */
data class ListGroup(
    val list: TaskList,
    /** 長押しでの並べ替えは、手動順のときだけ（Q21） */
    val sortOrder: ListSortOrder,
    /** 未完了のタスク。[sortOrder] の順で、サブタスクは親のすぐ下に続く。 */
    val activeTasks: List<ListedTask>,
    /** 完了したタスク。完了が新しい順。 */
    val completedTasks: List<Task>,
) {
    /** タブに出す件数。未完了だけを数え、サブタスクも1件と数える。「99+」にするのは画面側。 */
    val count: Int get() = activeTasks.size
}

/** リスト別に並べるタスクと字下げの深さ。一番上の階層が 0。 */
data class ListedTask(
    val task: Task,
    val depth: Int,
)
