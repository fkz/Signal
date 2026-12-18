package org.thoughtcrime.securesms.reactions

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.signal.core.models.recipients.RecipientId
import org.signal.core.ui.compose.Scaffolds
import org.signal.core.ui.compose.SignalIcons
import org.signal.core.ui.compose.theme.SignalTheme
import org.thoughtcrime.securesms.PassphraseRequiredActivity
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.conversation.ConversationIntents
import org.thoughtcrime.securesms.database.ReactionTable.FeedEntry
import org.thoughtcrime.securesms.database.ReactionTable.FeedFilter
import org.thoughtcrime.securesms.database.ReactionHistory
import org.thoughtcrime.securesms.database.SignalDatabase
import org.thoughtcrime.securesms.keyvalue.SignalStore
import org.thoughtcrime.securesms.recipients.Recipient
import org.signal.core.ui.R as CoreUiR

class RecentReactionsActivity : PassphraseRequiredActivity() {
  companion object {
    private const val EXTRA_THREAD = "recent_reactions.thread"

    fun forChat(context: Context, threadId: Long): Intent {
      require(threadId > 0)
      return Intent(context, RecentReactionsActivity::class.java).putExtra(EXTRA_THREAD, threadId)
    }
  }

  private val initialThread by lazy { intent.getLongExtra(EXTRA_THREAD, -1L).takeIf { it > 0 } }

  override fun onCreate(savedInstanceState: Bundle?, ready: Boolean) {
    if (!SignalStore.labs.recentReactions) {
      finish()
      return
    }

    setContent {
      SignalTheme {
        Screen()
      }
    }
  }

  @OptIn(ExperimentalMaterial3Api::class)
  @Composable
  private fun Screen() {
    var thread by rememberSaveable { mutableStateOf<Long?>(initialThread) }
    var title by rememberSaveable { mutableStateOf(getString(R.string.recent_reactions_chat)) }
    var filter by rememberSaveable { mutableStateOf(FeedFilter.ALL) }
    val back: () -> Unit = { if (thread == initialThread) finish() else thread = null }
    BackHandler(enabled = thread != initialThread, onBack = back)
    Scaffold(
      topBar = {
        Scaffolds.DefaultTopAppBar(
          title = if (thread == null) stringResource(R.string.recent_reactions_title) else title,
          titleContent = { _, text -> Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge) },
          navigationIcon = SignalIcons.ArrowStart.imageVector,
          navigationContentDescription = stringResource(CoreUiR.string.DefaultTopAppBar__navigate_up_content_description),
          onNavigationClick = back
        )
      }
    ) { padding ->
      Column(Modifier.padding(padding)) {
        Row(
          modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
          for (option in FeedFilter.entries) {
            val label = when (option) {
              FeedFilter.ALL -> R.string.recent_reactions_all
              FeedFilter.RECEIVED -> R.string.recent_reactions_received
              FeedFilter.SENT -> R.string.recent_reactions_sent
            }
            FilterChip(selected = filter == option, onClick = { filter = option }, label = { Text(stringResource(label)) })
          }
        }
        val state by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
        if (state.isAtLeast(Lifecycle.State.STARTED)) {
          key(thread, filter) {
            Feed(thread, filter) { entry, name ->
              if (thread == null) {
                title = name
                thread = entry.threadId
              } else {
                openMessage(entry)
              }
            }
          }
        }
      }
    }
  }

  @Composable
  private fun Feed(thread: Long?, filter: FeedFilter, onClick: (FeedEntry, String) -> Unit) {
    val result by produceState<Result<List<FeedEntry>>?>(null) {
      SignalDatabase.reactions.feedChanges.collect {
        value = withContext(Dispatchers.IO) {
          runCatching { SignalDatabase.reactions.getRecentReactions(Recipient.self().id, filter, thread) }
        }
      }
    }
    val entries = result?.getOrNull()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      when {
        result == null -> CircularProgressIndicator()
        entries == null -> Text(stringResource(R.string.recent_reactions_error))
        entries.isEmpty() -> Text(stringResource(R.string.recent_reactions_empty))
        else -> LazyColumn(Modifier.fillMaxSize()) {
          items(entries, key = { it.id }) { entry ->
            ReactionRow(entry, thread == null, onClick)
          }
        }
      }
    }
  }

  private data class Preview(val chat: String, val author: String, val text: String, val previous: List<ReactionHistory.Event>)

  private fun preview(entry: FeedEntry, overview: Boolean): Preview? {
    val record = SignalDatabase.messages.getMessageRecordOrNull(entry.messageId) ?: return null
    if (record.isRemoteDelete) return null
    fun name(id: RecipientId): String = if (id == Recipient.self().id) {
      getString(R.string.recent_reactions_you)
    } else {
      Recipient.resolved(id).getDisplayName(this)
    }
    val body = if (record.isViewOnce || record.expiresIn > 0) "" else record.getDisplayBody(this).toString().take(160)
    val snippet = when {
      record.expiresIn > 0 -> getString(R.string.recent_reactions_disappearing)
      body.isBlank() -> getString(R.string.recent_reactions_attachment)
      else -> body
    }
    val previous = if (overview) emptyList() else {
      val author = entry.reaction.author
      val events = ReactionHistory.events(entry.messageId, author)[author].orEmpty()
      ReactionHistory.previous(events, entry.removed)
    }
    return Preview(name(entry.chat), name(entry.reaction.author), "${name(record.fromRecipient.id)}: $snippet", previous)
  }

  @Composable
  private fun ReactionRow(entry: FeedEntry, overview: Boolean, onClick: (FeedEntry, String) -> Unit) {
    val loaded by produceState<Result<Preview?>?>(null, entry) {
      value = withContext(Dispatchers.IO) { runCatching { preview(entry, overview) } }
    }
    val row = loaded?.getOrNull()
    if (loaded != null && row == null) {
      Text(stringResource(R.string.recent_reactions_missing), modifier = Modifier.padding(16.dp))
      return
    }
    val time = ReactionHistoryRows.time(this, entry.reaction.dateReceived)
    val status = if (entry.removed) "${stringResource(R.string.reaction_history_removed)} · $time" else time
    var expanded by rememberSaveable(entry.id) { mutableStateOf(false) }
    ListItem(
      leadingContent = { Text(if (entry.removed) "−" else entry.reaction.emoji, style = MaterialTheme.typography.headlineSmall) },
      headlineContent = {
        Text(if (overview) row?.chat.orEmpty() else row?.author.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis)
      },
      supportingContent = {
        if (row != null) {
          Column {
            Text(if (overview) "${row.author} · $status" else status, style = MaterialTheme.typography.labelMedium)
            Text(row.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (row.previous.size > 4 && !expanded) {
              TextButton(onClick = { expanded = true }) { Text(stringResource(R.string.reaction_history_expand)) }
            } else if (row.previous.isNotEmpty()) {
              Text(
                text = ReactionHistoryRows.describe(this@RecentReactionsActivity, row.previous),
                modifier = Modifier.padding(start = 12.dp, top = 6.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall
              )
            }
          }
        }
      },
      modifier = Modifier.alpha(if (entry.removed) 0.7f else 1f).clickable(enabled = row != null) { if (row != null) onClick(entry, row.chat) }
    )
  }

  private fun openMessage(entry: FeedEntry) {
    lifecycleScope.launch {
      val intent = withContext(Dispatchers.IO) {
        val message = SignalDatabase.messages.getMessageRecordOrNull(entry.messageId) ?: return@withContext null
        val position = SignalDatabase.messages.getMessagePositionInConversation(entry.threadId, message.dateReceived, message.fromRecipient.id)
        if (position < 0) return@withContext null
        ConversationIntents.createBuilderSync(this@RecentReactionsActivity, entry.chat, entry.threadId)
          .withStartingPosition(position)
          .build()
      }
      if (intent != null) {
        startActivity(intent)
      } else {
        Toast.makeText(this@RecentReactionsActivity, R.string.recent_reactions_missing, Toast.LENGTH_SHORT).show()
      }
    }
  }
}
