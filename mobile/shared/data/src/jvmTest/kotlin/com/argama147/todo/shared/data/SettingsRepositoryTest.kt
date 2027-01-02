package com.argama147.todo.shared.data

import androidx.datastore.core.DataStore
import androidx.datastore.core.IOException
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.AppSettings
import com.argama147.todo.shared.model.DueCategory
import com.argama147.todo.shared.model.ListSortOrder
import com.argama147.todo.shared.model.TaskFilterSet
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.ViewMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalTime
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** 本物のファイルに保存して読み戻す。 */
class SettingsRepositoryTest {
    private val folder: File = Files.createTempDirectory("settings").toFile()
    private val file = File(folder, "settings.preferences_pb")

    @AfterTest
    fun deleteFolder() {
        folder.deleteRecursively()
    }

    /** はじめは初期値。変えると、アプリを起動し直してもそのまま読める */
    @Test
    fun updated_isReadAfterReopening() = runTest {
        assertEquals(AppSettings(), withSettings { settings.first() })

        withSettings { assertTrue(update { CHANGED }.isSuccess) }

        assertEquals(CHANGED, withSettings { settings.first() })
    }

    /** 同時に変えても、どちらの変更も残る */
    @Test
    fun concurrentUpdates_areAllKept() = runTest {
        withSettings {
            DueCategory.entries.map { category ->
                async(Dispatchers.IO) { update { it.copy(hiddenCategories = it.hiddenCategories + category) } }
            }.awaitAll()

            assertEquals(DueCategory.entries.toSet(), settings.first().hiddenCategories)
        }
    }

    /** 同じ人がサインインし直したら残し、違う人なら初期値に戻す */
    @Test
    fun switchUser_keepsSettingsOnlyForSameUser() = runTest {
        withSettings {
            switchUser("1")
            update { CHANGED }
            switchUser("1")
            assertEquals(CHANGED, settings.first())
        }
        withSettings {
            switchUser("1")
            assertEquals(CHANGED, settings.first())

            switchUser("2")
            assertEquals(AppSettings(), settings.first())
            switchUser("1")
            assertEquals(AppSettings(), settings.first())
        }
        assertEquals(false, "畑だけ" in file.readText())
    }

    /** アプリの更新で項目や選択肢が変わっても、読める設定は残す */
    @Test
    fun unknownFieldsAndChoices_doNotLoseOtherSettings() = runTest {
        saveRaw("""{"removedField":1,"viewMode":"REMOVED_MODE","lastDueTab":"TOMORROW"}""")

        assertEquals(AppSettings(lastDueTab = DueCategory.TOMORROW), withSettings { settings.first() })
    }

    /** 読めない設定や壊れたファイルは初期値になり、その後は保存できる */
    @Test
    fun brokenSettings_fallBackToDefaults() = runTest {
        saveRaw("""{"filterSets":{"sets":[]}}""")
        assertEquals(AppSettings(), withSettings { settings.first() })

        file.writeBytes(byteArrayOf(1, 2, 3, 4))
        assertEquals(AppSettings(), withSettings { settings.first() })
        withSettings { update { CHANGED } }
        assertEquals(CHANGED, withSettings { settings.first() })
    }

    /** 前回追加したリストを足す前に保存した設定も読め、項目は null になる */
    @Test
    fun settingsSavedBeforeLastAddedList_areStillRead() = runTest {
        saveRaw("""{"viewMode":"BY_LIST","lastListTab":"farm"}""")

        val read = withSettings { settings.first() }

        assertEquals(ViewMode.BY_LIST, read.viewMode)
        assertEquals(null, read.lastAddedList)
    }

    /** 保存できなければ失敗を返す。利用者の切り替えは、例外で止める */
    @Test
    fun writeFailure_isReported() = runTest {
        val repository = DataStoreSettingsRepository(FailingDataStore)

        assertEquals(AppSettings(), repository.settings.first())
        assertIs<AppException>(repository.update { CHANGED }.exceptionOrNull())
        assertFailsWith<IOException> { repository.switchUser("1") }
    }

    private suspend fun saveRaw(json: String) = withScope { scope ->
        openPreferences(file.path, scope).edit { it[stringPreferencesKey("settings")] = json }
    }

    /** ファイルを開き、使い終わったら閉じる。アプリの1回の起動に当たる */
    private suspend fun <T> withSettings(block: suspend SettingsRepository.() -> T): T =
        withScope { block(SettingsRepository(file.path, it)) }

    private suspend fun <T> withScope(block: suspend (CoroutineScope) -> T): T {
        val scope = CoroutineScope(Dispatchers.IO + Job())
        return try {
            block(scope)
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
        }
    }

    private object FailingDataStore : DataStore<Preferences> {
        override val data: Flow<Preferences> = flow { throw IOException("読めない") }
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            throw IOException("書けない")
    }

    private companion object {
        private val farmOnly = TaskFilterSet.create("畑だけ", listOf(TaskList(FARM, "畑")))
        val CHANGED = AppSettings(
            hiddenCategories = setOf(DueCategory.LONG_TERM),
            filterSets = AppSettings().filterSets.add(farmOnly).select(farmOnly.id),
            sortOrders = mapOf(FARM to ListSortOrder.DUE_DATE),
            viewMode = ViewMode.BY_LIST,
            lastDueTab = DueCategory.EXPIRED,
            lastListTab = FARM,
            lastAddedList = FARM,
            notificationTime = LocalTime(21, 30),
        )
    }
}
