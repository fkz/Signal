package org.thoughtcrime.securesms.conversation

import android.content.ContextWrapper
import android.net.Uri
import android.os.Bundle
import android.view.MenuItem
import android.view.View
import android.widget.TextView
import android.widget.Toast
import androidx.core.os.bundleOf
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.signal.core.ui.R as CoreUiR
import org.signal.core.util.Util
import org.thoughtcrime.securesms.R
import org.thoughtcrime.securesms.attachments.DatabaseAttachment
import org.thoughtcrime.securesms.components.AudioView
import org.thoughtcrime.securesms.components.FullScreenDialogFragment
import org.thoughtcrime.securesms.components.PlaybackSpeedToggleTextView
import org.thoughtcrime.securesms.components.voice.VoiceNoteMediaControllerOwner
import org.thoughtcrime.securesms.database.AudioTranscript
import org.thoughtcrime.securesms.database.AudioTranscriptTable

class TranscriptDetailsFragment : FullScreenDialogFragment() {
  companion object {
    fun open(host: View, message: Long, attachment: Long) {
      val manager = generateSequence(host.context) { (it as? ContextWrapper)?.baseContext }
        .filterIsInstance<FragmentActivity>().firstOrNull()?.supportFragmentManager ?: return
      if (manager.isStateSaved || manager.findFragmentByTag("transcript") != null) return
      TranscriptDetailsFragment().apply {
        arguments = bundleOf("message" to message, "attachment" to attachment)
      }.show(manager, "transcript")
    }
  }

  private var playback: TranscriptPlayback? = null

  override fun getTitle() = R.string.audio_transcribe_details
  override fun getDialogLayoutResource() = R.layout.transcript_details_fragment

  override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
    val message = requireArguments().getLong("message")
    val attachment = requireArguments().getLong("attachment")
    viewLifecycleOwner.lifecycleScope.launch {
      val result = try {
        withContext(Dispatchers.IO) {
          val record = AudioTranscription.loadMessage(message) ?: return@withContext null
          val slide = AudioTranscription.audio(record) ?: return@withContext null
          if ((slide.asAttachment() as DatabaseAttachment).attachmentId.id != attachment) return@withContext null
          if (slide.uri == null) return@withContext null
          AudioTranscriptTable.get(message, attachment)?.let { slide to it }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        null
      }
      if (result == null) {
        Toast.makeText(requireContext(), R.string.transcript_error, Toast.LENGTH_SHORT).show()
        dismissAllowingStateLoss()
        return@launch
      }

      val (slide, transcript) = result
      showText(view, transcript)
      val controller = (activity as? VoiceNoteMediaControllerOwner)?.voiceNoteMediaController ?: return@launch
      val uri = checkNotNull(slide.uri)
      val player = TranscriptPlayback(view, viewLifecycleOwner, uri, message, { isAdded }, fullScreen = true)
      playback = player
      player.bind(transcript.segments)

      val speedTarget = view.findViewById<View>(R.id.transcript_speed_target)
      val speedToggle = view.findViewById<PlaybackSpeedToggleTextView>(R.id.transcript_speed)
      speedTarget.setOnClickListener { speedToggle.performClick() }
      speedToggle.playbackSpeedListener = object : PlaybackSpeedToggleTextView.PlaybackSpeedListener {
        override fun onPlaybackSpeedChanged(speed: Float) {
          controller.setPlaybackSpeed(uri, speed)
        }
      }

      val audio = view.findViewById<AudioView>(R.id.audio_view)
      audio.setTint(view.context.getColor(R.color.conversation_item_incoming_audio_foreground_tint_normal))
      audio.setProgressAndPlayBackgroundTint(view.context.getColor(R.color.conversation_item_incoming_audio_play_pause_background_tint_normal))
      audio.setAudio(slide, object : AudioView.Callbacks {
        override fun onPlay(audioUri: Uri, progress: Double) {
          controller.startSinglePlayback(audioUri, message, progress)
        }

        override fun onPause(audioUri: Uri) {
          controller.pausePlayback(audioUri)
        }

        override fun onSeekTo(audioUri: Uri, progress: Double) {
          // AudioView pauses a playing note while dragging and calls onSeekTo on release.
          controller.startSinglePlayback(audioUri, message, progress)
        }

        override fun onUserSeek(positionMs: Long, progress: Double, commitPaused: Boolean) {
          player.userSeek(positionMs, progress, commitPaused)
        }

        override fun onStopAndReset(audioUri: Uri) {
          controller.stopPlaybackAndReset(audioUri)
        }

        override fun onSpeedChanged(speed: Float, isPlaying: Boolean) {
          // AudioView reports whether this URI is current, including while paused.
          speedTarget.visibility = if (isPlaying) View.VISIBLE else View.GONE
          if (isPlaying) speedToggle.setCurrentSpeed(speed) else speedToggle.clearRequestedSpeed()
        }

        override fun onProgressUpdated(durationMillis: Long, playheadMillis: Long) = Unit
      }, false, false)
      controller.voiceNotePlaybackState.observe(viewLifecycleOwner, audio.playbackStateObserver)
      audio.visibility = View.VISIBLE
      view.findViewById<View>(R.id.transcript_controls).visibility = View.VISIBLE
    }
  }

  private fun showText(view: View, transcript: AudioTranscript) {
    val context = view.context
    toolbar.menu.add(android.R.string.copy).apply {
      setIcon(CoreUiR.drawable.symbol_copy_android_24)
      setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
      setOnMenuItemClickListener {
        Util.copyToClipboard(context, transcript.text)
        true
      }
    }
    view.findViewById<TextView>(R.id.transcript_text).apply {
      text = transcript.text
      setTextIsSelectable(true)
    }
    val unknown = context.getString(R.string.audio_transcribe_unknown)
    val providerLine = listOf(transcript.providerLabel, transcript.providerVersion).filter { it.isNotBlank() }.joinToString(" ")
    val engineSummary = listOf(transcript.engineId.ifBlank { unknown }, transcript.engineVersion).filter { it.isNotBlank() }.joinToString(" ")
    view.findViewById<TextView>(R.id.transcript_metadata).text = StringBuilder().apply {
      appendLine(providerLine)
      appendLine(transcript.providerPackage)
      appendLine(DateFormat.getDateTimeInstance().format(Date(transcript.completedAtMs)))
      appendLine(context.getString(R.string.audio_transcribe_contract, transcript.contractVersion))
      appendLine(context.getString(R.string.audio_transcribe_engine, engineSummary))
      append(context.getString(R.string.audio_transcribe_model_name, transcript.modelName ?: unknown))
    }.toString()
  }

  override fun onDestroyView() {
    playback?.unbind()
    playback = null
    super.onDestroyView()
  }
}
