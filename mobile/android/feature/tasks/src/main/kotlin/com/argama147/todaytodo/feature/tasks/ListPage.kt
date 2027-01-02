package com.argama147.todaytodo.feature.tasks

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.argama147.todo.shared.model.ListSortOrder
import com.argama147.todo.shared.model.TaskId
import kotlinx.datetime.LocalDate

private const val CHEVRON_OPEN_DEGREES = 90f

/** 並び順のボタンは、押せる範囲の分だけ上に余白を持つので、一覧の余白を減らす */
private val ListPaddingWithMenu =
    PaddingValues(start = 16.dp, top = 4.dp, end = 16.dp, bottom = 12.dp + AddButtonClearance)

/** サブタスク1段分の字下げ */
private val IndentPerDepth = 32.dp

/** リスト別の1リスト。完了したタスクは、開くまで畳んでおく */
@Composable
internal fun ListPage(
    tab: ListTab,
    today: LocalDate,
    actions: TasksActions,
    completedInitiallyOpen: Boolean = false,
) {
    var completedOpen by rememberSaveable { mutableStateOf(completedInitiallyOpen) }
    val listState = rememberLazyListState()
    val reorder = rememberReorderState(tab.active, listState, onMove = actions.moveTask)
    val canReorder = tab.sortOrder == ListSortOrder.MANUAL
    ScrollToTopOnNewFirst(listState, tab.active.firstOrNull()?.task?.id)
    LazyColumn(
        modifier = Modifier.fillMaxSize().reorderable(reorder, enabled = canReorder),
        state = listState,
        contentPadding = if (tab.active.isEmpty()) ListPadding else ListPaddingWithMenu,
        verticalArrangement = CardSpacing,
    ) {
        if (tab.active.isNotEmpty()) {
            item(key = "sort-order") {
                SortOrderMenu(tab.sortOrder, onSelect = { actions.selectSortOrder(tab.list.id, it) })
            }
        }
        items(reorder.cards, key = { it.task.id.value }) { card ->
            val id = card.task.id
            val moving = reorder.isMoving(id)
            TaskCard(
                card = card,
                today = today,
                onCompletedChange = { actions.setCompleted(id, it) },
                onClick = { actions.openTask(id) },
                modifier = Modifier
                    .zIndex(if (moving) 1f else 0f)
                    .then(if (moving) Modifier.animateItem(placementSpec = null) else Modifier.animateItem())
                    .graphicsLayer { translationY = reorder.offsetOf(id) }
                    .padding(start = IndentPerDepth * card.depth),
                dragged = reorder.isDragged(id),
                accessibilityActions = if (canReorder &&
                    !card.pending
                ) {
                    moveActions(tab.active, id, actions.moveTask)
                } else {
                    emptyList()
                },
            )
        }
        completedSection(tab, today, actions, completedOpen, onToggle = { completedOpen = !completedOpen })
    }
}

/** 「完了（N件）」と、開いているときの完了したカード。完了も未完了もなければ、空の言葉 */
private fun LazyListScope.completedSection(
    tab: ListTab,
    today: LocalDate,
    actions: TasksActions,
    open: Boolean,
    onToggle: () -> Unit,
) {
    if (tab.completed.isNotEmpty()) {
        item(key = "completed-header") {
            CompletedHeader(
                count = tab.completed.size,
                open = open,
                onToggle = onToggle,
                modifier = Modifier.animateItem(),
            )
        }
        if (open) {
            items(tab.completed, key = { it.task.id.value }) { card ->
                TaskCard(
                    card = card,
                    today = today,
                    onCompletedChange = { actions.setCompleted(card.task.id, it) },
                    onClick = { actions.openTask(card.task.id) },
                    modifier = Modifier.animateItem(),
                )
            }
        }
    } else if (tab.active.isEmpty()) {
        item(key = "empty") {
            Message(stringResource(R.string.tasks_empty_list), modifier = Modifier.fillParentMaxSize())
        }
    }
}

/** 画面読み上げでは長押しで動かせないので、1つずつ動かす操作を付ける */
@Composable
private fun moveActions(
    cards: List<TaskCardState>,
    id: TaskId,
    onMove: (TaskId, previousId: TaskId?) -> Unit,
): List<CustomAccessibilityAction> = listOf(
    stringResource(R.string.tasks_move_up) to cards.movedUp(id),
    stringResource(R.string.tasks_move_down) to cards.movedDown(id),
).mapNotNull { (label, moved) ->
    if (moved == null) return@mapNotNull null
    CustomAccessibilityAction(label) {
        onMove(id, moved.previousSiblingOf(id))
        true
    }
}

/** 一覧の右上で選ぶ並び順（L4） */
@Composable
private fun SortOrderMenu(sortOrder: ListSortOrder, onSelect: (ListSortOrder) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Box {
            TextButton(onClick = { open = true }) {
                Text(stringResource(sortOrder.labelRes))
                Icon(painterResource(R.drawable.ic_arrow_drop_down), contentDescription = null)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                ListSortOrder.entries.forEach { choice ->
                    val isSelected = choice == sortOrder
                    val highlight = if (isSelected) {
                        Modifier.background(MaterialTheme.colorScheme.secondaryContainer)
                    } else {
                        Modifier
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(choice.labelRes)) },
                        onClick = {
                            open = false
                            onSelect(choice)
                        },
                        modifier = highlight.semantics { selected = isSelected },
                    )
                }
            }
        }
    }
}

/** 「完了（N件）」。押すと、完了したタスクを開け閉めする */
@Composable
private fun CompletedHeader(count: Int, open: Boolean, onToggle: () -> Unit, modifier: Modifier = Modifier) {
    val rotation by animateFloatAsState(if (open) CHEVRON_OPEN_DEGREES else 0f, label = "completed-chevron")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(
                onClickLabel = stringResource(if (open) R.string.tasks_collapse else R.string.tasks_expand),
                role = Role.Button,
                onClick = onToggle,
            )
            .heightIn(min = 48.dp)
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.rotate(rotation),
        )
        Text(
            text = stringResource(R.string.tasks_completed_section, count),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@get:StringRes
private val ListSortOrder.labelRes: Int
    get() = when (this) {
        ListSortOrder.MANUAL -> R.string.tasks_sort_manual
        ListSortOrder.DUE_DATE -> R.string.tasks_sort_due_date
    }
