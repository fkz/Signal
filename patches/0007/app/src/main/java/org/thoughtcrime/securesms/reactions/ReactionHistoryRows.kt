package org.thoughtcrime.securesms.reactions

import android.content.Context
import android.view.View
import android.widget.TextView
import androidx.core.view.isVisible
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.database.ReactionHistory
import org.thoughtcrime.securesms.util.DateUtils
import java.util.Locale

/** The current event is already in the main row. Show earlier events newest first. */
object ReactionHistoryRows {
  @JvmStatic
  fun time(context: Context, timestamp: Long): String {
    val locale = Locale.getDefault()
    return if (DateUtils.isSameDay(System.currentTimeMillis(), timestamp)) {
      DateUtils.getDatelessRelativeTimeSpanString(context, locale, timestamp)
    } else {
      // Unlike the conversation, this list has no date headers.
      DateUtils.getTimeString(context, locale, timestamp)
    }
  }

  fun describe(context: Context, events: List<ReactionHistory.Event>): String {
    return events.joinToString("\n") { event ->
      val label = event.emoji ?: context.getString(R.string.reaction_history_removed)
      "$label   ${time(context, event.received)}"
    }
  }

  @JvmStatic
  fun bind(view: View, reaction: ReactionDetails, startRemoved: Boolean) {
    val context = view.context
    view.findViewById<View>(R.id.reaction_history_section).isVisible = startRemoved
    val emoji = view.findViewById<TextView>(R.id.reactions_bottom_view_recipient_emoji)
    emoji.isVisible = !reaction.removed
    view.findViewById<View>(R.id.reactions_bottom_view_recipient_name).alpha = if (reaction.removed) 0.65f else 1f
    val timestamps = view.findViewById<TextView>(R.id.reactions_bottom_view_recipient_timestamps)
    if (reaction.removed) {
      timestamps.text = context.getString(R.string.reaction_history_removed) + " " + time(context, reaction.dateReceived)
    }
    val events = view.findViewById<TextView>(R.id.reaction_history_events)
    events.isVisible = reaction.previous.isNotEmpty()
    events.setOnClickListener(null)
    // Never pass a tap on the timeline through to the remove-my-reaction action.
    events.isClickable = true
    if (reaction.previous.size > 4) {
      events.setText(R.string.reaction_history_expand)
      events.setOnClickListener {
        events.text = describe(context, reaction.previous)
        events.setOnClickListener(null)
      }
    } else {
      events.text = describe(context, reaction.previous)
    }
  }
}
