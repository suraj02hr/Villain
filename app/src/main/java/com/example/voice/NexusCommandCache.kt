package com.example.voice

import java.util.Collections
import java.util.LinkedHashMap

/**
 * Thread-safe bounded LRU command cache for sub-millisecond repeated intent lookups.
 * Safe for concurrent calls across voice, UI text, and floating-mic service threads.
 */
class NexusCommandCache(maxEntries: Int = 96) {

    private val cache: MutableMap<String, IntentAnalysis> = Collections.synchronizedMap(
        object : LinkedHashMap<String, IntentAnalysis>(maxEntries, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, IntentAnalysis>?): Boolean {
                return size > maxEntries
            }
        }
    )

    fun get(rawInput: String, wakeWord: String): IntentAnalysis? {
        val key = buildKey(rawInput, wakeWord)
        return cache[key]
    }

    fun put(rawInput: String, wakeWord: String, analysis: IntentAnalysis) {
        if (analysis.confidence < 0.75f || analysis.isContextDependent) return
        val key = buildKey(rawInput, wakeWord)
        cache[key] = analysis
    }

    fun clear() {
        cache.clear()
    }

    fun size(): Int = cache.size

    private fun buildKey(rawInput: String, wakeWord: String): String =
        "${wakeWord.trim().lowercase()}::${rawInput.trim().lowercase()}"
}
