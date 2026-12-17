package org.thoughtcrime.securesms.conversation

import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/**
 * Synchronous Binder calls cannot be interrupted by cancelling their coroutine.
 * Suspend the caller instead, with no queue of stale requests and a hard limit on
 * how many stuck provider calls can occupy threads. The caller sets its deadline.
 */
internal object TranscriptionRpc {
  private val workers = ThreadPoolExecutor(0, 4, 30, TimeUnit.SECONDS, SynchronousQueue()) { task ->
    Thread(task, "OpenTranscribe-RPC").apply { isDaemon = true }
  }

  suspend fun <T> await(onDiscard: (T) -> Unit = {}, call: () -> T): T =
    suspendCancellableCoroutine { continuation ->
      workers.execute {
        if (!continuation.isActive) return@execute
        val result = try {
          call()
        } catch (e: Exception) {
          continuation.resumeWithException(e)
          return@execute
        }
        continuation.resume(result) { _, discarded, _ -> onDiscard(discarded) }
      }
    }
}
