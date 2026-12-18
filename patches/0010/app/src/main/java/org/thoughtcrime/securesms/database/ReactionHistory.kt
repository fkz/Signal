package org.thoughtcrime.securesms.database

import android.database.SQLException
import org.signal.core.models.recipients.RecipientId
import org.signal.core.util.logging.Log
import org.thoughtcrime.securesms.keyvalue.SignalStore

/** Local events only. A null emoji denotes a removal. The live reaction remains authoritative. */
object ReactionHistory {
  const val TABLE = "fkz_reaction_history"
  const val INDEX_NAME = "fkz_reaction_history_pair"
  const val CREATE_TABLE = """
    CREATE TABLE IF NOT EXISTS $TABLE (
      _id INTEGER PRIMARY KEY,
      message_id INTEGER NOT NULL REFERENCES message(_id) ON DELETE CASCADE,
      author_id INTEGER NOT NULL REFERENCES recipient(_id) ON DELETE CASCADE,
      emoji TEXT,
      date_sent INTEGER NOT NULL,
      date_received INTEGER NOT NULL
    )
  """
  const val CREATE_INDEX = """
    CREATE INDEX IF NOT EXISTS $INDEX_NAME
    ON $TABLE(message_id, author_id, _id DESC)
  """

  data class Event(val emoji: String?, val sent: Long, val received: Long)

  // One statement in the existing reaction transaction. Seed a pre-existing reaction
  // only when it differs from the last recorded state (including gaps while disabled).
  private const val APPEND = """
    INSERT INTO fkz_reaction_history(message_id, author_id, emoji, date_sent, date_received)
    WITH change AS (
      SELECT m._id AS mid, ? AS author, r.emoji AS old, r.date_sent AS sent, r.date_received AS received,
             ? AS next, ? AS next_sent, ? AS next_received
      FROM message m LEFT JOIN reaction r ON r.message_id = m._id AND r.author_id = ?
      WHERE m._id = ? AND m.expires_in = 0 AND m.view_once = 0 AND m.deleted_by IS NULL
        AND m.story_type = 0 AND m.parent_story_id <= 0
    )
    SELECT mid, author, old, sent, received FROM change
    WHERE old IS NOT NULL AND old IS NOT next AND old IS NOT (
      SELECT emoji FROM fkz_reaction_history WHERE message_id = mid AND author_id = author ORDER BY _id DESC LIMIT 1
    )
    UNION ALL
    SELECT mid, author, next, next_sent, next_received FROM change WHERE old IS NOT next
  """

  internal fun record(db: SQLiteDatabase, message: Long, author: RecipientId, event: Event, undo: Boolean) {
    try {
      val id = author.serialize()
      if (undo) {
        // A failed send is a local rollback, not another reaction by the user.
        db.execSQL(
          """DELETE FROM fkz_reaction_history WHERE _id = (
            SELECT _id FROM fkz_reaction_history WHERE message_id = ? AND author_id = ? ORDER BY _id DESC LIMIT 1
          ) AND (emoji IS NULL) = ?""",
          arrayOf<Any>(message, id, if (event.emoji == null) 0 else 1)
        )
      } else {
        db.execSQL(APPEND, arrayOf<Any?>(id, event.emoji, event.sent, event.received, id, message))
      }
    } catch (e: SQLException) {
      Log.w("ReactionHistory", "Could not record reaction change", e)
    }
  }

  fun hasHistory(message: Long): Boolean {
    return SignalDatabase.readableDatabase.rawQuery(
      "SELECT 1 FROM fkz_reaction_history WHERE message_id = ? LIMIT 1",
      arrayOf(message.toString())
    ).use { it.moveToFirst() }
  }

  fun events(message: Long, author: RecipientId? = null): Map<RecipientId, List<Event>> {
    if (!SignalStore.labs.reactionHistory) return emptyMap()
    val args = mutableListOf(message.toString())
    if (author != null) args.add(author.serialize())
    val scope = if (author != null) "AND author_id = ?" else ""
    val result = mutableMapOf<RecipientId, MutableList<Event>>()
    SignalDatabase.readableDatabase.rawQuery(
      "SELECT author_id, emoji, date_sent, date_received FROM fkz_reaction_history WHERE message_id = ? $scope ORDER BY _id DESC",
      args.toTypedArray()
    ).use { cursor ->
      while (cursor.moveToNext()) {
        val sender = RecipientId.from(cursor.getLong(0))
        result.getOrPut(sender) { mutableListOf() }.add(Event(cursor.getString(1), cursor.getLong(2), cursor.getLong(3)))
      }
    }
    return result
  }

  fun previous(events: List<Event>, current: String?): List<Event> {
    return if (events.firstOrNull()?.emoji == current) events.drop(1) else events
  }

  // Negative ids keep removed entries distinct from live reaction ids in the lazy list.
  const val FEED = """
    (SELECT _id, message_id, author_id, emoji, date_sent, date_received FROM reaction
     UNION ALL
     SELECT -h._id, h.message_id, h.author_id, h.emoji, h.date_sent, h.date_received
     FROM fkz_reaction_history h
     WHERE h.emoji IS NULL AND NOT EXISTS (
       SELECT 1 FROM reaction r WHERE r.message_id = h.message_id AND r.author_id = h.author_id
     ) AND NOT EXISTS (
       SELECT 1 FROM fkz_reaction_history n
       WHERE n.message_id = h.message_id AND n.author_id = h.author_id AND n._id > h._id
     ))
  """
}
