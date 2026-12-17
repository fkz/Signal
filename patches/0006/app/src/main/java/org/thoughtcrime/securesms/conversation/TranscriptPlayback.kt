package org.thoughtcrime.securesms.conversation

import android.content.ContextWrapper
import android.graphics.Typeface
import android.net.Uri
import android.text.Selection
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.format.DateUtils
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.StyleSpan
import android.view.View
import android.widget.TextView
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.components.voice.VoiceNoteMediaControllerOwner
import org.thoughtcrime.securesms.components.voice.VoiceNotePlaybackState
import org.thoughtcrime.securesms.database.TranscriptSegment

/** A single binding of a recycled conversation row. Only format the timeline for the playing clip. */
internal class TranscriptPlayback(
  root: View,
  private val owner: LifecycleOwner,
  private val uri: Uri,
  private val messageId: Long,
  private val canInteract: () -> Boolean,
  private val fullScreen: Boolean = false
) {
  private val controller = generateSequence(root.context) { (it as? ContextWrapper)?.baseContext }
    .filterIsInstance<VoiceNoteMediaControllerOwner>().firstOrNull()?.voiceNoteMediaController
  private val plain = root.findViewById<TextView>(R.id.transcript_text)
  private val viewport = root.findViewById<TranscriptScrollView>(R.id.transcript_timeline)
  private val live = root.findViewById<TextView>(R.id.transcript_live)
  private val body = root.findViewById<TextView>(R.id.transcript_segments)
  private val observer = Observer<VoiceNotePlaybackState> { update(it) }
  private val bold = StyleSpan(Typeface.BOLD)
  private var parts = emptyList<TranscriptSegment>()
  private var ranges = emptyList<IntRange>()
  private var current = -1
  private var focused = -1
  private var bound = true
  private var following = true
  private var lastPosition = 0L

  init {
    viewport.onBrowse = browse@{
      if (ranges.isEmpty() || focused < 0) return@browse
      following = false
      live.visibility = View.VISIBLE
    }
    live.setOnClickListener {
      if (bound && canInteract()) follow(lastPosition)
    }
  }

  private fun follow(position: Long) {
    if (!following) viewport.fling(0)
    following = true
    live.visibility = View.GONE
    focused = -1
    display(position)
  }

  fun userSeek(positionMs: Long, progress: Double, commitPaused: Boolean) {
    if (!bound || !canInteract()) return
    if (commitPaused && controller?.voiceNotePlaybackState?.value?.uri == uri) {
      controller.seekToPosition(uri, progress)
    }
    if (parts.isNotEmpty()) follow(positionMs)
  }

  fun bind(segments: List<TranscriptSegment>) {
    if (controller == null || segments === parts) return
    controller.voiceNotePlaybackState.removeObserver(observer)
    reset()
    parts = segments
    if (fullScreen && segments.isNotEmpty()) show()
    if (segments.isNotEmpty()) controller.voiceNotePlaybackState.observe(owner, observer)
  }

  fun unbind() {
    bound = false
    viewport.onBrowse = null
    live.setOnClickListener(null)
    controller?.voiceNotePlaybackState?.removeObserver(observer)
    reset()
    parts = emptyList()
  }

  private fun reset() {
    following = true
    live.visibility = View.GONE
    if (!fullScreen) viewport.visibility = View.GONE
    plain.visibility = View.VISIBLE
    body.text = null
    ranges = emptyList()
    current = -1
    focused = -1
  }

  private fun link(segment: TranscriptSegment): ClickableSpan {
    return object : ClickableSpan() {
      override fun updateDrawState(ds: TextPaint) {
        ds.isUnderlineText = false
      }

      override fun onClick(widget: View) {
        // LinkMovementMethod otherwise leaves a stale selection as playback advances.
        ((widget as? TextView)?.text as? Spannable)?.let { Selection.removeSelection(it) }
        if (!bound || !canInteract()) return
        follow(segment.startMs)
        controller?.playTranscriptSegment(uri, messageId, segment.startMs) ?: return
      }
    }
  }

  private fun show() {
    val text = SpannableStringBuilder()
    ranges = parts.map { part ->
      if (text.isNotEmpty()) text.append("\n\n")
      val start = text.length
      text.append(DateUtils.formatElapsedTime(part.startMs / 1000))
        .append(" – ").append(DateUtils.formatElapsedTime(part.endMs / 1000))
        .append("\n").append(part.text)
      text.setSpan(link(part), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
      start until text.length
    }
    live.setTextColor(plain.textColors)
    body.setTextColor(plain.textColors)
    body.movementMethod = LinkMovementMethod.getInstance()
    body.setText(text, TextView.BufferType.SPANNABLE)
    plain.visibility = View.GONE
    viewport.visibility = View.VISIBLE
  }

  private fun update(state: VoiceNotePlaybackState) {
    val clip = state.clipType as? VoiceNotePlaybackState.ClipType.Message
    if (state.uri != uri || clip?.messageId != messageId || state.isAutoReset || !canInteract()) {
      if (!fullScreen) {
        if (ranges.isNotEmpty()) reset()
      } else if (focused >= 0) {
        (body.text as? Spannable)?.removeSpan(bold)
        current = -1
        focused = -1
        lastPosition = 0
        following = true
        live.visibility = View.GONE
      }
      return
    }
    display(state.playheadPositionMillis)
  }

  private fun display(position: Long) {
    lastPosition = position
    if (ranges.isEmpty()) show()
    val active = parts.activeSegment(position)
    val center = if (active >= 0) active else parts.indexOfLast { it.startMs <= position }.coerceAtLeast(0)
    if (active == current && center == focused) return
    current = active
    focused = center
    val text = body.text as Spannable
    text.removeSpan(bold)
    if (active >= 0) {
      val range = ranges[active]
      text.setSpan(bold, range.first, range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
    if (!following) return
    // Bold text can wrap differently. Measure after layout, including the first and last segment.
    body.doOnPreDraw {
      if (!following || body.text !== text || center != focused) return@doOnPreDraw
      val layout = body.layout ?: return@doOnPreDraw
      val range = ranges[center]
      val top = layout.getLineTop(layout.getLineForOffset(range.first))
      val bottom = layout.getLineBottom(layout.getLineForOffset(range.last))
      val offset = if (bottom - top > viewport.height) top else (top + bottom - viewport.height) / 2
      viewport.scrollTo(0, body.totalPaddingTop + offset)
    }
  }
}
