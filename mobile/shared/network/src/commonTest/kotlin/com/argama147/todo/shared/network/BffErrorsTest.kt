package com.argama147.todo.shared.network

import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskListId
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** 契約の JSON 例にない失敗と、トークンが外に出ないこと。例にあるエラーは FixtureContractTest で確かめる。 */
class BffErrorsTest {
    private suspend fun failure(
        call: suspend BffApi.() -> Unit = { getTaskLists() },
        respond: suspend MockRequestHandleScope.() -> HttpResponseData,
    ): AppException = assertFailsWith {
        BffApi(MockEngine { respond() }, TEST_CONFIG, InMemoryTokenProvider(tokens(1))).call()
    }

    private fun MockRequestHandleScope.html(status: HttpStatusCode) =
        respond("<html></html>", status, headersOf(HttpHeaders.ContentType, "text/html"))

    @Test
    fun noResponse_isNetwork() = runTest {
        assertEquals(AppError.Network, failure { throw IOException("offline") }.error)
    }

    @Test
    fun serverErrorWithoutContractBody_isUnavailable() = runTest {
        assertEquals(AppError.Unavailable, failure { html(HttpStatusCode.BadGateway) }.error)
    }

    @Test
    fun successWithoutJson_isUnexpected() = runTest {
        assertEquals(AppError.Unexpected, failure { html(HttpStatusCode.OK) }.error)
    }

    @Test
    fun unknownCode_isUnexpected() = runTest {
        assertEquals(AppError.Unexpected, failure { respondError(HttpStatusCode.Conflict, "ADDED_LATER") }.error)
    }

    /** よその URL へ送り直さない */
    @Test
    fun redirect_isNotFollowed() = runTest {
        var calls = 0
        val e = failure {
            calls++
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://elsewhere.example/"))
        }

        assertEquals(AppError.Unexpected, e.error)
        assertEquals(1, calls)
    }

    @Test
    fun requestId_isInException() = runTest {
        val e = failure { respondError(HttpStatusCode.NotFound, "NOT_FOUND") }

        assertEquals("req-1", e.requestId)
        assertEquals("NotFound (requestId=req-1)", e.message)
    }

    /** ID に記号があっても、パスの区切りとまちがえない */
    @Test
    fun ids_areEncodedInPath() = runTest {
        var path = ""
        val engine = MockEngine {
            path = it.url.encodedPath
            respond("", HttpStatusCode.NoContent)
        }

        BffApi(engine, TEST_CONFIG, InMemoryTokenProvider(tokens(1))).deleteTask(TaskListId("a/b"), TaskId("c?d"))

        assertEquals("/api/v1/lists/a%2Fb/tasks/c%3Fd", path)
    }

    /** サインインの応答が壊れていても、例外の文にトークンや認可コードを出さない */
    @Test
    fun brokenSignInResponse_doesNotLeakSecrets() = runTest {
        val e = failure({ signIn("code_secret") }) {
            respondJson("""{"accessToken":"at_secret_1","refreshToken":["rt_secret_1"]""")
        }

        assertEquals(AppError.Unexpected, e.error)
        assertFalse("secret" in e.stackTraceToString(), e.stackTraceToString())
    }

    @Test
    fun brokenRefreshResponse_doesNotLeakSecrets() = runTest {
        val bff = FakeBff(generation = 2)
        bff.onRefresh = { respondJson("""{"accessToken":"at_secret_2","refreshToken":["rt_secret_2"]""") }

        val e = assertFailsWith<AppException> { bff.newApi(InMemoryTokenProvider(tokens(1))).getTaskLists() }

        assertEquals(AppError.Unexpected, e.error)
        assertFalse("secret" in e.stackTraceToString(), e.stackTraceToString())
    }

    @Test
    fun offlineSignIn_doesNotLeakSecrets() = runTest {
        val e = failure({ signIn("code_secret") }) { throw IOException("offline") }

        assertFalse("secret" in e.stackTraceToString(), e.stackTraceToString())
    }

    @Test
    fun secrets_areHiddenInToString() {
        val session = AuthSessionDto(
            accessToken = tokens(1).accessToken,
            accessTokenExpiresAt = tokens(1).accessTokenExpiresAt,
            refreshToken = tokens(1).refreshToken,
            user = UserDto("1", "user@example.com", null, null),
        )
        val all = listOf(
            tokens(1),
            session,
            AuthGoogleRequestDto(SecretString("code_secret"), "android"),
            AuthRefreshRequestDto(tokens(1).refreshToken),
        )

        assertFalse("secret" in all.toString(), all.toString())
    }
}
