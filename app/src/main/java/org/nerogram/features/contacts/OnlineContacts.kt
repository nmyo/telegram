package org.nerogram.features.contacts

object OnlineContacts {
    @JvmStatic
    fun <T> snapshot(
        previous: ArrayList<T>?,
        force: Boolean,
        source: () -> Collection<T>,
        selfId: () -> Long,
        id: (T) -> Long
    ): ArrayList<T> {
        if (previous != null && !force) return previous
        val contacts = ArrayList(source())
        val self = selfId()
        val index = contacts.indexOfFirst { id(it) == self }
        if (index >= 0) contacts.removeAt(index)
        return contacts
    }

    @JvmStatic
    fun status(currentTime: Int, self: Boolean, expires: Int): Int =
        if (self) currentTime + 50_000 else expires

    @JvmStatic
    fun <T> sort(contacts: ArrayList<T>, id: (T) -> Long, lookup: (Long) -> Int) {
        if (contacts.size < 2) return
        val ranks = HashMap<Long, Long>()
        for (contact in contacts) {
            val userId = id(contact)
            ranks.getOrPut(userId) {
                // Zero means unknown and follows even the most negative status.
                val status = lookup(userId)
                if (status == 0) Long.MIN_VALUE else status.toLong()
            }
        }
        contacts.sortByDescending { ranks.getValue(id(it)) }
    }
}
