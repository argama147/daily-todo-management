package com.argama147.todaytodo.feature.taskdetail

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * 詳細画面の入口。画面の切り替えは app がまとめる。
 *
 * @param drafts 「入力に戻る」で開き直すときの、入力した文字。1つ目を入力中、残りを残した欄にする
 * @param onClose 閉じる操作。書きかけの文字と完了は、app が一覧へ渡す
 */
@Composable
fun TaskDetailRoute(
    taskId: String,
    drafts: List<DetailDraft>,
    onClose: (DetailResult) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: TaskDetailViewModel =
        hiltViewModel<TaskDetailViewModel, TaskDetailViewModel.Factory>(
            key = taskId,
            creationCallback = { factory -> factory.create(taskId, drafts) },
        ),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val actions = remember(viewModel) {
        TaskDetailActions(
            back = viewModel::onBack,
            toggleCompletion = viewModel::onToggleCompletion,
            startEdit = viewModel::onStartEdit,
            textChange = viewModel::onTextChange,
            commit = viewModel::onCommit,
            cancel = viewModel::onCancel,
            cancelRetained = viewModel::onCancelRetained,
            selectDue = viewModel::onDueSelected,
            moveToList = viewModel::onMoveToList,
            delete = viewModel::onDelete,
        )
    }
    val currentOnClose by rememberUpdatedState(onClose)
    LaunchedEffect(viewModel) { viewModel.closes.collect { currentOnClose(it) } }
    BackHandler(onBack = viewModel::onBack)
    // 日付が変わったら、言葉とボタンの日付も変える
    LifecycleResumeEffect(viewModel) {
        viewModel.onDateMayHaveChanged()
        onPauseOrDispose { }
    }
    // 背面に回ったら保存する。入力欄は開いたままにする
    LifecycleStartEffect(viewModel) {
        onStopOrDispose { viewModel.onBackground() }
    }
    TaskDetailScreen(state, actions, modifier)
}
