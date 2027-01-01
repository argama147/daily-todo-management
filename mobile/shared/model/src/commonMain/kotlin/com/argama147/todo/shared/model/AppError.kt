package com.argama147.todo.shared.model

import kotlin.time.Duration

/**
 * 操作が失敗した理由。画面はこれだけを見て、文言と次の動きを決める。
 * BFF のエラーコード（api/openapi.yaml の ErrorCode）と1対1で、最後の2つだけが端末側で付けるもの。
 */
sealed interface AppError {
    /** accessToken を更新してやり直しても通らなかった、またはサインインしていない */
    data object Unauthenticated : AppError

    /** セッションが切れた。サインイン画面へ */
    data object SessionExpired : AppError

    /** Google の許可がなくなった。サインイン画面へ（許可を求め直す） */
    data object ReauthRequired : AppError

    /** サインインに使った認可コードが無効。もう一度サインインを試す */
    data object AuthCodeInvalid : AppError

    /** tasks の許可がない。許可を求め直す */
    data object ScopeMissing : AppError

    /** 送った項目が正しくない。[field] は項目名 */
    data class InvalidArgument(val field: String?) : AppError

    /** Google の移動の制限に当たった */
    data object MoveNotAllowed : AppError

    /** タスクやリストがない（別の端末で消えた）。一覧を取り直す */
    data object NotFound : AppError

    /** 別の端末で変わっていた。初版の BFF は返さない（D7） */
    data object Conflict : AppError

    /** アプリが古い。更新を促す（D11） */
    data object UpgradeRequired : AppError

    /** 回数制限。[retryAfter] だけ待ってからやり直す */
    data class RateLimited(val retryAfter: Duration?) : AppError

    /** BFF の不具合 */
    data object Internal : AppError

    /** Google が失敗した、時間切れ */
    data object UpstreamError : AppError

    /** BFF が止まっている */
    data object Unavailable : AppError

    /** 応答が届かない。圏外、時間切れなど */
    data object Network : AppError

    /** 応答が契約と合わない。知らないエラーコード、JSON でない応答など */
    data object Unexpected : AppError
}

/** 同じ操作をそのままやり直せば通る見込みがあるか。 */
val AppError.isRetryable: Boolean
    get() = when (this) {
        is AppError.RateLimited,
        AppError.UpstreamError,
        AppError.Unavailable,
        AppError.Network,
        -> true

        AppError.Unauthenticated,
        AppError.SessionExpired,
        AppError.ReauthRequired,
        AppError.AuthCodeInvalid,
        AppError.ScopeMissing,
        is AppError.InvalidArgument,
        AppError.MoveNotAllowed,
        AppError.NotFound,
        AppError.Conflict,
        AppError.UpgradeRequired,
        AppError.Internal,
        AppError.Unexpected,
        -> false
    }

/**
 * [AppError] を運ぶ例外。
 * 文に入れるのはエラーの種類と [requestId]（BFF のログと突き合わせる番号）だけにする。
 * 応答の中身を入れると、サインインや更新の応答にあるトークンがログに出るおそれがある。
 */
class AppException(
    val error: AppError,
    val requestId: String? = null,
    cause: Throwable? = null,
) : Exception(if (requestId == null) "$error" else "$error (requestId=$requestId)", cause)
