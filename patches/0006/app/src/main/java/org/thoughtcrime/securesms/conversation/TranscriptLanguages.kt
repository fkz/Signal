package org.thoughtcrime.securesms.conversation

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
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

  fun providerHeader(parent: LinearLayout, name: CharSequence, packageName: String) {
    parent.addView(TextView(parent.context).apply {
      textSize = 12f
      text = SpannableStringBuilder(name.toString()).apply {
        setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(RelativeSizeSpan(17f / 12f), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        append("  ").append(packageName)
      }
    })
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
    val chips = ChipGroup(context).apply {
      isSingleLine = false
      setChipSpacing((6 * resources.displayMetrics.density).toInt())
      val inset = (8 * resources.displayMetrics.density).toInt()
      setPadding(0, inset, 0, inset)
    }
    group.addView(chips)
    fun chip(title: String, description: String, click: () -> Unit) {
      chips.addView(Chip(context).apply {
        text = title
        contentDescription = description
        isCheckable = false
        setEnsureMinTouchTargetSize(true)
        setOnClickListener { click() }
      })
    }
    for (code in quick) {
      val name = label(context, code)
      val title = when (code) {
        AUTO -> context.getString(R.string.transcript_auto_short)
        "" -> name
        else -> code.uppercase(Locale.ROOT)
      }
      chip(title, name) { select(code) }
    }
    if (codes.any { it !in quick }) {
      val title = if (quick.isEmpty()) R.string.transcript_language else R.string.transcript_more
      val name = context.getString(title)
      chip(if (quick.isEmpty()) name else "…", name) {
        val collator = Collator.getInstance()
        val sorted = codes.sortedWith { a, b -> collator.compare(label(context, a), label(context, b)) }
        more(if (detect) listOf(AUTO) + sorted else sorted)
      }
    }
  }
}
