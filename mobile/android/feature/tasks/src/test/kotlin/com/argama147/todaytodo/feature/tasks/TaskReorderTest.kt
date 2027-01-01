package com.argama147.todaytodo.feature.tasks

import com.argama147.todaytodo.core.testing.testTask
import com.argama147.todo.shared.model.TaskId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TaskReorderTest {
    /** 親A（子2つ）、完了した親の子X、親B、親C */
    private val cards = listOf(
        card("A"),
        card("a1", parent = "A", depth = 1),
        card("a2", parent = "A", depth = 1),
        card("X", parent = "done"),
        card("B"),
        card("C"),
    )

    /** 親を動かすと、サブタスクも一緒に動く */
    @Test
    fun parent_movesWithSubtasks() {
        assertEquals("X B A a1 a2 C", cards.movedDown(TaskId("A")).ids())
        assertEquals("B A a1 a2 X C", cards.movedUp(TaskId("B")).ids())
    }

    /** サブタスクは、同じ親の中だけで動く */
    @Test
    fun subtask_staysUnderParent() {
        assertEquals("A a2 a1 X B C", cards.movedDown(TaskId("a1")).ids())
        assertNull(cards.movedDown(TaskId("a2")))
        assertNull(cards.movedUp(TaskId("a1")))
    }

    /** 端のタスクと、同じ親のタスクがほかにないものは動かない */
    @Test
    fun edges_doNotMove() {
        assertNull(cards.movedUp(TaskId("A")))
        assertNull(cards.movedDown(TaskId("C")))
        assertNull(cards.movedUp(TaskId("X")))
        assertNull(cards.movedDown(TaskId("X")))
    }

    /** 送る previousId は、間にあるサブタスクではなく、同じ親の前のタスク */
    @Test
    fun previousSibling_skipsOtherParents() {
        assertEquals(TaskId("A"), cards.previousSiblingOf(TaskId("B")))
        assertEquals(TaskId("a1"), cards.previousSiblingOf(TaskId("a2")))
        assertNull(cards.previousSiblingOf(TaskId("A")))
    }

    private fun card(id: String, parent: String? = null, depth: Int = 0) =
        TaskCardState(testTask(id).copy(parentId = parent?.let(::TaskId)), depth = depth)

    private fun List<TaskCardState>?.ids(): String? = this?.joinToString(" ") { it.task.id.value }
}
