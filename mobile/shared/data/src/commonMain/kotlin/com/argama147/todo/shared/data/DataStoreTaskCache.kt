package com.argama147.todo.shared.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.argama147.todo.shared.network.BffApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import okio.Path.Companion.toPath

/**
 * [TaskRepository] を作る。同じファイルを2つの DataStore で開けないので、アプリの中で1つだけ作る。
 *
 * @param cacheFilePath 前回の一覧を保存するファイルの絶対パス。名前は .preferences_pb で終える。
 *   一覧が別の端末に復元されないように、Android ではバックアップの対象外の場所（noBackupFilesDir）に置く
 * @param scope アプリと同じ寿命のもの。ファイルの読み書きもここで動くので、画面のスレッドを使わない（Dispatchers.IO など）
 */
fun TaskRepository(api: BffApi, cacheFilePath: String, scope: CoroutineScope): TaskRepository =
    DefaultTaskRepository(api, DataStoreTaskCache(cacheFilePath, scope), scope)

/** 一覧を1つの JSON にして DataStore に置く（N6）。 */
internal class DataStoreTaskCache(private val dataStore: DataStore<Preferences>) : TaskCache {
    constructor(filePath: String, scope: CoroutineScope) : this(
        PreferenceDataStoreFactory.createWithPath(
            corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
            scope = scope,
            produceFile = { filePath.toPath() },
        ),
    )

    override suspend fun load(): CachedTasks? = try {
        dataStore.data.first()[TASKS]?.let { Json.decodeFromString<CachedTasks>(it) }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        // アプリの更新で形が変わった（SerializationException も含む）
        null
    }

    override suspend fun save(tasks: CachedTasks) {
        try {
            dataStore.edit { it[TASKS] = Json.encodeToString(tasks) }
        } catch (_: IOException) {
            // 前回の保存が残る。次に一覧が変わったときにまた保存する
        }
    }

    override suspend fun clear() {
        dataStore.edit { it.clear() }
    }

    private companion object {
        val TASKS = stringPreferencesKey("tasks")
    }
}
