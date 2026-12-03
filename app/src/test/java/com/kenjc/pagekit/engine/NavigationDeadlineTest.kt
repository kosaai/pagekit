package com.kenjc.pagekit.engine

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class NavigationDeadlineTest {
    @Test
    fun successfulNavigationReturnsImmediatelyWithoutAbort() = runBlocking {
        var aborted = false
        val result = awaitNavigationDeadline(1000, {}, { "ready" }) { aborted = true }
        assertEquals("ready", result)
        assertFalse(aborted)
    }

    @Test
    fun timeoutCoversStartAndTerminalWait() = runBlocking {
        var aborts = 0
        val result = awaitNavigationDeadline(50, { delay(35) }, { delay(1000); "ready" }) { aborts++ }
        assertNull(result)
        assertEquals(1, aborts)
        val blockedStart = awaitNavigationDeadline(30, { awaitCancellation() }, { "ready" }) { aborts++ }
        assertNull(blockedStart)
        assertEquals(2, aborts)
    }

    @Test
    fun cancellationCleansUpAndNextNavigationCanRun() = runBlocking {
        var aborts = 0
        val entered = CompletableDeferred<Unit>()
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            awaitNavigationDeadline(1000, { entered.complete(Unit) }, { awaitCancellation() }) { aborts++ }
        }
        entered.await()
        withTimeout(1000) { task.cancelAndJoin() }
        assertEquals(1, aborts)
        assertEquals("next", awaitNavigationDeadline(1000, {}, { "next" }) { aborts++ })
        assertEquals(1, aborts)
    }

    @Test
    fun defaultDeadlineIsThirtySeconds() {
        assertEquals(30_000L, NAVIGATION_TIMEOUT_MS)
    }
}
