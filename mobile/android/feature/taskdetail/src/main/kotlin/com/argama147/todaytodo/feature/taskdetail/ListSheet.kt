package com.argama147.todaytodo.feature.taskdetail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId

/** リストの欄。タップすると、すべてのリストから移す先を選ぶシートを出す（U2） */
@Composable
internal fun ListSection(state: TaskDetailUiState.Content, actions: TaskDetailActions) {
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    val listName = state.listTitle.ifBlank { stringResource(R.string.detail_untitled_list) }
    val moving = state.listMove == FieldStatus.Saving
    val changeDescription = stringResource(R.string.detail_list_change, listName)
    LabeledSection(R.string.detail_list_label) {
        Text(
            text = listName,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !moving, onClickLabel = stringResource(R.string.detail_list_sheet_title)) {
                    // 入力中の文字を先に保存し、キーボードを閉じてからシートを出す
                    actions.commit()
                    focusManager.clearFocus()
                    sheetOpen = true
                }
                .semantics { contentDescription = changeDescription },
        )
        if (moving) {
            Text(
                stringResource(R.string.detail_list_moving),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.listMove is FieldStatus.Failed) {
            Text(
                stringResource(R.string.detail_list_move_failed, adviceText(state.listMove.reason)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
    if (sheetOpen) {
        ListSheet(state, onSelect = {
            sheetOpen = false
            actions.moveToList(it)
        }, onDismiss = { sheetOpen = false })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListSheet(state: TaskDetailUiState.Content, onSelect: (TaskListId) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) { ListSheetContent(state, onSelect) }
}

/** 詳細のリストのシートの中身。画像のテストでは、これだけを撮る */
@Composable
internal fun ListSheetContent(state: TaskDetailUiState.Content, onSelect: (TaskListId) -> Unit) {
    val note = when {
        state.parent != null -> stringResource(R.string.detail_list_sheet_subtask, state.parent.title)
        state.subtasks.isNotEmpty() -> stringResource(R.string.detail_list_sheet_with_subtasks)
        else -> null
    }
    ListChoiceContent(
        title = stringResource(R.string.detail_list_sheet_title),
        note = note,
        lists = state.lists,
        currentId = state.task.listId,
        onSelect = onSelect,
    )
}

/**
 * リストを選ぶシートの中身。詳細の移動と、追加のシートが使う。
 * 見出しと説明は上に残し、リストの行だけをスクロールする。開いたとき、いまのリストが見える位置にする
 * （リストが多くても、最後まで選べる）
 */
@Composable
internal fun ListChoiceContent(
    title: String,
    note: String?,
    lists: List<TaskList>,
    currentId: TaskListId?,
    onSelect: (TaskListId) -> Unit,
) {
    Column(modifier = Modifier.padding(bottom = 24.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
        )
        if (note != null) {
            Text(
                note,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
        }
        val currentIndex = lists.indexOfFirst { it.id == currentId }
        val listState = rememberLazyListState(initialFirstVisibleItemIndex = (currentIndex - 1).coerceAtLeast(0))
        LazyColumn(state = listState, modifier = Modifier.weight(1f, fill = false).testTag(LIST_SHEET_ROWS_TAG)) {
            items(lists, key = { it.id.value }) { list ->
                ListChoice(list, current = list.id == currentId, onSelect = { onSelect(list.id) })
            }
        }
    }
}

/** リストの行が並ぶ所の印。画面のテストで、スクロールする所を見つけるのに使う */
internal const val LIST_SHEET_ROWS_TAG = "list_sheet_rows"

/** シートの1行。いまのリストには印を付ける。読み上げでは、いまのリストかどうかも伝える */
@Composable
private fun ListChoice(list: TaskList, current: Boolean, onSelect: () -> Unit) {
    val name = list.title.ifBlank { stringResource(R.string.detail_untitled_list) }
    val description = if (current) stringResource(R.string.detail_list_sheet_current, name) else name
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = current, role = Role.RadioButton, onClick = onSelect)
            .clearAndSetSemantics {
                contentDescription = description
                selected = current
                role = Role.RadioButton
            }
            .padding(horizontal = 24.dp, vertical = 14.dp),
    ) {
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (current) {
            Icon(
                painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}
