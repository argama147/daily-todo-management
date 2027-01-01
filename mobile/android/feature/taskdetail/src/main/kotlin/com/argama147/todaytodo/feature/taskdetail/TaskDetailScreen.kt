package com.argama147.todaytodo.feature.taskdetail

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.TaskStatus
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TaskDetailScreen(
    state: TaskDetailUiState,
    actions: TaskDetailActions,
    modifier: Modifier = Modifier,
    datePickerInitiallyOpen: Boolean = false,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = {},
                actions = {
                    // タスクが見つからないときは出さない。移している間は押せない
                    if (state is TaskDetailUiState.Content) {
                        IconButton(onClick = actions.delete, enabled = state.listMove != FieldStatus.Saving) {
                            Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.detail_delete))
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = actions.back) {
                        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.detail_back))
                    }
                },
            )
        },
    ) { innerPadding ->
        // キーボードが出ている間も、入力欄と「やめる」「保存」が隠れないようにする
        Box(modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding).imePadding().fillMaxSize()) {
            when (state) {
                TaskDetailUiState.Loading -> CenteredMessage(stringResource(R.string.detail_loading))
                TaskDetailUiState.NotFound -> NotFound(actions.back)
                is TaskDetailUiState.Content -> DetailContent(state, actions, datePickerInitiallyOpen)
            }
        }
    }
}

@Composable
private fun CenteredMessage(text: String) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 開いているタスクが、別の端末で削除された */
@Composable
private fun NotFound(onBack: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(R.string.detail_not_found), style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onBack, modifier = Modifier.padding(top = 16.dp)) {
            Text(stringResource(R.string.detail_back))
        }
    }
}

@Composable
private fun DetailContent(state: TaskDetailUiState.Content, actions: TaskDetailActions, datePickerOpen: Boolean) {
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        TitleSection(state, actions)
        DueSection(state, actions, datePickerOpen)
        ListSection(state, actions)
        NotesSection(state, actions)
        RelatedSection(state)
        Text(
            stringResource(R.string.detail_updated, formatDateTime(state.updatedAt)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 24.dp),
        )
    }
}

@Composable
private fun TitleSection(state: TaskDetailUiState.Content, actions: TaskDetailActions) {
    val task = state.task
    val completed = task.status == TaskStatus.COMPLETED
    val edit = state.editing?.takeIf { it.field == TextField.TITLE }
    val retained = state.retained.firstOrNull { it.field == TextField.TITLE }
    Row(verticalAlignment = Alignment.Top) {
        IconButton(onClick = actions.toggleCompletion) {
            Icon(
                painter = painterResource(if (completed) R.drawable.ic_check_circle else R.drawable.ic_circle),
                contentDescription = stringResource(
                    if (completed) R.string.detail_reopen else R.string.detail_complete,
                ),
                tint = when {
                    completed -> MaterialTheme.colorScheme.primary
                    task.due?.let { it < state.today } == true -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.outline
                },
            )
        }
        Column(modifier = Modifier.weight(1f).padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (edit != null) {
                TextEditor(edit, actions, singleLine = false, label = R.string.detail_title_label)
            } else if (retained != null) {
                RetainedEdit(retained, actions, MaterialTheme.typography.headlineSmall)
            } else {
                Text(
                    text = task.title.ifBlank { stringResource(R.string.detail_untitled) },
                    style = MaterialTheme.typography.headlineSmall,
                    textDecoration = if (completed) TextDecoration.LineThrough else null,
                    color = MaterialTheme.colorScheme.run { if (completed) onSurfaceVariant else onSurface },
                    modifier = Modifier.fillMaxWidth().clickable { actions.startEdit(TextField.TITLE) },
                )
            }
            if (completed && state.completedAt != null) {
                Text(
                    stringResource(R.string.detail_completed_at, formatDateTime(state.completedAt)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (state.completion is FieldStatus.Failed) {
                Text(
                    stringResource(R.string.detail_reopen_failed, adviceText(state.completion.reason)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun DueSection(state: TaskDetailUiState.Content, actions: TaskDetailActions, datePickerInitiallyOpen: Boolean) {
    var pickerOpen by rememberSaveable { mutableStateOf(datePickerInitiallyOpen) }
    val due = state.task.due
    val expired = due != null && due < state.today
    LabeledSection(R.string.detail_due_label) {
        Text(
            text = dueText(due, state.today),
            style = MaterialTheme.typography.bodyLarge,
            color = if (expired) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.fillMaxWidth().clickable { pickerOpen = true },
        )
        val tomorrow = state.today + DatePeriod(days = 1)
        // 日曜は「来週へ」が明日と同じ日になる。選んだ色は、先に並ぶ「明日へ」だけに付ける
        val choices = listOf(
            stringResource(R.string.detail_to_today) to state.today,
            stringResource(R.string.detail_to_tomorrow) to tomorrow,
            stringResource(R.string.detail_to_next_week, formatShortDate(state.nextWeek)) to state.nextWeek,
            stringResource(R.string.detail_to_none) to null,
        )
        val selectedIndex = choices.indexOfFirst { it.second == due }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            choices.forEachIndexed { index, (label, date) ->
                FilterChip(
                    selected = index == selectedIndex,
                    onClick = { actions.selectDue(date) },
                    label = { Text(label) },
                )
            }
        }
        FieldStatusText(state.due)
    }
    if (pickerOpen) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = (due ?: state.today).atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(),
        )
        DatePickerDialog(
            onDismissRequest = { pickerOpen = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerOpen = false
                        pickerState.selectedDateMillis?.let {
                            actions.selectDue(Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).date)
                        }
                    },
                ) { Text(stringResource(R.string.detail_date_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { pickerOpen = false }) { Text(stringResource(R.string.detail_date_cancel)) }
            },
        ) { DatePicker(state = pickerState) }
    }
}

@Composable
private fun NotesSection(state: TaskDetailUiState.Content, actions: TaskDetailActions) {
    val edit = state.editing?.takeIf { it.field == TextField.NOTES }
    val retained = state.retained.firstOrNull { it.field == TextField.NOTES }
    val notes = state.task.notes.orEmpty()
    LabeledSection(R.string.detail_notes_label) {
        when {
            edit != null -> TextEditor(edit, actions, singleLine = false, label = null, minLines = MEMO_MIN_LINES)

            retained != null -> RetainedEdit(retained, actions, MaterialTheme.typography.bodyLarge)

            notes.isBlank() -> Text(
                stringResource(R.string.detail_notes_add),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().clickable { actions.startEdit(TextField.NOTES) },
            )

            else -> Text(
                text = linkified(notes),
                style = MaterialTheme.typography.bodyLarge,
                // URL を押すと、ブラウザで開く。ほかの所を押すと、入力欄に変わる
                modifier = Modifier.fillMaxWidth().clickable { actions.startEdit(TextField.NOTES) },
            )
        }
    }
}

private const val MEMO_MIN_LINES = 3

private val UrlPattern = Regex("""https?://[^\s]+""")

/** メモの URL を、押すとブラウザで開くリンクにする */
@Composable
private fun linkified(notes: String) = buildAnnotatedString {
    val style = TextLinkStyles(
        SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline),
    )
    var last = 0
    UrlPattern.findAll(notes).forEach { match ->
        append(notes.substring(last, match.range.first))
        withLink(LinkAnnotation.Url(match.value, style)) { append(match.value) }
        last = match.range.last + 1
    }
    append(notes.substring(last))
}

/** 親とサブタスクは表示だけ。直せない */
@Composable
private fun RelatedSection(state: TaskDetailUiState.Content) {
    if (state.parent != null) {
        LabeledSection(R.string.detail_parent) { RelatedRow(state.parent, state.today) }
    }
    if (state.subtasks.isNotEmpty()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(R.string.detail_subtasks, state.subtasks.size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            state.subtasks.forEach { RelatedRow(it, state.today) }
        }
    }
}

@Composable
private fun RelatedRow(task: RelatedTask, today: LocalDate) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            task.title.ifBlank { stringResource(R.string.detail_untitled) },
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.weight(1f),
        )
        val trailing = when {
            task.completed -> stringResource(R.string.detail_related_completed)
            task.due != null -> formatDate(task.due, today)
            else -> null
        }
        if (trailing != null) {
            Text(
                trailing,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun LabeledSection(@StringRes label: Int, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            stringResource(label),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        content()
    }
}

/** リストの欄。タップすると、すべてのリストから移す先を選ぶシートを出す（U2） */
@Composable
private fun ListSection(state: TaskDetailUiState.Content, actions: TaskDetailActions) {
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
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(bottom = 24.dp)) {
            Text(
                stringResource(R.string.detail_list_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            val note = when {
                state.parent != null ->
                    stringResource(R.string.detail_list_sheet_subtask, state.parent.title)

                state.subtasks.isNotEmpty() -> stringResource(R.string.detail_list_sheet_with_subtasks)

                else -> null
            }
            if (note != null) {
                Text(
                    note,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                )
            }
            state.lists.forEach { list ->
                ListChoice(list, current = list.id == state.task.listId, onSelect = { onSelect(list.id) })
            }
        }
    }
}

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
            .clearAndSetSemantics { contentDescription = description; selected = current; role = Role.RadioButton }
            .padding(horizontal = 24.dp, vertical = 14.dp),
    ) {
        Text(name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (current) {
            Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}
