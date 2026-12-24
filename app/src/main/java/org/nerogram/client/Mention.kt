package org.nerogram.client

import org.nerogram.features.conversation.MentionText

internal fun mentionSuffix(draft: CharSequence, username: String): String {
    val handle = MentionText.publicMention(username.takeIf { it.isNotBlank() }) ?: return ""
    return if (MentionText.needsSeparator(draft)) " $handle" else handle
}
