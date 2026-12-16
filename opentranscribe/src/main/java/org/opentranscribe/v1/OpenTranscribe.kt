package org.opentranscribe.v1

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

object OpenTranscribe {
    const val ACTION = "org.opentranscribe.action.TRANSCRIPTION_SERVICE"
    const val VERSION = 1

    const val NONE = 0
    const val SEGMENT = 1
    const val WORD = 2

    const val OK = 0
    const val INVALID_REQUEST = 1
    const val PROFILE_UNAVAILABLE = 2
    const val OFFLINE_UNAVAILABLE = 3
    const val UNSUPPORTED_OPTION = 4
    const val AUDIO_ERROR = 5
    const val BUSY = 6
    const val CANCELLED = 7
    const val INTERNAL_ERROR = 8

    @JvmStatic fun discover(context: Context) = discover(context.packageManager)

    @JvmStatic fun discover(pm: PackageManager): List<ComponentName> =
        pm.queryIntentServices(Intent(ACTION), 0).mapNotNull { match ->
            match.serviceInfo?.takeIf { it.exported && it.enabled }
                ?.let { ComponentName(it.packageName, it.name) }
        }

    @JvmStatic fun bindIntent(selected: ComponentName): Intent =
        Intent(ACTION).setComponent(selected)

    /** Check on both sides before transferring or reading audio. */
    @JvmStatic fun validate(r: TranscriptionRequest?, p: TranscriptionProfile?): Int {
        if (r == null || r.requestId.isNullOrBlank() || r.profileId.isNullOrBlank() ||
            r.mimeType.isNullOrBlank() || r.timestampMode !in NONE..WORD
        ) return INVALID_REQUEST
        if (p == null || r.profileId != p.id || !p.installed) return PROFILE_UNAVAILABLE
        if (r.offlineOnly && !p.supportsOffline) return OFFLINE_UNAVAILABLE
        val languageSupported = if (r.language.isNullOrBlank()) p.supportsLanguageDetection
                                else p.languages.supports(r.language)
        return when {
            !languageSupported || !p.mimeTypes.supports(r.mimeType) -> UNSUPPORTED_OPTION
            !r.translateTo.isNullOrBlank() && !p.translationTargets.supports(r.translateTo) -> UNSUPPORTED_OPTION
            r.partialResults && !p.supportsPartialResults -> UNSUPPORTED_OPTION
            r.speakerLabels && !p.supportsSpeakerLabels -> UNSUPPORTED_OPTION
            p.timestampModes?.contains(r.timestampMode) != true -> UNSUPPORTED_OPTION
            else -> OK
        }
    }

    private fun Array<out String?>?.supports(value: String) =
        this?.any { value.equals(it, ignoreCase = true) } == true
}
