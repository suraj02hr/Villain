package com.example

import com.example.ai.ConversationContextSnapshot
import com.example.context.AmbiguityStatus
import com.example.context.CommandRiskLevel
import com.example.context.ContextualActionType
import com.example.context.NexusContextManager
import com.example.context.ScreenContextSnapshot
import com.example.instagram.InstagramAction
import com.example.voice.DesiredToggleState
import com.example.voice.DetectedLanguage
import com.example.voice.NexusCommand
import com.example.voice.NexusCommandCache
import com.example.voice.NexusIntentParser
import com.example.voice.OfflineVoiceCommandParser
import com.example.voice.SystemControlTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusContextEngineUnitTest {

    @Test
    fun simpleCommands_produceValidStructuredMetadata() {
        val openIg = NexusIntentParser.analyze("Open Instagram")
        assertTrue(openIg.command is NexusCommand.OpenApp)
        assertEquals("OPEN_APP", openIg.structured?.intent)
        assertEquals(AmbiguityStatus.CLEAR, openIg.ambiguityStatus)
        assertEquals(CommandRiskLevel.LOW, openIg.riskLevel)

        val callPapa = NexusIntentParser.analyze("Call Papa Jii")
        assertTrue(callPapa.command is NexusCommand.CallContact)
        assertEquals("CALL_CONTACT", callPapa.structured?.intent)
        assertEquals("papa jii", callPapa.structured?.targetEntity?.lowercase())
        assertEquals(CommandRiskLevel.MEDIUM, callPapa.riskLevel)
        assertTrue(callPapa.structured?.requiredPermissions?.contains("CALL_PHONE") == true)

        val webSearch = NexusIntentParser.analyze("Search for CBSE Class 10")
        assertTrue(webSearch.command is NexusCommand.GoogleSearch)
        assertEquals("WEB_SEARCH", webSearch.structured?.intent)
        assertEquals("cbse class 10", webSearch.structured?.inputText?.lowercase())
        assertEquals(AmbiguityStatus.CLEAR, webSearch.ambiguityStatus)
    }

    @Test
    fun scenarioA_instagramMultiTurnConversation_resolvesEachStep() {
        var fakeTime = 10_000L
        val manager = NexusContextManager(clock = { fakeTime })

        // 1. "Open Instagram"
        val step1 = NexusIntentParser.analyze("Open Instagram", context = manager.snapshot())
        assertTrue(step1.command is NexusCommand.OpenApp)
        assertEquals("instagram", (step1.command as NexusCommand.OpenApp).appQuery.lowercase())
        manager.recordExecution(
            sanitizedCommandText = "Open Instagram",
            intentName = step1.structured?.intent ?: "OPEN_APP",
            targetApp = "Instagram",
            targetEntity = "Instagram",
            screenSection = "Feed",
            success = true,
            resultTitle = "Opened Instagram",
            confidence = step1.confidence
        )

        // 2. "Go to Reels"
        fakeTime += 2_000L
        val step2 = NexusIntentParser.analyze("Go to Reels", context = manager.snapshot())
        val reelsCmd = step2.command as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_REELS, reelsCmd.action)
        manager.recordExecution(
            sanitizedCommandText = "Go to Reels",
            intentName = step2.structured?.intent ?: "INSTAGRAM_CONTROL",
            targetApp = "Instagram",
            targetEntity = "Reels",
            screenSection = "REEL",
            instagramContext = "REEL",
            success = true,
            resultTitle = "Opened Instagram Reels",
            confidence = step2.confidence
        )

        // 3. "Next one"
        fakeTime += 2_000L
        val step3 = NexusIntentParser.analyze("Next one", context = manager.snapshot())
        val nextReel = step3.command as NexusCommand.InstagramControl
        assertEquals(InstagramAction.NEXT_REEL, nextReel.action)
        assertTrue(step3.structured?.resolvedFromContext == true)
        manager.recordExecution(
            sanitizedCommandText = "Next one",
            intentName = step3.structured?.intent ?: "INSTAGRAM_CONTROL",
            targetApp = "Instagram",
            targetEntity = "rahul_creator",
            screenSection = "REEL",
            instagramContext = "REEL",
            success = true,
            resultTitle = "Next Reel",
            confidence = step3.confidence
        )

        // 4. "Like this"
        fakeTime += 1_500L
        val step4 = NexusIntentParser.analyze("Like this", context = manager.snapshot())
        val likeReel = step4.command as NexusCommand.InstagramControl
        assertEquals(InstagramAction.LIKE_REEL, likeReel.action)
        assertTrue(step4.structured?.resolvedFromContext == true)
        manager.recordExecution(
            sanitizedCommandText = "Like this",
            intentName = step4.structured?.intent ?: "INSTAGRAM_CONTROL",
            targetApp = "Instagram",
            targetEntity = "rahul_creator",
            screenSection = "REEL",
            instagramContext = "REEL",
            success = true,
            resultTitle = "Liked Reel",
            confidence = step4.confidence
        )

        // 5. "Open his profile"
        fakeTime += 1_500L
        val step5 = NexusIntentParser.analyze("Open his profile", context = manager.snapshot())
        assertTrue(step5.command is NexusCommand.InstagramControl)
        val profileCmd = step5.command as NexusCommand.InstagramControl
        assertEquals(InstagramAction.OPEN_CREATOR_PROFILE, profileCmd.action)
        assertEquals("rahul_creator", profileCmd.targetQuery)
        assertTrue(step5.structured?.resolvedFromContext == true)
        manager.recordExecution(
            sanitizedCommandText = "Open his profile",
            intentName = step5.structured?.intent ?: "INSTAGRAM_CONTROL",
            targetApp = "Instagram",
            targetEntity = "rahul_creator",
            screenSection = "Profile",
            instagramContext = "PROFILE",
            success = true,
            resultTitle = "Opened Creator Profile",
            confidence = step5.confidence
        )

        // 6. "Go back"
        fakeTime += 1_500L
        val step6 = NexusIntentParser.analyze("Go back", context = manager.snapshot())
        val backCmd = step6.command as NexusCommand.InstagramControl
        assertEquals(InstagramAction.NAVIGATE_BACK, backCmd.action)
        assertEquals("Instagram", step6.structured?.targetApp)
        assertTrue(step6.structured?.resolvedFromContext == true)

        // 7. "Find his latest post"
        fakeTime += 1_500L
        val step7 = NexusIntentParser.analyze("Find his latest post", context = manager.snapshot())
        val latestPost = step7.command as NexusCommand.ContextualAction
        assertEquals(ContextualActionType.OPEN_LATEST_POST, latestPost.action)
        assertEquals("rahul_creator", latestPost.targetEntity)
        assertTrue(step7.structured?.resolvedFromContext == true)
    }

    @Test
    fun scenarioB_whatsappMultiTurnConversation_resolvesPronounsAndContactSwitch() {
        var fakeTime = 20_000L
        val manager = NexusContextManager(clock = { fakeTime })

        // 1. "Open WhatsApp"
        val step1 = NexusIntentParser.analyze("Open WhatsApp", context = manager.snapshot())
        assertTrue(step1.command is NexusCommand.OpenApp)
        manager.recordExecution(
            sanitizedCommandText = "Open WhatsApp",
            intentName = step1.structured?.intent ?: "OPEN_APP",
            targetApp = "WhatsApp",
            targetEntity = "WhatsApp",
            screenSection = "Chats",
            success = true,
            resultTitle = "Opened WhatsApp",
            confidence = step1.confidence
        )

        // 2. "Open Papa's chat"
        fakeTime += 2_000L
        val step2 = NexusIntentParser.analyze("Open Papa's chat", context = manager.snapshot())
        val openChat = step2.command as NexusCommand.ContextualAction
        assertEquals(ContextualActionType.OPEN_CHAT, openChat.action)
        assertEquals("WhatsApp", openChat.targetApp)
        assertEquals("papa", openChat.targetEntity?.lowercase())
        manager.recordExecution(
            sanitizedCommandText = "Open Papa's chat",
            intentName = step2.structured?.intent ?: "CONTEXTUAL_ACTION",
            targetApp = "WhatsApp",
            targetEntity = "Papa",
            screenSection = "Chat",
            contactName = "Papa",
            success = true,
            resultTitle = "Opened Papa chat",
            confidence = step2.confidence
        )

        // 3. "Send him that I'm coming home"
        fakeTime += 2_000L
        val step3 = NexusIntentParser.analyze("Send him that I'm coming home", context = manager.snapshot())
        val msgCmd = step3.command as NexusCommand.WhatsAppMessage
        assertEquals("whatsapp", msgCmd.platform)
        assertEquals("Papa", msgCmd.recipientQuery)
        assertEquals("I'm coming home", msgCmd.messageBody)
        assertTrue(step3.structured?.resolvedFromContext == true)
        manager.recordExecution(
            sanitizedCommandText = "Send him that I'm coming home",
            intentName = step3.structured?.intent ?: "SEND_MESSAGE",
            targetApp = "WhatsApp",
            targetEntity = "Papa",
            screenSection = "Chat",
            contactName = "Papa",
            success = true,
            resultTitle = "Sent message to Papa",
            confidence = step3.confidence
        )

        // 4. "Now open Mom's chat"
        fakeTime += 2_000L
        val step4 = NexusIntentParser.analyze("Now open Mom's chat", context = manager.snapshot())
        val switchChat = step4.command as NexusCommand.ContextualAction
        assertEquals(ContextualActionType.OPEN_CHAT, switchChat.action)
        assertEquals("WhatsApp", switchChat.targetApp)
        assertEquals("mom", switchChat.targetEntity?.lowercase())
    }

    @Test
    fun scenarioC_browserMultiTurnConversation_resolvesResultsBackAndAnotherSite() {
        var fakeTime = 30_000L
        val manager = NexusContextManager(clock = { fakeTime })

        // 1. "Search for CBSE Class 10"
        val step1 = NexusIntentParser.analyze("Search for CBSE Class 10", context = manager.snapshot())
        val search = step1.command as NexusCommand.GoogleSearch
        assertEquals("cbse class 10", search.query.lowercase())
        manager.recordExecution(
            sanitizedCommandText = "Search for CBSE Class 10",
            intentName = step1.structured?.intent ?: "WEB_SEARCH",
            targetApp = "Browser",
            targetEntity = "CBSE Class 10",
            screenSection = "Search Results",
            searchQuery = "CBSE Class 10",
            success = true,
            resultTitle = "Web Search: CBSE Class 10",
            confidence = step1.confidence
        )

        // 2. "Open the first result"
        fakeTime += 2_000L
        val step2 = NexusIntentParser.analyze("Open the first result", context = manager.snapshot())
        val firstResult = step2.command as NexusCommand.ContextualAction
        assertEquals(ContextualActionType.OPEN_FIRST_RESULT, firstResult.action)
        assertEquals("CBSE Class 10", firstResult.inputText)
        assertTrue(step2.structured?.resolvedFromContext == true)
        manager.recordExecution(
            sanitizedCommandText = "Open the first result",
            intentName = step2.structured?.intent ?: "CONTEXTUAL_ACTION",
            targetApp = "Browser",
            targetEntity = "CBSE Class 10",
            screenSection = "Web Page",
            searchQuery = "CBSE Class 10",
            success = true,
            resultTitle = "Opened First Result",
            confidence = step2.confidence
        )

        // 3. "Go back"
        fakeTime += 2_000L
        val step3 = NexusIntentParser.analyze("Go back", context = manager.snapshot())
        val back = step3.command as NexusCommand.ContextualAction
        assertEquals(ContextualActionType.NAVIGATE_BACK, back.action)
        assertEquals("Browser", back.targetApp)

        // 4. "Find another website"
        fakeTime += 2_000L
        val step4 = NexusIntentParser.analyze("Find another website", context = manager.snapshot())
        val anotherSite = step4.command as NexusCommand.ContextualAction
        assertEquals(ContextualActionType.FIND_ANOTHER_RESULT, anotherSite.action)
        assertEquals("CBSE Class 10", anotherSite.inputText)
        assertTrue(step4.structured?.resolvedFromContext == true)
    }

    @Test
    fun scenarioD_phoneSettingsConversation_resolvesBluetoothAndBrightness() {
        var fakeTime = 40_000L
        val manager = NexusContextManager(clock = { fakeTime })

        // 1. "Open Bluetooth"
        val step1 = NexusIntentParser.analyze("Open Bluetooth", context = manager.snapshot())
        val bt = step1.command as NexusCommand.SystemControl
        assertEquals(SystemControlTarget.BLUETOOTH, bt.target)
        manager.recordExecution(
            sanitizedCommandText = "Open Bluetooth",
            intentName = step1.structured?.intent ?: "SYSTEM_CONTROL",
            targetApp = "Settings",
            targetEntity = "Bluetooth",
            screenSection = "Bluetooth",
            success = true,
            resultTitle = "Bluetooth",
            confidence = step1.confidence
        )

        // 2. "Turn it on"
        fakeTime += 1_500L
        val step2 = NexusIntentParser.analyze("Turn it on", context = manager.snapshot())
        val btOn = step2.command as NexusCommand.SystemControl
        assertEquals(SystemControlTarget.BLUETOOTH, btOn.target)
        assertEquals(DesiredToggleState.ON, btOn.state)
        assertTrue(step2.structured?.resolvedFromContext == true)

        // 3. "Now increase brightness"
        fakeTime += 1_500L
        val step3 = NexusIntentParser.analyze("Now increase brightness", context = manager.snapshot())
        val brightnessUp = step3.command as NexusCommand.SystemControl
        assertEquals(SystemControlTarget.BRIGHTNESS, brightnessUp.target)
        assertEquals(DesiredToggleState.ON, brightnessUp.state)
    }

    @Test
    fun naturalHindiAndHinglishCommands_parseCleanlyWithoutRigidPhrasing() {
        val brightUp = NexusIntentParser.parse("Phone ki brightness badha do") as NexusCommand.SystemControl
        assertEquals(SystemControlTarget.BRIGHTNESS, brightUp.target)
        assertEquals(DesiredToggleState.ON, brightUp.state)
        assertEquals(DetectedLanguage.HINGLISH, brightUp.language)

        val volDown = NexusIntentParser.parse("Thoda volume kam karo") as NexusCommand.SystemControl
        assertEquals(SystemControlTarget.VOLUME_DOWN, volDown.target)

        val igSearch = NexusIntentParser.parse("Instagram pe Rahul ko search karo") as NexusCommand.InstagramControl
        assertEquals(InstagramAction.SEARCH_QUERY, igSearch.action)
        assertEquals("rahul", igSearch.targetQuery)

        val igCtx = ConversationContextSnapshot(
            lastAppName = "Instagram",
            lastInstagramContext = "REEL"
        )
        val iskoLike = NexusIntentParser.analyze("Isko like kar do", context = igCtx)
        assertEquals(InstagramAction.LIKE_REEL, (iskoLike.command as NexusCommand.InstagramControl).action)

        val papaMsg = NexusIntentParser.parse("Papa ko message bhej do") as NexusCommand.MessageDraftNeeded
        assertEquals("papa", papaMsg.recipientQuery.lowercase())

        val alarm = NexusIntentParser.parse("Kal subah 6 baje alarm laga do") as NexusCommand.SetAlarmOrTimer
        assertEquals(6, alarm.hour)
        assertEquals(0, alarm.minute)
        assertTrue(alarm.label.contains("Tomorrow", ignoreCase = true))
    }

    @Test
    fun pronounAndReferenceResolution_coversAgainContinuePreviousAndUnhe() {
        val ctx = ConversationContextSnapshot(
            lastCommandText = "Next reel",
            lastAppName = "Instagram",
            lastContactName = "Ananya",
            currentScreenSection = "REEL",
            lastInstagramContext = "REEL"
        )

        val again = NexusIntentParser.analyze("Again", context = ctx)
        assertEquals(ContextualActionType.REPEAT_LAST_TASK, (again.command as NexusCommand.ContextualAction).action)
        assertTrue(again.structured?.resolvedFromContext == true)

        val cont = NexusIntentParser.analyze("Continue", context = ctx)
        assertEquals(ContextualActionType.CONTINUE_TASK, (cont.command as NexusCommand.ContextualAction).action)

        val prev = NexusIntentParser.analyze("Previous one", context = ctx)
        assertEquals(InstagramAction.PREVIOUS_REEL, (prev.command as NexusCommand.InstagramControl).action)

        val sendHer = NexusIntentParser.analyze("Send her hello", context = ctx)
        val msg = sendHer.command as NexusCommand.WhatsAppMessage
        assertEquals("Ananya", msg.recipientQuery)
        assertEquals("hello", msg.messageBody)
    }

    @Test
    fun midTaskAppSwitching_avoidsStaleContextBleed() {
        var fakeTime = 50_000L
        val manager = NexusContextManager(clock = { fakeTime })

        // Start in Instagram Reels
        manager.recordExecution(
            sanitizedCommandText = "Go to Reels",
            intentName = "INSTAGRAM_CONTROL",
            targetApp = "Instagram",
            targetEntity = "tech_creator",
            screenSection = "REEL",
            instagramContext = "REEL",
            success = true,
            resultTitle = "Instagram Reels",
            confidence = 0.96f
        )

        // Switch mid-task to WhatsApp chat
        fakeTime += 2_000L
        val switchWa = NexusIntentParser.analyze("Open WhatsApp", context = manager.snapshot())
        assertTrue(switchWa.command is NexusCommand.OpenApp)
        manager.recordExecution(
            sanitizedCommandText = "Open WhatsApp",
            intentName = "OPEN_APP",
            targetApp = "WhatsApp",
            targetEntity = "WhatsApp",
            screenSection = "Chats",
            success = true,
            resultTitle = "Opened WhatsApp",
            confidence = switchWa.confidence
        )

        // "Now open Mom's chat" must target WhatsApp, NOT leak Instagram
        fakeTime += 1_500L
        val momChat = NexusIntentParser.analyze("Now open Mom's chat", context = manager.snapshot())
        val chatCmd = momChat.command as NexusCommand.ContextualAction
        assertEquals(ContextualActionType.OPEN_CHAT, chatCmd.action)
        assertEquals("WhatsApp", chatCmd.targetApp)
        assertEquals("mom", chatCmd.targetEntity?.lowercase())

        // Switch to Bluetooth settings mid-task
        fakeTime += 1_500L
        manager.recordExecution(
            sanitizedCommandText = "Open Bluetooth",
            intentName = "SYSTEM_CONTROL",
            targetApp = "Settings",
            targetEntity = "Bluetooth",
            screenSection = "Bluetooth",
            success = true,
            resultTitle = "Bluetooth",
            confidence = 0.95f
        )
        val snap = manager.snapshot()
        assertEquals("Settings", snap.lastAppName)

        // "Turn it on" targets Bluetooth cleanly without leaking Instagram/WhatsApp
        val turnItOn = NexusIntentParser.analyze("Turn it on", context = snap)
        val btEnable = turnItOn.command as NexusCommand.SystemControl
        assertEquals(SystemControlTarget.BLUETOOTH, btEnable.target)
        assertEquals(DesiredToggleState.ON, btEnable.state)
    }

    @Test
    fun missingContext_returnsClarificationNeededInsteadOfGuessing() {
        val empty = ConversationContextSnapshot()

        val listOfAmbiguous = listOf(
            "Open his profile",
            "Find his latest post",
            "Turn it on",
            "Open the first result",
            "Find another website",
            "Like this",
            "Next one",
            "Send him hello",
            "Again"
        )

        listOfAmbiguous.forEach { utterance ->
            val result = NexusIntentParser.analyze(utterance, context = empty)
            assertTrue(
                "Expected ClarificationNeeded for '$utterance' without context, got ${result.command}",
                result.command is NexusCommand.ClarificationNeeded
            )
            assertEquals(AmbiguityStatus.MISSING_REFERENCE, result.ambiguityStatus)
        }

        // Global Android system Back remains usable standalone even without prior app context
        val standaloneBack = NexusIntentParser.analyze("Go back", context = empty)
        assertTrue(standaloneBack.command is NexusCommand.SystemControl)
        assertEquals(SystemControlTarget.NAV_BACK, (standaloneBack.command as NexusCommand.SystemControl).target)
    }

    @Test
    fun ambiguousTargets_flaggedSafely() {
        val callSomeone = NexusIntentParser.analyze("Call someone")
        assertTrue(
            callSomeone.command is NexusCommand.ClarificationNeeded ||
                callSomeone.command is NexusCommand.Unknown
        )

        val offlineParsed = OfflineVoiceCommandParser.parse(
            rawInput = "Turn it on",
            asrConfidence = 0.92f,
            context = ConversationContextSnapshot()
        )
        assertEquals(AmbiguityStatus.MISSING_REFERENCE, offlineParsed.ambiguityStatus)
        assertTrue(offlineParsed.command is NexusCommand.ClarificationNeeded)
    }

    @Test
    fun offlineFallback_parsesLocallyWithStructuredMetadataWhenInternetUnavailable() {
        val ctx = ConversationContextSnapshot(
            lastAppName = "WhatsApp",
            lastContactName = "Papa",
            currentScreenSection = "Chat"
        )
        val parsed = OfflineVoiceCommandParser.parse(
            rawInput = "Send him that I reached safely",
            asrConfidence = 0.95f,
            context = ctx
        )
        assertTrue(parsed.command is NexusCommand.WhatsAppMessage)
        val msg = parsed.command as NexusCommand.WhatsAppMessage
        assertEquals("Papa", msg.recipientQuery)
        assertEquals("I reached safely", msg.messageBody)
        assertTrue(parsed.structured?.resolvedFromContext == true)
        assertEquals(AmbiguityStatus.CLEAR, parsed.ambiguityStatus)
        assertEquals(CommandRiskLevel.MEDIUM, parsed.structured?.riskLevel)
    }

    @Test
    fun voiceLockSessionIsolation_andTtlExpiry_andRingBufferCap() {
        var fakeTime = 1_000L
        val manager = NexusContextManager(
            ttlMillis = 180_000L,
            clock = { fakeTime }
        )

        val sessionBefore = manager.snapshot().voiceLockSessionId

        // Push 8 turns to confirm max 6 ring-buffer cap
        repeat(8) { idx ->
            fakeTime += 1_000L
            manager.recordExecution(
                sanitizedCommandText = "Command $idx",
                intentName = "OPEN_APP",
                targetApp = "Instagram",
                targetEntity = "Contact$idx",
                contactName = "Contact$idx",
                screenSection = "Feed",
                success = true,
                resultTitle = "Done $idx",
                confidence = 0.95f
            )
        }
        val activeSnapshot = manager.snapshot()
        assertEquals(NexusContextManager.MAX_RECENT_TURNS, manager.getRecentTurns().size)
        assertEquals("Contact7", activeSnapshot.lastContactName)
        assertEquals("Command 2", manager.getRecentTurns().first().commandText)

        // Advance past 3-min TTL -> snapshot expires cleanly
        fakeTime += 181_000L
        val expired = manager.snapshot()
        assertNull(expired.lastAppName)
        assertNull(expired.lastContactName)
        assertTrue(manager.getRecentTurns().isEmpty())

        // Re-populate then test VoiceLock unauthorized reset
        fakeTime += 1_000L
        manager.recordExecution(
            sanitizedCommandText = "Open Papa's chat",
            intentName = "CONTEXTUAL_ACTION",
            targetApp = "WhatsApp",
            targetEntity = "Papa",
            contactName = "Papa",
            success = true,
            resultTitle = "Opened Papa",
            confidence = 0.95f
        )
        assertEquals("Papa", manager.snapshot().lastContactName)

        manager.resetOnSecurityBoundary("Unauthorized VoiceLock attempt")
        val afterSecurityReset = manager.snapshot()
        assertNull(afterSecurityReset.lastAppName)
        assertNull(afterSecurityReset.lastContactName)
        assertTrue(manager.getRecentTurns().isEmpty())
        assertNotEquals(sessionBefore, afterSecurityReset.voiceLockSessionId)
    }

    @Test
    fun accessibilityDisabledFallback_keepsConversationContextWithoutScreenTree() {
        var fakeTime = 5_000L
        val manager = NexusContextManager(clock = { fakeTime })

        // Accessibility disabled -> empty screen snapshot
        manager.updateFromAccessibility(ScreenContextSnapshot(fromAccessibility = false))
        manager.recordExecution(
            sanitizedCommandText = "Search for CBSE Class 10",
            intentName = "WEB_SEARCH",
            targetApp = "Browser",
            targetEntity = "CBSE Class 10",
            searchQuery = "CBSE Class 10",
            screenSection = "Search Results",
            success = true,
            resultTitle = "Search",
            confidence = 0.95f
        )

        val dash = manager.buildDashboardState(
            listeningStatus = "Idle",
            voiceLockStatus = "Enforced",
            processingStatus = "Executed",
            isInternetAvailable = false,
            accessibilityActive = false
        )
        assertFalse(dash.accessibilityActive)
        assertEquals("Browser", dash.currentApp)
        assertEquals("Search Results", dash.currentSection)

        val followUp = NexusIntentParser.analyze("Open the first result", context = manager.snapshot())
        assertEquals(ContextualActionType.OPEN_FIRST_RESULT, (followUp.command as NexusCommand.ContextualAction).action)
    }

    @Test
    fun commandCache_skipsContextDependentUtterances() {
        val cache = NexusCommandCache()
        val igReelsCtx = ConversationContextSnapshot(lastAppName = "Instagram", lastInstagramContext = "REEL")
        val waCtx = ConversationContextSnapshot(lastAppName = "WhatsApp", lastContactName = "Papa")

        val igLike = NexusIntentParser.analyze("Like this", context = igReelsCtx)
        assertTrue(igLike.isContextDependent)
        cache.put("Like this", "Nexus", igLike)
        assertNull("Context-dependent command should not be cached globally", cache.get("Like this", "Nexus"))

        val simple = NexusIntentParser.analyze("Open Instagram", context = waCtx)
        assertFalse(simple.isContextDependent)
        cache.put("Open Instagram", "Nexus", simple)
        assertNotNull(cache.get("Open Instagram", "Nexus"))
        assertEquals(simple.command, cache.get("Open Instagram", "Nexus")?.command)
    }

    @Test
    fun multiTurnAndMultilingualAccuracyAndLatencyBenchmark() {
        val igCtx = ConversationContextSnapshot(
            lastAppName = "Instagram",
            currentScreenSection = "REEL",
            lastInstagramContext = "REEL",
            lastContactName = "creator_arjun",
            lastCommandText = "Next reel"
        )
        val waCtx = ConversationContextSnapshot(
            lastAppName = "WhatsApp",
            currentScreenSection = "Chat",
            lastContactName = "Papa",
            lastCommandText = "Open Papa's chat"
        )
        val browserCtx = ConversationContextSnapshot(
            lastAppName = "Browser",
            currentScreenSection = "Search Results",
            lastQuery = "CBSE Class 10",
            lastCommandText = "Search for CBSE Class 10"
        )
        val btCtx = ConversationContextSnapshot(
            lastAppName = "Settings",
            currentScreenSection = "Bluetooth",
            selectedEntity = "Bluetooth",
            lastCommandText = "Open Bluetooth"
        )

        val benchmarkCases = listOf(
            "Open Instagram" to ConversationContextSnapshot(),
            "Go to Reels" to igCtx,
            "Next one" to igCtx,
            "Like this" to igCtx,
            "Open his profile" to igCtx,
            "Find his latest post" to igCtx,
            "Go back" to igCtx,
            "Instagram pe Rahul ko search karo" to ConversationContextSnapshot(),
            "Isko like kar do" to igCtx,
            "Previous one" to igCtx,
            "Open WhatsApp" to ConversationContextSnapshot(),
            "Open Papa's chat" to waCtx,
            "Send him that I'm coming home" to waCtx,
            "Now open Mom's chat" to waCtx,
            "Papa ko message bhej do" to waCtx,
            "Search for CBSE Class 10" to ConversationContextSnapshot(),
            "Open the first result" to browserCtx,
            "Go back" to browserCtx,
            "Find another website" to browserCtx,
            "Open Bluetooth" to ConversationContextSnapshot(),
            "Turn it on" to btCtx,
            "Now increase brightness" to btCtx,
            "Phone ki brightness badha do" to ConversationContextSnapshot(),
            "Thoda volume kam karo" to ConversationContextSnapshot(),
            "Kal subah 6 baje alarm laga do" to ConversationContextSnapshot(),
            "Call Papa Jii" to ConversationContextSnapshot(),
            "Again" to igCtx,
            "Continue" to igCtx,
            "Open creator profile" to igCtx,
            "Turn off wifi" to ConversationContextSnapshot()
        )

        // Warmup JVM JIT
        repeat(50) {
            NexusIntentParser.analyze("Open Instagram", context = igCtx)
        }

        val startNs = System.nanoTime()
        var matched = 0
        benchmarkCases.forEach { (phrase, ctx) ->
            val analysis = NexusIntentParser.analyze(phrase, context = ctx)
            if (analysis.command !is NexusCommand.Unknown &&
                analysis.command !is NexusCommand.ClarificationNeeded
            ) {
                matched++
            }
        }
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        val avgMs = elapsedMs / benchmarkCases.size
        val accuracy = matched.toDouble() / benchmarkCases.size

        assertTrue("Expected >= 95% accuracy, got ${accuracy * 100}%", accuracy >= 0.95)
        assertTrue("Expected < 3.0ms avg latency, got ${avgMs}ms", avgMs < 3.0)
    }
}
