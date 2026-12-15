package org.opentranscribe.v1

import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.fold

enum class Timestamps(val mode: Int) {
    NONE(OpenTranscribe.NONE), SEGMENT(OpenTranscribe.SEGMENT), WORD(OpenTranscribe.WORD)
}

data class TranscriptionOptions(
    val profile: String,
    val mimeType: String,
    val timestamps: Timestamps = Timestamps.NONE,
    val language: String? = null,
    val translateTo: String? = null,
    val offlineOnly: Boolean = true,
    val partialResults: Boolean = false,
    val speakerLabels: Boolean = false
) {
    fun toRequest() = TranscriptionRequest().also {
        it.requestId = UUID.randomUUID().toString()
        it.profileId = profile
        it.mimeType = mimeType
        it.timestampMode = timestamps.mode
        it.language = language.orEmpty()
        it.translateTo = translateTo.orEmpty()
        it.offlineOnly = offlineOnly
        it.partialResults = partialResults
        it.speakerLabels = speakerLabels
    }
}

sealed interface TranscriptionEvent {
    data class Progress(val percent: Int) : TranscriptionEvent
    data class PartialResult(val text: String) : TranscriptionEvent
    data class Segment(val value: TranscriptSegment) : TranscriptionEvent
    data class Error(val code: Int) : TranscriptionEvent
    data object Complete : TranscriptionEvent
}

class TranscriptionException(val code: Int) : IOException("Transcription failed ($code)")

/** Cold flow. Each collection owns a fresh descriptor for a remote provider. */
fun ITranscriptionService.transcribe(
    options: TranscriptionOptions,
    openAudio: () -> ParcelFileDescriptor
): Flow<TranscriptionEvent> = eventStream { send ->
    check(protocolVersion == OpenTranscribe.VERSION) { "Unsupported OpenTranscribe version" }
    val request = options.toRequest()
    val profile = providerInfo.profiles?.singleOrNull { it?.id == options.profile }
    val status = OpenTranscribe.validate(request, profile)
    if (status != OpenTranscribe.OK) {
        send(TranscriptionEvent.Error(status))
        return@eventStream {}
    }

    val id = request.requestId
    val callback = object : ITranscriptionCallback.Stub() {
        override fun onProgress(requestId: String?, percent: Int) {
            if (requestId == id) send(TranscriptionEvent.Progress(percent))
        }

        override fun onPartialResult(requestId: String?, text: String?) {
            if (requestId == id) send(TranscriptionEvent.PartialResult(text.orEmpty()))
        }

        override fun onSegment(requestId: String?, segment: TranscriptSegment?) {
            if (requestId != id) return
            val event = if (segment?.text == null) TranscriptionEvent.Error(OpenTranscribe.INTERNAL_ERROR)
                        else TranscriptionEvent.Segment(segment)
            send(event)
        }

        override fun onComplete(requestId: String?) {
            if (requestId == id) send(TranscriptionEvent.Complete)
        }

        override fun onError(requestId: String?, code: Int) {
            if (requestId == id) send(TranscriptionEvent.Error(code))
        }
    }

    currentCoroutineContext().ensureActive()
    val binder = asBinder()
    val death = IBinder.DeathRecipient { send(TranscriptionEvent.Error(OpenTranscribe.INTERNAL_ERROR)) }
    binder.linkToDeath(death, 0)
    try {
        openAudio().use { transcribe(request, it, callback) }
    } catch (failure: Throwable) {
        binder.unlinkToDeath(death, 0)
        throw failure
    }
    return@eventStream { cancelJob ->
        binder.unlinkToDeath(death, 0)
        if (cancelJob) {
            try {
                cancel(id)
            } catch (_: RemoteException) {
                // A disconnected service cannot receive cancellation.
            }
        }
    }
}

/** Collect committed text only. Provider failures throw TranscriptionException. */
suspend fun ITranscriptionService.transcribeText(
    options: TranscriptionOptions,
    openAudio: () -> ParcelFileDescriptor
): String = transcribe(options, openAudio).committedText()

internal suspend fun Flow<TranscriptionEvent>.committedText() =
    fold(StringBuilder()) { text, event ->
        when (event) {
            is TranscriptionEvent.Segment -> text.append(event.value.text)
            is TranscriptionEvent.Error -> throw TranscriptionException(event.code)
            else -> text
        }
    }.toString()

internal fun eventStream(
    start: suspend ((TranscriptionEvent) -> Unit) -> (Boolean) -> Unit
): Flow<TranscriptionEvent> = callbackFlow {
    val terminal = AtomicBoolean()
    val cleanup = start { event ->
        val done = event is TranscriptionEvent.Error || event == TranscriptionEvent.Complete
        val accept = if (done) terminal.compareAndSet(false, true) else !terminal.get()
        if (accept) {
            if (trySend(event).isFailure) {
                close(IOException("Transcription event buffer exhausted"))
            } else if (done) {
                close()
            }
        }
    }
    awaitClose { cleanup(!terminal.get()) }
}.flowOn(Dispatchers.IO)
