package com.argama147.todaytodo.feature.tasks

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.TaskStatus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil

/** タスクのカード。カードの色はどの区分でも同じで、期限の札だけに区分の色を付ける。 */
@Composable
internal fun TaskCard(card: TaskCardState, category: DueCategory, today: LocalDate, modifier: Modifier = Modifier) {
    val task = card.task
    val completed = task.status == TaskStatus.COMPLETED
    Card(colors = taskCardColors(), modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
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
            Labels(card, category, today)
        }
    }
}

/** リスト名と期限の札 */
@Composable
private fun Labels(card: TaskCardState, category: DueCategory, today: LocalDate) {
    val colors = MaterialTheme.colorScheme
    Row(modifier = Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Label(
            text = card.listTitle.ifBlank { stringResource(R.string.tasks_untitled_list) },
            color = colors.surfaceContainerHighest,
            contentColor = colors.onSurfaceVariant,
            // リスト名が長いときは、期限のほうを残す
            modifier = Modifier.weight(1f, fill = false),
        )
        val due = dueText(category, card.task.due, today)
        if (due != null) {
            when (category) {
                DueCategory.EXPIRED -> Label(due, colors.errorContainer, colors.onErrorContainer)

                DueCategory.TOMORROW, DueCategory.DAY_AFTER_TOMORROW ->
                    Label(due, colors.tertiaryContainer, colors.onTertiaryContainer)

                else -> Label(due, colors.secondaryContainer, colors.onSecondaryContainer)
            }
        }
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

/** 期限の札の言葉。null は札を出さない区分 */
@Composable
private fun dueText(category: DueCategory, due: LocalDate?, today: LocalDate): String? = when (category) {
    DueCategory.TODAY, DueCategory.COMPLETED_TODAY, DueCategory.NO_DEADLINE -> null

    DueCategory.TOMORROW, DueCategory.DAY_AFTER_TOMORROW -> stringResource(category.labelRes)

    DueCategory.EXPIRED -> due?.let {
        stringResource(R.string.tasks_due_expired, formatDueDate(it, today), it.daysUntil(today))
    }

    DueCategory.WITHIN_WEEK, DueCategory.WITHIN_MONTH, DueCategory.LONG_TERM -> due?.let { formatDueDate(it, today) }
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
