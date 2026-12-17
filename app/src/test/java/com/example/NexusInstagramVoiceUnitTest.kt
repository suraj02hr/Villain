package com.example

import com.example.ai.ConversationContextSnapshot
import com.example.data.DecryptedContactAlias
import com.example.data.OwnerVoiceProfile
import com.example.instagram.InstagramAction
import com.example.instagram.InstagramTargetResolver
import com.example.messaging.SocialPlatform
import com.example.security.VoiceLockPreset
import com.example.security.VoiceLockSecurityEngine
import com.example.security.VoiceLockSecurityLayer
import com.example.voice.AcousticCaptureResult
import com.example.voice.AntiSpoofAssessment
import com.example.voice.DetectedLanguage
import com.example.voice.NexusCommand
import com.example.voice.NexusIntentParser
import com.example.voice.OfflineVoiceCommandParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusInstagramVoiceUnitTest {

    @Test
    fun reelsVoiceCommands_parseAcrossEnglishHinglishAndHindi() {
        val nextReel = NexusIntentParser.parse("Nexus, next reel.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.NEXT_REEL, nextReel.action)
        assertTrue(nextReel.wakeWordMatched)

        val prevReel = NexusIntentParser.parse("Previous reel kholo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.PREVIOUS_REEL, prevReel.action)

        val likeReel = NexusIntentParser.parse("Is reel ko like karo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.LIKE_REEL, likeReel.action)
        assertEquals(DetectedLanguage.HINGLISH, likeReel.language)

        val saveReel = NexusIntentParser.parse("Reel save karo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.SAVE_REEL, saveReel.action)

        val pauseReel = NexusIntentParser.parse("Reel pause karo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.PAUSE_REEL, pauseReel.action)

        val resumeReel = NexusIntentParser.parse("Resume reel") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.RESUME_REEL, resumeReel.action)

        val muteReel = NexusIntentParser.parse("Mute reel audio") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.MUTE_AUDIO, muteReel.action)

        val creator = NexusIntentParser.parse("Iski profile kholo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_CREATOR_PROFILE, creator.action)

        val comments = NexusIntentParser.parse("Comments kholo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_COMMENTS, comments.action)

        val hindiNext = NexusIntentParser.parse("नेक्स्ट रील खोलो") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.NEXT_REEL, hindiNext.action)
        assertEquals(DetectedLanguage.HINDI, hindiNext.language)
    }

    @Test
    fun postsAndContextualCommands_parseAccurately() {
        val nextPost = NexusIntentParser.parse("Next post.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.NEXT_POST, nextPost.action)

        val prevPost = NexusIntentParser.parse("Previous post dikhao.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.PREVIOUS_POST, prevPost.action)

        val likePost = NexusIntentParser.parse("Is post ko like karo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.LIKE_POST, likePost.action)

        val savePost = NexusIntentParser.parse("Ye post save karo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.SAVE_POST, savePost.action)

        val backFeed = NexusIntentParser.parse("Back to feed") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.BACK_TO_FEED, backFeed.action)

        // Contextual Instagram reel follow-up when app context is active
        val igReelContext = ConversationContextSnapshot(
            lastAppName = "Instagram",
            lastInstagramContext = "REEL"
        )
        val ctxShare = NexusIntentParser.analyze("Open share menu", context = igReelContext).command as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_SHARE_MENU, ctxShare.action)

        val ctxUnlike = NexusIntentParser.analyze("Unlike this", context = igReelContext).command as NexusCommand.InstagramControl
        assertEquals(InstagramAction.UNLIKE_REEL, ctxUnlike.action)
    }

    @Test
    fun searchAndNavigationCommands_extractUsernamesAndQueries() {
        val openSearch = NexusIntentParser.parse("Instagram par search kholo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_SEARCH, openSearch.action)

        val searchQuery = NexusIntentParser.parse("Search karo technology pages.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.SEARCH_QUERY, searchQuery.action)
        assertEquals("technology pages", searchQuery.targetQuery)

        val profileByHandle = NexusIntentParser.parse("@tech_creator ki profile kholo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_PROFILE_BY_USERNAME, profileByHandle.action)
        assertEquals("@tech_creator", profileByHandle.targetQuery)

        val explore = NexusIntentParser.parse("Explore page kholo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_EXPLORE, explore.action)

        val myProfile = NexusIntentParser.parse("Meri profile kholo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_OWN_PROFILE, myProfile.action)

        val messages = NexusIntentParser.parse("Instagram messages kholo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_MESSAGES, messages.action)
    }

    @Test
    fun chatSavedArchiveAndFollowCommands_parseWithOfflineParser() {
        val chatByName = NexusIntentParser.parse("Instagram par Rahul ki chat kholo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_DM_CHAT, chatByName.action)
        assertEquals("rahul", chatByName.targetQuery)

        val chatByNickname = NexusIntentParser.parse("Mere saved nickname anshika ki Instagram chat kholo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_DM_CHAT, chatByNickname.action)
        assertEquals("anshika", chatByNickname.targetQuery)

        val readDm = NexusIntentParser.parse("Instagram chat messages padho") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.READ_VISIBLE_DM, readDm.action)
        assertTrue(readDm.action.isSensitive)

        val savedReels = NexusIntentParser.parse("Instagram ke saved reels kholo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_SAVED_REELS, savedReels.action)

        val savedPosts = NexusIntentParser.parse("Meri saved posts dikhao.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_SAVED_POSTS, savedPosts.action)

        val unsavePost = NexusIntentParser.parse("Is post ko unsave karo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.UNSAVE_POST, unsavePost.action)

        val openArchive = NexusIntentParser.parse("Instagram archive kholo.") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_ARCHIVE, openArchive.action)
        assertTrue(openArchive.action.isSensitive)

        val archivedStories = NexusIntentParser.parse("Archived stories dikhao") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_ARCHIVED_STORIES, archivedStories.action)
        assertTrue(archivedStories.action.isSensitive)

        val follow = NexusIntentParser.parse("Follow @nasa on Instagram") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.FOLLOW_ACCOUNT, follow.action)
        assertEquals("@nasa", follow.targetQuery)

        val unfollow = NexusIntentParser.parse("Unfollow @spam_page on Instagram") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.UNFOLLOW_ACCOUNT, unfollow.action)
        assertEquals("@spam_page", unfollow.targetQuery)
        assertTrue(unfollow.action.isSensitive)

        val followStatus = NexusIntentParser.parse("Check if I am following @nasa on Instagram") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.CHECK_FOLLOW_STATUS, followStatus.action)
        assertEquals("@nasa", followStatus.targetQuery)

        val offlineParsed = OfflineVoiceCommandParser.parse("Instagram ke saved reels kholo.")
        assertEquals(SocialPlatform.INSTAGRAM, offlineParsed.appTarget)
        assertEquals("Instagram", offlineParsed.appTargetName)
    }

    @Test
    fun existingMessagingAndLaunchAndOtherApps_neverCollideWithInstagramControl() {
        val openIg = NexusIntentParser.parse("Open Instagram")
        assertTrue(openIg is NexusCommand.OpenApp)

        val dmDraft = NexusIntentParser.parse("Instagram par Rahul ko DM karo.")
        assertTrue(dmDraft is NexusCommand.MessageDraftNeeded)
        assertEquals("instagram", (dmDraft as NexusCommand.MessageDraftNeeded).platform)

        val handleMessage = NexusIntentParser.parse("@rahul_dev ko message bhejo")
        assertTrue(handleMessage is NexusCommand.MessageDraftNeeded)
        assertEquals("instagram", (handleMessage as NexusCommand.MessageDraftNeeded).platform)

        val waStatus = NexusIntentParser.parse("Papa ka WhatsApp status kholo.")
        assertTrue(waStatus is NexusCommand.WhatsAppStatusControl)

        val waPhotoSave = NexusIntentParser.parse("Is photo ko gallery mein save karo.")
        assertTrue(waPhotoSave is NexusCommand.WhatsAppMediaCommand)

        val googleSearch = NexusIntentParser.parse("Search Google for Android accessibility")
        assertTrue(googleSearch is NexusCommand.GoogleSearch)

        val nextSong = NexusIntentParser.parse("Next song")
        assertTrue(nextSong is NexusCommand.MediaAction)
    }

    @Test
    fun targetResolver_handlesNicknamesExactHandlesAndAmbiguityWithoutGuessing() {
        val aliases = listOf(
            DecryptedContactAlias(1L, "anshika", "Anshika Sharma", "@anshika_official"),
            DecryptedContactAlias(2L, "rahul", "Rahul Verma", "@rahul_verma"),
            DecryptedContactAlias(3L, "rahul", "Rahul Kapoor", "@rahul_kapoor")
        )

        val nicknameMatch = InstagramTargetResolver.resolveAccountCandidates("anshika", aliases)
        assertEquals(1, nicknameMatch.size)
        assertEquals("@anshika_official", nicknameMatch.first().second)

        val exactHandleMatch = InstagramTargetResolver.resolveAccountCandidates("@rahul_verma", aliases)
        assertEquals(1, exactHandleMatch.size)
        assertEquals("@rahul_verma", exactHandleMatch.first().second)

        // Ambiguous "rahul" must return both candidates rather than picking one silently
        val ambiguous = InstagramTargetResolver.resolveAccountCandidates("rahul", aliases)
        assertEquals(2, ambiguous.size)
    }

    @Test
    fun voiceLockSecurityEngine_gatesSensitiveInstagramActionsAndUnverifiedSpeakers() {
        val nextReelCmd = NexusIntentParser.parse("Next reel") as NexusCommand.InstagramControl
        val readDmCmd = NexusIntentParser.parse("Instagram chat messages padho") as NexusCommand.InstagramControl
        val archiveCmd = NexusIntentParser.parse("Instagram archive kholo") as NexusCommand.InstagramControl
        val unfollowCmd = NexusIntentParser.parse("Unfollow @someone on Instagram") as NexusCommand.InstagramControl

        // Non-sensitive action passes Layer 5 without device biometric/PIN step-up
        val nonSensitiveGate = VoiceLockSecurityEngine.evaluatePostParseSecurity(
            command = nextReelCmd,
            asrConfidence = 0.85f,
            fromVoice = true,
            preLayers = emptyList(),
            speakerSimilarity = 0.90f,
            antiSpoof = null,
            stepUpVerified = false,
            deviceScreenLockAvailable = true
        )
        assertTrue(nonSensitiveGate.authorized)
        assertFalse(nonSensitiveGate.requiresDeviceStepUp)

        // Sensitive actions require device step-up when lock is available and not yet verified
        listOf(readDmCmd, archiveCmd, unfollowCmd).forEach { sensitiveCmd ->
            val decision = VoiceLockSecurityEngine.evaluatePostParseSecurity(
                command = sensitiveCmd,
                asrConfidence = 0.88f,
                fromVoice = true,
                preLayers = emptyList(),
                speakerSimilarity = 0.90f,
                antiSpoof = null,
                stepUpVerified = false,
                deviceScreenLockAvailable = true
            )
            assertFalse(decision.authorized)
            assertTrue(decision.requiresDeviceStepUp)
            assertEquals(VoiceLockSecurityLayer.LAYER_5_STEP_UP_AUTH, decision.failedLayer)

            // Same command succeeds once device biometric/PIN step-up is verified
            val verifiedDecision = VoiceLockSecurityEngine.evaluatePostParseSecurity(
                command = sensitiveCmd,
                asrConfidence = 0.88f,
                fromVoice = true,
                preLayers = emptyList(),
                speakerSimilarity = 0.90f,
                antiSpoof = null,
                stepUpVerified = true,
                deviceScreenLockAvailable = true
            )
            assertTrue(verifiedDecision.authorized)
        }

        // Pre-parse Layer 1 rejects impostor voice even before Instagram command runs
        val enrolled = OwnerVoiceProfile(
            featureVector = floatArrayOf(1f, 0f, 0f, 0f),
            sampleCount = 4,
            updatedAtMillis = 1L,
            calibratedThreshold = 0.78f
        )
        val impostorCapture = AcousticCaptureResult(
            featureVector = floatArrayOf(0f, 1f, 0f, 0f),
            peakRmsDb = -16f,
            voicedFrameCount = 12,
            errorMessage = null,
            antiSpoof = AntiSpoofAssessment(
                livenessScore = 0.85f,
                replayRisk = 0.10f,
                syntheticRisk = 0.10f,
                snrDb = 24f,
                passed = true,
                flags = emptyList(),
                summary = "Live speech"
            )
        )
        val impostorDecision = VoiceLockSecurityEngine.evaluatePreParseSecurity(
            voiceLockEnabled = true,
            enrolledProfile = enrolled,
            liveCapture = impostorCapture,
            asrConfidence = 0.95f,
            preset = VoiceLockPreset.BALANCED,
            configuredThreshold = 0.78f,
            sessionAlreadyVerified = false,
            fromVoice = true,
            language = DetectedLanguage.ENGLISH
        )
        assertFalse(impostorDecision.authorized)
        assertEquals(VoiceLockSecurityLayer.LAYER_1_SPEAKER_IDENTITY, impostorDecision.failedLayer)
    }
}
