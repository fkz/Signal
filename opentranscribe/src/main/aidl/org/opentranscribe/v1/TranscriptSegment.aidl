package org.opentranscribe.v1;

import org.opentranscribe.v1.TimedWord;

parcelable TranscriptSegment {
    String text;
    String language;
    String speaker;
    long startMs = -1;
    long endMs = -1;
    TimedWord[] words;
}
