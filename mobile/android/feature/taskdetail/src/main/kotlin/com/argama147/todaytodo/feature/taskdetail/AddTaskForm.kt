package com.argama147.todaytodo.feature.taskdetail

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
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
    // 「入力に戻る」で開き直したときも、続きを書きやすいように、カーソルを文字の最後に置く。
    // 画面の作り直しでも、文字とカーソルが消えない
    var titleValue by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(input.title, TextRange(input.title.length)))
    }
    val sheetTitle = stringResource(R.string.add_title)
    // 見出しの文字は出さない。読み上げでは、シートを開いたときに「タスクを追加」と伝える
    Column(
        modifier = modifier.semantics { paneTitle = sheetTitle },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = titleValue,
            // 打った時点で、保存する文字と同じ決まりで整える（改行、上限）
            onValueChange = { changed ->
                val fixed = sanitizeTitleInput(changed.text)
                titleValue = if (fixed == changed.text) changed else changed.withText(fixed)
                onInputChange(input.copy(title = fixed))
            },
            label = { Text(stringResource(R.string.add_task_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
            // 「追加」と同じ。空のときは何もしない
            keyboardActions = KeyboardActions(onDone = { if (input.canSubmit && list != null) onSubmit() }),
            modifier = Modifier.fillMaxWidth().padding(horizontal = SIDE_PADDING).focusRequester(focusRequester),
        )
        OutlinedTextField(
            value = input.notes,
            onValueChange = { onInputChange(input.copy(notes = sanitizeNotesInput(it))) },
            label = { Text(stringResource(R.string.add_notes_label)) },
            minLines = 1,
            maxLines = NOTES_MAX_LINES,
            modifier = Modifier.fillMaxWidth().padding(horizontal = SIDE_PADDING),
        )
        DueChoices(input.due, today, onInputChange = { onInputChange(input.copy(due = it)) }, onPickDate = onPickDate)
        // 左がリスト、右が「追加」。リスト名が長いときはリストのほうを省略し、「追加」は縮めない
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = SIDE_PADDING),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ListField(list, onClick = onPickList, modifier = Modifier.weight(1f))
            Button(
                onClick = onSubmit,
                enabled = input.canSubmit && list != null,
                modifier = Modifier.heightIn(min = MIN_TOUCH),
            ) {
                Text(stringResource(R.string.add_submit), maxLines = 1, softWrap = false)
            }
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
    // ふつうの文字の大きさで幅 411dp なら1行に収まるよう、間と左右の余白を詰める。360dp や大きい文字では折り返す
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = CHIPS_SIDE_PADDING),
        horizontalArrangement = Arrangement.spacedBy(CHIPS_GAP),
    ) {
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

/** リストの欄。左にリストのアイコン、右に ▼ を付けて、押せると分かるようにする。タップすると、リストを選ぶシートを出す */
@Composable
private fun ListField(list: TaskList?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val name = list?.title?.ifBlank { stringResource(R.string.detail_untitled_list) }.orEmpty()
    val description = stringResource(R.string.add_list_change, name)
    Row(
        modifier = modifier
            .heightIn(min = MIN_TOUCH)
            .clickable(
                enabled = list != null,
                onClickLabel = stringResource(R.string.add_list_sheet_title),
                onClick = onClick,
            )
            .semantics {
                contentDescription = description
                role = Role.Button
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(painterResource(R.drawable.ic_list), contentDescription = null)
        Text(
            name,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(painterResource(R.drawable.ic_arrow_drop_down), contentDescription = null)
    }
}

/** 整えて文字が変わったときの値。カーソルは新しい文字の中に収め、変換中の印は外す */
private fun TextFieldValue.withText(fixed: String): TextFieldValue {
    val cursor = TextRange(selection.start.coerceAtMost(fixed.length), selection.end.coerceAtMost(fixed.length))
    return TextFieldValue(fixed, cursor)
}

private val SIDE_PADDING = 24.dp
private val CHIPS_SIDE_PADDING = 8.dp
private val CHIPS_GAP = 6.dp
private val MIN_TOUCH = 48.dp
