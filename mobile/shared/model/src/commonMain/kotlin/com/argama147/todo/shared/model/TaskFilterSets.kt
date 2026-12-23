package com.argama147.todo.shared.model

import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline
import kotlin.uuid.Uuid

@Serializable
@JvmInline
value class TaskFilterSetId(val value: String)

/**
 * 表示するリストを選んだ、名前つきのセット。
 *
 * リストは名前ではなく ID で覚える。Google 側で名前を変えても選んだままになり、同じ名前のリストも区別できる。
 */
@Serializable
data class TaskFilterSet(
    val id: TaskFilterSetId,
    val name: String,
    /** オン・オフを決めたリスト。後からできたリストはここになく、ALL だけがオンとして扱う */
    val listSwitches: Map<TaskListId, Boolean> = emptyMap(),
) {
    /** はじめからある ALL。名前は変えられるが、消せない */
    val isDefault: Boolean get() = id == DEFAULT_ID

    fun includes(listId: TaskListId): Boolean = listSwitches[listId] ?: isDefault

    /** 渡したリストから、このセットで表示するものだけを、同じ順で返す */
    fun filter(lists: List<TaskList>): List<TaskList> = lists.filter { includes(it.id) }

    fun withLists(listIds: Collection<TaskListId>, included: Boolean): TaskFilterSet =
        copy(listSwitches = listSwitches + listIds.associateWith { included })

    fun renamed(name: String): TaskFilterSet = copy(name = validName(name))

    companion object {
        const val MAX_NAME_LENGTH = 10

        internal val DEFAULT_ID = TaskFilterSetId("default")

        /** 新しいセット。今あるリストはすべてオンで始める */
        fun create(name: String, lists: List<TaskList>): TaskFilterSet = TaskFilterSet(
            id = TaskFilterSetId(Uuid.random().toString()),
            name = validName(name),
        ).withLists(lists.map { it.id }, included = true)

        /** 前後の空白を除いて1〜10文字 */
        fun isValidName(name: String): Boolean = name.trim().length in 1..MAX_NAME_LENGTH

        private fun validName(name: String): String {
            require(isValidName(name)) { "フィルターセットの名前は1〜${MAX_NAME_LENGTH}文字" }
            return name.trim()
        }
    }
}

/** 端末にあるフィルターセットのすべてと、選択中のもの。先頭はいつも ALL。 */
@Serializable
data class TaskFilterSets(
    val sets: List<TaskFilterSet> = listOf(TaskFilterSet(TaskFilterSet.DEFAULT_ID, name = "ALL")),
    private val selectedId: TaskFilterSetId = TaskFilterSet.DEFAULT_ID,
) {
    init {
        require(sets.firstOrNull()?.isDefault == true) { "先頭は ALL" }
        require(sets.distinctBy { it.id }.size == sets.size) { "ID の重複" }
    }

    /** 選択中のセット。消したセットを選んでいたときは ALL */
    val selected: TaskFilterSet get() = sets.find { it.id == selectedId } ?: sets.first()

    fun select(id: TaskFilterSetId): TaskFilterSets = copy(selectedId = id)

    fun add(set: TaskFilterSet): TaskFilterSets = copy(sets = sets + set)

    /** 同じ ID のセットを [set] に置き換える */
    fun update(set: TaskFilterSet): TaskFilterSets = copy(sets = sets.map { if (it.id == set.id) set else it })

    /** ALL は消さない */
    fun remove(id: TaskFilterSetId): TaskFilterSets = copy(sets = sets.filter { it.isDefault || it.id != id })
}
