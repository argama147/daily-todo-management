package com.argama147.todo.shared.network

import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskListId
import com.argama147.todo.shared.model.isRetryable
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HeadersImpl
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * 契約の共通の JSON 例（api/fixtures/）との照合（D13）。
 * フォルダにある例を全部読むので、例を足すとそのまま対象になる。ファイルを読むので jvmTest に置く。
 */
class FixtureContractTest {
    // Gradle はモジュールのフォルダ（mobile/shared/network）でテストを動かす
    private val root = File("../../../api/fixtures")

    private val fixtures: Map<String, Fixture> = root.walk()
        .filter { it.extension == "json" && it.parentFile.name != "categorize" }
        .associate { it.relativeTo(root).invariantSeparatorsPath to BffJson.decodeFromString<Fixture>(it.readText()) }
        .toSortedMap()

    /** 例が読めずに素通りするのを防ぐ */
    @Test
    fun fixtures_coverAllOperationsAndErrorCodes() {
        assertEquals(
            setOf(
                "authGoogle", "authRefresh", "authSignout", "getSnapshot", "listTaskLists",
                "createTask", "updateTask", "moveTask", "deleteTask",
            ),
            fixtures.values.mapNotNull { it.operationId }.toSet(),
        )
        assertEquals(14, fixtures.values.mapNotNull { it.errorCode }.toSet().size)
    }

    /** 応答を DTO で読んで書き戻すと、元の JSON と同じになる。DTO に項目が足りないと落ちる */
    @Test
    fun responseBodies_roundTrip() = forEachFixture({ it.response.body != JsonNull }) { fixture ->
        assertEquals(fixture.response.body, roundTrip(fixture.responseSerializer(), fixture.response.body))
    }

    /** BffApi を呼ぶと、例と同じ要求が送られ、例の応答が結果かエラーになる */
    @Test
    fun calls_matchFixtures() = forEachFixture({ true }) { fixture ->
        val provider = InMemoryTokenProvider(EXAMPLE_TOKENS)
        var sent: SentRequest? = null
        val engine = MockEngine { request ->
            // A2 は外から呼べないので、T2 を 401 にして呼ばせる
            if (fixture.operationId == "authRefresh" && request.url.encodedPath != fixture.request.path) {
                val refreshed = provider.state.value != EXAMPLE_TOKENS
                return@MockEngine if (refreshed) {
                    respondJson("""{"lists":[]}""")
                } else {
                    respondError(HttpStatusCode.Unauthorized, CODE_UNAUTHENTICATED)
                }
            }
            // 401 UNAUTHENTICATED の例では、更新は通すが同じ応答を返し続ける
            if (request.url.encodedPath == FakeBff.REFRESH_PATH && fixture.operationId != "authRefresh") {
                return@MockEngine respondJson(BffJson.encodeToString(EXAMPLE_TOKENS))
            }
            if (sent == null) sent = request.toSentRequest()
            respondFixture(fixture)
        }
        val config = TEST_CONFIG.copy(appVersion = fixture.request.headers.getValue("X-App-Version"))
        val api = BffApi(engine, config, provider)

        val result = runCatching { api.call(fixture) }

        // requestValid が false の例は、BFF が断ることを見るためのもので、アプリからは送れない形もある
        if (fixture.requestValid) assertEquals(fixture.request.toSentRequest(), sent)
        val code = fixture.errorCode
        if (code == null) {
            assertEquals(null, result.exceptionOrNull())
        } else {
            val e = result.exceptionOrNull() as AppException
            assertEquals(expectedError(fixture), e.error)
            assertEquals(fixture.errorBody.getValue("retryable").jsonPrimitive.content, e.error.isRetryable.toString())
            assertEquals(fixture.response.headers["X-Request-Id"], e.requestId)
        }
    }

    private fun expectedError(fixture: Fixture): AppError = when (fixture.errorCode) {
        "UNAUTHENTICATED" -> AppError.Unauthenticated

        "SESSION_EXPIRED" -> AppError.SessionExpired

        "REAUTH_REQUIRED" -> AppError.ReauthRequired

        "AUTH_CODE_INVALID" -> AppError.AuthCodeInvalid

        "SCOPE_MISSING" -> AppError.ScopeMissing

        "MOVE_NOT_ALLOWED" -> AppError.MoveNotAllowed

        "NOT_FOUND" -> AppError.NotFound

        "CONFLICT" -> AppError.Conflict

        "UPGRADE_REQUIRED" -> AppError.UpgradeRequired

        "RATE_LIMITED" -> AppError.RateLimited(30.seconds)

        "INTERNAL" -> AppError.Internal

        "UPSTREAM_ERROR" -> AppError.UpstreamError

        "UNAVAILABLE" -> AppError.Unavailable

        "INVALID_ARGUMENT" ->
            AppError.InvalidArgument(fixture.errorBody.getValue("field").jsonPrimitive.contentOrNull)

        else -> error("知らない code: ${fixture.errorCode}")
    }

    /** 例の要求と同じ内容で BffApi を呼ぶ */
    private suspend fun BffApi.call(fixture: Fixture): Any? {
        val request = fixture.request
        val ids = request.path.split("/")
        val body = request.body as? JsonObject
        fun listId() = TaskListId(ids[4])
        fun taskId() = TaskId(ids[6])
        return when (fixture.operationId ?: "updateTask") {
            "authGoogle" -> signIn(body?.get("serverAuthCode")?.jsonPrimitive?.content.orEmpty())

            "authRefresh", "listTaskLists" -> getTaskLists()

            "authSignout" -> signOut()

            // 正しくない時刻は Instant では作れないので、省いて呼ぶ
            "getSnapshot" -> getSnapshot(request.query["completedMin"]?.let(Instant::parseOrNull))

            "createTask" -> createTask(listId(), BffJson.decodeFromJsonElement(request.bodyAsAppSends()))

            "updateTask" -> updateTask(listId(), taskId(), BffJson.decodeFromJsonElement(body!!))

            "moveTask" -> moveTask(listId(), taskId(), BffJson.decodeFromJsonElement(request.bodyAsAppSends()))

            "deleteTask" -> deleteTask(listId(), taskId())

            else -> error("知らない operationId: ${fixture.operationId}")
        }
    }

    /** 1件ずつ止めず、ずれた例をファイル名つきで一度に全部見せる */
    private fun forEachFixture(filter: (Fixture) -> Boolean, check: suspend (Fixture) -> Unit) = runTest {
        val targets = fixtures.filterValues(filter)
        assertTrue(targets.isNotEmpty())
        val failures = targets.mapNotNull { (name, fixture) ->
            runCatching { check(fixture) }.exceptionOrNull()?.let { "$name: $it" }
        }
        assertEquals(emptyList(), failures)
    }

    private fun MockRequestHandleScope.respondFixture(fixture: Fixture) = respond(
        content = if (fixture.response.body == JsonNull) "" else fixture.response.body.toString(),
        status = HttpStatusCode.fromValue(fixture.response.status),
        headers = HeadersImpl(fixture.response.headers.mapValues { listOf(it.value) }),
    )

    private fun <T> roundTrip(serializer: KSerializer<T>, json: JsonElement): JsonElement =
        BffJson.encodeToJsonElement(serializer, BffJson.decodeFromJsonElement(serializer, json))

    private fun Fixture.responseSerializer(): KSerializer<*> = when {
        errorCode != null -> ErrorResponseDto.serializer()
        operationId == "authGoogle" -> AuthSessionDto.serializer()
        operationId == "authRefresh" -> SessionTokens.serializer()
        operationId == "getSnapshot" -> SnapshotDto.serializer()
        operationId == "listTaskLists" -> TaskListsResponseDto.serializer()
        else -> TaskResponseDto.serializer()
    }

    /** 比べる形にそろえた要求。ヘッダーは契約にあるものだけを見る */
    private data class SentRequest(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val body: JsonElement,
    )

    private suspend fun HttpRequestData.toSentRequest(): SentRequest {
        val contentType = body.contentType?.withoutParameters()?.toString()
        val text = body.toByteArray().decodeToString()
        return SentRequest(
            method = method.value,
            path = url.encodedPath,
            query = url.parameters.names().associateWith { url.parameters[it].orEmpty() },
            headers = buildMap {
                for (name in listOf("X-App-Version", HttpHeaders.Authorization)) headers[name]?.let { put(name, it) }
                contentType?.let { put(HttpHeaders.ContentType, it) }
            },
            body = if (text.isEmpty()) JsonNull else BffJson.parseToJsonElement(text),
        )
    }

    private fun FixtureRequest.toSentRequest() = SentRequest(
        method = method,
        path = path,
        query = query,
        headers = headers,
        body = bodyAsAppSends(),
    )

    /** 追加の notes・due と、移動の previousId は、省いても null を送っても同じ意味。アプリはいつも null を送る */
    private fun FixtureRequest.bodyAsAppSends(): JsonElement {
        val alwaysSent = when {
            method == "POST" && path.endsWith("/tasks") -> listOf("notes", "due")
            path.endsWith("/move") -> listOf("previousId")
            else -> return body
        }
        return JsonObject(alwaysSent.associateWith { JsonNull } + body.jsonObject)
    }

    @Serializable
    private data class Fixture(
        val operationId: String?,
        val requestValid: Boolean,
        val request: FixtureRequest,
        val response: FixtureResponse,
    ) {
        val errorBody: JsonObject get() = response.body.jsonObject.getValue("error").jsonObject
        val errorCode: String?
            get() = if (response.status < 400) null else errorBody.getValue("code").jsonPrimitive.content
    }

    @Serializable
    private data class FixtureRequest(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val body: JsonElement,
    )

    @Serializable
    private data class FixtureResponse(
        val status: Int,
        val headers: Map<String, String>,
        val body: JsonElement,
    )

    private companion object {
        /** 例の Authorization と A2 の要求にある見本の値 */
        val EXAMPLE_TOKENS = SessionTokens(
            accessToken = SecretString("at_example_access_0001"),
            accessTokenExpiresAt = Instant.parse("2026-12-16T13:00:00Z"),
            refreshToken = SecretString("rt_example_refresh_0001"),
        )
    }
}
