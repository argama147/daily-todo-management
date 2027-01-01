package com.argama147.todo.shared.data

import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow

/**
 * [source] を [transform] した StateFlow。
 * stateIn だと値が少し遅れるので、操作が済んだ直後に読んだ [value] が古いことがある。これは遅れない。
 */
@OptIn(ExperimentalForInheritanceCoroutinesApi::class)
internal class MappedStateFlow<T, R>(
    private val source: StateFlow<T>,
    private val transform: (T) -> R,
) : StateFlow<R> {
    override val value: R get() = transform(source.value)

    override val replayCache: List<R> get() = listOf(value)

    override suspend fun collect(collector: FlowCollector<R>): Nothing {
        var last: Any? = NotYet
        source.collect {
            val next = transform(it)
            if (next != last) {
                last = next
                collector.emit(next)
            }
        }
    }

    private object NotYet
}
