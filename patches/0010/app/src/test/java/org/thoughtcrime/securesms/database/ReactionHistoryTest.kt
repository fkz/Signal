package org.thoughtcrime.securesms.database

import org.junit.Assert.assertEquals
import org.junit.Test
import org.thoughtcrime.securesms.database.ReactionHistory.Event

class ReactionHistoryTest {
  private val first = Event("❤", 1, 2)
  private val changed = Event("👍", 3, 4)
  private val removed = Event(null, 5, 6)

  @Test
  fun latestEventAppearsOnlyInHeader() {
    val events = listOf(removed, changed, first)
    assertEquals(listOf(changed, first), ReactionHistory.previous(events, null))
    assertEquals(listOf(first), ReactionHistory.previous(listOf(changed, first), changed.emoji))
  }

  @Test
  fun reactivationPreservesPriorRemovalAndRepeatedEmoji() {
    val repeated = first.copy(sent = 7, received = 8)
    val events = listOf(repeated, removed, changed, first)
    assertEquals(listOf(removed, changed, first), ReactionHistory.previous(events, repeated.emoji))
  }

  @Test
  fun unrecordedCurrentStateDoesNotHideEarlierEvents() {
    val events = listOf(removed, first)
    assertEquals(events, ReactionHistory.previous(events, changed.emoji))
  }
}
