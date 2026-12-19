package com.example

import com.example.ui.FailedCommandEntry
import com.example.voice.IntentAnalysis
import com.example.voice.NexusCommandCache
import com.example.voice.NexusIntentParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusReliabilityUpgradeUnitTest {

    private fun sampleAnalysis(raw: String, confidence: Float = 0.92f): IntentAnalysis =
        NexusIntentParser.analyze(raw, "Nexus").copy(
            confidence = confidence,
            isContextDependent = false
        )

    @Test
    fun commandCache_respectsCapacityOf192AndEvictsLeastRecentlyUsed() {
        val cache = NexusCommandCache(maxEntries = 192)
        for (i in 1..192) {
            cache.put("command $i", "Nexus", sampleAnalysis("next reel"))
        }
        assertEquals(192, cache.size())

        // Touch command 1 so command 2 becomes least recently used
        assertNotNull(cache.get("COMMAND 1", "nexus"))

        cache.put("command 193", "Nexus", sampleAnalysis("next reel"))
        assertEquals(192, cache.size())
        assertNotNull(cache.get("command 1", "Nexus"))
        assertNull(cache.get("command 2", "Nexus"))
        assertNotNull(cache.get("command 193", "Nexus"))
    }

    @Test
    fun commandCache_isolatesWakeWordAndSkipsLowConfidenceEntries() {
        val cache = NexusCommandCache(maxEntries = 192)
        cache.put("next reel", "Nexus", sampleAnalysis("next reel", confidence = 0.95f))
        cache.put("maybe reel", "Nexus", sampleAnalysis("next reel", confidence = 0.50f))

        assertNotNull(cache.get("  Next Reel  ", "NEXUS"))
        assertNull(cache.get("next reel", "Jarvis"))
        assertNull(cache.get("maybe reel", "Nexus"))
    }

    @Test
    fun commandCache_repeatedLookupsAreFastAndConsistent() {
        val cache = NexusCommandCache(maxEntries = 192)
        cache.put("scroll down", "Nexus", sampleAnalysis("scroll down"))

        val startNs = System.nanoTime()
        repeat(1000) {
            val hit = cache.get("scroll down", "Nexus")
            assertNotNull(hit)
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        assertTrue("Expected 1000 cache hits under 250ms, got ${elapsedMs}ms", elapsedMs < 250L)
    }

    @Test
    fun failedCommandEntryAndCrashSnapshot_preserveFieldsSafely() {
        val entry = FailedCommandEntry(
            commandText = "Open Instagram",
            reason = "App not allowed",
            timestampMillis = 123456L
        )
        assertEquals("Open Instagram", entry.commandText)
        assertEquals("App not allowed", entry.reason)
        assertEquals(123456L, entry.timestampMillis)

        val crash = LocalCrashSnapshot(
            exceptionType = "IllegalStateException",
            topFrame = "NexusAccessibilityService.kt:120",
            timestampMillis = 999999L
        )
        assertEquals("IllegalStateException", crash.exceptionType)
        assertEquals("NexusAccessibilityService.kt:120", crash.topFrame)
        assertEquals(999999L, crash.timestampMillis)
    }
}
