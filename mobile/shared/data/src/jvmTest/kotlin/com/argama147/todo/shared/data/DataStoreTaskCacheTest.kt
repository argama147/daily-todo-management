package com.argama147.todo.shared.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskHistory
import com.argama147.todo.shared.model.TaskHistoryItem
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskOperation
import com.argama147.todo.shared.model.TaskStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 本物のファイルに保存して読み戻す。 */
class DataStoreTaskCacheTest {
    private val folder: File = Files.createTempDirectory("task-cache").toFile()
    private val file = File(folder, "tasks.preferences_pb")

    @AfterTest
    fun deleteFolder() {
        folder.deleteRecursively()
    }

    /** アプリを起動し直しても、保存したものがそのまま読める */
    @Test
    fun saved_isReadAfterReopening() = runTest {
        assertNull(withCache { load() })

        withCache {
            save(TASKS)
            saveHistory(HISTORY)
        }

        assertEquals(TASKS, withCache { load() })
        assertEquals(HISTORY, withCache { loadHistory() })
    }

    @Test
    fun clear_leavesNothingInFile() = runTest {
        withCache {
            save(TASKS)
            saveHistory(HISTORY)
        }

        withCache { clear() }

        assertNull(withCache { load() })
        assertEquals(TaskHistory(), withCache { loadHistory() })
        assertEquals(false, "玉ねぎ" in file.readText())
    }

    /** 壊れたファイルは、前回の一覧がないのと同じ。その後は保存できる */
    @Test
    fun corruptedFile_isTreatedAsEmpty() = runTest {
        file.writeBytes(byteArrayOf(1, 2, 3, 4))

        assertNull(withCache { load() })
        assertEquals(TaskHistory(), withCache { loadHistory() })
        withCache { save(TASKS) }
        assertEquals(TASKS, withCache { load() })
    }

    /** アプリの更新で形が変わった JSON も、前回の一覧や履歴がないのと同じ */
    @Test
    fun unknownShape_isTreatedAsEmpty() = runTest {
        withStore {
            edit {
                it[stringPreferencesKey("tasks")] = """{"version":0}"""
                it[stringPreferencesKey("history")] = """{"version":0}"""
            }
        }

        assertNull(withCache { load() })
        assertEquals(TaskHistory(), withCache { loadHistory() })
    }

    /** ファイルを開き、使い終わったら閉じる。アプリの1回の起動に当たる */
    private suspend fun <T> withCache(block: suspend TaskCache.() -> T): T =
        withScope { block(DataStoreTaskCache(file.path, it)) }

    private suspend fun withStore(
        block: suspend DataStore<Preferences>.() -> Unit,
    ) = withScope { block(PreferenceDataStoreFactory.create(scope = it) { file }) }

    private suspend fun <T> withScope(block: suspend (CoroutineScope) -> T): T {
        val scope = CoroutineScope(Dispatchers.IO + Job())
        return try {
            block(scope)
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
        }
    }

    private companion object {
        val TASKS = CachedTasks(
            fetched = FetchedTasks(
                lists = listOf(TaskList(FARM, "畑")),
                tasks = listOf(
                    Task(
                        id = TaskId("a"),
                        listId = FARM,
                        title = "玉ねぎの苗を植える",
                        notes = null,
                        status = TaskStatus.COMPLETED,
                        due = LocalDate(2026, 12, 17),
                        completedAt = NOW,
                        parentId = TaskId("p"),
                        position = "00000000000000000003",
                        updatedAt = NOW,
                    ),
                ),
                fetchedAt = NOW,
                truncated = true,
            ),
            pendingDeletes = listOf(TaskId("b")),
        )
        val HISTORY = TaskHistory()
            .add(TaskHistoryItem.of(TASKS.fetched.tasks.single(), TaskOperation.ChangeNotes("前", null), NOW))
    }
}
