package com.argama147.todo.shared.network

import com.argama147.todo.shared.model.AppError
import com.argama147.todo.shared.model.AppException
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.serialization.SerializationException
import kotlin.time.Duration.Companion.seconds

internal const val CODE_UNAUTHENTICATED = "UNAUTHENTICATED"
private const val REQUEST_ID_HEADER = "X-Request-Id"

internal val HttpResponse.requestId: String?
    get() = headers[REQUEST_ID_HEADER]

/** 契約どおりのエラーの中身。HTML など、契約と違う形なら null */
internal suspend fun HttpResponse.errorBodyOrNull(): ErrorBodyDto? = try {
    BffJson.decodeFromString<ErrorResponseDto>(bodyAsText()).error
} catch (_: SerializationException) {
    null
}

internal suspend fun HttpResponse.toAppException(): AppException {
    val error = errorBodyOrNull()?.let { toAppError(it) }
        // BFF まで届かず Cloudflare などが返した 5xx は、時間をおけば直ることが多い
        ?: if (status.value >= 500) AppError.Unavailable else AppError.Unexpected
    return AppException(error, requestId)
}

/** 判断に使うのは code だけ（api-contract.md「エラーの形」）。知らない code なら null */
private fun HttpResponse.toAppError(body: ErrorBodyDto): AppError? = when (body.code) {
    CODE_UNAUTHENTICATED -> AppError.Unauthenticated
    "SESSION_EXPIRED" -> AppError.SessionExpired
    "REAUTH_REQUIRED" -> AppError.ReauthRequired
    "AUTH_CODE_INVALID" -> AppError.AuthCodeInvalid
    "SCOPE_MISSING" -> AppError.ScopeMissing
    "INVALID_ARGUMENT" -> AppError.InvalidArgument(body.field)
    "MOVE_NOT_ALLOWED" -> AppError.MoveNotAllowed
    "NOT_FOUND" -> AppError.NotFound
    "CONFLICT" -> AppError.Conflict
    "UPGRADE_REQUIRED" -> AppError.UpgradeRequired
    "RATE_LIMITED" -> AppError.RateLimited(headers[HttpHeaders.RetryAfter]?.toLongOrNull()?.seconds)
    "INTERNAL" -> AppError.Internal
    "UPSTREAM_ERROR" -> AppError.UpstreamError
    "UNAVAILABLE" -> AppError.Unavailable
    else -> null
}
