package org.opentranscribe.v1;

import org.opentranscribe.v1.TranscriptSegment;

oneway interface ITranscriptionCallback {
    void onProgress(String requestId, int percent);
    void onPartialResult(String requestId, String text);
    void onSegment(String requestId, in TranscriptSegment segment);
    void onComplete(String requestId);
    void onError(String requestId, int code);
}
