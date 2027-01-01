package com.argama147.todaytodo.core.testing

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.RegisterExtension
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherExtensionTest {
    @JvmField
    @RegisterExtension
    val mainDispatcher = MainDispatcherExtension()

    /** viewModelScope と同じ Dispatchers.Main の処理が、runTest と同じ仮想時間で進む */
    @Test
    fun main_sharesVirtualTimeWithRunTest() = runTest {
        var done = false
        CoroutineScope(Dispatchers.Main).launch {
            delay(5.seconds)
            done = true
        }

        advanceTimeBy(4.seconds)
        assertFalse(done)
        advanceTimeBy(2.seconds)
        assertTrue(done)
    }
}
