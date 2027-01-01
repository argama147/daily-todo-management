package com.argama147.todaytodo.feature.tasks

import com.argama147.todo.shared.model.TaskId

// 手動順の並べ替え。動かせるのは同じ親を持つタスクの間だけで、サブタスクは親と一緒に動く

/** [index] のタスクと、その下に続くサブタスクの範囲 */
internal fun List<TaskCardState>.blockAt(index: Int): IntRange {
    val depth = this[index].depth
    val end = (index + 1..lastIndex).firstOrNull { this[it].depth <= depth } ?: size
    return index until end
}

/** [id] のかたまりを、同じ親の次のタスクの後ろに動かす。もう最後なら null */
internal fun List<TaskCardState>.movedDown(id: TaskId): List<TaskCardState>? {
    val index = indexOfTask(id) ?: return null
    val block = blockAt(index)
    val next = (block.last + 1..lastIndex).firstOrNull { isSibling(it, index) } ?: return null
    val nextBlock = blockAt(next)
    return subList(0, block.first) + subList(block.last + 1, nextBlock.last + 1) + slice(block) +
        subList(nextBlock.last + 1, size)
}

/** [id] のかたまりを、同じ親の前のタスクの前に動かす。もう先頭なら null */
internal fun List<TaskCardState>.movedUp(id: TaskId): List<TaskCardState>? {
    val index = indexOfTask(id) ?: return null
    val previous = previousSiblingOf(id)?.let(::indexOfTask) ?: return null
    val block = blockAt(index)
    return subList(0, previous) + slice(block) + subList(previous, index) + subList(block.last + 1, size)
}

/** 同じ親を持つ、1つ前のタスク。並べ替えで送る「このタスクの直後」になる。先頭なら null */
internal fun List<TaskCardState>.previousSiblingOf(id: TaskId): TaskId? {
    val index = indexOfTask(id) ?: return null
    return (index - 1 downTo 0).firstOrNull { isSibling(it, index) }?.let { this[it].task.id }
}

/** [id] と、一緒に動くサブタスク */
internal fun List<TaskCardState>.blockIds(id: TaskId?): Set<TaskId> {
    val index = id?.let(::indexOfTask) ?: return emptySet()
    return slice(blockAt(index)).mapTo(HashSet()) { it.task.id }
}

internal fun List<TaskCardState>.indexOfTask(id: TaskId): Int? = indexOfFirst { it.task.id == id }.takeIf { it >= 0 }

private fun List<TaskCardState>.isSibling(index: Int, other: Int): Boolean =
    this[index].task.parentId == this[other].task.parentId
