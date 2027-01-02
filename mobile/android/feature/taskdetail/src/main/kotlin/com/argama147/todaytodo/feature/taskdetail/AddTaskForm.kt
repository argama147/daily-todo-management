package com.argama147.todaytodo.feature.taskdetail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.argama147.todo.shared.model.TaskList
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** メモは1行で始まり、4行まで伸びる */
private const val NOTES_MAX_LINES = 4

/** 期限の5つのボタンのうち、どれを選んだ色にするか */
internal enum class AddDueChoice { TODAY, TOMORROW, NEXT_WEEK, DATE, NONE }

/**
 * いまの期限に当たるボタン。日曜は「明日」と「来週」が同じ日になるので、先に並ぶ「明日」だけを選んだ色にする。
 * 期限は日付で持つので、日付が変わると、ボタンの色と言葉だけが合わせ直される
 */
internal fun dueChoiceOf(due: LocalDate?, today: LocalDate): AddDueChoice = when {
    due == null -> AddDueChoice.NONE
    due == today -> AddDueChoice.TODAY
    due == today + DatePeriod(days = 1) -> AddDueChoice.TOMORROW
    due == nextWeekStart(today) -> AddDueChoice.NEXT_WEEK
    else -> AddDueChoice.DATE
}

/**
 * 追加のシートの中身。外枠（シート）や ViewModel と分けてあり、共有から追加（U4）でも使える。
 *
 * @param list いま選んでいるリスト。null は、選べるリストがない
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddTaskForm(
    input: AddTaskInput,
    list: TaskList?,
    today: LocalDate,
    onInputChange: (AddTaskInput) -> Unit,
    onSubmit: () -> Unit,
    onPickDate: () -> Unit,
    onPickList: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    Column(modifier = modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.add_title), style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = input.title,
            // 打った時点で、保存する文字と同じ決まりで整える（改行、上限）
            onValueChange = { onInputChange(input.copy(title = sanitizeTitleInput(it))) },
            label = { Text(stringResource(R.string.add_task_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
            // 「追加」と同じ。空のときは何もしない
            keyboardActions = KeyboardActions(onDone = { if (input.canSubmit && list != null) onSubmit() }),
            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
        )
        OutlinedTextField(
            value = input.notes,
            onValueChange = { onInputChange(input.copy(notes = sanitizeNotesInput(it))) },
            label = { Text(stringResource(R.string.add_notes_label)) },
            minLines = 1,
            maxLines = NOTES_MAX_LINES,
            modifier = Modifier.fillMaxWidth(),
        )
        DueChoices(input.due, today, onInputChange = { onInputChange(input.copy(due = it)) }, onPickDate = onPickDate)
        ListField(list, onClick = onPickList)
        Button(onClick = onSubmit, enabled = input.canSubmit && list != null, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.add_submit))
        }
    }
}

/** 期限の5つのボタン。幅が足りないときや文字が大きいときは折り返す */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DueChoices(
    due: LocalDate?,
    today: LocalDate,
    onInputChange: (LocalDate?) -> Unit,
    onPickDate: () -> Unit,
) {
    val selected = dueChoiceOf(due, today)
    val labels = mapOf(
        AddDueChoice.TODAY to stringResource(R.string.add_due_today),
        AddDueChoice.TOMORROW to stringResource(R.string.add_due_tomorrow),
        AddDueChoice.NEXT_WEEK to stringResource(R.string.add_due_next_week),
        AddDueChoice.DATE to
            (
                due?.takeIf { selected == AddDueChoice.DATE }?.let(::formatShortDate)
                    ?: stringResource(R.string.add_due_pick)
                ),
        AddDueChoice.NONE to stringResource(R.string.add_due_none),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AddDueChoice.entries.forEach { choice ->
            val label = labels.getValue(choice)
            FilterChip(
                selected = choice == selected,
                onClick = {
                    when (choice) {
                        AddDueChoice.TODAY -> onInputChange(today)
                        AddDueChoice.TOMORROW -> onInputChange(today + DatePeriod(days = 1))
                        AddDueChoice.NEXT_WEEK -> onInputChange(nextWeekStart(today))
                        AddDueChoice.DATE -> onPickDate()
                        AddDueChoice.NONE -> onInputChange(null)
                    }
                },
                label = { Text(label) },
                modifier = Modifier.semantics { contentDescription = "期限、$label" },
            )
        }
    }
}

/** リストの欄。タップすると、リストを選ぶシートを出す */
@Composable
private fun ListField(list: TaskList?, onClick: () -> Unit) {
    val name = list?.title?.ifBlank { stringResource(R.string.detail_untitled_list) }.orEmpty()
    val description = stringResource(R.string.add_list_change, name)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                enabled = list != null,
                onClickLabel = stringResource(R.string.add_list_sheet_title),
                onClick = onClick,
            )
            .semantics {
                contentDescription = description
                role = Role.Button
            },
    ) {
        Text(
            stringResource(R.string.add_list_label),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 8.dp))
    }
}
