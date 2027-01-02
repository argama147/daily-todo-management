package com.argama147.todo.shared.data

import app.cash.turbine.test
import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.Task
import com.argama147.todo.shared.model.TaskCategorizer
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskList
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.TaskStatus
import com.argama147.todo.shared.network.toModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class TaskRepositoryTest {
    private val cache = InMemoryTaskCache()

    // --- キャッシュの先出し ---

    /** 起動したら前回の一覧を出し、取り直した一覧で上書きして、それを保存する */
    @Test
    fun start_showsCachedListThenOverwritesWithFetchedOne() = runTest {
        cache.saved = cachedTasks("old")
        val bff = FakeBffApi(taskDto("fresh"))
        val repository = newRepository(bff)

        repository.snapshot.test {
            assertNull(awaitItem())
            assertEquals(listOf("old"), awaitItem()?.titles())

            assertTrue(repository.refresh().isSuccess)
            assertEquals(listOf("fresh"), awaitItem()?.titles())
        }
        assertEquals(listOf("fresh"), cache.saved?.fetched?.tasks?.map { it.title })
    }

    /** 取得に失敗したら、前回の一覧のまま失敗を返す（D6） */
    @Test
    fun refresh_failure_keepsCachedList() = runTest {
        cache.saved = cachedTasks("old")
        val bff = FakeBffApi().apply { failures["snapshot"] = AppError.UpstreamError }
        val repository = newRepository(bff)

        assertEquals(AppError.UpstreamError, repository.refresh().appError())
        assertEquals(listOf("old"), repository.titles())
        assertEquals(listOf("old"), cache.saved?.fetched?.tasks?.map { it.title })
    }

    /** 完了したタスクは、端末のタイムゾーンで7日前の0時の分から取る（D5） */
    @Test
    fun refresh_asksForTasksCompletedInLastSevenDays() = runTest {
        val bff = FakeBffApi()

        newRepository(bff).refresh()

        // 東京の 12-23 12:00 から7日前の 12-16 00:00
        assertEquals(listOf<Instant?>(Instant.parse("2026-12-15T15:00:00Z")), bff.completedMins)
    }

    /** 取得は同時に1本だけ。途中で頼まれた分は、終わった後の1回にまとめる（W11） */
    @Test
    fun refresh_whileFetching_isMergedIntoOneMoreFetch() = runTest {
        val bff = FakeBffApi().apply { hold("snapshot") }
        val repository = newRepository(bff)

        val first = async { repository.refresh() }
        runCurrent()
        val rest = List(5) { async { repository.refresh() } }
        runCurrent()
        assertEquals(1, bff.calls.size)

        bff.release("snapshot")
        (rest + first).forEach { assertTrue(it.await().isSuccess) }
        assertEquals(2, bff.calls.size)
    }

    // --- すぐ反映する更新 ---

    /** 完了はすぐ見え、応答が来たら BFF の中身に替わる */
    @Test
    fun edit_showsChangeBeforeResponse() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)

        repository.snapshot.test {
            assertEquals(TaskStatus.NEEDS_ACTION, awaitItem()?.task("a")?.status)
            bff.hold("update")
            val result = async { repository.editTask(TaskId("a"), TaskEdit.Completion(true)) }

            val optimistic = awaitItem()!!
            assertEquals(TaskStatus.COMPLETED, optimistic.task("a").status)
            assertEquals(NOW, optimistic.task("a").completedAt)
            assertEquals(setOf(TaskId("a")), optimistic.savingTaskIds)

            bff.release("update")
            val confirmed = awaitItem()!!
            assertEquals(FakeBffApi.SERVER_COMPLETED_AT, confirmed.task("a").completedAt)
            assertEquals(emptySet(), confirmed.savingTaskIds)
            assertEquals(confirmed.task("a"), result.await().getOrThrow())
            cancelAndIgnoreRemainingEvents()
        }
        // 済んだら取り直して合わせる
        runCurrent()
        assertEquals(listOf("snapshot", "update a status=COMPLETED", "snapshot"), bff.calls)
    }

    /** 失敗したら元に戻す。項目が正しくないだけなら、取り直さない */
    @Test
    fun edit_failure_rollsBack() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)

        repository.snapshot.test {
            assertEquals(listOf("a"), awaitItem()?.titles())
            bff.failures["update"] = AppError.InvalidArgument("title")
            val result = async { repository.editTask(TaskId("a"), TaskEdit.Title("変えた題")) }

            assertEquals(listOf("変えた題"), awaitItem()?.titles())
            assertEquals(listOf("a"), awaitItem()?.titles())
            assertEquals(AppError.InvalidArgument("title"), result.await().appError())
        }
        assertEquals(1, bff.calls.count { it == "snapshot" })
    }

    /** 失敗した操作だけを戻す。同時にしたほかの操作は残る */
    @Test
    fun edit_failure_doesNotAffectOtherChanges() = runTest {
        val bff = FakeBffApi(taskDto("a"), taskDto("b"))
        val repository = refreshedRepository(bff)
        bff.hold("update")
        bff.failures["update"] = AppError.Internal

        val failing = async { repository.editTask(TaskId("a"), TaskEdit.Title("A")) }
        runCurrent()
        val passing = async { repository.editTask(TaskId("b"), TaskEdit.Title("B")) }
        runCurrent()
        assertEquals(listOf("A", "B"), repository.titles())

        bff.release("update")
        assertEquals(AppError.Internal, failing.await().appError())
        assertTrue(passing.await().isSuccess)
        assertEquals(listOf("a", "B"), repository.titles())
    }

    /** 応答が届かなければ、通ったかどうか分からない。戻した後に取り直して、実際の結果に合わせる */
    @Test
    fun edit_networkFailure_refetchesTruth() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)
        bff.failures["update"] = AppError.Network
        bff.tasks[0] = taskDto("a", title = "BFF では通っていた")

        assertEquals(AppError.Network, repository.editTask(TaskId("a"), TaskEdit.Title("x")).appError())
        runCurrent()

        assertEquals(listOf("BFF では通っていた"), repository.titles())
    }

    /** 同じタスクの変更は、前の結果を待ってからした順に送る。見た目は両方すぐ反映する */
    @Test
    fun edits_onSameTask_areSentInOrder() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)
        bff.hold("update")

        launch { repository.editTask(TaskId("a"), TaskEdit.Title("1回目")) }
        runCurrent()
        launch { repository.editTask(TaskId("a"), TaskEdit.Title("2回目")) }
        runCurrent()
        assertEquals(listOf("2回目"), repository.titles())
        assertEquals(listOf("snapshot", "update a title=1回目"), bff.calls)

        bff.release("update")
        runCurrent()
        assertEquals("update a title=2回目", bff.calls.last { it.startsWith("update") })
        assertEquals(listOf("2回目"), repository.titles())
    }

    /** 操作の前に始まった取り直しが後から届いても、操作の結果を消さない */
    @Test
    fun staleFetch_doesNotOverwriteFinishedChange() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)
        bff.hold("snapshot")
        launch { repository.refresh() }
        runCurrent()

        assertTrue(repository.editTask(TaskId("a"), TaskEdit.Title("新しい題")).isSuccess)
        bff.release("snapshot")
        bff.hold("snapshot")
        runCurrent()

        assertEquals(listOf("新しい題"), repository.titles())
        bff.release("snapshot")
        runCurrent()
        assertEquals(listOf("新しい題"), repository.titles())
    }

    /** 画面を閉じて呼び出し元が止まっても、操作は最後まで続ける */
    @Test
    fun edit_continuesAfterCallerIsCancelled() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)
        bff.hold("update")

        val caller = launch { repository.editTask(TaskId("a"), TaskEdit.Due(LocalDate(2026, 12, 31))) }
        runCurrent()
        caller.cancel()
        bff.release("update")
        runCurrent()

        assertEquals(LocalDate(2026, 12, 31), bff.tasks.single().due)
        assertEquals(LocalDate(2026, 12, 31), repository.snapshot.value?.task("a")?.due)
    }

    /** 別の端末で消えたタスクへの操作は、送らずに失敗し、取り直す */
    @Test
    fun edit_unknownTask_isNotFound() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)

        assertEquals(AppError.NotFound, repository.editTask(TaskId("gone"), TaskEdit.Title("x")).appError())
        runCurrent()

        assertEquals(listOf("snapshot", "snapshot"), bff.calls)
    }

    // --- 追加 ---

    /** 追加はすぐ先頭に出て、応答が来たら仮の ID が本物に替わる。待つ間の変更は本物の ID で送る */
    @Test
    fun create_showsDraftAndSwapsItsId() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)
        bff.hold("create")

        val created = async { repository.createTask(FARM, "追加", notes = null, due = null) }
        runCurrent()
        assertEquals(listOf("追加", "a"), repository.titles())
        val draft = repository.snapshot.value!!.tasks.first { it.title == "追加" }
        val edited = async { repository.editTask(draft.id, TaskEdit.Title("直した題")) }
        runCurrent()

        bff.release("create")
        assertEquals(TaskId("new1"), created.await().getOrThrow().id)
        assertEquals(TaskId("new1"), edited.await().getOrThrow().id)
        assertEquals(listOf("直した題", "a"), repository.titles())
        assertEquals(1, bff.calls.count { it == "update new1 title=直した題" })
    }

    /** 追加に失敗したら消える。その間にした変更も送らない */
    @Test
    fun create_failure_removesDraft() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)
        bff.hold("create")
        bff.failures["create"] = AppError.Unavailable

        val created = async { repository.createTask(FARM, "追加", notes = null, due = null) }
        runCurrent()
        val draft = repository.snapshot.value!!.tasks.first { it.title == "追加" }
        val edited = async { repository.editTask(draft.id, TaskEdit.Title("x")) }
        runCurrent()
        bff.release("create")

        assertEquals(AppError.Unavailable, created.await().appError())
        assertEquals(AppError.NotFound, edited.await().appError())
        assertEquals(listOf("a"), repository.titles())
        assertFalse(bff.calls.any { it.startsWith("update") })
    }

    /** 仮のカードの印は、受け付けでも失敗でも外れる。取り直しと重なっても、同じタスクが2枚にならない */
    @Test
    fun create_marksDraftUntilAcceptedOrFailed() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)
        bff.hold("create")

        val created = async { repository.createTask(FARM, "追加", notes = null, due = null) }
        runCurrent()
        val draft = repository.snapshot.value!!.tasks.first { it.title == "追加" }
        assertEquals(setOf(draft.id), repository.snapshot.value!!.creatingTaskIds)
        bff.release("create")
        created.await().getOrThrow()
        // 取り直しが、追加を受け付けたのと入れ違いに終わっても、同じタスクは1枚だけ
        bff.hold("snapshot")
        val refreshed = async { repository.refresh() }
        runCurrent()
        bff.release("snapshot")
        refreshed.await()
        runCurrent()
        assertEquals(emptySet(), repository.snapshot.value!!.creatingTaskIds)
        assertEquals(1, repository.snapshot.value!!.tasks.count { it.title == "追加" })

        bff.hold("create")
        bff.failures["create"] = AppError.Unavailable
        val failed = async { repository.createTask(FARM, "失敗", notes = null, due = null) }
        runCurrent()
        assertEquals(1, repository.snapshot.value!!.creatingTaskIds.size)
        bff.release("create")
        failed.await()
        assertEquals(emptySet(), repository.snapshot.value!!.creatingTaskIds)
    }

    /** 追加の応答を待つ間に取り直し、BFF がもう作り終えていても、同じタスクが2枚並ばない。応答が届いても1枚 */
    @Test
    fun create_refetchedWhileWaiting_showsOnlyOneCard() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)
        bff.hold("create")

        val created = async { repository.createTask(FARM, "追加", notes = null, due = null) }
        runCurrent()
        // 取り直しは、追加の応答より先に終わる。BFF にはもう作られている
        assertTrue(repository.refresh().isSuccess)
        runCurrent()
        assertEquals(listOf("追加", "a"), repository.titles())
        assertEquals(1, repository.snapshot.value!!.creatingTaskIds.size)

        bff.release("create")
        created.await().getOrThrow()
        runCurrent()
        assertEquals(listOf("追加", "a"), repository.titles())
        assertEquals(emptySet(), repository.snapshot.value!!.creatingTaskIds)
    }

    /** 前からある同じ内容のタスクは隠さない。追加が失敗したら、取り直しで届いたタスクは隠さない */
    @Test
    fun create_sameContentBefore_isNotHidden() = runTest {
        val bff = FakeBffApi(taskDto("a", title = "追加"))
        val repository = refreshedRepository(bff)
        bff.hold("create")

        val created = async { repository.createTask(FARM, "追加", notes = null, due = null) }
        runCurrent()
        assertTrue(repository.refresh().isSuccess)
        runCurrent()
        // 前からある "追加" と、仮のカード
        assertEquals(listOf("追加", "追加"), repository.titles())

        bff.release("create")
        created.await().getOrThrow()
        runCurrent()
        assertEquals(listOf("追加", "追加"), repository.titles())
    }

    /** 追加が失敗で終わったら、隠していたタスクは出る（応答だけが失敗し、BFF では作られていたとき） */
    @Test
    fun create_failureAfterRefetch_showsHiddenTask() = runTest {
        val bff = FakeBffApi(taskDto("a"))
        val repository = refreshedRepository(bff)
        bff.hold("create")
        bff.failures["create"] = AppError.Network

        val created = async { repository.createTask(FARM, "追加", notes = null, due = null) }
        runCurrent()
        bff.tasks.add(0, taskDto("made", title = "追加"))
        assertTrue(repository.refresh().isSuccess)
        runCurrent()
        assertEquals(listOf("追加", "a"), repository.titles())

        bff.release("create")
        assertEquals(AppError.Network, created.await().appError())
        runCurrent()
        assertEquals(listOf("追加", "a"), repository.titles())
        assertEquals(emptySet(), repository.snapshot.value!!.creatingTaskIds)
    }

    // --- 移動と並べ替え ---

    /** 並べ替えはすぐ見え、取り直した後も同じ並びになる。続けて並べ替えたらした順に送る */
    @Test
    fun move_reordersImmediatelyAndInOrder() = runTest {
        val bff = FakeBffApi(taskDto("a"), taskDto("b"), taskDto("c"))
        val repository = refreshedRepository(bff)
        bff.hold("move")

        launch { repository.moveTask(TaskId("c"), previousId = TaskId("a")) }
        runCurrent()
        assertEquals(listOf("a", "c", "b"), repository.titles())
        launch { repository.moveTask(TaskId("b"), previousId = null) }
        runCurrent()
        assertEquals(listOf("b", "a", "c"), repository.titles())
        assertEquals(listOf("snapshot", "move c after a"), bff.calls)

        bff.release("move")
        bff.hold("snapshot")
        runCurrent()
        assertEquals(listOf("b", "a", "c"), repository.titles())
        bff.release("snapshot")
        runCurrent()
        assertEquals(listOf("b", "a", "c"), repository.titles())
        assertEquals("move b after null", bff.calls.last { it.startsWith("move") })
    }

    /** 別のリストへ移すと、サブタスクも一緒に見える。失敗したら元のリストに戻る */
    @Test
    fun move_toOtherList_failure_returnsWithSubtasks() = runTest {
        val bff = FakeBffApi(taskDto("a"), taskDto("a1", parentId = "a"), taskDto("s", SHOPPING))
        val repository = refreshedRepository(bff)
        bff.hold("move")
        bff.failures["move"] = AppError.MoveNotAllowed

        val moved = async { repository.moveTask(TaskId("a"), TaskId("s"), destinationListId = SHOPPING) }
        runCurrent()
        assertEquals(emptyList(), repository.titles(FARM))
        assertEquals(listOf("s", "a", "a1"), repository.titles(SHOPPING))

        bff.release("move")
        assertEquals(AppError.MoveNotAllowed, moved.await().appError())
        assertEquals(listOf("a", "a1"), repository.titles(FARM))
        assertEquals(listOf("s"), repository.titles(SHOPPING))
    }

    // --- 削除の保留と取り消し ---

    /** 削除は一覧からすぐ外れ、5秒たつまで BFF を呼ばない（Q8） */
    @Test
    fun delete_isSentAfterUndoWindow() = runTest {
        val bff = FakeBffApi(taskDto("a"), taskDto("b"), taskDto("b1", parentId = "b"))
        val repository = refreshedRepository(bff)

        repository.snapshot.test {
            skipItems(1)
            val outcome = async { repository.deleteTask(TaskId("b")) }

            val waiting = awaitItem()!!
            assertEquals(listOf("a"), waiting.titles())
            assertEquals(listOf(TaskId("b")), waiting.undoableDeletes.map { it.id })

            advanceTimeBy(4.9.seconds)
            assertEquals(listOf("snapshot"), bff.calls)

            advanceTimeBy(0.2.seconds)
            assertEquals(emptyList(), awaitItem()?.undoableDeletes)
            assertEquals(DeleteOutcome.DELETED, outcome.await().getOrThrow())
            assertEquals("delete b", bff.calls[1])
            assertFalse(repository.undoDelete(TaskId("b")))
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** 5秒以内に取り消せば元の場所に戻り、BFF には何も送らない */
    @Test
    fun delete_undone_sendsNothing() = runTest {
        val bff = FakeBffApi(taskDto("a"), taskDto("b"), taskDto("c"))
        val repository = refreshedRepository(bff)

        val outcome = async { repository.deleteTask(TaskId("b")) }
        advanceTimeBy(4.seconds)
        assertEquals(listOf("a", "c"), repository.titles())
        assertTrue(repository.undoDelete(TaskId("b")))

        assertEquals(DeleteOutcome.UNDONE, outcome.await().getOrThrow())
        assertEquals(listOf("a", "b", "c"), repository.titles())
        advanceTimeBy(60.seconds)
        assertEquals(listOf("snapshot"), bff.calls)
    }

    /** 続けて消しても、取り消せる時間は1件ずつ別に数える */
    @Test
    fun delete_severalTasks_undoOnlyOne() = runTest {
        val bff = FakeBffApi(taskDto("a"), taskDto("b"))
        val repository = refreshedRepository(bff)

        launch { repository.deleteTask(TaskId("a")) }
        advanceTimeBy(3.seconds)
        launch { repository.deleteTask(TaskId("b")) }
        runCurrent()
        assertEquals(listOf("a", "b"), repository.snapshot.value?.undoableDeletes?.map { it.title })

        advanceTimeBy(3.seconds)
        assertTrue(repository.undoDelete(TaskId("b")))
        advanceTimeBy(60.seconds)

        assertEquals(listOf("b"), repository.titles())
        assertEquals(listOf("delete a"), bff.calls.filter { it.startsWith("delete") })
    }

    /** 保留中に取り直しても、消したタスクは戻って見えない */
    @Test
    fun delete_staysHiddenWhileRefreshing() = runTest {
        val bff = FakeBffApi(taskDto("a"), taskDto("b"))
        val repository = refreshedRepository(bff)

        launch { repository.deleteTask(TaskId("b")) }
        runCurrent()
        repository.refresh()

        assertEquals(listOf("a"), repository.titles())
    }

    /** 送った削除が失敗したら、一覧に戻す */
    @Test
    fun delete_failure_restoresTask() = runTest {
        val bff = FakeBffApi(taskDto("a"), taskDto("b"))
        val repository = refreshedRepository(bff)
        bff.failures["delete"] = AppError.Network

        assertEquals(AppError.Network, repository.deleteTask(TaskId("b")).appError())

        assertEquals(listOf("a", "b"), repository.titles())
        assertEquals(emptyList(), cache.saved?.pendingDeletes)
    }

    /** 保留中にアプリが終わっても、次に起動したときに送る。一覧には出さない */
    @Test
    fun delete_interruptedByAppExit_isSentOnNextStart() = runTest {
        val bff = FakeBffApi(taskDto("a"), taskDto("b"))
        val firstRun = TestScope(testScheduler)
        val before = newRepository(bff, firstRun)
        before.refresh()
        firstRun.launch { before.deleteTask(TaskId("b")) }
        advanceTimeBy(1.seconds)
        firstRun.backgroundScope.cancel()
        advanceTimeBy(60.seconds)
        assertEquals(listOf("snapshot"), bff.calls)
        assertEquals(listOf(TaskId("b")), cache.saved?.pendingDeletes)

        bff.hold("delete")
        val after = newRepository(bff)
        runCurrent()

        assertEquals("delete b", bff.calls.last())
        assertEquals(listOf("a"), after.titles())
        assertFalse(after.undoDelete(TaskId("b")))
        bff.release("delete")
        runCurrent()
        assertEquals(listOf("a"), after.titles())
        assertEquals(emptyList(), cache.saved?.pendingDeletes)
    }

    // --- サインアウト ---

    /** サインアウトの前に送ると、5秒を待たずに削除が済む */
    @Test
    fun sendPendingDeletes_sendsWithoutWaiting() = runTest {
        val bff = FakeBffApi(taskDto("a"), taskDto("b"))
        val repository = refreshedRepository(bff)
        launch { repository.deleteTask(TaskId("a")) }
        runCurrent()

        repository.sendPendingDeletes()

        assertEquals(listOf(TaskId("b")), bff.tasks.map { it.id })
        assertEquals(0, testScheduler.currentTime)
    }

    /** 消した後は、一覧も保存も残らない。途中だった操作と取得は止まり、次の人の一覧に混ざらない */
    @Test
    fun clear_leavesNothingForNextAccount() = runTest {
        val bff = FakeBffApi(taskDto("前の人のタスク"))
        val repository = refreshedRepository(bff)
        bff.hold("update")
        bff.hold("snapshot")
        val edit = async { repository.editTask(TaskId("前の人のタスク"), TaskEdit.Title("x")) }
        val refresh = async { repository.refresh() }
        val delete = async { repository.deleteTask(TaskId("前の人のタスク")) }
        runCurrent()

        repository.clear()

        assertNull(repository.snapshot.value)
        assertNull(cache.saved)
        listOf(edit, refresh, delete).forEach { assertEquals(AppError.Unauthenticated, it.await().appError()) }

        bff.release("update")
        bff.release("snapshot")
        bff.tasks.clear()
        bff.tasks += taskDto("次の人のタスク")
        repository.refresh()
        advanceTimeBy(60.seconds)
        assertEquals(listOf("次の人のタスク"), repository.titles())
        assertEquals(listOf("次の人のタスク"), cache.saved?.fetched?.tasks?.map { it.title })
        assertFalse(bff.calls.any { it.startsWith("delete") })
    }

    /** 保存した一覧を消せなければ、サインインへ進めないように例外を投げ、もう使わせない */
    @Test
    fun clear_failure_isReportedAndClosesRepository() = runTest {
        val repository = refreshedRepository(FakeBffApi(taskDto("a")))
        cache.failOnClear = true

        assertFailsWith<IllegalStateException> { repository.clear() }
        assertNull(repository.snapshot.value)
        assertEquals(AppError.Unauthenticated, repository.refresh().appError())

        cache.failOnClear = false
        repository.clear()
        assertTrue(repository.refresh().isSuccess)
    }

    private fun TestScope.newRepository(bff: FakeBffApi, scope: TestScope = this): TaskRepository =
        DefaultTaskRepository(
            api = bff,
            cache = cache,
            scope = scope.backgroundScope,
            clock = object : Clock {
                override fun now() = NOW
            },
            timeZone = { TimeZoneContext.System.get("Asia/Tokyo") },
        )

    private suspend fun TestScope.refreshedRepository(bff: FakeBffApi): TaskRepository =
        newRepository(bff).also {
            it.refresh().getOrThrow()
            runCurrent()
        }

    private fun cachedTasks(vararg titles: String) = CachedTasks(
        FetchedTasks(
            lists = listOf(TaskList(FARM, "farm")),
            tasks = titles.map { taskDto(it).toModel() },
            fetchedAt = NOW,
            truncated = false,
        ),
        pendingDeletes = emptyList(),
    )
}

private fun TaskRepository.titles(listId: TaskListId = FARM): List<String> = snapshot.value!!.titles(listId)

/** 画面と同じ並べ分けを通した、手動順の題名 */
private fun TaskSnapshot.titles(listId: TaskListId = FARM): List<String> =
    TaskCategorizer.groupByList(lists.filter { it.id == listId }, tasks).single()
        .let { group -> group.activeTasks.map { it.task } + group.completedTasks }
        .map { it.title }

private fun TaskSnapshot.task(id: String): Task = tasks.single { it.id == TaskId(id) }

private fun Result<*>.appError(): AppError = assertIs<AppException>(exceptionOrNull()).error
