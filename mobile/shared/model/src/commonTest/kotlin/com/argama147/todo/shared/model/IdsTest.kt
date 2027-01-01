package com.argama147.todo.shared.model

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class IdsTest {
    @Test
    fun id_isEncodedAsPlainString() {
        val ids = listOf(TaskListId("MTIzNDU2Nzg5"), TaskListId("QUJDREVG"))

        val json = Json.encodeToString(ids)

        assertEquals("""["MTIzNDU2Nzg5","QUJDREVG"]""", json)
        assertEquals(ids, Json.decodeFromString(json))
    }
}
