package com.kenjc.pagekit.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JavaScriptResponseTest {
    @Test
    fun immediateResponseAndNullArePreserved() = runBlocking {
        assertEquals("ok", awaitJavaScriptResponse<String>(1000, Dispatchers.Unconfined) { it("ok") })
        assertNull(awaitJavaScriptResponse<String?>(1000, Dispatchers.Unconfined) { it(null) })
    }

    @Test
    fun missingCallbackTimesOutAndLateCallbackCannotAffectNextCall() = runBlocking {
        var late: ((String) -> Unit)? = null
        try {
            awaitJavaScriptResponse<String>(30, Dispatchers.Unconfined) { late = it }
            error("expected timeout")
        } catch (error: JavaScriptResponseTimeoutException) {
            assertTrue(error.message.orEmpty().contains("30ms"))
        }
        checkNotNull(late).invoke("late")
        assertEquals("next", awaitJavaScriptResponse<String>(1000, Dispatchers.Unconfined) { it("next") })
    }

    @Test
    fun cancellationPropagatesAndDuplicateCallbacksAreIgnored() = runBlocking {
        var late: ((String) -> Unit)? = null
        val pending = async(start = CoroutineStart.UNDISPATCHED) {
            awaitJavaScriptResponse<String>(1000, Dispatchers.Unconfined) { late = it }
        }
        withTimeout(1000) { pending.cancelAndJoin() }
        checkNotNull(late).invoke("late")
        try {
            pending.await()
            error("expected cancellation")
        } catch (_: CancellationException) {
        }
        assertEquals("first", awaitJavaScriptResponse<String>(1000, Dispatchers.Unconfined) {
            it("first")
            it("second")
        })
    }

    @Test
    fun registrationFailureIsNotReportedAsTimeout() = runBlocking {
        try {
            awaitJavaScriptResponse<String>(1000, Dispatchers.Unconfined) { error("registration failed") }
            error("expected registration failure")
        } catch (error: IllegalStateException) {
            assertEquals("registration failed", error.message)
        }
    }
}
