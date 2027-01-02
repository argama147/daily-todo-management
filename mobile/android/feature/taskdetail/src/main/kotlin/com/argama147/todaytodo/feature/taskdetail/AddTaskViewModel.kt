package com.argama147.todaytodo.feature.taskdetail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.argama147.todo.shared.data.SettingsRepository
import com.argama147.todo.shared.data.TaskRepository
import com.argama147.todo.shared.model.TaskList
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.WhileSubscribed
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.datetime.LocalDate
import javax.inject.Inject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * 追加のシートが選ぶリストと、今日の日付。入力した中身は持たない（画面が保存する）。
 * 送るのは一覧の ViewModel がするので、ここでは何も送らない
 */
@HiltViewModel
class AddTaskViewModel @Inject constructor(
    repository: TaskRepository,
    settingsRepository: SettingsRepository,
    private val dateSource: DetailDateSource,
) : ViewModel() {
    private val date = MutableStateFlow(dateSource.current())

    /**
     * 選択中のフィルターセットのリスト（W15）。一覧を読み込むまでは null。
     * この ViewModel は画面を閉じても残るので、見ている人がいなくなったら、前の値を捨てる。
     * 前に開いたときの古いリストが、最初に1回届かないようにするため（選んだリストを、古いリストで一番上に替えない）
     */
    val lists: StateFlow<List<TaskList>?> =
        combine(repository.snapshot, settingsRepository.settings) { snapshot, settings ->
            snapshot?.let { settings.filterSets.selected.filter(it.lists) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT, replayExpiration = Duration.ZERO), null)

    val today: StateFlow<LocalDate> = date.map { it.today }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT), date.value.today)

    /** 前面に戻ったときと、日付・タイムゾーンが変わったときに呼ぶ */
    fun onDateMayHaveChanged() {
        date.value = dateSource.current()
    }

    private companion object {
        val STOP_TIMEOUT = 5.seconds
    }
}
