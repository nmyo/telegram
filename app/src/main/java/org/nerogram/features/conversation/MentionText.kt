package org.nerogram.features.conversation

object MentionText {
    @JvmStatic
    fun needsSeparator(draft: CharSequence): Boolean =
        draft.isNotEmpty() && draft.last() != ' '

    @JvmStatic
    fun publicMention(username: String?): String? = username?.let { "@$it " }
}
