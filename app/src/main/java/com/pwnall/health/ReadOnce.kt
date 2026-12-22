package com.pwnall.health

/**
 * What [read] makes of a [K], kept for the last ones asked about: every answer draws a chat again from its first
 * word, asking the same of each message many times over. [read] answers the same for the same words.
 */
internal class ReadOnce<K : Any, T : Any>(private val read: (K) -> T) {
    private val kept = object : LinkedHashMap<K, T>(READ_KEPT, LOAD_FACTOR, true) {
        override fun removeEldestEntry(eldest: Map.Entry<K, T>): Boolean = size > READ_KEPT
    }

    operator fun invoke(asked: K): T = synchronized(kept) { kept[asked] }
        ?: read(asked).also { synchronized(kept) { kept[asked] = it } }

    /** Leaves nothing of what a person wrote in memory once their chat is closed. */
    fun forget() = synchronized(kept) { kept.clear() }

    private companion object {
        /** More than the messages of a long chat, each alone and with those before it. */
        const val READ_KEPT = 128
        const val LOAD_FACTOR = 0.75f
    }
}

/** Forgets every message read ([ReadOnce]). */
internal fun forgetWordsRead() {
    SAFETY_SIGNS.forget()
    EMERGENCY_KEYS.forget()
    OVERDOSES.forget()
}
