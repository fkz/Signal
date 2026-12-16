package org.opentranscribe.v1;

parcelable TranscriptionProfile {
    String id;
    String name;
    String description;
    boolean installed;
    long modelSizeBytes = -1;
    boolean supportsOffline;
    boolean supportsLanguageDetection;
    boolean supportsPartialResults;
    boolean supportsSpeakerLabels;
    String[] languages;
    String[] translationTargets;
    String[] mimeTypes;
    int[] timestampModes;
}
