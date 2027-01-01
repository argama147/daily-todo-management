package com.argama147.todaytodo.core.di

import android.content.Context
import com.argama147.todo.shared.data.SettingsRepository
import com.argama147.todo.shared.data.TaskRepository
import com.argama147.todo.shared.network.BffApi
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File
import javax.inject.Qualifier
import javax.inject.Singleton

/** 共通ビルドのクラスを作って渡す。共通ビルドは Hilt を知らない。 */
@Module
@InstallIn(SingletonComponent::class)
internal object DataModule {
    @Provides
    @Singleton
    @ApplicationScope
    fun applicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** サインインができるまでの仮のもの。できたら共通ビルドの BffApi に差し替える */
    @Provides
    @Singleton
    fun bffApi(): BffApi = SampleBffApi()

    @Provides
    @Singleton
    fun taskRepository(
        api: BffApi,
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
    ): TaskRepository = TaskRepository(
        api = api,
        // 一覧が別の端末に復元されないように、バックアップの対象外の場所に置く
        cacheFilePath = File(context.noBackupFilesDir, "tasks.preferences_pb").path,
        scope = scope,
    )

    @Provides
    @Singleton
    fun settingsRepository(
        @ApplicationContext context: Context,
        @ApplicationScope scope: CoroutineScope,
    ): SettingsRepository = SettingsRepository(
        filePath = File(context.filesDir, "settings.preferences_pb").path,
        scope = scope,
    )
}

/** アプリと同じ寿命のもの */
@Qualifier
@Retention(AnnotationRetention.BINARY)
internal annotation class ApplicationScope
