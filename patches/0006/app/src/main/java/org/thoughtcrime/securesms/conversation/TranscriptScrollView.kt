package org.thoughtcrime.securesms.conversation

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import androidx.core.widget.NestedScrollView
import kotlin.math.abs

/** Keep vertical drags inside the transcript instead of handing them to the chat list. */
class TranscriptScrollView(context: Context, attrs: AttributeSet?) : NestedScrollView(context, attrs) {
  private val slop = ViewConfiguration.get(context).scaledTouchSlop
  private var downY = 0f
  private var dragging = false
  var onBrowse: (() -> Unit)? = null

  init {
    isNestedScrollingEnabled = false
  }

  override fun dispatchTouchEvent(event: MotionEvent): Boolean {
    when (event.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        downY = event.y
        dragging = false
        parent.requestDisallowInterceptTouchEvent(true)
      }
      MotionEvent.ACTION_MOVE -> if (!dragging && abs(event.y - downY) > slop) {
        dragging = true
        onBrowse?.invoke()
      }
      MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> parent.requestDisallowInterceptTouchEvent(false)
    }
    return super.dispatchTouchEvent(event)
  }
}
