package com.argama147.todo.shared.network

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Instant

internal val TEST_CONFIG = BffConfig(baseUrl = "https://bff.example", appVersion = "1.0.0+1")

internal fun tokens(generation: Int) = SessionTokens(
    accessToken = SecretString("at_secret_$generation"),
    accessTokenExpiresAt = Instant.parse("2026-12-16T13:00:00Z"),
    refreshToken = SecretString("rt_secret_$generation"),
)

/** Android の保存先の代わり。値の変化を待てるように Flow で持つ */
internal class InMemoryTokenProvider(initial: SessionTokens?) : AuthTokenProvider {
    val state = MutableStateFlow(initial)

    override suspend fun load(): SessionTokens? = state.value
    override suspend fun save(tokens: SessionTokens) {
        state.value = tokens
    }

    override suspend fun clear() {
        state.value = null
    }
}

/** [count] 本がそろうまで、来たものを止めておく */
internal class Gate(private val count: Int) {
    private val mutex = Mutex()
    private val open = CompletableDeferred<Unit>()
    private var arrived = 0

    suspend fun arriveAndWait() {
        mutex.withLock { if (++arrived == count) open.complete(Unit) }
        open.await()
    }
}

/**
 * セッションの動きだけをまねた BFF。
 * 使い終わった refreshToken は猶予（N3 の60秒）なしで断るので、二重に更新するとテストが落ちる。
 */
internal class FakeBff(
    /** 今通る accessToken の世代。端末のトークンより進めておくと、最初の要求が 401 になる */
    private val generation: Int,
) {
    private val mutex = Mutex()

    /** 届いた要求のパスと Authorization */
    val requests = mutableListOf<Pair<String, String?>>()
    val refreshCount: Int get() = requests.count { it.first == REFRESH_PATH }

    /** 401 か 200 を決めた後、返す直前に呼ぶ。止めておくと、応答の届く順番を決められる */
    var beforeApiResponse: suspend (HttpRequestData, HttpStatusCode) -> Unit = { _, _ -> }

    /** A2 の中身を差し替える。null ならふつうに更新する */
    var onRefresh: (suspend MockRequestHandleScope.() -> HttpResponseData?) = { null }

    val engine = MockEngine { request ->
        val path = request.url.encodedPath
        mutex.withLock { requests += path to request.headers[HttpHeaders.Authorization] }
        when (path) {
            REFRESH_PATH -> onRefresh() ?: mutex.withLock { refresh(request) }

            else -> {
                val authorized = mutex.withLock {
                    request.headers[HttpHeaders.Authorization] == "Bearer ${tokens(generation).accessToken.value}"
                }
                val status = if (authorized) HttpStatusCode.OK else HttpStatusCode.Unauthorized
                beforeApiResponse(request, status)
                if (authorized) respondJson("""{"lists":[]}""") else respondError(status, "UNAUTHENTICATED")
            }
        }
    }

    private suspend fun MockRequestHandleScope.refresh(request: HttpRequestData): HttpResponseData {
        val sent = BffJson.parseToJsonElement(request.body.toByteArray().decodeToString())
            .jsonObject.getValue("refreshToken").jsonPrimitive.content
        // 端末が持っているのは1つ前の世代の refreshToken
        if (sent != tokens(generation - 1).refreshToken.value) {
            return respondError(HttpStatusCode.Unauthorized, "SESSION_EXPIRED")
        }
        val next = tokens(generation)
        return respondJson(BffJson.encodeToString(next))
    }

    fun newApi(provider: AuthTokenProvider) = BffApi(engine, TEST_CONFIG, provider)

    companion object {
        const val REFRESH_PATH = "/api/v1/auth/refresh"
    }
}

internal fun MockRequestHandleScope.respondJson(
    body: String,
    status: HttpStatusCode = HttpStatusCode.OK,
): HttpResponseData = respond(
    content = body,
    status = status,
    headers = headersOf(
        HttpHeaders.ContentType to listOf(ContentType.Application.Json.toString()),
        "X-Request-Id" to listOf("req-1"),
    ),
)

internal fun MockRequestHandleScope.respondError(status: HttpStatusCode, code: String): HttpResponseData =
    respondJson(
        """{"error":{"code":"$code","message":"m","field":null,"retryable":false,"requestId":"req-1"}}""",
        status,
    )
