package org.thoughtcrime.securesms.conversation

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.IBinder
import android.os.RemoteException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.opentranscribe.api.ErrorType
import org.opentranscribe.api.ITranscriptionCallback
import org.opentranscribe.api.ITranscriptionService
import org.opentranscribe.api.ITranscriptionSession
import org.opentranscribe.api.TranscriberCapabilities
import org.opentranscribe.api.TranscriptionError
import org.opentranscribe.api.TranscriptionRequest
import org.thoughtcrime.securesms.database.AudioTranscript
import org.thoughtcrime.securesms.database.TranscriptSegment
import org.thoughtcrime.securesms.mms.PartAuthority
import java.util.Locale

/** File arm of https://github.com/23rd/Scrib/blob/master/CONTRACT.md (v5). */
internal object OpenTranscribeClient {
  const val ACTION = "org.opentranscribe.api.ITranscriptionService"
  private const val SETUP_MS = 15_000L
  private const val IDLE_MS = 120_000L

  class ModelUnavailable : Exception()

  private data class Update(val text: String?, val finished: Boolean, val endMs: Long = 0)

  suspend fun capabilities(context: Context, provider: ComponentName): TranscriberCapabilities =
    withService(context, provider) { _, capabilities -> capabilities }

  private suspend fun <T> withService(
    context: Context,
    provider: ComponentName,
    disconnected: () -> Unit = {},
    block: suspend (ITranscriptionService, TranscriberCapabilities) -> T
  ): T = withContext(Dispatchers.IO) {
    val connected = CompletableDeferred<IBinder>()
    val connection = object : ServiceConnection {
      override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        connected.complete(binder)
      }

      override fun onServiceDisconnected(name: ComponentName) {
        connected.completeExceptionally(RemoteException())
        disconnected()
      }

      override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
      override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)
    }

    try {
      check(context.bindService(Intent(ACTION).setComponent(provider), connection, Context.BIND_AUTO_CREATE))
      val service = ITranscriptionService.Stub.asInterface(withTimeout(SETUP_MS) { connected.await() })
      val capabilities = withTimeout(SETUP_MS) {
        TranscriptionRpc.await { service.capabilities }
      } ?: throw RemoteException()
      if (capabilities.contractVersion < 1) throw RemoteException()

      block(service, capabilities)
    } finally {
      runCatching { context.unbindService(connection) }
    }
  }

  suspend fun transcribe(
    context: Context,
    provider: ComponentName,
    attachmentId: Long,
    uri: Uri,
    mimeType: String,
    language: String?,
    preview: (String, Long) -> Unit
  ): AudioTranscript = withContext(Dispatchers.IO) {
    // Progress is cumulative. Only the most recent preview is needed.
    val updates = Channel<Update>(Channel.CONFLATED)
    // One-way Binder callbacks can run across distinct Binder pool threads.
    // Guard shared segment state and ignore callbacks after terminal delivery.
    val lock = Any()
    val segments = mutableListOf<TranscriptSegment>()
    var segmentChars = 0
    var latestPreview: String? = null
    var throughMs = 0L
    val segmentText = StringBuilder()
    fun publishPreview() {
      val cumulative = latestPreview.orEmpty()
      val text = if (cumulative.isBlank()) segmentText.toString() else cumulative
      updates.trySend(Update(text, false, throughMs))
    }
    var finished = false
    val callback = object : ITranscriptionCallback.Stub() {
      override fun onTranscriptionProgress(text: String?) {
        synchronized(lock) {
          if (finished) return
          latestPreview = text.orEmpty().take(128000)
          publishPreview()
        }
      }

      override fun onTranscriptionSegment(startMs: Long, endMs: Long, text: String?) {
        synchronized(lock) {
          if (finished) return
          if (startMs < 0 || endMs < startMs || text.isNullOrBlank()) return
          if (segments.size >= 4096 || segmentChars + text.length > 128000) {
            finished = true
            updates.close(IllegalArgumentException("Too much segment data"))
            return
          }
          segments.add(TranscriptSegment(startMs = startMs, endMs = endMs, text = text))
          segmentChars += text.length
          throughMs = maxOf(throughMs, endMs)
          if (segmentText.isNotEmpty()) segmentText.append(' ')
          segmentText.append(text.trim())
          publishPreview()
        }
      }

      override fun onTranscriptionResult(text: String?) {
        synchronized(lock) {
          if (finished) return
          finished = true
          updates.trySend(Update(text.orEmpty().trim(), true))
          updates.close()
        }
      }

      override fun onTranscriptionError(error: TranscriptionError?) {
        synchronized(lock) {
          if (finished) return
          finished = true
          updates.close(if (error?.type == ErrorType.MODEL_NOT_AVAILABLE) ModelUnavailable() else RemoteException())
        }
      }
    }

    withService(context, provider, { updates.close(RemoteException()) }) { service, capabilities ->
      try {
        val request = TranscriptionRequest().apply {
          this.mimeType = mimeType.substringBefore(';')
          languageHint = capabilities.resolveLanguage(language)
        }
        val pm = context.packageManager
        val info = pm.getPackageInfo(provider.packageName, 0)
        val label = pm.getApplicationLabel(pm.getApplicationInfo(provider.packageName, 0)).toString()
        val publicUri = PartAuthority.getAttachmentPublicUri(uri)
        checkNotNull(context.contentResolver.openFileDescriptor(publicUri, "r")).use { audio ->
          var session: ITranscriptionSession? = null
          try {
            // Assign inside the deadline so the finally block owns even a session
            // delivered just as the timeout fires. Cancel undelivered sessions too.
            withTimeout(IDLE_MS) {
              session = TranscriptionRpc.await(onDiscard = { late -> runCatching { late?.cancel() } }) {
                audio.dup().use { descriptor -> service.transcribe(descriptor, request, callback) }
              }
            }
            var update = withTimeout(IDLE_MS) { updates.receive() }
            while (!update.finished) {
              val previewText = update.text
              if (previewText != null) {
                withContext(Dispatchers.Main.immediate) { preview(previewText, update.endMs) }
              }
              update = withTimeout(IDLE_MS) { updates.receive() }
            }
            session = null
            val finalText = update.text.orEmpty()
            require(finalText.length <= 128000)
            val finalSegments = synchronized(lock) { segments.toList() }
            AudioTranscript(
              attachmentId = attachmentId,
              text = finalText,
              providerPackage = provider.packageName,
              providerService = provider.className,
              providerLabel = label.take(128),
              providerVersion = info.versionName.orEmpty().take(128),
              completedAtMs = System.currentTimeMillis(),
              contractVersion = capabilities.contractVersion,
              engineId = capabilities.engineId.orEmpty().take(256),
              engineVersion = capabilities.engineVersion.orEmpty().take(256),
              languageHint = request.languageHint.orEmpty().take(64),
              segments = finalSegments
            )
          } finally {
            runCatching { session?.cancel() }
          }
        }
      } finally {
        synchronized(lock) { finished = true }
        updates.cancel()
      }
    }
  }
}

private val languageCode = Regex("[a-z]{2}")

internal fun TranscriberCapabilities.languageCodes(): List<String> =
  supportedLanguages.orEmpty().filterNotNull().map { it.lowercase(Locale.ROOT) }
    .filter { languageCode.matches(it) }.distinct()

// The active model may have changed since the user selected a language.
internal fun TranscriberCapabilities.resolveLanguage(preferred: String?): String? {
  val supported = languageCodes()
  return when {
    preferred != null && preferred in supported -> preferred
    autoDetectLanguage -> null
    supported.size == 1 -> supported.single()
    else -> supported.firstOrNull { it == Locale.getDefault().language }
  }
}
