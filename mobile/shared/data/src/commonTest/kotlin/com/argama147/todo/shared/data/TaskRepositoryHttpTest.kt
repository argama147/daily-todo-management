package com.argama147.todo.shared.data

import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.TaskEdit
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.network.AuthTokenProvider
import com.argama147.todo.shared.network.BffApi
import com.argama147.todo.shared.network.BffConfig
import com.argama147.todo.shared.network.SessionTokens
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** 本物の [BffApi]（Ktor）とつないで、契約どおりの要求とエラーで動くことを確かめる。 */
class TaskRepositoryHttpTest {
    /** 期限を消すと {"due":null} だけを送り、Google の失敗（502）なら元に戻す */
    @Test
    fun clearDue_sendsNullAndRollsBackOnUpstreamError() = runTest {
        val sent = mutableListOf<String>()
        val engine = MockEngine { request ->
            val (status, body) = if (request.method == HttpMethod.Get) {
                HttpStatusCode.OK to SNAPSHOT
            } else {
                val sentBody = request.body.toByteArray().decodeToString()
                sent += "${request.method.value} ${request.url.encodedPath} $sentBody"
                HttpStatusCode.BadGateway to UPSTREAM_ERROR
            }
            respond(body, status, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))
        }
        val api = BffApi(engine, BffConfig("https://bff.example", "1.0.0+1"), NoTokens)
        val repository = DefaultTaskRepository(api, InMemoryTaskCache(), backgroundScope)
        repository.refresh().getOrThrow()

        val result = repository.editTask(TaskId("a"), TaskEdit.Due(null))

        assertEquals(listOf("""PATCH /api/v1/lists/farm/tasks/a {"due":null}"""), sent)
        assertEquals(AppError.UpstreamError, assertIs<AppException>(result.exceptionOrNull()).error)
        val restored = repository.snapshot.first { it?.savingTaskIds?.isEmpty() == true }
        assertEquals(LocalDate(2026, 12, 31), restored?.tasks?.single()?.due)
    }

    private object NoTokens : AuthTokenProvider {
        override suspend fun load(): SessionTokens? = null
        override suspend fun save(tokens: SessionTokens) = Unit
        override suspend fun clear() = Unit
    }

    private companion object {
        const val SNAPSHOT = """{"lists":[{"id":"farm","title":"畑","updatedAt":"2026-12-15T03:12:00Z"}],
            "tasks":[{"id":"a","listId":"farm","title":"a","notes":null,"status":"needsAction","due":"2026-12-31",
            "completedAt":null,"parentId":null,"position":"0","updatedAt":"2026-12-15T03:12:00Z","etag":"e",
            "webViewLink":null}],"completedMin":null,"fetchedAt":"2026-12-23T03:00:00Z","truncated":false}"""
        const val UPSTREAM_ERROR =
            """{"error":{"code":"UPSTREAM_ERROR","message":"m","field":null,"retryable":true,"requestId":"r"}}"""
    }
}
