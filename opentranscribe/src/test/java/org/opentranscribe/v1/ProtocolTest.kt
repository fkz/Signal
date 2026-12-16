package org.opentranscribe.v1

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.opentranscribe.v1.TranscriptionEvent.*

class ProtocolTest {
    private val options = TranscriptionOptions("fast", "audio/ogg")
    private val profile = TranscriptionProfile().apply {
        id = "fast"
        installed = true
        supportsOffline = true
        supportsLanguageDetection = true
        mimeTypes = arrayOf("audio/ogg")
        timestampModes = intArrayOf(OpenTranscribe.NONE, OpenTranscribe.SEGMENT)
    }

    private fun status(input: TranscriptionOptions = options) =
        OpenTranscribe.validate(input.toRequest(), profile)

    @Test fun offlineByDefault() {
        assertTrue(TranscriptionRequest().offlineOnly)
        assertEquals(OpenTranscribe.OK, status())
        profile.supportsOffline = false
        assertEquals(OpenTranscribe.OFFLINE_UNAVAILABLE, status())
        assertEquals(OpenTranscribe.OK, status(options.copy(offlineOnly = false)))
    }

    @Test fun noSilentFallback() {
        assertEquals(OpenTranscribe.PROFILE_UNAVAILABLE, status(options.copy(profile = "accurate")))
        profile.installed = false
        assertEquals(OpenTranscribe.PROFILE_UNAVAILABLE, status())
    }

    @Test fun timestampsPerRequest() {
        assertEquals(OpenTranscribe.OK, status(options.copy(timestamps = Timestamps.SEGMENT)))
        assertEquals(OpenTranscribe.UNSUPPORTED_OPTION, status(options.copy(timestamps = Timestamps.WORD)))
        val invalid = options.toRequest().apply { timestampMode = 99 }
        assertEquals(OpenTranscribe.INVALID_REQUEST, OpenTranscribe.validate(invalid, profile))
        assertNotEquals(options.toRequest().requestId, options.toRequest().requestId)
    }

    @Test fun languageAndTranslation() {
        profile.supportsLanguageDetection = false
        assertEquals(OpenTranscribe.UNSUPPORTED_OPTION, status())
        profile.languages = arrayOf("de-DE")
        val german = options.copy(language = "de-de")
        assertEquals(OpenTranscribe.OK, status(german))
        val translated = german.copy(translateTo = "en")
        assertEquals(OpenTranscribe.UNSUPPORTED_OPTION, status(translated))
        profile.translationTargets = arrayOf("en")
        assertEquals(OpenTranscribe.OK, status(translated))
    }

    @Test fun requireAdvertisedFeatures() {
        val partial = options.copy(partialResults = true)
        assertEquals(OpenTranscribe.UNSUPPORTED_OPTION, status(partial))
        profile.supportsPartialResults = true
        val speakers = partial.copy(speakerLabels = true)
        assertEquals(OpenTranscribe.UNSUPPORTED_OPTION, status(speakers))
        profile.supportsSpeakerLabels = true
        assertEquals(OpenTranscribe.OK, status(speakers))
        assertEquals(OpenTranscribe.UNSUPPORTED_OPTION, status(options.copy(mimeType = "audio/wav")))
    }

    @Test fun ignorePreviewAndLateCallbacks() = runBlocking {
        var cancelled: Boolean? = null
        val stream = eventStream { send ->
            send(PartialResult("draft"))
            send(Segment(TranscriptSegment().apply { text = "Hi " }))
            send(Segment(TranscriptSegment().apply { text = "there" }))
            send(Complete)
            send(TranscriptionEvent.Error(1))
            return@eventStream { cancelled = it }
        }
        assertEquals("Hi there", stream.committedText())
        assertEquals(false, cancelled)
    }

    @Test fun stoppingCollectionCancelsJob() = runBlocking {
        var cancelled = false
        val first = eventStream { send ->
            send(Progress(10))
            return@eventStream { cancelled = it }
        }.first()
        assertEquals(Progress(10), first)
        assertTrue(cancelled)
    }

    @Test fun errorTerminatesStream() = runBlocking {
        val failure = TranscriptionEvent.Error(OpenTranscribe.BUSY)
        val stream = eventStream { send ->
            send(failure)
            send(Complete)
            return@eventStream {}
        }
        assertEquals(listOf(failure), stream.toList())
        try {
            stream.committedText()
            fail("Expected provider error")
        } catch (error: TranscriptionException) {
            assertEquals(failure.code, error.code)
        }
    }
}
