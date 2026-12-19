package com.example

import com.example.ai.ConversationContextSnapshot
import com.example.context.ContextualActionType
import com.example.context.ScreenContextSnapshot
import com.example.voice.ContextResolver
import com.example.voice.DetectedLanguage
import com.example.voice.IntentAnalysis
import com.example.voice.NexusCommand
import com.example.voice.NexusIntentParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusAutomationUpgradeUnitTest {

    @Test
    fun youTubePlaySetsAutoPlayTrue_andSearchLeavesItFalse() {
        val play = NexusIntentParser.analyze("Nexus play lo-fi beats on YouTube")
        val playCmd = play.command as? NexusCommand.YouTubeSearch
        assertNotNull("Expected YouTubeSearch for play command, got ${play.command}", playCmd)
        assertTrue(playCmd!!.autoPlay)
        assertTrue(playCmd.query.contains("lo-fi beats", ignoreCase = true))

        val search = NexusIntentParser.analyze("Nexus search Kotlin tutorials on YouTube")
        val searchCmd = search.command as? NexusCommand.YouTubeSearch
        assertNotNull("Expected YouTubeSearch for search command, got ${search.command}", searchCmd)
        assertFalse(searchCmd!!.autoPlay)
    }

    @Test
    fun screenReadAndSummarize_parsesEnglishAndHinglish() {
        val phrases = listOf(
            "Nexus read this screen",
            "Summarize this chat",
            "is screen pe kya hai",
            "ye chat summarize karo"
        )
        phrases.forEach { phrase ->
            val analysis = NexusIntentParser.analyze(phrase)
            val cmd = analysis.command as? NexusCommand.ContextualAction
            assertNotNull("Expected ContextualAction for '$phrase', got ${analysis.command}", cmd)
            assertEquals(ContextualActionType.READ_AND_SUMMARIZE_SCREEN, cmd!!.action)
            val enriched = ContextResolver.enrichStructuredMetadata(
                analysis = analysis,
                context = ConversationContextSnapshot()
            )
            assertTrue(
                "Expected ACCESSIBILITY_SERVICE for $phrase",
                "ACCESSIBILITY_SERVICE" in enriched.structured?.requiredPermissions.orEmpty()
            )
        }
    }

    @Test
    fun spotifyAndMusicSearch_parseCorrectly() {
        val spotify = NexusIntentParser.analyze("play Kesariya on Spotify")
        val spotifyCmd = spotify.command as? NexusCommand.ContextualAction
        assertNotNull("Expected ContextualAction for Spotify, got ${spotify.command}", spotifyCmd)
        assertEquals(ContextualActionType.PLAY_MUSIC_SEARCH, spotifyCmd!!.action)
        assertEquals("Spotify", spotifyCmd.targetApp)
        assertTrue(spotifyCmd.inputText.orEmpty().contains("kesariya", ignoreCase = true))

        val hinglish = NexusIntentParser.analyze("Spotify pe Tum Hi Ho chalao")
        val hinglishCmd = hinglish.command as? NexusCommand.ContextualAction
        assertNotNull("Expected ContextualAction for Hinglish Spotify, got ${hinglish.command}", hinglishCmd)
        assertEquals(ContextualActionType.PLAY_MUSIC_SEARCH, hinglishCmd!!.action)
        assertTrue(hinglishCmd.inputText.orEmpty().contains("tum hi ho", ignoreCase = true))
    }

    @Test
    fun clickByLabel_parsesEnglishAndHinglish() {
        val english = NexusIntentParser.analyze("click Subscribe button")
        val engCmd = english.command as? NexusCommand.ContextualAction
        assertNotNull("Expected ContextualAction for click Subscribe, got ${english.command}", engCmd)
        assertEquals(ContextualActionType.CLICK_BY_LABEL, engCmd!!.action)
        assertEquals("subscribe", engCmd.targetEntity?.lowercase())

        val hinglish = NexusIntentParser.analyze("Login dabao")
        val hinCmd = hinglish.command as? NexusCommand.ContextualAction
        assertNotNull("Expected ContextualAction for Login dabao, got ${hinglish.command}", hinCmd)
        assertEquals(ContextualActionType.CLICK_BY_LABEL, hinCmd!!.action)
        assertEquals("login", hinCmd.targetEntity?.lowercase())

        val enriched = ContextResolver.enrichStructuredMetadata(
            analysis = english,
            context = ConversationContextSnapshot(lastAppName = "YouTube")
        )
        assertTrue("ACCESSIBILITY_SERVICE" in enriched.structured?.requiredPermissions.orEmpty())
    }

    @Test
    fun contextualActionMetadata_includesAccessibilityForAllNewActions() {
        val actions = listOf(
            ContextualActionType.CLICK_BY_LABEL,
            ContextualActionType.READ_AND_SUMMARIZE_SCREEN,
            ContextualActionType.PLAY_MUSIC_SEARCH
        )
        val snap = ScreenContextSnapshot(
            foregroundPackage = "com.instagram.android",
            appName = "Instagram",
            screenSection = "Reels",
            fromAccessibility = true
        )
        actions.forEach { actionType ->
            val cmd = NexusCommand.ContextualAction(
                rawText = actionType.label,
                strippedText = actionType.label.lowercase(),
                language = DetectedLanguage.ENGLISH,
                wakeWordMatched = false,
                action = actionType,
                targetEntity = "test",
                inputText = "test"
            )
            val enriched = ContextResolver.enrichStructuredMetadata(
                analysis = IntentAnalysis(command = cmd, confidence = 0.9f, requiresConfirmation = false, shouldConsultAi = false),
                context = ConversationContextSnapshot(lastAppName = snap.appName)
            )
            assertTrue(
                "Expected ACCESSIBILITY_SERVICE for $actionType",
                "ACCESSIBILITY_SERVICE" in enriched.structured?.requiredPermissions.orEmpty()
            )
        }
    }
}
