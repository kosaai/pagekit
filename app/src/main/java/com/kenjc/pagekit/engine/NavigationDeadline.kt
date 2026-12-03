package com.kenjc.pagekit.engine

import kotlinx.coroutines.withTimeoutOrNull

internal const val NAVIGATION_TIMEOUT_MS = 30_000L

/** One deadline includes starting the navigation and waiting for terminal state. */
internal suspend fun <T : Any> awaitNavigationDeadline(
    timeoutMs: Long = NAVIGATION_TIMEOUT_MS,
    start: suspend () -> Unit,
    awaitTerminal: suspend () -> T,
    onAborted: () -> Unit,
): T? {
    require(timeoutMs > 0) { "navigation timeout must be positive" }
    var finished = false
    return try {
        val result = withTimeoutOrNull(timeoutMs) {
            start()
            awaitTerminal()
        }
        finished = result != null
        result
    } finally {
        if (!finished) onAborted()
    }
}
