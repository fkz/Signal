package org.thoughtcrime.securesms.conversation

import org.junit.Assert.assertEquals
import org.junit.Test
import org.thoughtcrime.securesms.database.TranscriptSegment

class TranscriptPositionTest {
  private val segments = listOf(
    TranscriptSegment(100, 550, "first"),
    TranscriptSegment(550, 901, "second"),
    TranscriptSegment(1200, 1700, "last")
  )

  @Test
  fun followsExactBoundariesInBothDirections() {
    assertEquals(0, segments.activeSegment(100))
    assertEquals(1, segments.activeSegment(550))
    assertEquals(2, segments.activeSegment(1699))
    assertEquals(0, segments.activeSegment(549))
  }

  @Test
  fun noHighlightDuringSilenceOrWithoutTimings() {
    for (time in listOf(0L, 901L, 1199L, 1700L)) {
      assertEquals(-1, segments.activeSegment(time))
    }
    assertEquals(-1, emptyList<TranscriptSegment>().activeSegment(42))
  }
}
