package com.argama147.todaytodo.feature.tasks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** 一覧画面の入口。画面の切り替えは app がまとめる。 */
@Composable
fun TasksRoute(modifier: Modifier = Modifier, viewModel: TasksViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val actions = remember(viewModel) {
        TasksActions(
            refresh = { viewModel.refresh() },
            pullToRefresh = { viewModel.refresh(RefreshTrigger.PULL) },
            selectViewMode = viewModel::onViewModeSelected,
            dueTabShown = viewModel::onDueTabShown,
            listTabShown = viewModel::onListTabShown,
            selectSortOrder = viewModel::onSortOrderSelected,
            setCompleted = viewModel::onCompletedChanged,
            undoCompleted = { viewModel.onCompletedChanged(it, completed = false, fromUndo = true) },
            moveTask = viewModel::onTaskMoved,
            messageShown = viewModel::onMessageShown,
        )
    }
    DateChangeEffect(viewModel)
    TasksScreen(state, actions, modifier)
}

/** 日付が変わったかもしれないときに知らせる。Web版の1分ごとの確認の代わり（W12） */
@Composable
private fun DateChangeEffect(viewModel: TasksViewModel) {
    LifecycleResumeEffect(viewModel) {
        viewModel.onDateMayHaveChanged()
        onPauseOrDispose { }
    }
    val context = LocalContext.current
    LifecycleStartEffect(viewModel, context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = viewModel.onDateMayHaveChanged()
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        context.registerReceiver(receiver, filter)
        onStopOrDispose { context.unregisterReceiver(receiver) }
    }
}
