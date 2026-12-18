package org.thoughtcrime.securesms.conversation

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.SystemClock
import android.text.format.DateUtils
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.attachments.DatabaseAttachment
import org.thoughtcrime.securesms.components.voice.VoiceNotePlayerView
import org.thoughtcrime.securesms.database.AttachmentTable
import org.thoughtcrime.securesms.database.AudioTranscript
import org.thoughtcrime.securesms.database.AudioTranscriptTable
import org.thoughtcrime.securesms.database.SignalDatabase
import org.thoughtcrime.securesms.database.withAttachments
import org.thoughtcrime.securesms.database.model.MessageRecord
import org.thoughtcrime.securesms.database.model.MmsMessageRecord
import org.thoughtcrime.securesms.keyvalue.SignalStore
import org.thoughtcrime.securesms.mms.AudioSlide
import org.thoughtcrime.securesms.recipients.RecipientUtil

/** Main-thread presentation. A recycled row must never receive another message's text. */
object AudioTranscription {
  private data class Key(val message: Long, val sent: Long, val attachment: Long)
  private data class Row(
    val key: Key,
    val saved: AudioTranscript?,
    val playback: TranscriptPlayback,
    val canOpenDetails: () -> Boolean,
    val passthroughClick: View.OnClickListener
  )
  private val rows = WeakHashMap<View, Row>()
  private data class Task(
    val key: Key,
    var started: Long? = null,
    var status: String = "",
    var preview: String = "",
    var throughMs: Long = 0,
    var durationMs: Long = 0
  )

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private val queue = Mutex()
  private val pending = linkedMapOf<Key, Task>()
  private val completed = linkedSetOf<Key>()
  private val banner = MutableLiveData<Pair<Key, String>?>()

  private fun publish(context: Context) {
    val task = pending.values.firstOrNull()
    val done = completed.firstOrNull()
    banner.value = when {
      task != null -> task.key to task.status
      done != null -> done to context.getString(R.string.transcript_ready)
      else -> null
    }
  }

  private fun tick(context: Context, task: Task) {
    val started = task.started ?: return
    val elapsed = DateUtils.formatElapsedTime((SystemClock.elapsedRealtime() - started) / 1000)
    val progress = when {
      task.throughMs <= 0 -> ""
      task.durationMs > 0 -> " · ${(100.0 * task.throughMs / task.durationMs).toInt().coerceIn(0, 99)}%"
      else -> " · " + context.getString(R.string.transcript_processed, DateUtils.formatElapsedTime(task.throughMs / 1000))
    }
    task.status = context.getString(R.string.audio_transcribe_pending) + " " + elapsed + progress
    publish(context)
    refresh(task.key)
  }

  private suspend fun <T> read(context: Context, block: () -> T): T? {
    return try {
      withContext(Dispatchers.IO) { block() }
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      Toast.makeText(context, R.string.transcript_error, Toast.LENGTH_SHORT).show()
      null
    }
  }

  // MessageTable reads the message row with an empty slide deck. Resolve the
  // current attachments on the IO dispatcher before validating the audio key.
  internal fun loadMessage(messageId: Long): MessageRecord? =
    SignalDatabase.messages.getMessageRecordOrNull(messageId)?.withAttachments()

  private fun load(key: Key): MessageRecord? {
    val record = loadMessage(key.message) ?: return null
    val slide = audio(record) ?: return null
    return record.takeIf { key(record, slide) == key }
  }

  private fun allowed(record: MessageRecord): Boolean {
    if (record.isOutgoing || record.fromRecipient.isBlocked || SignalDatabase.messages.isStory(record.id)) return false
    val recipient = SignalDatabase.threads.getRecipientForThreadId(record.threadId) ?: return false
    return !recipient.isBlocked && RecipientUtil.isMessageRequestAccepted(record.threadId) &&
      audio(record)?.asAttachment()?.voiceNote == true
  }

  fun downloaded(context: Context, messageId: Long, attachmentId: Long) {
    val provider = ComponentName.unflattenFromString(SignalStore.settings.autoTranscriptProvider) ?: return
    scope.launch {
      val key = try {
        withContext(Dispatchers.IO) {
          val record = loadMessage(messageId) ?: return@withContext null
          val slide = audio(record) ?: return@withContext null
          key(record, slide).takeIf { it.attachment == attachmentId && allowed(record) }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      } ?: return@launch
      enqueue(context, key, provider, true)
    }
  }

  private val deleting = mutableSetOf<Key>()

  private fun enqueue(context: Context, key: Key, provider: ComponentName, automatic: Boolean, language: String? = null) {
    if (key in pending || key in deleting) return
    val task = Task(key, status = context.getString(R.string.transcript_queued))
    pending[key] = task
    completed.remove(key)
    refresh(key)
    publish(context)
    scope.launch {
      var result: AudioTranscript? = null
      try {
        queue.withLock {
          val slide = withContext(Dispatchers.IO) {
            val record = load(key) ?: return@withContext null
            if (automatic && (!allowed(record) || AudioTranscriptTable.get(key.message, key.attachment) != null)) return@withContext null
            audio(record)
          } ?: run {
            if (!automatic) Toast.makeText(context, R.string.audio_transcribe_failed, Toast.LENGTH_LONG).show()
            return@withLock
          }
          if (automatic && SignalStore.settings.autoTranscriptProvider != provider.flattenToString()) return@withLock
          task.durationMs = ((slide.asAttachment().audioHash?.durationSeconds ?: 0f) * 1000).toLong()
          task.started = SystemClock.elapsedRealtime()
          val ticker = launch {
            while (true) {
              tick(context, task)
              delay(1000)
            }
          }
          try {
            val hint = if (automatic) SignalStore.settings.autoTranscriptLanguage.takeIf { it.length == 2 } else language
            val transcript = OpenTranscribeClient.transcribe(context, provider, key.attachment, checkNotNull(slide.uri), slide.contentType, hint) { text, throughMs ->
              if (text.isNotBlank()) task.preview = text
              task.throughMs = throughMs
              tick(context, task)
            }
            if (transcript.text.isBlank()) {
              if (!automatic) Toast.makeText(context, R.string.audio_transcribe_empty, Toast.LENGTH_LONG).show()
            } else if (withContext(Dispatchers.IO) { AudioTranscriptTable.save(key.message, key.sent, transcript) }) {
              result = transcript
              completed.add(key)
              if (completed.size > 20) completed.remove(completed.first())
            }
          } finally {
            ticker.cancel()
          }
        }
      } catch (e: Exception) {
        if (e is CancellationException && e !is TimeoutCancellationException) throw e
        val error = if (e is OpenTranscribeClient.ModelUnavailable) R.string.audio_transcribe_model else R.string.audio_transcribe_failed
        if (!automatic) Toast.makeText(context, error, Toast.LENGTH_LONG).show()
      } finally {
        pending.remove(key)
        refresh(key, result)
        publish(context)
      }
    }
  }

  @JvmStatic
  fun observeBanner(root: View, owner: LifecycleOwner, listener: VoiceNotePlayerView.Listener) {
    val bar = root.findViewById<View>(R.id.transcript_banner)
    val jump = bar.findViewById<TextView>(R.id.transcript_jump)
    val close = bar.findViewById<View>(R.id.transcript_close)
    val context = root.context.applicationContext
    banner.observe(owner) { state ->
      bar.visibility = if (state == null) View.GONE else View.VISIBLE
      if (state == null) return@observe
      val (key, status) = state
      jump.text = status
      close.visibility = if (key in completed) View.VISIBLE else View.GONE
      close.setOnClickListener {
        completed.remove(key)
        publish(context)
      }
      jump.setOnClickListener {
        owner.lifecycleScope.launch {
          val target = read(context) {
            val message = load(key) ?: return@read null
            val recipient = SignalDatabase.threads.getRecipientIdForThreadId(message.threadId) ?: return@read null
            val position = SignalDatabase.messages.getMessagePositionInConversation(message.threadId, message.dateReceived)
            Triple(message, recipient, position)
          }
          completed.remove(key)
          publish(context)
          if (target != null && target.third >= 0) {
            val record = target.first
            listener.onNavigateToMessage(record.threadId, target.second, record.fromRecipient.id, record.dateSent, target.third.toLong())
          }
        }
      }
    }
  }


  @JvmStatic
  fun audio(record: MessageRecord): AudioSlide? {
    if (record !is MmsMessageRecord || record.isViewOnce || record.isRemoteDelete) return null
    val slide = ReactionMenu.shareableSlide(record) as? AudioSlide ?: return null
    val attachment = slide.asAttachment() as? DatabaseAttachment ?: return null
    return slide.takeIf { attachment.hasData && attachment.transferState == AttachmentTable.TRANSFER_PROGRESS_DONE }
  }

  private fun key(record: MessageRecord, slide: AudioSlide) =
    Key(record.id, record.dateSent, (slide.asAttachment() as DatabaseAttachment).attachmentId.id)

  @JvmStatic
  fun bind(
    view: View,
    owner: LifecycleOwner,
    record: MessageRecord,
    colors: ColorStateList,
    canOpenDetails: () -> Boolean,
    passthroughClick: View.OnClickListener
  ) {
    val slide = audio(record) ?: return
    val key = key(record, slide)
    rows[view]?.playback?.unbind()
    val playback = TranscriptPlayback(view, owner, checkNotNull(slide.uri), record.id, canOpenDetails)
    val row = Row(key, null, playback, canOpenDetails, passthroughClick)
    rows[view] = row
    view.findViewById<TextView>(R.id.transcript_text).setTextColor(colors)
    render(view, row)
    owner.lifecycleScope.launch {
      val saved = try {
        withContext(Dispatchers.IO) { AudioTranscriptTable.get(key.message, key.attachment) }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        return@launch
      }
      // Identity protects both recycled rows and a newer transcription finishing first.
      if (saved != null && rows[view] === row) {
        val updated = row.copy(saved = saved)
        rows[view] = updated
        render(view, updated)
      }
    }
  }

  @JvmStatic
  fun userSeek(view: View, positionMs: Long, progress: Double, commitPaused: Boolean) {
    rows[view]?.playback?.userSeek(positionMs, progress, commitPaused)
  }

  @JvmStatic
  fun unbind(view: View) {
    rows.remove(view)?.playback?.unbind()
    view.visibility = View.GONE
    view.findViewById<TextView>(R.id.transcript_text).text = null
    view.findViewById<View>(R.id.transcript_details).setOnClickListener(null)
  }

  private fun render(view: View, row: Row) {
    val preview = pending[row.key]
    val text = preview?.let { if (it.preview.isBlank()) it.status else it.status + "\n" + it.preview } ?: row.saved?.text
    view.visibility = if (text == null) View.GONE else View.VISIBLE
    view.findViewById<View>(R.id.transcript_progress).visibility = if (preview != null) View.VISIBLE else View.GONE
    val body = view.findViewById<TextView>(R.id.transcript_text)
    body.text = text
    val details = view.findViewById<TextView>(R.id.transcript_details)
    details.setTextColor(body.textColors)
    val transcript = row.saved
    row.playback.bind(if (preview == null) transcript?.segments.orEmpty() else emptyList())
    details.visibility = if (preview == null && transcript != null) View.VISIBLE else View.GONE
    details.setOnClickListener {
      if (transcript != null && row.canOpenDetails()) {
        TranscriptDetailsFragment.open(view, row.key.message, row.key.attachment)
      } else {
        row.passthroughClick.onClick(it)
      }
    }
  }

  private fun refresh(key: Key, result: AudioTranscript? = null, clear: Boolean = false) {
    for ((view, row) in rows.entries.toList()) {
      if (row.key == key) {
        val updated = if (result == null && !clear) row else row.copy(saved = result)
        rows[view] = updated
        render(view, updated)
      }
    }
  }

  private fun providers(context: Context) =
    context.packageManager.queryIntentServices(Intent(OpenTranscribeClient.ACTION), 0)
      .mapNotNull { it.serviceInfo }
      .filter { it.exported && (it.permission == null || context.checkSelfPermission(it.permission) == android.content.pm.PackageManager.PERMISSION_GRANTED) }
      .distinctBy { ComponentName(it.packageName, it.name) }

  fun automaticLabel(context: Context): String {
    val provider = ComponentName.unflattenFromString(SignalStore.settings.autoTranscriptProvider)
      ?: return context.getString(R.string.transcript_off)
    val label = TranscriptLanguages.label(context, SignalStore.settings.autoTranscriptLanguage)
    return "${provider.packageName} · $label"
  }

  fun configure(context: Context, owner: LifecycleOwner, changed: () -> Unit) {
    showProviders(context, owner, automatic = true) { provider, code ->
      SignalStore.settings.autoTranscriptLanguage = code
      SignalStore.settings.autoTranscriptProvider = provider?.flattenToString().orEmpty()
      changed()
    }
  }

  fun choose(fragment: Fragment, record: MessageRecord) {
    val slide = audio(record) ?: return
    val key = key(record, slide)
    if (key in pending || key in deleting) return
    val owner = fragment.viewLifecycleOwner
    owner.lifecycleScope.launch {
      val existing = read(fragment.requireContext().applicationContext) { AudioTranscriptTable.get(key.message, key.attachment) != null } ?: return@launch
      if (!fragment.isAdded) return@launch
      val context = fragment.requireContext()
      if (!existing) {
        pickProvider(context, owner, key)
      } else {
        MaterialAlertDialogBuilder(context)
          .setTitle(R.string.audio_transcribe_details)
          .setItems(arrayOf(context.getString(R.string.transcript_again), context.getString(R.string.transcript_delete))) { _, index ->
            if (index == 0) {
              pickProvider(context, owner, key)
            } else {
              MaterialAlertDialogBuilder(context)
                .setMessage(R.string.transcript_confirm)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.transcript_delete) { _, _ -> delete(context.applicationContext, key) }
                .show()
            }
          }
          .show()
      }
    }
  }

  private fun delete(context: Context, key: Key) {
    if (key in pending || !deleting.add(key)) return
    scope.launch {
      try {
        read(context) { AudioTranscriptTable.delete(key.message, key.attachment) } ?: return@launch
        completed.remove(key)
        refresh(key, clear = true)
        publish(context)
      } finally {
        deleting.remove(key)
      }
    }
  }

  private fun pickProvider(context: Context, owner: LifecycleOwner, key: Key) {
    showProviders(context, owner, automatic = false) { provider, code ->
      enqueue(context.applicationContext, key, checkNotNull(provider), false, code.takeIf { it.length == 2 })
    }
  }

  private fun recentLanguages(): JSONObject =
    runCatching { JSONObject(SignalStore.settings.transcriptRecentLanguages) }.getOrElse { JSONObject() }

  private fun showProviders(
    context: Context,
    owner: LifecycleOwner,
    automatic: Boolean,
    select: (ComponentName?, String) -> Unit
  ) {
    val services = providers(context)
    val builder = MaterialAlertDialogBuilder(context)
    if (!automatic && services.isEmpty()) {
      dismissOnDestroy(owner, builder.setMessage(R.string.audio_transcribe_missing).setPositiveButton(android.R.string.ok, null).show())
      return
    }

    val content = LinearLayout(builder.context).apply {
      orientation = LinearLayout.VERTICAL
      val inset = (24 * resources.displayMetrics.density).toInt()
      setPadding(inset, inset / 2, inset, 0)
    }
    content.addView(TextView(content.context).apply {
      setText(if (automatic) R.string.transcript_consent else R.string.audio_transcribe_choose)
      setPadding(0, 0, 0, (16 * resources.displayMetrics.density).toInt())
    })
    val dialog = builder
      .setTitle(if (automatic) R.string.transcript_auto_title else R.string.audio_transcribe)
      .setView(ScrollView(builder.context).apply { addView(content) })
      .setNegativeButton(android.R.string.cancel, null)
      .create()
    if (automatic) {
      TranscriptLanguages.button(content, context.getString(R.string.transcript_off)) {
        dialog.dismiss()
        select(null, "")
      }
    }
    dialog.show()
    val tasks = services.map { service ->
      val provider = ComponentName(service.packageName, service.name)
      val id = provider.flattenToString()
      content.addView(TextView(content.context).apply {
        text = service.applicationInfo.loadLabel(context.packageManager)
        textSize = 18f
        setTypeface(typeface, android.graphics.Typeface.BOLD)
      })
      content.addView(TextView(content.context).apply { text = provider.packageName })
      val group = LinearLayout(content.context).apply { orientation = LinearLayout.VERTICAL }
      content.addView(group)
      val status = TextView(content.context).apply { setText(R.string.transcript_loading_languages) }
      group.addView(status)
      owner.lifecycleScope.launch {
        val capabilities = try {
          OpenTranscribeClient.capabilities(context.applicationContext, provider)
        } catch (e: Exception) {
          if (e is CancellationException && e !is TimeoutCancellationException) throw e
          status.setText(R.string.transcript_languages_failed)
          return@launch
        }
        fun chooseLanguage(code: String) {
          dialog.dismiss()
          if (code.length == 2) {
            val history = recentLanguages()
            val recent = history.optString(id).split(',').filter { it.length == 2 && it != code }
            history.put(id, (listOf(code) + recent).take(3).joinToString(","))
            SignalStore.settings.transcriptRecentLanguages = history.toString()
          }
          select(provider, code)
        }
        val recent = recentLanguages().optString(id).split(',')
        TranscriptLanguages.render(group, capabilities.languageCodes(), capabilities.autoDetectLanguage, recent, ::chooseLanguage) { codes ->
          val labels = codes.map { TranscriptLanguages.label(context, it) }.toTypedArray()
          val languages = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.transcript_language)
            .setItems(labels) { _, index -> chooseLanguage(codes[index]) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
          dismissOnDestroy(owner, languages)
        }
      }
    }
    dismissOnDestroy(owner, dialog) { tasks.forEach { it.cancel() } }
  }

  private fun dismissOnDestroy(owner: LifecycleOwner, shown: android.app.Dialog, dismissed: () -> Unit = {}) {
    val lifecycle = owner.lifecycle
    val observer = object : DefaultLifecycleObserver {
      override fun onDestroy(owner: LifecycleOwner) {
        if (shown.isShowing) shown.dismiss()
      }
    }
    lifecycle.addObserver(observer)
    shown.setOnDismissListener {
      lifecycle.removeObserver(observer)
      dismissed()
    }
  }
}
