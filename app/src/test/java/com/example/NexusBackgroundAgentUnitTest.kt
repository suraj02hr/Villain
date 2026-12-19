package com.example

import com.example.agent.NexusAgentRuntime
import com.example.context.AmbiguityStatus
import com.example.context.ContextualActionType
import com.example.context.NexusContextManager
import com.example.context.ScreenContextSnapshot
import com.example.instagram.InstagramAction
import com.example.service.FloatingMicVisualState
import com.example.voice.NexusCommand
import com.example.voice.NexusIntentParser
import com.example.voice.SpeechEngineState
import com.example.voice.VoicePipelinePhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusBackgroundAgentUnitTest {

    @Test
    fun manuallyOpenedInstagramReels_routesCommandsWithoutPriorOpenAppTurn() {
        val ctxMgr = NexusContextManager()
        ctxMgr.updateFromAccessibility(
            ScreenContextSnapshot(
                foregroundPackage = "com.instagram.android",
                appName = "Instagram",
                screenSection = "Reels",
                selectedElementOrEntity = "@creator_one",
                availableUiActions = setOf("SCROLL", "LIKE", "COMMENTS", "PAUSE_PLAY", "BACK"),
                fromAccessibility = true,
                capturedAtMs = System.currentTimeMillis()
            )
        )
        val snap = ctxMgr.snapshot()

        val scrollDown = NexusIntentParser.analyze("Nexus, scroll the Reel down", context = snap)
        assertTrue(scrollDown.command is NexusCommand.InstagramControl)
        assertEquals(InstagramAction.NEXT_REEL, (scrollDown.command as NexusCommand.InstagramControl).action)

        val scrollUp = NexusIntentParser.analyze("Scroll up", context = snap)
        assertTrue(scrollUp.command is NexusCommand.InstagramControl)
        assertEquals(InstagramAction.PREVIOUS_REEL, (scrollUp.command as NexusCommand.InstagramControl).action)

        val likeReel = NexusIntentParser.analyze("Like this Reel", context = snap)
        assertTrue(likeReel.command is NexusCommand.InstagramControl)
        assertEquals(InstagramAction.LIKE_REEL, (likeReel.command as NexusCommand.InstagramControl).action)

        val comments = NexusIntentParser.analyze("Open the comments", context = snap)
        assertTrue(comments.command is NexusCommand.InstagramControl)
        assertEquals(InstagramAction.OPEN_COMMENTS, (comments.command as NexusCommand.InstagramControl).action)

        val nextPost = NexusIntentParser.analyze("Next post", context = snap)
        assertTrue(nextPost.command is NexusCommand.InstagramControl)
        assertEquals(InstagramAction.NEXT_POST, (nextPost.command as NexusCommand.InstagramControl).action)

        val pause = NexusIntentParser.analyze("Pause this video", context = snap)
        assertTrue(pause.command is NexusCommand.InstagramControl)
        assertEquals(InstagramAction.PAUSE_REEL, (pause.command as NexusCommand.InstagramControl).action)

        val profile = NexusIntentParser.analyze("Open this profile", context = snap)
        assertTrue(profile.command is NexusCommand.InstagramControl)
        assertEquals(InstagramAction.OPEN_CREATOR_PROFILE, (profile.command as NexusCommand.InstagramControl).action)
    }

    @Test
    fun manuallyOpenedYouTube_routesContextualCommandsWithoutHijackingInstagram() {
        val ctxMgr = NexusContextManager()
        ctxMgr.updateFromAccessibility(
            ScreenContextSnapshot(
                foregroundPackage = "com.google.android.youtube",
                appName = "YouTube",
                screenSection = "Shorts",
                availableUiActions = setOf("SCROLL", "LIKE", "COMMENTS", "PAUSE_PLAY", "BACK"),
                fromAccessibility = true,
                capturedAtMs = System.currentTimeMillis()
            )
        )
        val snap = ctxMgr.snapshot()

        val comments = NexusIntentParser.analyze("Open the comments", context = snap)
        assertTrue(comments.command is NexusCommand.ContextualAction)
        val commentsCmd = comments.command as NexusCommand.ContextualAction
        assertEquals(ContextualActionType.OPEN_COMMENTS, commentsCmd.action)
        assertEquals("YouTube", commentsCmd.targetApp)
        assertTrue(comments.structured?.requiredPermissions?.contains("ACCESSIBILITY_SERVICE") == true)

        val pause = NexusIntentParser.analyze("Pause this video", context = snap)
        assertTrue(pause.command is NexusCommand.ContextualAction)
        assertEquals(ContextualActionType.PAUSE_MEDIA, (pause.command as NexusCommand.ContextualAction).action)

        val resume = NexusIntentParser.analyze("Resume this video", context = snap)
        assertTrue(resume.command is NexusCommand.ContextualAction)
        assertEquals(ContextualActionType.RESUME_MEDIA, (resume.command as NexusCommand.ContextualAction).action)

        val scrollDown = NexusIntentParser.analyze("Scroll down", context = snap)
        assertTrue(scrollDown.command is NexusCommand.ContextualAction)
        assertEquals(ContextualActionType.SCROLL_NEXT, (scrollDown.command as NexusCommand.ContextualAction).action)

        val scrollUp = NexusIntentParser.analyze("Scroll up", context = snap)
        assertTrue(scrollUp.command is NexusCommand.ContextualAction)
        assertEquals(ContextualActionType.SCROLL_PREVIOUS, (scrollUp.command as NexusCommand.ContextualAction).action)

        val profile = NexusIntentParser.analyze("Open this profile", context = snap)
        assertTrue(profile.command is NexusCommand.ContextualAction)
        assertEquals(ContextualActionType.OPEN_PROFILE, (profile.command as NexusCommand.ContextualAction).action)
    }

    @Test
    fun emptyContext_requiresClarificationForAmbiguousAppActions() {
        val empty = NexusContextManager().snapshot()

        val comments = NexusIntentParser.analyze("Open the comments", context = empty)
        // Standalone "open the comments" without context defaults safely to Instagram OR asks clarification;
        // verify "open this profile" and "like this" strictly ask clarification when no context exists.
        assertTrue(comments.command is NexusCommand.InstagramControl || comments.command is NexusCommand.ClarificationNeeded)

        val profile = NexusIntentParser.analyze("Open this profile", context = empty)
        assertTrue(profile.command is NexusCommand.ClarificationNeeded)
        assertEquals(AmbiguityStatus.MISSING_REFERENCE, profile.ambiguityStatus)

        val like = NexusIntentParser.analyze("Like this", context = empty)
        assertTrue(like.command is NexusCommand.ClarificationNeeded)
        assertEquals(AmbiguityStatus.MISSING_REFERENCE, like.ambiguityStatus)
    }

    @Test
    fun floatingMicVisualState_transitionsMatchAgentLifecycle() {
        assertEquals(
            FloatingMicVisualState.INACTIVE_GRAYSCALE,
            NexusAgentRuntime.resolveFloatingMicVisualState(false, SpeechEngineState(isListening = false))
        )
        assertEquals(
            FloatingMicVisualState.ACTIVE_READY,
            NexusAgentRuntime.resolveFloatingMicVisualState(true, SpeechEngineState(phase = VoicePipelinePhase.IDLE))
        )
        assertEquals(
            FloatingMicVisualState.LISTENING,
            NexusAgentRuntime.resolveFloatingMicVisualState(
                true,
                SpeechEngineState(isListening = true, phase = VoicePipelinePhase.LISTENING)
            )
        )
        assertEquals(
            FloatingMicVisualState.PROCESSING,
            NexusAgentRuntime.resolveFloatingMicVisualState(
                true,
                SpeechEngineState(phase = VoicePipelinePhase.UNDERSTANDING)
            )
        )
        assertEquals(
            FloatingMicVisualState.PROCESSING,
            NexusAgentRuntime.resolveFloatingMicVisualState(
                true,
                SpeechEngineState(phase = VoicePipelinePhase.VERIFYING_SPEAKER)
            )
        )
    }

    @Test
    fun defaultForegroundAppPermissionHelper_recognizesUtilityAndPermittedApps() {
        assertTrue(
            NexusAgentRuntime.isPermittedForegroundPackage(
                "com.google.android.youtube",
                emptySet()
            )
        )
        assertTrue(
            NexusAgentRuntime.isPermittedForegroundPackage(
                "com.instagram.android",
                NexusAgentRuntime.DEFAULT_SUPPORTED_PACKAGES
            )
        )
        assertFalse(
            NexusAgentRuntime.isPermittedForegroundPackage(
                "com.instagram.android",
                emptySet()
            )
        )
    }
}
