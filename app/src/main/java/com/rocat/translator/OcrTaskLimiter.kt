package com.rocat.translator

import kotlinx.coroutines.sync.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

/** A native OCR Task keeps its slot after its requesting coroutine is cancelled. */
internal class OcrTaskLimiter(capacity: Int) {
    private val slots = Semaphore(capacity)

    suspend fun acquire(): Lease {
        slots.acquire()
        return Lease { slots.release() }
    }

    internal class Lease(private val release: () -> Unit) : AutoCloseable {
        private val closed = AtomicBoolean()
        override fun close() {
            if (closed.compareAndSet(false, true)) release()
        }
    }
}
