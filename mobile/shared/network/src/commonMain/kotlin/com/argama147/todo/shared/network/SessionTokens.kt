package com.argama147.todo.shared.network

import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline
import kotlin.time.Instant

/** ログや例外の文に出してはいけない文字列。文字列にしても中身は出ない。 */
@Serializable
@JvmInline
value class SecretString(val value: String) {
    override fun toString(): String = "***"
}

/** アプリ用セッションのトークン（D2）。Google のトークンは含まない。 */
@Serializable
data class SessionTokens(
    /** 寿命15分 */
    val accessToken: SecretString,
    val accessTokenExpiresAt: Instant,
    /** 使うたびに替わる。寿命90日 */
    val refreshToken: SecretString,
)

/**
 * トークンの保管場所。Android 側が暗号化した保存先で実装する。
 *
 * 更新（A2）とその順番の管理は [BffApi] が受け持つので、ここでは読み書きだけをする。
 * どの関数も [BffApi] の要求の途中で呼ばれる。中で [BffApi] を呼ばない（止まったままになる）。
 */
interface AuthTokenProvider {
    /** 今のトークン。サインインしていなければ null */
    suspend fun load(): SessionTokens?

    /** サインインか更新で受け取ったトークンに置き換える。書き終わってから戻る */
    suspend fun save(tokens: SessionTokens)

    /** サインアウトしたか、セッションが切れた。消したらサインイン画面へ戻す */
    suspend fun clear()
}
