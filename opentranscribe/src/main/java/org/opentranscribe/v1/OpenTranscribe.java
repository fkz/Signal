package org.opentranscribe.v1;

import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import java.util.ArrayList;
import java.util.List;

public final class OpenTranscribe {
    private OpenTranscribe() {}

    public static final String ACTION = "org.opentranscribe.action.TRANSCRIPTION_SERVICE";
    public static final int VERSION = 1;

    public static final int NONE = 0;
    public static final int SEGMENT = 1;
    public static final int WORD = 2;

    public static final int OK = 0;
    public static final int INVALID_REQUEST = 1;
    public static final int PROFILE_UNAVAILABLE = 2;
    public static final int OFFLINE_UNAVAILABLE = 3;
    public static final int UNSUPPORTED_OPTION = 4;
    public static final int AUDIO_ERROR = 5;
    public static final int BUSY = 6;
    public static final int CANCELLED = 7;
    public static final int INTERNAL_ERROR = 8;

    /** Discovery only. Do not bind or send audio until the user chooses a component. */
    public static List<ComponentName> discover(PackageManager pm) {
        List<ComponentName> result = new ArrayList<>();
        for (ResolveInfo match : pm.queryIntentServices(new Intent(ACTION), 0)) {
            ServiceInfo service = match.serviceInfo;
            if (service != null && service.exported && service.enabled) {
                result.add(new ComponentName(service.packageName, service.name));
            }
        }
        return result;
    }

    public static Intent bindIntent(ComponentName selected) {
        if (selected == null) throw new IllegalArgumentException("Select a provider first");
        return new Intent(ACTION).setComponent(selected);
    }

    /** Check the current profile on both sides before transferring or reading audio. */
    public static int validate(TranscriptionRequest r, TranscriptionProfile p) {
        if (r == null || blank(r.requestId) || blank(r.profileId) || blank(r.mimeType)
                || r.timestampMode < NONE || r.timestampMode > WORD) return INVALID_REQUEST;
        if (p == null || !r.profileId.equals(p.id) || !p.installed) return PROFILE_UNAVAILABLE;
        if (r.offlineOnly && !p.supportsOffline) return OFFLINE_UNAVAILABLE;
        if (!contains(p.mimeTypes, r.mimeType)
                || (blank(r.language) ? !p.supportsLanguageDetection : !contains(p.languages, r.language))
                || (!blank(r.translateTo) && !contains(p.translationTargets, r.translateTo))
                || (r.partialResults && !p.supportsPartialResults)
                || (r.speakerLabels && !p.supportsSpeakerLabels)) return UNSUPPORTED_OPTION;
        if (p.timestampModes != null) {
            for (int mode : p.timestampModes) if (mode == r.timestampMode) return OK;
        }
        return UNSUPPORTED_OPTION;
    }

    private static boolean blank(String s) {
        return s == null || s.trim().isEmpty();
    }

    private static boolean contains(String[] values, String value) {
        if (values != null) {
            for (String item : values) if (value.equalsIgnoreCase(item)) return true;
        }
        return false;
    }
}
