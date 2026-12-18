package org.thoughtcrime.securesms.conversation

import android.content.Context
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import org.thoughtcrime.securesms.R
import java.text.Collator
import java.util.Locale

internal object TranscriptLanguages {
  const val AUTO = "auto"

  fun label(context: Context, code: String): String = when (code) {
    "" -> context.getString(R.string.transcript_default)
    AUTO -> context.getString(R.string.transcript_detect)
    else -> Locale.forLanguageTag(code).getDisplayLanguage(Locale.getDefault()).ifBlank { code }
  }

  fun shortcuts(codes: List<String>, detect: Boolean, recent: List<String>): List<String> {
    val available = if (detect) listOf(AUTO) + codes else codes
    if (available.isEmpty()) return listOf("")
    if (available.size <= 3) return available
    return buildList {
      if (detect) add(AUTO)
      addAll(recent.filter { it in codes }.distinct().take(3 - size))
    }
  }

  fun button(group: LinearLayout, title: String, click: () -> Unit) {
    group.addView(Button(group.context, null, android.R.attr.borderlessButtonStyle).apply {
      text = title
      isAllCaps = false
      gravity = Gravity.START or Gravity.CENTER_VERTICAL
      setPadding(0, 0, 0, 0)
      setOnClickListener { click() }
    })
  }

  fun render(
    group: LinearLayout,
    codes: List<String>,
    detect: Boolean,
    recent: List<String>,
    select: (String) -> Unit,
    more: (List<String>) -> Unit
  ) {
    val context = group.context
    val quick = shortcuts(codes, detect, recent)
    group.removeAllViews()
    for (code in quick) {
      button(group, label(context, code)) { select(code) }
    }
    if (codes.any { it !in quick }) {
      val title = if (quick.isEmpty()) R.string.transcript_language else R.string.transcript_more
      button(group, context.getString(title)) {
        val collator = Collator.getInstance()
        more(codes.sortedWith { a, b -> collator.compare(label(context, a), label(context, b)) })
      }
    }
  }
}
