package com.argama147.todo.shared.network

import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import com.argama147.todo.shared.model.TaskId
import com.argama147.todo.shared.model.TaskListId
import io.ktor.client.HttpClient
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.call.body
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.auth.Auth
import io.ktor.client.plugins.auth.AuthCircuitBreaker
import io.ktor.client.plugins.auth.providers.BearerTokens
import io.ktor.client.plugins.auth.providers.bearer
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.request
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.appendPathSegments
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.http.takeFrom
import io.ktor.serialization.ContentConvertException
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal class KtorBffApi(
    engine: HttpClientEngine,
    private val config: BffConfig,
    private val tokenProvider: AuthTokenProvider,
) : BffApi {
    /** トークンの書き換え（サインイン、更新、サインアウト）を1つずつにする */
    private val sessionMutex = Mutex()

    private val client = HttpClient(engine) {
        // 契約にリダイレクトはない。トークン付きの要求をよそへ送り直さない
        followRedirects = false
        install(ContentNegotiation) { json(BffJson) }
        install(HttpTimeout) {
            connectTimeoutMillis = CONNECT_TIMEOUT.inWholeMilliseconds
            requestTimeoutMillis = REQUEST_TIMEOUT.inWholeMilliseconds
            socketTimeoutMillis = REQUEST_TIMEOUT.inWholeMilliseconds
        }
        install(Auth) {
            // 401 には SESSION_EXPIRED や REAUTH_REQUIRED もある。更新で直るのは UNAUTHENTICATED だけ
            reAuthorizeOnResponse {
                it.status == HttpStatusCode.Unauthorized && it.errorBodyOrNull()?.code == CODE_UNAUTHENTICATED
            }
            bearer {
                // 正は tokenProvider だけにする。Ktor に覚えさせると、サインアウトの後も前のトークンを送ってしまう
                cacheTokens = false
                // 途中で画面を閉じても、BFF が渡した新しい refreshToken を必ず保存する
                nonCancellableRefresh = true
                loadTokens { tokenProvider.load()?.toBearerTokens() }
                refreshTokens { refreshSession(usedAccessToken = response.sentAccessToken()) }
            }
        }
    }

    override suspend fun signIn(serverAuthCode: String): UserDto {
        val session: AuthSessionDto = call(HttpMethod.Post, "auth", "google") {
            withoutSession()
            jsonBody(AuthGoogleRequestDto(SecretString(serverAuthCode), PLATFORM))
        }.decode()
        withContext(NonCancellable) {
            sessionMutex.withLock { tokenProvider.save(session.toTokens()) }
        }
        return session.user
    }

    override suspend fun signOut() {
        call(HttpMethod.Post, "auth", "signout")
        withContext(NonCancellable) {
            sessionMutex.withLock { tokenProvider.clear() }
        }
    }

    override suspend fun getSnapshot(completedMin: Instant?): SnapshotDto =
        call(HttpMethod.Get, "snapshot") { parameter("completedMin", completedMin) }.decode()

    override suspend fun getTaskLists(): List<TaskListDto> =
        call(HttpMethod.Get, "lists").decode<TaskListsResponseDto>().lists

    override suspend fun createTask(listId: TaskListId, request: CreateTaskRequest): TaskDto =
        call(HttpMethod.Post, "lists", listId.value, "tasks") { jsonBody(request) }
            .decode<TaskResponseDto>().task

    override suspend fun updateTask(listId: TaskListId, taskId: TaskId, request: UpdateTaskRequest): TaskDto =
        call(HttpMethod.Patch, "lists", listId.value, "tasks", taskId.value) { jsonBody(request) }
            .decode<TaskResponseDto>().task

    override suspend fun moveTask(listId: TaskListId, taskId: TaskId, request: MoveTaskRequest): TaskDto =
        call(HttpMethod.Post, "lists", listId.value, "tasks", taskId.value, "move") { jsonBody(request) }
            .decode<TaskResponseDto>().task

    override suspend fun deleteTask(listId: TaskListId, taskId: TaskId) {
        call(HttpMethod.Delete, "lists", listId.value, "tasks", taskId.value)
    }

    /**
     * 401 UNAUTHENTICATED を受けた要求から呼ばれ、やり直しに使うトークンを返す。null ならやり直さない。
     *
     * 同時に何本も 401 になっても A2 を呼ぶのは最初の1本だけで、残りは保存済みの新しいトークンを使う。
     * Ktor にも順番待ちはあるが、更新が済んだ直後に届いた 401 でもう一度更新することがあるので、ここでも確かめる。
     * 使い終わった refreshToken が60秒を過ぎてもう一度届くと、BFF はこの端末のセッションを切る（N3）。
     */
    private suspend fun refreshSession(usedAccessToken: String?): BearerTokens? = sessionMutex.withLock {
        val current = tokenProvider.load()
        when {
            // 待っている間にセッションが切れたか、初めからサインインしていない
            current == null ->
                if (usedAccessToken == null) null else throw AppException(AppError.SessionExpired)

            // 待っている間に、ほかの要求が更新を済ませた
            current.accessToken.value != usedAccessToken -> current.toBearerTokens()

            else -> requestNewTokens(current.refreshToken).also { tokenProvider.save(it) }.toBearerTokens()
        }
    }

    /** A2 */
    private suspend fun requestNewTokens(refreshToken: SecretString): SessionTokens = try {
        call(HttpMethod.Post, "auth", "refresh") {
            withoutSession()
            jsonBody(AuthRefreshRequestDto(refreshToken))
        }.decode()
    } catch (e: AppException) {
        // 通信の失敗などでは消さない。後でもう一度更新できる
        if (e.error == AppError.SessionExpired || e.error == AppError.ReauthRequired) tokenProvider.clear()
        throw e
    }

    /** /api/v1 の下の [path] を呼ぶ。2xx 以外は [AppException] にする */
    private suspend fun call(
        method: HttpMethod,
        vararg path: String,
        block: HttpRequestBuilder.() -> Unit = {},
    ): HttpResponse {
        val response = try {
            client.request {
                this.method = method
                url.takeFrom(config.baseUrl)
                url.appendPathSegments("api", "v1", *path, encodeSlash = true)
                header(APP_VERSION_HEADER, config.appVersion)
                block()
            }
        } catch (e: IOException) {
            throw AppException(AppError.Network, cause = e)
        }
        if (!response.status.isSuccess()) throw response.toAppException()
        return response
    }

    private suspend inline fun <reified T> HttpResponse.decode(): T = try {
        body<T>()
    } catch (_: ContentConvertException) {
        // 元の例外の文には応答の中身（トークンかもしれない）が入るので、cause に残さない
        throw AppException(AppError.Unexpected, requestId)
    } catch (_: NoTransformationFoundException) {
        throw AppException(AppError.Unexpected, requestId)
    }

    private companion object {
        const val APP_VERSION_HEADER = "X-App-Version"

        /** A1 の platform。iOS を足すときに外から渡す形にする */
        const val PLATFORM = "android"

        val CONNECT_TIMEOUT = 10.seconds

        /** T1 では BFF が Google の全ページを取り終えるまで待つ */
        val REQUEST_TIMEOUT = 30.seconds
    }
}

/** Authorization を付けず、401 でも更新しない（A1・A2） */
private fun HttpRequestBuilder.withoutSession() = attributes.put(AuthCircuitBreaker, Unit)

private inline fun <reified T> HttpRequestBuilder.jsonBody(body: T) {
    contentType(ContentType.Application.Json)
    setBody(body)
}

private fun HttpResponse.sentAccessToken(): String? =
    request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")

private fun SessionTokens.toBearerTokens() = BearerTokens(accessToken.value, refreshToken.value)
