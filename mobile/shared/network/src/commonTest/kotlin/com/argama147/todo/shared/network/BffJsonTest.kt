package com.argama147.todo.shared.network

import com.argama147.todo.shared.model.TaskListId
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlin.test.Test
import kotlin.test.assertEquals

class BffJsonTest {
    @Serializable
    private data class SampleList(val id: TaskListId, val title: String)

    @Test
    fun response_withUnknownField_isDecoded() = runTest {
        val engine = MockEngine {
            respond(
                content = """{"id":"MTIzNDU2Nzg5","title":"畑","addedLater":true}""",
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = HttpClient(engine) {
            install(ContentNegotiation) { json(BffJson) }
        }

        val list: SampleList = client.get("https://bff.example/api/v1/lists").body()

        assertEquals(SampleList(TaskListId("MTIzNDU2Nzg5"), "畑"), list)
    }
}
