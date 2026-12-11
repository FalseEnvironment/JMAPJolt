package com.falseenvironment.jmapjolt

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

/** Copies [text] to the system clipboard under a user-visible label. */
internal fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}
