package com.argama147.todo.shared.model

import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class TaskHistoryTest {
    private val now = Instant.parse("2026-12-17T01:00:00Z")
    private val field = TaskList(TaskListId("field"), "畑")
    private val shopping = TaskList(TaskListId("shopping"), "買い物")
    private val task = task("a").copy(notes = "メモ", due = LocalDate(2026, 12, 17))

    // --- 履歴 ---

    /** 新しいものが先で、20件を超えたら古いものから消える */
    @Test
    fun add_keepsLatest20NewestFirst() {
        val history = (1..21).fold(TaskHistory()) { history, n ->
            history.add(TaskHistoryItem.of(task("$n"), TaskOperation.Create, now))
        }

        assertEquals((21 downTo 2).map { "$it" }, history.items.map { it.taskTitle })
    }

    /** 同じタスクの履歴が何件あっても、指定した1件だけを外す */
    @Test
    fun remove_dropsOnlyGivenItem() {
        val first = TaskHistoryItem.of(task, TaskOperation.ChangeCompletion(true), now)
        val second = TaskHistoryItem.of(task, TaskOperation.ChangeCompletion(false), now)

        assertEquals(listOf(second), TaskHistory().add(first).add(second).remove(first.id).items)
    }

    /** タイトルを変えた履歴には、新しいタイトルを出す */
    @Test
    fun item_showsNewTitleAfterTitleChange() {
        val operation = TaskOperation.of(task, TaskEdit.Title("新しい"))!!

        assertEquals("新しい", TaskHistoryItem.of(task, operation, now).taskTitle)
    }

    /** どの操作も、端末に JSON で保存して読み戻せる */
    @Test
    fun json_roundTripsEveryOperation() {
        val history = listOf(
            TaskOperation.Create,
            TaskOperation.ChangeTitle("前", "後"),
            TaskOperation.ChangeNotes(null, "後"),
            TaskOperation.ChangeDue(LocalDate(2026, 12, 17), null),
            TaskOperation.ChangeCompletion(true),
            TaskOperation.MoveToList(field.id, shopping.id, TaskId("b")),
            TaskOperation.Delete,
        ).fold(TaskHistory()) { history, operation -> history.add(TaskHistoryItem.of(task, operation, now)) }

        assertEquals(history, Json.decodeFromString<TaskHistory>(Json.encodeToString(history)))
    }

    // --- 1項目の変更の取り消し ---

    /** 変更した項目だけを、前の値に戻す */
    @Test
    fun undo_restoresOnlyChangedField() {
        val done = task.copy(status = TaskStatus.COMPLETED, completedAt = now)

        assertEquals(TaskEdit.Title("a"), undoOf(task, TaskEdit.Title("b"), task.copy(title = "b")))
        assertEquals(TaskEdit.Notes("メモ"), undoOf(task, TaskEdit.Notes(null), task.copy(notes = null)))
        assertEquals(TaskEdit.Due(task.due), undoOf(task, TaskEdit.Due(null), task.copy(due = null)))
        assertEquals(TaskEdit.Completion(false), undoOf(task, TaskEdit.Completion(true), done))
        assertEquals(TaskEdit.Completion(true), undoOf(done, TaskEdit.Completion(false), task))
    }

    /** 値が変わらない変更は、履歴に残さない */
    @Test
    fun operation_isNullWhenNothingChanges() {
        assertNull(TaskOperation.of(task, TaskEdit.Title("a")))
        assertNull(TaskOperation.of(task, TaskEdit.Notes("メモ")))
        assertNull(TaskOperation.of(task, TaskEdit.Due(task.due)))
        assertNull(TaskOperation.of(task, TaskEdit.Completion(false)))
    }

    /** その後に別の値へ変えていても、この操作の前の値に戻す（Web版と同じ） */
    @Test
    fun undo_overwritesLaterChange() {
        assertEquals(TaskEdit.Title("a"), undoOf(task, TaskEdit.Title("b"), task.copy(title = "c")))
    }

    /** もう前の値に戻っていれば、何も送らない */
    @Test
    fun undo_isNotNeededWhenAlreadyBack() {
        val item = TaskHistoryItem.of(task, TaskOperation.ChangeCompletion(true), now)

        assertEquals(UndoPlan.AlreadyUndone, item.planUndo(listOf(field), listOf(task)))
    }

    /** タスクが手元の一覧になければ戻せない */
    @Test
    fun undo_failsWhenTaskIsMissing() {
        val item = TaskHistoryItem.of(task, TaskOperation.ChangeCompletion(true), now)

        assertEquals(UndoPlan.TargetMissing, item.planUndo(listOf(field), listOf(task("other"))))
    }

    /** 追加と削除は取り消せない（W21） */
    @Test
    fun undo_isNotSupportedForCreateAndDelete() {
        for (operation in listOf(TaskOperation.Create, TaskOperation.Delete)) {
            assertFalse(operation.canUndo)
            assertEquals(
                UndoPlan.NotUndoable,
                TaskHistoryItem.of(task, operation, now).planUndo(listOf(field), tasks = emptyList()),
            )
        }
        assertTrue(TaskOperation.ChangeCompletion(true).canUndo)
    }

    // --- 別のリストへの移動の取り消し ---

    /** 同じリストの中での並べ替えは、履歴に残さない */
    @Test
    fun move_withinSameListIsNotRecorded() {
        assertNull(TaskOperation.ofMove(task, destinationListId = null, tasks = listOf(task)))
        assertNull(TaskOperation.ofMove(task, destinationListId = field.id, tasks = listOf(task)))
    }

    /** 元のリストの、移動する前にすぐ上にあった未完了のタスクの下に戻す */
    @Test
    fun undoMove_returnsBelowPreviousTask() {
        val moved = task("moved", position = "4")
        val others = listOf(
            task("first", position = "1"),
            task("previous", position = "2"),
            task("child-of-previous", position = "9", parent = "previous"),
            task("done", position = "3").copy(status = TaskStatus.COMPLETED, completedAt = now),
            task("next", position = "5"),
            task("other-list", position = "3", list = shopping),
        )

        assertEquals(UndoPlan.Move(field.id, TaskId("previous")), undoMoveOf(moved, others))
    }

    /** 先頭にあったタスクは先頭に戻す */
    @Test
    fun undoMove_returnsToTop() {
        assertEquals(
            UndoPlan.Move(field.id, previousId = null),
            undoMoveOf(task("moved", position = "0"), listOf(task("next", position = "1"))),
        )
    }

    /** サブタスクは、親のすぐ下に戻す。字下げは API で戻せない */
    @Test
    fun undoMove_returnsSubtaskBelowParent() {
        assertEquals(
            UndoPlan.Move(field.id, TaskId("parent")),
            undoMoveOf(
                task("moved", position = "1", parent = "parent"),
                listOf(
                    task("parent", position = "0"),
                    task("sibling", position = "0", parent = "parent"),
                    task("next-to-parent", position = "1"),
                ),
            ),
        )
    }

    /** 目印のタスクが、消えたり、別のリストに移ったり、サブタスクになったりしていたら先頭に戻す */
    @Test
    fun undoMove_returnsToTopWhenPreviousTaskIsGone() {
        val moved = task("moved", position = "1")
        val previous = task("previous", position = "0")
        val toTop = UndoPlan.Move(field.id, previousId = null)

        assertEquals(toTop, undoMoveOf(moved, listOf(previous), othersNow = emptyList()))
        assertEquals(
            toTop,
            undoMoveOf(moved, listOf(previous), othersNow = listOf(previous.copy(listId = shopping.id))),
        )
        assertEquals(
            toTop,
            undoMoveOf(moved, listOf(previous), othersNow = listOf(previous.copy(parentId = TaskId("x")))),
        )
    }

    /** 完了したタスクは先頭にしか置けない（Google の制限） */
    @Test
    fun undoMove_returnsCompletedTaskToTop() {
        val moved = task("moved", position = "1").copy(status = TaskStatus.COMPLETED, completedAt = now)

        assertEquals(
            UndoPlan.Move(field.id, previousId = null),
            undoMoveOf(moved, listOf(task("previous", position = "0"))),
        )
    }

    /** もう元のリストにあれば何も送らない。元のリストが消えていたら戻せない */
    @Test
    fun undoMove_checksWhereTaskAndListAre() {
        val item = TaskHistoryItem.of(task, TaskOperation.MoveToList(field.id, shopping.id, null), now)

        assertEquals(UndoPlan.AlreadyUndone, item.planUndo(listOf(field, shopping), listOf(task)))
        assertEquals(
            UndoPlan.TargetMissing,
            item.planUndo(listOf(shopping), listOf(task.copy(listId = shopping.id))),
        )
    }

    /** [before] に [edit] をした履歴を、いまのタスクが [current] のときに取り消す */
    private fun undoOf(before: Task, edit: TaskEdit, current: Task): TaskEdit {
        val item = TaskHistoryItem.of(before, TaskOperation.of(before, edit)!!, now)
        return (item.planUndo(listOf(field), listOf(current)) as UndoPlan.Edit).edit
    }

    /** [moved] を買い物リストへ移した履歴を取り消す */
    private fun undoMoveOf(moved: Task, others: List<Task>, othersNow: List<Task> = others): UndoPlan {
        val operation = TaskOperation.ofMove(moved, shopping.id, others + moved)!!
        val movedNow = moved.copy(listId = shopping.id, parentId = null, position = "0")
        return TaskHistoryItem.of(moved, operation, now).planUndo(listOf(field, shopping), othersNow + movedNow)
    }

    private fun task(id: String, position: String = "0", parent: String? = null, list: TaskList = field) = Task(
        id = TaskId(id),
        listId = list.id,
        title = id,
        notes = null,
        status = TaskStatus.NEEDS_ACTION,
        due = null,
        completedAt = null,
        parentId = parent?.let(::TaskId),
        position = position,
        updatedAt = Instant.parse("2026-12-17T00:00:00Z"),
    )
}
