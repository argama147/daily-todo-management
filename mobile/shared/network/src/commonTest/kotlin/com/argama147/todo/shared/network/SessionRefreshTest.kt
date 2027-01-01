package com.argama147.todo.shared.network

import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import io.ktor.client.engine.mock.MockEngine
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** accessToken の付与と、401 を受けたときの更新（A2）。 */
class SessionRefreshTest {
    private val provider = InMemoryTokenProvider(tokens(1))

    @Test
    fun validToken_isSent_withoutRefresh() = runTest {
        val bff = FakeBff(generation = 1)

        bff.newApi(provider).getTaskLists()

        assertEquals(listOf<Pair<String, String?>>("/api/v1/lists" to "Bearer at_secret_1"), bff.requests)
    }

    @Test
    fun expiredToken_isRefreshed_andRequestIsRetriedOnce() = runTest {
        val bff = FakeBff(generation = 2)

        bff.newApi(provider).getTaskLists()

        assertEquals(
            listOf(
                "/api/v1/lists" to "Bearer at_secret_1",
                FakeBff.REFRESH_PATH to null,
                "/api/v1/lists" to "Bearer at_secret_2",
            ),
            bff.requests,
        )
        assertEquals(tokens(2), provider.state.value)
    }

    /** 10本が同時に 401 になっても、更新は1回だけ */
    @Test
    fun simultaneousUnauthorized_refreshesOnce() = runTest {
        val bff = FakeBff(generation = 2)
        val allRejected = Gate(PARALLEL)
        bff.beforeApiResponse = { _, status ->
            if (status == HttpStatusCode.Unauthorized) allRejected.arriveAndWait()
        }
        val api = bff.newApi(provider)

        List(PARALLEL) { async { api.getTaskLists() } }.awaitAll()

        assertEquals(1, bff.refreshCount)
        assertEquals(PARALLEL * 2, bff.requests.count { it.first == "/api/v1/lists" })
        assertEquals(tokens(2), provider.state.value)
    }

    /** 古いトークンで送った要求の 401 が、更新の済んだ後に遅れて届いても、もう更新しない */
    @Test
    fun lateUnauthorized_usesAlreadyRefreshedToken() = runTest {
        val bff = FakeBff(generation = 2)
        val slowArrived = CompletableDeferred<Unit>()
        val releaseSlow = CompletableDeferred<Unit>()
        bff.beforeApiResponse = { request, status ->
            if (request.url.encodedPath == "/api/v1/snapshot" && status == HttpStatusCode.Unauthorized) {
                slowArrived.complete(Unit)
                releaseSlow.await()
            }
        }
        val api = bff.newApi(provider)

        val slow = async { runCatching { api.getSnapshot(null) } }
        slowArrived.await()
        api.getTaskLists()
        releaseSlow.complete(Unit)
        slow.await()

        assertEquals(1, bff.refreshCount)
        assertEquals("/api/v1/snapshot" to "Bearer at_secret_2", bff.requests.last())
    }

    @Test
    fun rejectedAgainAfterRefresh_failsWithoutLooping() = runTest {
        val bff = FakeBff(generation = 3)
        bff.onRefresh = { respondJson(BffJson.encodeToString(tokens(2))) }

        val e = assertFailsWith<AppException> { bff.newApi(provider).getTaskLists() }

        assertEquals(AppError.Unauthenticated, e.error)
        assertEquals(1, bff.refreshCount)
        assertEquals(3, bff.requests.size)
    }

    @Test
    fun sessionExpired_clearsTokens_andFailsAllWaitingRequests() = runTest {
        val bff = FakeBff(generation = 2)
        bff.onRefresh = { respondError(HttpStatusCode.Unauthorized, "SESSION_EXPIRED") }
        val allRejected = Gate(PARALLEL)
        bff.beforeApiResponse = { _, _ -> allRejected.arriveAndWait() }
        val api = bff.newApi(provider)

        val errors = List(PARALLEL) { async { runCatching { api.getTaskLists() }.exceptionOrNull() } }.awaitAll()

        assertEquals(List(PARALLEL) { AppError.SessionExpired }, errors.map { (it as AppException).error })
        assertEquals(1, bff.refreshCount)
        assertNull(provider.state.value)
    }

    @Test
    fun reauthRequiredOnRefresh_clearsTokens() = runTest {
        val bff = FakeBff(generation = 2)
        bff.onRefresh = { respondError(HttpStatusCode.Unauthorized, "REAUTH_REQUIRED") }

        val e = assertFailsWith<AppException> { bff.newApi(provider).getTaskLists() }

        assertEquals(AppError.ReauthRequired, e.error)
        assertNull(provider.state.value)
    }

    /** 電波が切れただけならトークンを残し、次の要求でもう一度更新する */
    @Test
    fun networkFailureOnRefresh_keepsTokens_andNextRequestRecovers() = runTest {
        val bff = FakeBff(generation = 2)
        bff.onRefresh = { throw IOException("offline") }
        val api = bff.newApi(provider)

        val e = assertFailsWith<AppException> { api.getTaskLists() }
        assertEquals(AppError.Network, e.error)
        assertEquals(tokens(1), provider.state.value)

        bff.onRefresh = { null }
        api.getTaskLists()
        assertEquals(tokens(2), provider.state.value)
    }

    /** 更新の途中で呼び出し元が取り消されても、新しい refreshToken を失わない */
    @Test
    fun cancelledCaller_stillSavesNewTokens() = runTest {
        val bff = FakeBff(generation = 2)
        val refreshStarted = CompletableDeferred<Unit>()
        val finishRefresh = CompletableDeferred<Unit>()
        bff.onRefresh = {
            refreshStarted.complete(Unit)
            finishRefresh.await()
            null
        }
        val api = bff.newApi(provider)

        val job = launch { api.getTaskLists() }
        refreshStarted.await()
        job.cancel()
        finishRefresh.complete(Unit)
        job.join()

        assertEquals(tokens(2), provider.state.first { it != tokens(1) })
    }

    /** 401 でも UNAUTHENTICATED 以外は、更新しても直らない */
    @Test
    fun reauthRequiredFromApi_doesNotRefresh_andKeepsTokens() = runTest {
        var calls = 0
        val engine = MockEngine {
            calls++
            respondError(HttpStatusCode.Unauthorized, "REAUTH_REQUIRED")
        }

        val e = assertFailsWith<AppException> { BffApi(engine, TEST_CONFIG, provider).getTaskLists() }

        assertEquals(AppError.ReauthRequired, e.error)
        assertEquals(1, calls)
        assertEquals(tokens(1), provider.state.value)
    }

    @Test
    fun notSignedIn_failsWithoutRefresh() = runTest {
        val bff = FakeBff(generation = 1)

        val e = assertFailsWith<AppException> { bff.newApi(InMemoryTokenProvider(null)).getTaskLists() }

        assertEquals(AppError.Unauthenticated, e.error)
        assertEquals(listOf<Pair<String, String?>>("/api/v1/lists" to null), bff.requests)
    }

    @Test
    fun signIn_sendsNoOldToken_andSavesNewTokens() = runTest {
        var authorization: String? = "未送信"
        val engine = MockEngine { request ->
            authorization = request.headers[HttpHeaders.Authorization]
            respondJson(
                """{"accessToken":"at_secret_9","accessTokenExpiresAt":"2026-12-16T13:00:00Z",""" +
                    """"refreshToken":"rt_secret_9",""" +
                    """"user":{"id":"1","email":"user@example.com","name":null,"pictureUrl":null}}""",
            )
        }

        val user = BffApi(engine, TEST_CONFIG, provider).signIn("code")

        assertEquals("1", user.id)
        assertNull(authorization)
        assertEquals(tokens(9), provider.state.value)
    }

    @Test
    fun signOut_clearsTokens_andNextRequestSendsNone() = runTest {
        val bff = FakeBff(generation = 1)
        val api = bff.newApi(provider)

        api.signOut()
        assertNull(provider.state.value)

        assertFailsWith<AppException> { api.getTaskLists() }
        assertEquals("/api/v1/lists" to null, bff.requests.last())
    }

    @Test
    fun signOutOffline_keepsTokens() = runTest {
        val engine = MockEngine { throw IOException("offline") }

        val e = assertFailsWith<AppException> { BffApi(engine, TEST_CONFIG, provider).signOut() }

        assertEquals(AppError.Network, e.error)
        assertEquals(tokens(1), provider.state.value)
    }

    private companion object {
        const val PARALLEL = 10
    }
}
