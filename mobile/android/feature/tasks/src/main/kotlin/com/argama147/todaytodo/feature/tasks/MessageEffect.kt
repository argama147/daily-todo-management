package com.argama147.todaytodo.feature.tasks

import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.stringResource
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.DueCategory
import kotlinx.coroutines.withTimeoutOrNull

/** 完了の「元に戻す」を出す時間（L3）。SnackbarDuration には5秒がない */
private const val UNDO_MILLIS = 5_000L

/** [message] を Snackbar で出す。出している間に次が来たら、すぐ入れ替える */
@Composable
internal fun MessageEffect(message: TasksMessage?, snackbarHostState: SnackbarHostState, actions: TasksActions) {
    if (message == null) return
    val text = textOf(message)
    val actionLabel = when (message) {
        TasksMessage.RefreshFailed -> stringResource(R.string.tasks_retry)
        is TasksMessage.Completed, is TasksMessage.Deleted -> stringResource(R.string.tasks_undo)
        is TasksMessage.EditFailed, is TasksMessage.AddFailed -> stringResource(R.string.tasks_back_to_input)
        is TasksMessage.Added -> stringResource(R.string.tasks_open)
        is TasksMessage.Reopened, is TasksMessage.OperationFailed -> null
    }
    // 画面読み上げなどで、長く出す設定にしている人には合わせる
    val undoMillis = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = UNDO_MILLIS,
        containsText = true,
        containsControls = true,
    ) ?: UNDO_MILLIS
    val currentActions by rememberUpdatedState(actions)
    LaunchedEffect(message) {
        val result = if (message is TasksMessage.Deleted) {
            // 5秒を数えるのは TaskRepository。「元に戻す」が使える間だけ出し、使えなくなったら ViewModel が消す
            snackbarHostState.showSnackbar(text, actionLabel, duration = SnackbarDuration.Indefinite)
        } else if (message is TasksMessage.EditFailed || message is TasksMessage.AddFailed) {
            // 入力した中身を持つ通知は、時間では消さず、「入力に戻る」か「閉じる」を押すまで残す
            snackbarHostState.showSnackbar(
                text,
                actionLabel,
                withDismissAction = true,
                duration = SnackbarDuration.Indefinite,
            )
        } else if (message is TasksMessage.Completed ||
            message is TasksMessage.Reopened ||
            message is TasksMessage.Added
        ) {
            withTimeoutOrNull(undoMillis) {
                snackbarHostState.showSnackbar(text, actionLabel, duration = SnackbarDuration.Indefinite)
            }
        } else {
            snackbarHostState.showSnackbar(text, actionLabel, duration = SnackbarDuration.Long)
        }
        when {
            result != SnackbarResult.ActionPerformed -> currentActions.messageShown()

            message is TasksMessage.Completed -> currentActions.undoCompleted(message.taskId)

            message is TasksMessage.Deleted -> currentActions.undoDeleted(message.taskId)

            message is TasksMessage.EditFailed -> currentActions.reopenDetail(message.taskId, message.edits)

            message is TasksMessage.AddFailed -> currentActions.reopenAdd(message.input)

            message is TasksMessage.Added -> {
                currentActions.messageShown()
                currentActions.openTask(message.taskId)
            }

            else -> currentActions.refresh()
        }
    }
}

@Composable
private fun titleForMessage(title: String): String =
    shortenTitle(title).ifEmpty { stringResource(R.string.tasks_untitled) }

@Composable
private fun textOf(message: TasksMessage): String = when (message) {
    TasksMessage.RefreshFailed -> stringResource(R.string.tasks_refresh_failed)

    is TasksMessage.Completed -> stringResource(
        R.string.tasks_message_completed,
        titleForMessage(message.title),
        stringResource(DueCategory.COMPLETED_TODAY.labelRes),
    )

    is TasksMessage.Reopened -> if (message.destination != null) {
        stringResource(
            R.string.tasks_message_reopened_to,
            titleForMessage(message.title),
            stringResource(message.destination.labelRes),
        )
    } else {
        stringResource(R.string.tasks_message_reopened, titleForMessage(message.title))
    }

    is TasksMessage.Deleted -> if (message.subtaskCount > 0) {
        stringResource(
            R.string.tasks_message_deleted_with_subtasks,
            titleForMessage(message.title),
            message.subtaskCount,
        )
    } else {
        stringResource(R.string.tasks_message_deleted, titleForMessage(message.title))
    }

    is TasksMessage.EditFailed -> stringResource(
        R.string.tasks_failed_with_reason,
        stringResource(R.string.tasks_edit_failed, titleForMessage(message.title)),
        stringResource(message.reason.adviceRes),
    )

    is TasksMessage.OperationFailed -> stringResource(
        R.string.tasks_failed_with_reason,
        stringResource(message.operation.failedRes),
        stringResource(message.reason.adviceRes),
    )

    is TasksMessage.Added -> stringResource(R.string.tasks_message_added, placeName(message.place))

    is TasksMessage.AddFailed -> stringResource(
        R.string.tasks_failed_with_reason,
        stringResource(R.string.tasks_add_failed),
        // 追加の NotFound は、リストがなくなったということ。タスクが消えたときの言葉は合わない
        stringResource(
            if (message.reason ==
                AppError.NotFound
            ) {
                R.string.tasks_reason_add_list_not_found
            } else {
                message.reason.adviceRes
            },
        ),
    )
}

@Composable
private fun placeName(place: AddedPlace): String = when (place) {
    is AddedPlace.Category -> stringResource(place.category.labelRes)
    is AddedPlace.ListName -> shortenTitle(place.title).ifEmpty { stringResource(R.string.tasks_untitled_list) }
}

@get:StringRes
private val TaskAction.failedRes: Int
    get() = when (this) {
        TaskAction.COMPLETE -> R.string.tasks_complete_failed
        TaskAction.REOPEN -> R.string.tasks_reopen_failed
        TaskAction.REORDER -> R.string.tasks_reorder_failed
        TaskAction.DELETE -> R.string.tasks_delete_failed
        TaskAction.MOVE_LIST -> R.string.tasks_move_list_failed
        TaskAction.CHANGE_DUE -> R.string.tasks_due_failed
        TaskAction.REVERT -> R.string.tasks_revert_failed
    }

/** 失敗の理由ごとの、次にすること */
@get:StringRes
private val AppError.adviceRes: Int
    get() = when (this) {
        AppError.Network -> R.string.tasks_reason_network

        AppError.NotFound -> R.string.tasks_reason_not_found

        AppError.MoveNotAllowed -> R.string.tasks_reason_move_not_allowed

        AppError.UpgradeRequired -> R.string.tasks_reason_upgrade

        AppError.Unauthenticated,
        AppError.SessionExpired,
        AppError.ReauthRequired,
        AppError.AuthCodeInvalid,
        AppError.ScopeMissing,
        -> R.string.tasks_reason_sign_in

        AppError.Conflict,
        AppError.Internal,
        AppError.Unavailable,
        AppError.Unexpected,
        AppError.UpstreamError,
        is AppError.InvalidArgument,
        is AppError.RateLimited,
        -> R.string.tasks_reason_later
    }
