package org.thoughtcrime.securesms.database

import org.junit.Assert.assertEquals
import org.junit.Test
import org.thoughtcrime.securesms.database.ReactionHistory.Event

class ReactionHistoryTest {
  private val first = Event("❤", 1, 2)
  private val changed = Event("👍", 3, 4)
  private val removed = Event(null, 5, 6)

  @Test
  fun activeReactionKeepsAllArchivedStates() {
    val events = listOf(changed, first)
    assertEquals(events, ReactionHistory.previous(events, removed = false))
  }

  @Test
  fun onlyNewestRemovalAppearsInHeader() {
    val events = listOf(removed, changed, removed.copy(sent = 2, received = 3), first)
    assertEquals(events.drop(1), ReactionHistory.previous(events, removed = true))
  }

  @Test
  fun reactivationPreservesPriorRemovalAndRepeatedEmoji() {
    val events = listOf(removed, changed, first)
    assertEquals(events, ReactionHistory.previous(events, removed = false))
  }
}
