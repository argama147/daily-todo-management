package com.argama147.todaytodo.feature.taskdetail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

/**
 * ＋から開く、追加のシート。一覧の上に出し、一覧は後ろに見えたままにする。
 * 入力した文字、期限、リストは、画面の作り直しと、アプリが止められた後も残す。
 * 背面に回っただけでは、追加も、閉じることもしない。送るのは一覧で、ここでは何も送らない
 *
 * @param initial はじめの中身。期限とリストは、＋を押したときに見えていたタブで決めて渡す
 * @param onSubmit 「追加」を押した。1回だけ呼ぶ。呼んだ後、呼び出し元がシートを外す
 * @param onClose 捨てて閉じる。書きかけなら、確かめてから呼ぶ
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddTaskSheet(
    initial: AddTaskInput,
    onSubmit: (AddedTask) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AddTaskViewModel = hiltViewModel(),
) {
    val lists by viewModel.lists.collectAsStateWithLifecycle()
    val today by viewModel.today.collectAsStateWithLifecycle()
    LifecycleResumeEffect(viewModel) {
        viewModel.onDateMayHaveChanged()
        onPauseOrDispose { }
    }
    var input by rememberSaveable(stateSaver = AddTaskInput.Saver) { mutableStateOf(initial) }
    var confirming by rememberSaveable { mutableStateOf(false) }
    var listSheetOpen by rememberSaveable { mutableStateOf(false) }
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    // 「追加」を続けて押しても、キーボードの「完了」と重なっても、送るのは1回だけ
    var submitted by remember { mutableStateOf(false) }

    // 選んでいたリストがなくなったら、一番上のリストにする
    val shownLists = lists.orEmpty()
    val list = shownLists.firstOrNull { it.id == input.listId } ?: shownLists.firstOrNull()
    LaunchedEffect(list?.id) { if (list != null && input.listId != list.id) input = input.copy(listId = list.id) }

    // 下へのスワイプと外側のタップ。書きかけなら閉じず、確かめる
    val sheetState = rememberGuardedSheetState(isDirty = { input.isDirty }, onBlocked = { confirming = true })
    val requestClose = rememberRequestClose(sheetState, { input.isDirty }, { confirming = true }, onClose)
    val submit = {
        if (!submitted && list != null && input.canSubmit) {
            submitted = true
            onSubmit(input.toAddedTask(list.id))
        }
    }

    GuardedSheet(sheetState, onRequestClose = requestClose, modifier = modifier) {
        AddTaskForm(
            input = input,
            list = list,
            today = today,
            onInputChange = { input = it },
            onSubmit = submit,
            onPickDate = { pickerOpen = true },
            onPickList = { listSheetOpen = true },
            modifier = Modifier.verticalScroll(rememberScrollState()).imePadding().padding(bottom = 16.dp),
        )
    }
    AddTaskDialogs(
        confirming = confirming,
        listSheetOpen = listSheetOpen,
        pickerOpen = pickerOpen,
        lists = shownLists,
        selectedList = list,
        due = input.due ?: today,
        onKeep = { confirming = false },
        onDiscard = onClose,
        onSelectList = {
            input = input.copy(listId = it)
            listSheetOpen = false
        },
        onCloseListSheet = { listSheetOpen = false },
        onSelectDue = {
            input = input.copy(due = it)
            pickerOpen = false
        },
        onClosePicker = { pickerOpen = false },
    )
}

/**
 * 追加のシートの上に重なるもの。捨てるかの確かめ、リストのシート、カレンダー。
 * リストのシートとカレンダーを閉じたときは、追加のシートに戻る。追加のシートまで閉じない
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddTaskDialogs(
    confirming: Boolean,
    listSheetOpen: Boolean,
    pickerOpen: Boolean,
    lists: List<TaskList>,
    selectedList: TaskList?,
    due: LocalDate,
    onKeep: () -> Unit,
    onDiscard: () -> Unit,
    onSelectList: (TaskListId) -> Unit,
    onCloseListSheet: () -> Unit,
    onSelectDue: (LocalDate) -> Unit,
    onClosePicker: () -> Unit,
) {
    if (confirming) DiscardDialog(onKeep = onKeep, onDiscard = onDiscard)
    if (listSheetOpen) {
        ModalBottomSheet(onDismissRequest = onCloseListSheet) {
            ListChoiceContent(
                title = stringResource(R.string.add_list_sheet_title),
                note = null,
                lists = lists,
                currentId = selectedList?.id,
                onSelect = onSelectList,
            )
        }
    }
    if (pickerOpen) DuePickerDialog(initial = due, onSelect = onSelectDue, onDismiss = onClosePicker)
}

/** 「入力した内容を捨てますか？」 */
@Composable
private fun DiscardDialog(onKeep: () -> Unit, onDiscard: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.add_discard_title)) },
        text = { Text(stringResource(R.string.add_discard_message)) },
        confirmButton = { TextButton(onClick = onDiscard) { Text(stringResource(R.string.add_discard_confirm)) } },
        dismissButton = { TextButton(onClick = onKeep) { Text(stringResource(R.string.add_discard_keep)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DuePickerDialog(initial: LocalDate, onSelect: (LocalDate) -> Unit, onDismiss: () -> Unit) {
    val pickerState = rememberDatePickerState(
        initialSelectedDateMillis = initial.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds(),
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    pickerState.selectedDateMillis?.let {
                        onSelect(Instant.fromEpochMilliseconds(it).toLocalDateTime(TimeZone.UTC).date)
                    } ?: onDismiss()
                },
            ) { Text(stringResource(R.string.detail_date_ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.detail_date_cancel)) } },
    ) { DatePicker(state = pickerState) }
}

/**
 * 追加のシートの外枠。
 * 「戻る」は ModalBottomSheet に任せない。任せると、シートを隠してから onDismissRequest を呼ぶので、
 * 書きかけで「入力に戻る」を選んでも、シートだけが隠れたままになる。自分で受けて、隠さずに確かめる。
 * 確かめている間の「戻る」は、確認のダイアログが受けて、確認だけを閉じる
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GuardedSheet(
    sheetState: SheetState,
    onRequestClose: () -> Unit,
    modifier: Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onRequestClose,
        sheetState = sheetState,
        modifier = modifier,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
    ) {
        BackHandler(onBack = onRequestClose)
        content()
    }
}

/**
 * 閉じてほしい、という求め。書きかけなら確かめに行き、空ならそのまま閉じる。
 * どこかでシートが先に隠れてしまっても、確かめている間は見えるように戻す
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberRequestClose(
    sheetState: SheetState,
    isDirty: () -> Boolean,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
): () -> Unit {
    val scope = rememberCoroutineScope()
    val currentIsDirty by rememberUpdatedState(isDirty)
    val currentOnConfirm by rememberUpdatedState(onConfirm)
    val currentOnClose by rememberUpdatedState(onClose)
    return remember(sheetState, scope) {
        {
            if (currentIsDirty()) {
                currentOnConfirm()
                if (sheetState.targetValue == SheetValue.Hidden) scope.launch { sheetState.show() }
            } else {
                currentOnClose()
            }
        }
    }
}

/** 書きかけのあいだは、下へのスワイプで閉じさせず、[onBlocked] で確かめに行く */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun rememberGuardedSheetState(isDirty: () -> Boolean, onBlocked: () -> Unit): SheetState {
    val currentIsDirty by rememberUpdatedState(isDirty)
    val currentOnBlocked by rememberUpdatedState(onBlocked)
    return rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { target ->
            if (target == SheetValue.Hidden && currentIsDirty()) {
                currentOnBlocked()
                false
            } else {
                true
            }
        },
    )
}
