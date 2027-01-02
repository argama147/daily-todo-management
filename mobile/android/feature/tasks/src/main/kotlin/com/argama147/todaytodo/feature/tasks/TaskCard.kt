package com.argama147.todaytodo.feature.tasks

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.TaskStatus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

/**
 * タスクのカード。カードの色はどのタブでも同じで、期限の札だけに区分の色を付ける。
 *
 * @param dragged 長押しでつかんでいる間だけ true。浮かせて見せる
 */
@Composable
internal fun TaskCard(
    card: TaskCardState,
    today: LocalDate,
    onCompletedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit = {},
    dragged: Boolean = false,
    accessibilityActions: List<CustomAccessibilityAction> = emptyList(),
) {
    val task = card.task
    val completed = task.status == TaskStatus.COMPLETED
    val elevation by animateDpAsState(if (dragged) 6.dp else 0.dp, label = "card-elevation")
    val pending = card.pending
    val pendingDescription = stringResource(R.string.tasks_adding)
    Card(
        onClick = onClick,
        // 応答を待っている間は、タップしても開かない。もうすぐ ID が替わるため
        enabled = !pending,
        colors = if (dragged) draggedCardColors() else taskCardColors(),
        elevation = CardDefaults.cardElevation(defaultElevation = elevation),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(modifier = Modifier.padding(start = 4.dp, end = 16.dp)) {
            CompletionButton(card, completed, onCompletedChange)
            CardText(
                card,
                completed,
                today,
                modifier = Modifier
                    .weight(1f)
                    .semantics(mergeDescendants = true) {
                        customActions = if (pending) emptyList() else accessibilityActions
                        if (pending) stateDescription = pendingDescription
                    },
            )
        }
    }
}

/** 完了にする丸ボタン（W13）。完了したカードでは、未完了に戻す（W14） */
@Composable
private fun CompletionButton(card: TaskCardState, completed: Boolean, onCompletedChange: (Boolean) -> Unit) {
    val title = card.task.title.ifBlank { stringResource(R.string.tasks_untitled) }
    val colors = MaterialTheme.colorScheme
    IconButton(onClick = { onCompletedChange(!completed) }, enabled = !card.pending) {
        Icon(
            painter = painterResource(if (completed) R.drawable.ic_check_circle else R.drawable.ic_circle),
            contentDescription = stringResource(
                if (completed) R.string.tasks_reopen else R.string.tasks_complete,
                title,
            ),
            tint = when {
                completed -> colors.primary
                card.dueLabel == DueCategory.EXPIRED -> colors.error
                else -> colors.outline
            },
        )
    }
}

@Composable
private fun CardText(card: TaskCardState, completed: Boolean, today: LocalDate, modifier: Modifier) {
    val task = card.task
    Column(
        modifier = modifier.padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = task.title.ifBlank { stringResource(R.string.tasks_untitled) },
            style = MaterialTheme.typography.bodyLarge,
            color = if (completed) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
            textDecoration = if (completed) TextDecoration.LineThrough else null,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val notes = task.notes.firstLine()
        if (notes != null && !completed) {
            Text(
                text = notes,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (card.completedOn != null) {
            Text(
                text = completedText(card.completedOn, today),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Labels(card, today)
    }
}

/** リスト名と期限の札 */
@Composable
private fun Labels(card: TaskCardState, today: LocalDate) {
    val due = card.dueLabel?.let { dueText(it, card.task.due, today) }
    if (card.listTitle == null && due == null) return
    Row(modifier = Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (card.listTitle != null) {
            Label(
                text = card.listTitle.ifBlank { stringResource(R.string.tasks_untitled_list) },
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                // リスト名が長いときは、期限のほうを残す
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        if (due != null) DueLabel(due, card.dueLabel)
    }
}

@Composable
private fun DueLabel(text: String, category: DueCategory) {
    val colors = MaterialTheme.colorScheme
    when (category) {
        DueCategory.EXPIRED -> Label(text, colors.errorContainer, colors.onErrorContainer)

        DueCategory.TODAY -> Label(text, colors.primaryContainer, colors.onPrimaryContainer)

        DueCategory.TOMORROW, DueCategory.DAY_AFTER_TOMORROW ->
            Label(text, colors.tertiaryContainer, colors.onTertiaryContainer)

        else -> Label(text, colors.secondaryContainer, colors.onSecondaryContainer)
    }
}

@Composable
private fun Label(text: String, color: Color, contentColor: Color, modifier: Modifier = Modifier) {
    Surface(color = color, contentColor = contentColor, shape = MaterialTheme.shapes.extraSmall, modifier = modifier) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
internal fun taskCardColors(): CardColors =
    CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)

@Composable
private fun draggedCardColors(): CardColors =
    CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest)

/** 期限の札の言葉。null は期限がないもの */
@Composable
private fun dueText(category: DueCategory, due: LocalDate?, today: LocalDate): String? = when (category) {
    DueCategory.COMPLETED_TODAY, DueCategory.NO_DEADLINE -> null

    DueCategory.TODAY -> stringResource(R.string.tasks_due_today)

    DueCategory.TOMORROW, DueCategory.DAY_AFTER_TOMORROW -> stringResource(category.labelRes)

    DueCategory.EXPIRED -> due?.let {
        stringResource(R.string.tasks_due_expired, formatDueDate(it, today), it.daysUntil(today))
    }

    DueCategory.WITHIN_WEEK, DueCategory.WITHIN_MONTH, DueCategory.LONG_TERM -> due?.let { formatDueDate(it, today) }
}

@Composable
private fun completedText(completedOn: LocalDate, today: LocalDate): String =
    if (completedOn == today) {
        stringResource(R.string.tasks_completed_today)
    } else {
        stringResource(R.string.tasks_completed_on, formatDueDate(completedOn, today))
    }

/** メモの1行目。空の行は飛ばす */
private fun String?.firstLine(): String? = this?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }

@get:StringRes
internal val DueCategory.labelRes: Int
    get() = when (this) {
        DueCategory.EXPIRED -> R.string.tasks_category_expired
        DueCategory.TODAY -> R.string.tasks_category_today
        DueCategory.COMPLETED_TODAY -> R.string.tasks_category_completed
        DueCategory.TOMORROW -> R.string.tasks_category_tomorrow
        DueCategory.DAY_AFTER_TOMORROW -> R.string.tasks_category_day_after_tomorrow
        DueCategory.WITHIN_WEEK -> R.string.tasks_category_within_week
        DueCategory.WITHIN_MONTH -> R.string.tasks_category_within_month
        DueCategory.LONG_TERM -> R.string.tasks_category_long_term
        DueCategory.NO_DEADLINE -> R.string.tasks_category_no_deadline
    }
