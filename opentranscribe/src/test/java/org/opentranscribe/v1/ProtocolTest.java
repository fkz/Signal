package org.opentranscribe.v1;

import org.junit.Test;
import static org.junit.Assert.*;
import static org.opentranscribe.v1.OpenTranscribe.*;

public class ProtocolTest {
    private final TranscriptionProfile p = new TranscriptionProfile();
    private final TranscriptionRequest r = new TranscriptionRequest();

    public ProtocolTest() {
        p.id = r.profileId = "fast";
        p.installed = p.supportsOffline = p.supportsLanguageDetection = true;
        p.mimeTypes = new String[]{"audio/ogg"};
        p.timestampModes = new int[]{NONE, SEGMENT};
        r.requestId = "job";
        r.mimeType = "audio/ogg";
    }

    @Test public void offlineByDefault() {
        assertTrue(r.offlineOnly);
        assertEquals(OK, validate(r, p));
        p.supportsOffline = false;
        assertEquals(OFFLINE_UNAVAILABLE, validate(r, p));
        r.offlineOnly = false;
        assertEquals(OK, validate(r, p));
    }

    @Test public void noSilentFallback() {
        r.profileId = "accurate";
        assertEquals(PROFILE_UNAVAILABLE, validate(r, p));
        r.profileId = p.id;
        p.installed = false;
        assertEquals(PROFILE_UNAVAILABLE, validate(r, p));
    }

    @Test public void timestampsPerRequest() {
        r.timestampMode = SEGMENT;
        assertEquals(OK, validate(r, p));
        r.timestampMode = WORD;
        assertEquals(UNSUPPORTED_OPTION, validate(r, p));
        r.timestampMode = 99;
        assertEquals(INVALID_REQUEST, validate(r, p));
    }

    @Test public void languageAndTranslation() {
        p.supportsLanguageDetection = false;
        assertEquals(UNSUPPORTED_OPTION, validate(r, p));
        p.languages = new String[]{"de-DE"};
        r.language = "de-de";
        assertEquals(OK, validate(r, p));
        r.translateTo = "en";
        assertEquals(UNSUPPORTED_OPTION, validate(r, p));
        p.translationTargets = new String[]{"en"};
        assertEquals(OK, validate(r, p));
    }

    @Test public void requireAdvertisedFeatures() {
        r.partialResults = true;
        assertEquals(UNSUPPORTED_OPTION, validate(r, p));
        p.supportsPartialResults = true;
        r.speakerLabels = true;
        assertEquals(UNSUPPORTED_OPTION, validate(r, p));
        p.supportsSpeakerLabels = true;
        assertEquals(OK, validate(r, p));
        r.mimeType = "audio/wav";
        assertEquals(UNSUPPORTED_OPTION, validate(r, p));
    }
}
