package org.opentranscribe.v1;

parcelable TranscriptionRequest {
    String requestId;
    String profileId;
    String mimeType;
    String language;
    String translateTo;
    boolean offlineOnly = true;
    boolean partialResults;
    boolean speakerLabels;
    int timestampMode;
}
