package com.argama147.todaytodo.feature.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.argama147.todo.shared.data.SettingsRepository
import com.argama147.todo.shared.data.TaskRepository
import com.argama147.todo.shared.data.TaskSnapshot
import com.argama147.todo.shared.model.AppSettings
import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.TaskCategorizer
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.toLocalDateTime
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

/** 一覧画面。並べ分けは共通ビルドの TaskCategorizer がし、ここでは設定・日付・更新の様子と合わせる。 */
@HiltViewModel
class TasksViewModel @Inject constructor(
    private val taskRepository: TaskRepository,
    private val settingsRepository: SettingsRepository,
    private val dateSource: DeviceDateSource,
) : ViewModel() {
    private val date = MutableStateFlow(dateSource.current())
    private val refreshState = MutableStateFlow(RefreshState())
    private var refreshJob: Job? = null

    val uiState: StateFlow<TasksUiState> = combine(
        settingsRepository.settings,
        taskRepository.snapshot,
        date,
        refreshState,
        ::toUiState,
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), TasksUiState.Loading())

    init {
        refresh()
    }

    fun refresh(trigger: RefreshTrigger = RefreshTrigger.AUTO) {
        // 前の結果を待つのをやめるだけで、取得は止まらない。同時に頼んだ分は TaskRepository がまとめる
        refreshJob?.cancel()
        refreshState.update { it.copy(running = trigger, failed = false, message = null) }
        refreshJob = viewModelScope.launch {
            refreshState.value = taskRepository.refresh().fold(
                onSuccess = { RefreshState(upToDate = true) },
                onFailure = { RefreshState(failed = true, message = TasksMessage.RefreshFailed) },
            )
        }
    }

    /** 前面に戻ったときと、端末の日付・時刻・タイムゾーンが変わったときに呼ぶ（W12） */
    fun onDateMayHaveChanged() {
        val current = dateSource.current()
        if (current == date.value) return
        date.value = current
        refreshState.update { it.copy(upToDate = false) }
        refresh()
    }

    /** 次に起動したときも同じタブを開く（Q12） */
    fun onTabShown(category: DueCategory) {
        viewModelScope.launch { settingsRepository.update { it.copy(lastDueTab = category) } }
    }

    fun onMessageShown() {
        refreshState.update { it.copy(message = null) }
    }

    private companion object {
        /** 画面の作り直しでは購読を続け、離れたら止める */
        val STOP_TIMEOUT = 5.seconds
    }
}

private data class RefreshState(
    val running: RefreshTrigger? = null,
    /** 起動か日付の変更の後に、取得できた */
    val upToDate: Boolean = false,
    /** 最後の取得が失敗した */
    val failed: Boolean = false,
    val message: TasksMessage? = null,
)

private fun toUiState(
    settings: AppSettings,
    snapshot: TaskSnapshot?,
    date: DeviceDate,
    refresh: RefreshState,
): TasksUiState {
    if (snapshot == null) {
        val tabs = settings.dueTabs.map { DueTab(it) }
        return if (refresh.failed) {
            TasksUiState.Failed(tabs, settings.dueTab)
        } else {
            TasksUiState.Loading(tabs, settings.dueTab)
        }
    }
    val lists = settings.filterSets.selected.filter(snapshot.lists)
    val listTitles = lists.associate { it.id to it.title }
    val groups = TaskCategorizer.groupByDue(lists, snapshot.tasks, date.today, date.timeZone)
        .associateBy { it.category }
    return TasksUiState.Content(
        tabs = settings.dueTabs.map { DueTab(it, groups.getValue(it).count) },
        initialTab = settings.dueTab,
        cards = settings.dueTabs.associateWith { category ->
            groups.getValue(category).tasks.map { TaskCardState(it, listTitles.getValue(it.listId)) }
        },
        today = date.today,
        nothingForToday = TODAY_CATEGORIES.all { groups.getValue(it).tasks.isEmpty() },
        staleSince = snapshot.fetchedAt.toLocalDateTime(date.timeZone).takeUnless { refresh.upToDate },
        truncated = snapshot.truncated,
        refreshing = refresh.running,
        message = refresh.message,
    )
}

private val TODAY_CATEGORIES = listOf(DueCategory.EXPIRED, DueCategory.TODAY, DueCategory.COMPLETED_TODAY)
