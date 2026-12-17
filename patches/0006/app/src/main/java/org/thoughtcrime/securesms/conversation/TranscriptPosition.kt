package org.thoughtcrime.securesms.conversation

import org.thoughtcrime.securesms.database.TranscriptSegment

/** A segment owns its start but not its end. No word is highlighted during a gap. */
internal fun List<TranscriptSegment>.activeSegment(positionMs: Long): Int =
  indexOfLast { positionMs >= it.startMs && positionMs < it.endMs }
