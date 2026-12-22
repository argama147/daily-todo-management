package com.argama147.todo.shared.network

import kotlinx.serialization.json.Json

/**
 * BFF との通信に使う JSON の設定。
 * 契約では項目が同じ /api/v1 のまま増えることがあるので、知らない項目は無視する。
 */
internal val BffJson: Json = Json {
    ignoreUnknownKeys = true
}
