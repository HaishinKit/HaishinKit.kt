package com.haishinkit.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean

/** Times out waiting for a frame, never after a frame has begun committing an edit. */
internal class WebPageFrameRequest<T : Any>(private val action: () -> T) {
    private val claimed = AtomicBoolean()
    private val result = CompletableDeferred<T>()

    fun run() {
        if (!claimed.compareAndSet(false, true)) return
        runCatching(action).onSuccess { result.complete(it) }.onFailure { result.completeExceptionally(it) }
    }

    suspend fun await(timeoutMillis: Long): T? {
        try {
            return withTimeoutOrNull(timeoutMillis) { result.await() }
                ?: if (claimed.compareAndSet(false, true)) null else result.await()
        } catch (cause: CancellationException) {
            // A caller must not release a page while the compositor is still installing it.
            if (!claimed.compareAndSet(false, true)) {
                withContext(NonCancellable) { runCatching { result.await() } }
            }
            throw cause
        }
    }
}
