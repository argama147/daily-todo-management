package com.argama147.todaytodo

import com.argama147.todaytodo.core.testing.testTask
import com.argama147.todaytodo.feature.taskdetail.DeletedTask
import com.argama147.todaytodo.feature.taskdetail.DetailResult
import com.argama147.todaytodo.feature.taskdetail.SavingEdit
import com.argama147.todaytodo.feature.tasks.TasksCommand
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Test

class TodoAppSendAllTest {
    private val taskId = TaskId("milk")

    private fun sent(result: DetailResult): List<TasksCommand> {
        val channel = Channel<TasksCommand>(Channel.UNLIMITED)
        channel.sendAll(taskId, result)
        return buildList { while (true) add(channel.tryReceive().getOrNull() ?: break) }
    }

    /** 送っている最中の保存を先に、書きかけをそのあとに渡す。一覧は渡された順を保存の順とみなす */
    @Test
    fun savingEdits_areSentBeforePendingEdits() {
        val earlier = SavingEdit(TaskEdit.Title("古い題名"), CompletableDeferred(Result.success(task())))
        val later = SavingEdit(
            TaskEdit.Title("新しい題名"),
            CompletableDeferred(Result.failure(AppException(AppError.Network))),
        )
        val result = DetailResult(
            pendingEdits = listOf(TaskEdit.Notes("書きかけ")),
            savingEdits = listOf(earlier, later),
            savedEdits = listOf(TaskEdit.Title("保存できた")),
        )

        val commands = sent(result)

        assertEquals(
            listOf(
                TasksCommand.EditSaved(taskId, TaskEdit.Title("保存できた")),
                TasksCommand.WatchEdit(taskId, earlier.edit, earlier.outcome),
                TasksCommand.WatchEdit(taskId, later.edit, later.outcome),
                TasksCommand.SaveEdit(taskId, TaskEdit.Notes("書きかけ")),
            ),
            commands,
        )
    }

    /** 削除は最初に頼み、完了は最後 */
    @Test
    fun delete_isFirstAndCompleteIsLast() {
        val commands = sent(DetailResult(completed = true, delete = DeletedTask("牛乳", 2)))

        assertInstanceOf(TasksCommand.Delete::class.java, commands.first())
        assertInstanceOf(TasksCommand.Complete::class.java, commands.last())
    }

    private fun task(): Task = testTask("milk")
}
