package org.thoughtcrime.securesms.conversation

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TranscriptionRpcTest {
  @Test
  fun deliversSuccessfulCalls() = runBlocking {
    val result = withTimeout(5000) { TranscriptionRpc.await { "ready" } }
    assertEquals("ready", result)
  }

  @Test(expected = IllegalStateException::class)
  fun propagatesProviderFailure() {
    runBlocking { TranscriptionRpc.await<Unit> { error("provider failed") } }
  }

  @Test
  fun timeoutReleasesCallerAndDiscardsLateSession() = runBlocking {
    val release = CountDownLatch(1)
    val started = CompletableDeferred<Unit>()
    val discarded = CompletableDeferred<String>()
    try {
      val request = async {
        withTimeout(500) {
          TranscriptionRpc.await<String>(onDiscard = { discarded.complete(it) }) {
            started.complete(Unit)
            check(release.await(10, TimeUnit.SECONDS))
            "late session"
          }
        }
      }
      withTimeout(3000) { started.await() }
      val failure = runCatching { request.await() }.exceptionOrNull()
      assertTrue(failure is TimeoutCancellationException)
      assertEquals(1L, release.count)
      release.countDown()
      assertEquals("late session", withTimeout(3000) { discarded.await() })
    } finally {
      release.countDown()
    }
  }
}
