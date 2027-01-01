package com.argama147.todo.shared.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

/** 端末ごとの設定（Q5）。アプリの中で1つだけ作って使い回す。 */
interface SettingsRepository {
    /** いまの設定と、その後の変更。読み終わるまでは何も流れない。読めなければ初期値 */
    val settings: Flow<AppSettings>

    /**
     * いまの設定を [transform] した値に変えて保存する。同時に呼んでも、1つずつ順に反映する。
     * 保存できなかったら前の設定のまま、AppException で失敗を返す。
     */
    suspend fun update(transform: (AppSettings) -> AppSettings): Result<Unit>

    /**
     * サインインした人の設定に切り替える。サインインが成功したら、一覧を出す前に必ず呼ぶ。
     * 前と同じ人なら設定を残し、違う人なら初期値に戻す。
     * 切り替えられなかったら例外を投げる。そのときは一覧へ進まない。
     *
     * @param userId BFF が返した利用者の ID
     */
    suspend fun switchUser(userId: String)
}

/**
 * [SettingsRepository] を作る。
 *
 * @param filePath 設定を保存するファイルの絶対パス。名前は .preferences_pb で終え、一覧のファイルとは分ける
 * @param scope アプリと同じ寿命のもの。ファイルの読み書きもここで動く
 */
fun SettingsRepository(filePath: String, scope: CoroutineScope): SettingsRepository =
    DataStoreSettingsRepository(openPreferences(filePath, scope))

/** 設定を1つの JSON にして DataStore に置く。 */
internal class DataStoreSettingsRepository(private val dataStore: DataStore<Preferences>) : SettingsRepository {
    override val settings: Flow<AppSettings> = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { it.toSettings() }
        .distinctUntilChanged()

    override suspend fun update(transform: (AppSettings) -> AppSettings): Result<Unit> = try {
        dataStore.edit { it[SETTINGS] = SettingsJson.encodeToString(transform(it.toSettings())) }
        Result.success(Unit)
    } catch (e: IOException) {
        Result.failure(AppException(AppError.Unexpected, cause = e))
    }

    override suspend fun switchUser(userId: String) {
        dataStore.edit {
            if (it[USER_ID] != userId) {
                it.clear()
                it[USER_ID] = userId
            }
        }
    }

    private fun Preferences.toSettings(): AppSettings = try {
        this[SETTINGS]?.let { SettingsJson.decodeFromString<AppSettings>(it) }
    } catch (_: IllegalArgumentException) {
        // 壊れているか、読めない形になっている（SerializationException も含む）
        null
    } ?: AppSettings()

    private companion object {
        val SETTINGS = stringPreferencesKey("settings")
        val USER_ID = stringPreferencesKey("userId")

        /** アプリの更新で項目が減ったり、選択肢が変わったりしても、ほかの設定は読めるようにする */
        val SettingsJson = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }
    }
}
