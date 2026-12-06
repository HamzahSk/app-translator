package com.rocat.translator

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OcrTaskLimiterTest {
    @Test fun `native lease remains occupied after requester cancellation`() = runBlocking {
        val limiter = OcrTaskLimiter(1)
        val nativeLease = CompletableDeferred<OcrTaskLimiter.Lease>()
        val requester = launch(start = CoroutineStart.UNDISPATCHED) {
            nativeLease.complete(limiter.acquire())
            CompletableDeferred<Unit>().await()
        }
        requester.cancelAndJoin()
        var acquired = false
        val next = launch(start = CoroutineStart.UNDISPATCHED) {
            limiter.acquire().use { acquired = true }
        }
        assertFalse(acquired)
        nativeLease.await().close()
        withTimeout(1000) { next.join() }
        assertTrue(acquired)
    }

    @Test fun `cancelled waiter and repeated cleanup do not leak or over release slots`() = runBlocking {
        val limiter = OcrTaskLimiter(1)
        val first = limiter.acquire()
        val waiter = launch(start = CoroutineStart.UNDISPATCHED) { limiter.acquire().close() }
        waiter.cancelAndJoin()
        first.close()
        first.close()
        val second = withTimeout(1000) { limiter.acquire() }
        var acquired = false
        val next = launch(start = CoroutineStart.UNDISPATCHED) { limiter.acquire().use { acquired = true } }
        assertFalse(acquired)
        second.close()
        withTimeout(1000) { next.join() }
        assertTrue(acquired)
    }
}
