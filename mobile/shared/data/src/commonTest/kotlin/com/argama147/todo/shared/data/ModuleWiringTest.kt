package com.argama147.todo.shared.data

import com.argama147.todo.shared.model.TaskId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** data から model と Coroutines が使えることだけを確かめる。Repository（M4）のテストができたら消す。 */
class ModuleWiringTest {
    @Test
    fun modelType_flowsThroughCoroutines() = runTest {
        val selected = MutableStateFlow(TaskId("dGFzay02"))

        assertEquals(TaskId("dGFzay02"), selected.first())
    }
}
