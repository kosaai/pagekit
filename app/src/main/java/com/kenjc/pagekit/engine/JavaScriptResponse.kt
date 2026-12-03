package com.kenjc.pagekit.engine

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import java.util.concurrent.atomic.AtomicBoolean

internal const val JAVASCRIPT_TIMEOUT_MS = 10_000L

internal class JavaScriptResponseTimeoutException(timeoutMs: Long) :
    IllegalStateException("JavaScript response timed out after ${timeoutMs}ms; the operation may already have executed. Do not retry blindly.")

private data class JavaScriptResponse<T>(val value: T)

/** Bound dispatcher scheduling and callback waiting; null is a valid response. */
internal suspend fun <T> awaitJavaScriptResponse(
    timeoutMs: Long = JAVASCRIPT_TIMEOUT_MS,
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    start: ((T) -> Unit) -> Unit,
): T {
    require(timeoutMs > 0) { "timeout must be positive" }
    val response = withTimeoutOrNull(timeoutMs) {
        withContext(dispatcher) {
            suspendCancellableCoroutine<JavaScriptResponse<T>> { continuation ->
                val delivered = AtomicBoolean(false)
                start { value ->
                    if (delivered.compareAndSet(false, true) && continuation.isActive) {
                        continuation.resume(JavaScriptResponse(value))
                    }
                }
            }
        }
    } ?: throw JavaScriptResponseTimeoutException(timeoutMs)
    return response.value
}
