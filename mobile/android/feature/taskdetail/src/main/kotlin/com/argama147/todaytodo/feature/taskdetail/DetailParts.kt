package com.argama147.todaytodo.feature.taskdetail

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.TaskStatus
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * 入力欄と、その下の「やめる」「保存」。欄を離れると保存する（S1）。
 * 「保存」は入力を終える印で、押さずに離れても同じように保存する
 */
@Composable
internal fun TextEditor(
    edit: TextEdit,
    actions: TaskDetailActions,
    singleLine: Boolean,
    label: Int?,
    minLines: Int = 1,
) {
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var hadFocus by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
    val isTitle = edit.field == TextField.TITLE
    // 入力を始めたときは、続きを書きやすいように、カーソルを文字の最後に置く
    var value by remember { mutableStateOf(TextFieldValue(edit.text, TextRange(edit.text.length))) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = { changed ->
                // 打った時点で、保存する文字と同じ決まりで整える（改行、上限）。ViewModel からの文字で上書きはしない。
                // 速い入力や変換中に、遅れて届いた古い文字で打った分が消えるため
                val fixed = if (isTitle) sanitizeTitleInput(changed.text) else sanitizeNotesInput(changed.text)
                val textChanged = fixed != value.text
                value = if (fixed == changed.text) changed else changed.withText(fixed)
                if (textChanged) actions.textChange(fixed)
            },
            readOnly = edit.status == FieldStatus.Saving,
            singleLine = singleLine,
            minLines = minLines,
            label = label?.let { { Text(stringResource(it)) } },
            isError = edit.status is FieldStatus.Failed,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                imeAction = if (isTitle) ImeAction.Done else ImeAction.Default,
            ),
            keyboardActions = KeyboardActions(
                onDone = {
                    actions.commit()
                    focusManager.clearFocus()
                },
            ),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focusRequester)
                .onFocusChanged {
                    if (hadFocus && !it.isFocused) actions.commit()
                    hadFocus = it.isFocused
                },
        )
        FieldStatusText(edit.status)
        EditorButtons(enabled = edit.status != FieldStatus.Saving, actions = actions, onSave = {
            actions.commit()
            focusManager.clearFocus()
        })
    }
}

/** 入力欄の下の「やめる」「保存」 */
@Composable
private fun EditorButtons(enabled: Boolean, actions: TaskDetailActions, onSave: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        TextButton(onClick = actions.cancel, enabled = enabled) { Text(stringResource(R.string.detail_cancel)) }
        Button(onClick = onSave, enabled = enabled) { Text(stringResource(R.string.detail_save)) }
    }
}

/** 整えて文字が変わったときの値。カーソルは新しい文字の中に収め、変換中の印は外す */
private fun TextFieldValue.withText(fixed: String): TextFieldValue {
    val cursor = TextRange(selection.start.coerceAtMost(fixed.length), selection.end.coerceAtMost(fixed.length))
    return TextFieldValue(fixed, cursor)
}

/**
 * 保存に失敗して、別の欄へ移った後も残している欄。入力した文字と理由を出す。
 * 文字をタップすると、その文字から直せる。「やめる」で元の文字に戻す（S1）
 */
@Composable
internal fun RetainedEdit(edit: TextEdit, actions: TaskDetailActions, style: TextStyle) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = edit.text.ifBlank { stringResource(R.string.detail_untitled) },
            style = style,
            modifier = Modifier.fillMaxWidth().clickable { actions.startEdit(edit.field) },
        )
        FieldStatusText(edit.status)
        Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = { actions.cancelRetained(edit.field) }) {
                Text(stringResource(R.string.detail_cancel))
            }
        }
    }
}

/** 保存している最中と、失敗の理由。その項目のところに出す */
@Composable
internal fun FieldStatusText(status: FieldStatus) {
    when (status) {
        FieldStatus.Idle -> Unit

        FieldStatus.Saving -> Text(
            stringResource(R.string.detail_saving),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        is FieldStatus.Failed -> Text(
            stringResource(R.string.detail_save_failed, adviceText(status.reason)),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

/** 「今日・12月29日（火）」のように、言葉と日付。期限切れは経過日数を添える */
@Composable
internal fun dueText(due: LocalDate?, today: LocalDate): String {
    if (due == null) return stringResource(R.string.detail_due_none)
    val date = formatDate(due, today)
    return when {
        due == today -> stringResource(R.string.detail_due_today, date)
        due == today + DatePeriod(days = 1) -> stringResource(R.string.detail_due_tomorrow, date)
        due < today -> stringResource(R.string.detail_due_expired, date, due.daysUntil(today))
        else -> stringResource(R.string.detail_due_date, date)
    }
}

/** 失敗の理由ごとの、次にすること。一覧と同じ言葉 */
@Composable
internal fun adviceText(reason: AppError): String = stringResource(
    when (reason) {
        AppError.Network -> R.string.detail_reason_network

        AppError.NotFound -> R.string.detail_reason_not_found

        AppError.UpgradeRequired -> R.string.detail_reason_upgrade

        AppError.Unauthenticated,
        AppError.SessionExpired,
        AppError.ReauthRequired,
        AppError.AuthCodeInvalid,
        AppError.ScopeMissing,
        -> R.string.detail_reason_sign_in

        else -> R.string.detail_reason_later
    },
)
