package com.argama147.todo.shared.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.argama147.todo.shared.model.TaskHistory
import com.argama147.todo.shared.network.BffApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import okio.Path.Companion.toPath

/**
 * [TaskRepository] を作る。同じファイルを2つの DataStore で開けないので、アプリの中で1つだけ作る。
 *
 * @param cacheFilePath 前回の一覧と操作履歴を保存するファイルの絶対パス。名前は .preferences_pb で終える。
 *   別の端末に復元されないように、Android ではバックアップの対象外の場所（noBackupFilesDir）に置く
 * @param scope アプリと同じ寿命のもの。ファイルの読み書きもここで動くので、画面のスレッドを使わない（Dispatchers.IO など）
 */
fun TaskRepository(api: BffApi, cacheFilePath: String, scope: CoroutineScope): TaskRepository =
    DefaultTaskRepository(api, DataStoreTaskCache(cacheFilePath, scope), scope)

/** 一覧と操作履歴を、それぞれ1つの JSON にして、同じ DataStore に置く（N6）。 */
internal class DataStoreTaskCache(private val dataStore: DataStore<Preferences>) : TaskCache {
    constructor(filePath: String, scope: CoroutineScope) : this(openPreferences(filePath, scope))

    override suspend fun load(): CachedTasks? = dataStore.readJson(TASKS)

    override suspend fun save(tasks: CachedTasks) = write(TASKS, Json.encodeToString(tasks))

    override suspend fun loadHistory(): TaskHistory = dataStore.readJson(HISTORY) ?: TaskHistory()

    override suspend fun saveHistory(history: TaskHistory) = write(HISTORY, Json.encodeToString(history))

    override suspend fun clear() {
        dataStore.edit { it.clear() }
    }

    private suspend fun write(key: Preferences.Key<String>, json: String) {
        try {
            dataStore.edit { it[key] = json }
        } catch (_: IOException) {
            // 前回の保存が残る。次に変わったときにまた保存する
        }
    }

    private companion object {
        val TASKS = stringPreferencesKey("tasks")
        val HISTORY = stringPreferencesKey("history")
    }
}

/** 壊れたファイルは、空として開き直す */
internal fun openPreferences(filePath: String, scope: CoroutineScope): DataStore<Preferences> =
    PreferenceDataStoreFactory.createWithPath(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        scope = scope,
        produceFile = { filePath.toPath() },
    )

private suspend inline fun <reified T> DataStore<Preferences>.readJson(key: Preferences.Key<String>): T? = try {
    data.first()[key]?.let { Json.decodeFromString<T>(it) }
} catch (_: IOException) {
    null
} catch (_: IllegalArgumentException) {
    // アプリの更新で形が変わった（SerializationException も含む）
    null
}
