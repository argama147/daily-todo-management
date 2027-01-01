package com.argama147.todo.shared.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** 応答の届く順番を決めず、本物のスレッドで同時に呼んでも、更新が1回で済むこと。 */
class SessionRefreshStressTest {
    @Test
    fun parallelRequestsOnThreads_refreshOnce() = runBlocking {
        val refreshCounts = List(ROUNDS) {
            val bff = FakeBff(generation = 2)
            val api = bff.newApi(InMemoryTokenProvider(tokens(1)))
            List(PARALLEL) { async(Dispatchers.Default) { api.getTaskLists() } }.awaitAll()
            bff.refreshCount
        }

        assertEquals(List(ROUNDS) { 1 }, refreshCounts)
    }

    private companion object {
        const val ROUNDS = 200
        const val PARALLEL = 32
    }
}
