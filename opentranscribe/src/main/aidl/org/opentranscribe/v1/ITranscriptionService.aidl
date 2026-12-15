package org.opentranscribe.v1;

import android.os.ParcelFileDescriptor;
import org.opentranscribe.v1.ProviderInfo;
import org.opentranscribe.v1.TranscriptionRequest;
import org.opentranscribe.v1.ITranscriptionCallback;

interface ITranscriptionService {
    int getProtocolVersion();
    ProviderInfo getProviderInfo();
    oneway void transcribe(in TranscriptionRequest request,
                           in ParcelFileDescriptor audio,
                           ITranscriptionCallback callback);
    oneway void cancel(String requestId);
}
