package com.argama147.todaytodo

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.argama147.todaytodo.feature.taskdetail.AddTaskInput
import com.argama147.todaytodo.feature.taskdetail.AddTaskSheet
import com.argama147.todaytodo.feature.taskdetail.AddedTask
import com.argama147.todaytodo.feature.taskdetail.DetailDraft
import com.argama147.todaytodo.feature.taskdetail.DetailOperation
import com.argama147.todaytodo.feature.taskdetail.DetailResult
import com.argama147.todaytodo.feature.taskdetail.TaskDetailRoute
import com.argama147.todaytodo.feature.taskdetail.TextField
import com.argama147.todaytodo.feature.tasks.NewTask
import com.argama147.todaytodo.feature.tasks.TasksCommand
import com.argama147.todaytodo.feature.tasks.TasksRoute
import com.argama147.todaytodo.feature.tasks.WatchedOperation
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskId
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * 画面の切り替え。一覧と詳細は互いを知らないので、ここが間に入る。
 * 一覧は戻る先として残り、ViewModel とタブの位置を保つ
 */
@Composable
internal fun TodoApp() {
    val backStack: SnapshotStateList<Screen> = rememberSaveable(saver = BackStackSaver) {
        mutableStateListOf(Screen.Tasks)
    }
    // 詳細を閉じるときに一覧へ頼む操作。一覧が画面にない間に届いた分は、戻ったときに受け取る
    val commands = remember { Channel<TasksCommand>(Channel.UNLIMITED) }
    val commandFlow = remember(commands) { commands.receiveAsFlow() }
    // 追加のシート。一覧の上に重ねて出し、一覧は後ろに見えたままにする。null は閉じている。
    // 入力した中身はシートが持ち、画面の作り直しと、アプリが止められた後も残る
    var addRequest: AddTaskInput? by rememberSaveable(stateSaver = NullableAddInputSaver) { mutableStateOf(null) }

    NavDisplay(
        backStack = backStack,
        onBack = { backStack.removeLastOrNull() },
        entryDecorators = listOf(
            rememberSaveableStateHolderNavEntryDecorator(),
            rememberViewModelStoreNavEntryDecorator(),
        ),
        entryProvider = { screen ->
            when (screen) {
                Screen.Tasks -> NavEntry(screen, contentKey = screen.key) {
                    TasksRoute(
                        onOpenTask = { backStack.add(Screen.Detail(it.value)) },
                        onReopenDetail = { taskId, edits ->
                            backStack.add(Screen.Detail(taskId.value, edits.mapNotNull(TaskEdit::toDraft)))
                        },
                        onAddTask = { due, listId ->
                            // ＋を2回続けて押しても、シートは1つ
                            if (addRequest == null) addRequest = AddTaskInput(due = due, listId = listId)
                        },
                        onReopenAdd = { failed ->
                            if (addRequest == null) addRequest = failed.toInput()
                        },
                        commands = commandFlow,
                        holdMessages = addRequest != null,
                    )
                }

                is Screen.Detail -> NavEntry(screen, contentKey = screen.key) {
                    TaskDetailRoute(
                        taskId = screen.taskId,
                        drafts = screen.drafts,
                        onClose = { result ->
                            commands.sendAll(TaskId(screen.taskId), result)
                            backStack.remove(screen)
                        },
                    )
                }
            }
        },
    )

    addRequest?.let { initial ->
        AddTaskSheet(
            initial = initial,
            onSubmit = { added ->
                // 続けて押しても、送るのは1回だけ。送るのは一覧で、シートを閉じた後も結果を伝える
                if (addRequest != null) {
                    addRequest = null
                    commands.trySend(TasksCommand.Create(added.toNewTask()))
                }
            },
            onClose = { addRequest = null },
        )
    }
}

private val NullableAddInputSaver: Saver<AddTaskInput?, Any> = Saver(
    save = { input -> input?.let { with(AddTaskInput.Saver) { save(it) } } ?: emptyList<String>() },
    restore = { saved -> (saved as? List<*>)?.takeIf { it.isNotEmpty() }?.let { AddTaskInput.Saver.restore(it) } },
)

private fun AddedTask.toNewTask() = NewTask(title, notes, due, listId)

private fun NewTask.toInput() = AddTaskInput(title, notes.orEmpty(), due, listId)

/** 詳細の閉じ方を、一覧への頼みごとにする。書きかけの文字を先に送り、完了は後 */
internal fun Channel<TasksCommand>.sendAll(taskId: TaskId, result: DetailResult) {
    result.delete?.let { trySend(TasksCommand.Delete(taskId, it.title, it.subtaskCount)) }
    // 先に、保存できた文字を伝える。そのあとに始めた保存の失敗だけを、一覧が伝える
    result.savedEdits.forEach { trySend(TasksCommand.EditSaved(taskId, it)) }
    // 一覧は渡された順を保存の順とみなす。先に始めた送っている最中の保存を渡し、そのあとに書きかけを送る
    result.savingEdits.forEach { trySend(TasksCommand.WatchEdit(taskId, it.edit, it.outcome)) }
    result.pendingEdits.forEach { trySend(TasksCommand.SaveEdit(taskId, it)) }
    result.operations.forEach { trySend(TasksCommand.WatchOperation(taskId, it.operation.toWatched(), it.outcome)) }
    if (result.completed) trySend(TasksCommand.Complete(taskId))
}

private fun DetailOperation.toWatched(): WatchedOperation = when (this) {
    DetailOperation.MOVE_LIST -> WatchedOperation.MOVE_LIST
    DetailOperation.DUE -> WatchedOperation.DUE
    DetailOperation.REOPEN -> WatchedOperation.REOPEN
    DetailOperation.REVERT -> WatchedOperation.REVERT
}

/** 保存できなかった文字を、詳細の入力欄に入れ直すための書きかけにする */
private fun TaskEdit.toDraft(): DetailDraft? = when (this) {
    is TaskEdit.Title -> DetailDraft(TextField.TITLE, title)
    is TaskEdit.Notes -> DetailDraft(TextField.NOTES, notes.orEmpty())
    else -> null
}
