package com.argama147.todaytodo.core.testing

import com.argama147.todo.shared.data.SettingsRepository
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** ViewModel のテストに渡す [SettingsRepository]。保存はせず、値だけを持つ。 */
class FakeSettingsRepository(initial: AppSettings = AppSettings()) : SettingsRepository {
    override val settings = MutableStateFlow(initial)

    /** 入れておくと、null に戻すまで、[update] がこの理由で失敗する */
    var failure: AppError? = null

    private var userId: String? = null

    override suspend fun update(transform: (AppSettings) -> AppSettings): Result<Unit> =
        failure?.let { Result.failure(AppException(it)) } ?: Result.success(settings.update(transform))

    override suspend fun switchUser(userId: String) {
        if (userId != this.userId) settings.value = AppSettings()
        this.userId = userId
    }
}
