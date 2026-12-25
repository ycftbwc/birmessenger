package com.birmessenger.core.common

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import java.util.UUID

interface AppDispatchers {
    val io: CoroutineDispatcher
    val default: CoroutineDispatcher
    val main: CoroutineDispatcher
}

class DefaultAppDispatchers : AppDispatchers {
    override val io: CoroutineDispatcher = Dispatchers.IO
    override val default: CoroutineDispatcher = Dispatchers.Default
    override val main: CoroutineDispatcher = Dispatchers.Main
}

interface AppClock {
    fun nowMs(): Long
}

class SystemAppClock : AppClock {
    override fun nowMs(): Long = System.currentTimeMillis()
}

class FakeAppClock(
    var currentMs: Long = 1_700_000_000_000L,
) : AppClock {
    override fun nowMs(): Long = currentMs
}

interface IdGenerator {
    fun nextId(): String
}

class UuidGenerator : IdGenerator {
    override fun nextId(): String = UUID.randomUUID().toString()
}

sealed interface AppResult<out T> {
    data class Success<T>(
        val value: T,
    ) : AppResult<T>

    data class Failure(
        val code: String,
        val message: String,
        val cause: Throwable? = null,
    ) : AppResult<Nothing>
}
