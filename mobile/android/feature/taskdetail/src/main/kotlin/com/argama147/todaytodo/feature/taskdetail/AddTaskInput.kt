package com.argama147.todaytodo.feature.taskdetail

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import com.argama147.todo.shared.model.TaskListId
import kotlinx.datetime.LocalDate

/**
 * 追加のシートに入力している中身。画面の作り直しや、アプリが止められた後も残す（[Saver]）。
 *
 * @param due 選んだ期限。日付で持つので、開いたまま日付が変わっても動かない。null は期限なし
 * @param listId 選んだリスト。null は、まだ決まっていない（一番上のリストにする）
 */
data class AddTaskInput(
    val title: String = "",
    val notes: String = "",
    val due: LocalDate? = null,
    val listId: TaskListId? = null,
) {
    /** 書きかけか。空白と改行だけなら、書きかけではない。期限とリストだけを変えたときも書きかけにしない */
    val isDirty: Boolean get() = normalizeTitle(title).isNotEmpty() || normalizeNotes(notes) != null

    /** 追加できるか。タイトルが空のうちは追加できない */
    val canSubmit: Boolean get() = normalizeTitle(title).isNotEmpty()

    companion object {
        val Saver: Saver<AddTaskInput, Any> = listSaver(
            save = { listOf(it.title, it.notes, it.due?.toString().orEmpty(), it.listId?.value.orEmpty()) },
            restore = {
                AddTaskInput(
                    title = it[0],
                    notes = it[1],
                    due = it[2].takeIf(String::isNotEmpty)?.let(LocalDate::parse),
                    listId = it[3].takeIf(String::isNotEmpty)?.let(::TaskListId),
                )
            },
        )
    }
}

/** 「追加」を押して送る中身。タイトルとメモは、詳細と同じ決まりで整えてある */
data class AddedTask(val title: String, val notes: String?, val due: LocalDate?, val listId: TaskListId)

internal fun AddTaskInput.toAddedTask(listId: TaskListId): AddedTask =
    AddedTask(normalizeTitle(title), normalizeNotes(notes), due, listId)
