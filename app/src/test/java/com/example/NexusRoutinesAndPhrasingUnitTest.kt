package com.example

import com.example.ai.ConversationContextSnapshot
import com.example.context.ContextualActionType
import com.example.routines.NexusRoutine
import com.example.voice.NexusCommand
import com.example.voice.NexusIntentParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusRoutinesAndPhrasingUnitTest {

    @Test
    fun builtInRoutines_matchEnglishAndHinglishVoiceTriggers() {
        val presets = NexusRoutine.builtInPresets()
        assertEquals(3, presets.size)

        val morning = NexusRoutine.findMatchingRoutine(presets, "Hey Nexus, morning mode", "Nexus")
        assertNotNull(morning)
        assertEquals("builtin_morning", morning?.id)

        val driving = NexusRoutine.findMatchingRoutine(presets, "Nexus gaadi mode chalao", "Nexus")
        assertNotNull(driving)
        assertEquals("builtin_driving", driving?.id)

        val sleep = NexusRoutine.findMatchingRoutine(presets, "so jao", "Nexus")
        assertNotNull(sleep)
        assertEquals("builtin_sleep", sleep?.id)

        assertNull(NexusRoutine.findMatchingRoutine(presets, "open instagram", "Nexus"))
    }

    @Test
    fun customRoutines_roundTripSerializationAndOverrideBuiltIn() {
        val customGym = NexusRoutine(
            id = "custom_gym",
            name = "Gym Mode",
            triggerPhrases = listOf("gym mode", "workout time"),
            steps = listOf("Turn on Bluetooth", "Open Spotify"),
            isBuiltIn = false
        )
        val overriddenMorning = NexusRoutine(
            id = "builtin_morning",
            name = "Morning Custom",
            triggerPhrases = listOf("morning mode"),
            steps = listOf("Turn on Wi-Fi", "Open YouTube"),
            isBuiltIn = false
        )

        val json = NexusRoutine.serializeCustomList(listOf(customGym, overriddenMorning))
        val parsed = NexusRoutine.deserializeCustomList(json)
        assertEquals(2, parsed.size)
        assertEquals("Gym Mode", parsed[0].name)
        assertEquals(listOf("Turn on Bluetooth", "Open Spotify"), parsed[0].steps)

        val merged = NexusRoutine.mergeWithBuiltIns(parsed)
        assertEquals(4, merged.size)
        assertEquals("Morning Custom", merged.first { it.id == "builtin_morning" }.name)
    }

    @Test
    fun intentParser_understandsExpandedHinglishAndWakePrefixes() {
        val wakeAndOpen = NexusIntentParser.analyze("Arey Nexus Instagram khol de", "Nexus")
        assertTrue(wakeAndOpen.command.wakeWordMatched)
        assertTrue(wakeAndOpen.command is NexusCommand.OpenApp || wakeAndOpen.command is NexusCommand.InstagramControl)

        val playMusic = NexusIntentParser.analyze("Bhai Nexus Spotify par Arijit Singh laga do", "Nexus")
        assertTrue(playMusic.command.wakeWordMatched)
        assertTrue(playMusic.command is NexusCommand.ContextualAction)

        val wifiOn = NexusIntentParser.analyze("Wi-Fi chalu kar do", "Nexus")
        assertTrue(wifiOn.command is NexusCommand.SystemControl)
    }

    @Test
    fun contextResolver_handlesScreenAnchoredFollowUps() {
        val waContext = ConversationContextSnapshot(
            lastAppName = "WhatsApp",
            currentScreenSection = "Chat",
            lastUpdatedTimestampMs = System.currentTimeMillis()
        )

        val summarize = NexusIntentParser.analyze("ye padho", "Nexus", context = waContext)
        assertTrue(summarize.command is NexusCommand.ContextualAction)
        assertEquals(
            ContextualActionType.READ_AND_SUMMARIZE_SCREEN,
            (summarize.command as NexusCommand.ContextualAction).action
        )

        val share = NexusIntentParser.analyze("ise share karo", "Nexus", context = waContext)
        assertTrue(share.command is NexusCommand.ContextualAction)
        assertEquals(
            ContextualActionType.OPEN_SHARE,
            (share.command as NexusCommand.ContextualAction).action
        )

        val save = NexusIntentParser.analyze("isko save karo", "Nexus", context = waContext)
        assertTrue(save.command is NexusCommand.ContextualAction)
        assertEquals(
            ContextualActionType.SAVE_CURRENT,
            (save.command as NexusCommand.ContextualAction).action
        )

        val scroll = NexusIntentParser.analyze("thoda aur neeche", "Nexus", context = waContext)
        assertTrue(scroll.command is NexusCommand.ContextualAction)
        assertEquals(
            ContextualActionType.SCROLL_NEXT,
            (scroll.command as NexusCommand.ContextualAction).action
        )
    }
}
