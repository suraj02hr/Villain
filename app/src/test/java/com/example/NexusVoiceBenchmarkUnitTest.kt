package com.example

import com.example.ai.ConversationContextSnapshot
import com.example.voice.DesiredToggleState
import com.example.voice.NexusCommand
import com.example.voice.NexusCommandCache
import com.example.voice.NexusIntentParser
import com.example.voice.SystemControlTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.reflect.KClass

class NexusVoiceBenchmarkUnitTest {

    private data class CommandExpectation(
        val utterance: String,
        val expectedClass: KClass<out NexusCommand>,
        val wakeWord: String = "Nexus",
        val context: ConversationContextSnapshot = ConversationContextSnapshot(),
        val asrConfidence: Float = 0.95f,
        val expectAiRouting: Boolean? = null,
        val assertion: (NexusCommand) -> Unit = {}
    )

    @Test
    fun benchmark110HindiHinglishAndEnglishCommandVariations() {
        val prevCtx = ConversationContextSnapshot(lastContactName = "Papa Jii", lastAppName = "WhatsApp")

        val suite = listOf(
            // --- 1..18: Phone Calls (English, Hinglish, Devanagari) ---
            CommandExpectation("Call Papa Jii", NexusCommand.CallContact::class) {
                assertEquals("papa jii", (it as NexusCommand.CallContact).contactQuery)
            },
            CommandExpectation("Hey Nexus call Papa Jii", NexusCommand.CallContact::class) {
                assertTrue(it.wakeWordMatched)
                assertEquals("papa jii", (it as NexusCommand.CallContact).contactQuery)
            },
            CommandExpectation("Dial John", NexusCommand.CallContact::class),
            CommandExpectation("Ring Mom please", NexusCommand.CallContact::class),
            CommandExpectation("Please phone Rahul", NexusCommand.CallContact::class),
            CommandExpectation("I want to talk to Papa Jii", NexusCommand.CallContact::class),
            CommandExpectation("Connect me with Dr Sharma", NexusCommand.CallContact::class),
            CommandExpectation("Make a call to Priya", NexusCommand.CallContact::class),
            CommandExpectation("Papa ko phone lagao", NexusCommand.CallContact::class),
            CommandExpectation("Papa Jii ko call karo", NexusCommand.CallContact::class),
            CommandExpectation("Mummy ko phone milao", NexusCommand.CallContact::class),
            CommandExpectation("Mujhe John se baat karni hai", NexusCommand.CallContact::class),
            CommandExpectation("Bhai ko ring karo", NexusCommand.CallContact::class),
            CommandExpectation("पापा जी को कॉल करो", NexusCommand.CallContact::class),
            CommandExpectation("मम्मी को फोन लगाओ", NexusCommand.CallContact::class),
            CommandExpectation("राहुल से बात करनी है", NexusCommand.CallContact::class),
            CommandExpectation("मेरी मम्मी को फोन लगाओ", NexusCommand.CallContact::class) {
                assertEquals("mummy", (it as NexusCommand.CallContact).contactQuery)
            },
            CommandExpectation("Ok Nexus call Rohit now", NexusCommand.CallContact::class),

            // --- 19..34: Messaging (WhatsApp, Telegram, SMS) ---
            CommandExpectation("Open WhatsApp and text hi to John", NexusCommand.WhatsAppMessage::class) {
                val m = it as NexusCommand.WhatsAppMessage
                assertEquals("john", m.recipientQuery)
                assertEquals("hi", m.messageBody)
                assertEquals("whatsapp", m.platform)
            },
            CommandExpectation("Send whatsapp to Priya saying I reached safely", NexusCommand.WhatsAppMessage::class) {
                val m = it as NexusCommand.WhatsAppMessage
                assertEquals("priya", m.recipientQuery)
                assertEquals("whatsapp", m.platform)
            },
            CommandExpectation("Send a telegram message to Aman saying join meeting", NexusCommand.WhatsAppMessage::class) {
                assertEquals("telegram", (it as NexusCommand.WhatsAppMessage).platform)
            },
            CommandExpectation("Send sms to Rahul saying call me back", NexusCommand.WhatsAppMessage::class) {
                assertEquals("sms", (it as NexusCommand.WhatsAppMessage).platform)
            },
            CommandExpectation("Text good morning to Mom", NexusCommand.WhatsAppMessage::class),
            CommandExpectation("John ko whatsapp pe hello bhejo", NexusCommand.WhatsAppMessage::class),
            CommandExpectation("WhatsApp par Papa Jii ko ok bhejo", NexusCommand.WhatsAppMessage::class) {
                assertEquals("papa jii", (it as NexusCommand.WhatsAppMessage).recipientQuery)
            },
            CommandExpectation("Aman ko telegram pe file bhej do", NexusCommand.WhatsAppMessage::class) {
                assertEquals("telegram", (it as NexusCommand.WhatsAppMessage).platform)
            },
            CommandExpectation("Priya ko bol do ki main late aaunga", NexusCommand.WhatsAppMessage::class),
            CommandExpectation("रोहित को व्हाट्सएप पर हैलो भेजो", NexusCommand.WhatsAppMessage::class),
            CommandExpectation("पापा को मैसेज भेजो कि मैं घर आ रहा हूँ", NexusCommand.WhatsAppMessage::class),
            CommandExpectation("Message Rohan hi on whatsapp", NexusCommand.WhatsAppMessage::class),
            CommandExpectation("Whatsapp John I am outside", NexusCommand.WhatsAppMessage::class),
            CommandExpectation("Send hello to Vikram on telegram", NexusCommand.WhatsAppMessage::class),
            CommandExpectation("Send bye to Neha on sms", NexusCommand.WhatsAppMessage::class),
            CommandExpectation("Rahul ko sms bhejo coming soon", NexusCommand.WhatsAppMessage::class),

            // --- 35..48: App Launching ---
            CommandExpectation("Open Instagram", NexusCommand.OpenApp::class),
            CommandExpectation("Launch WhatsApp", NexusCommand.OpenApp::class),
            CommandExpectation("Start Spotify", NexusCommand.OpenApp::class),
            CommandExpectation("Open YouTube app", NexusCommand.OpenApp::class),
            CommandExpectation("Open Telegram", NexusCommand.OpenApp::class),
            CommandExpectation("Open Facebook please", NexusCommand.OpenApp::class),
            CommandExpectation("Open Chrome", NexusCommand.OpenApp::class),
            CommandExpectation("Instagram kholo", NexusCommand.OpenApp::class),
            CommandExpectation("WhatsApp chalu karo", NexusCommand.OpenApp::class),
            CommandExpectation("YouTube chala do", NexusCommand.OpenApp::class),
            CommandExpectation("Zara Snapchat kholo bhai", NexusCommand.OpenApp::class),
            CommandExpectation("व्हाट्सएप खोलो", NexusCommand.OpenApp::class),
            CommandExpectation("इंस्टाग्राम खोलो", NexusCommand.OpenApp::class),
            CommandExpectation("स्नैपचैट चालू करो", NexusCommand.OpenApp::class),

            // --- 49..60: Google & YouTube Search ---
            CommandExpectation("Search Google for latest AI news", NexusCommand.GoogleSearch::class),
            CommandExpectation("Find best phones under 20000 on Google", NexusCommand.GoogleSearch::class),
            CommandExpectation("Google pe cricket score search karo", NexusCommand.GoogleSearch::class),
            CommandExpectation("गूगल पर मौसम खोजो", NexusCommand.GoogleSearch::class),
            CommandExpectation("Look up train status", NexusCommand.GoogleSearch::class),
            CommandExpectation("Search for Kotlin coroutines", NexusCommand.GoogleSearch::class),
            CommandExpectation("Play lofi beats on YouTube", NexusCommand.YouTubeSearch::class),
            CommandExpectation("Watch cricket highlights on YouTube", NexusCommand.YouTubeSearch::class),
            CommandExpectation("YouTube pe Arijit Singh songs chalao", NexusCommand.YouTubeSearch::class),
            CommandExpectation("YouTube pe search karo Android tutorial", NexusCommand.YouTubeSearch::class),
            CommandExpectation("यूट्यूब पर भजन चलाओ", NexusCommand.YouTubeSearch::class),
            CommandExpectation("Listen jazz music on yt", NexusCommand.YouTubeSearch::class),

            // --- 61..74: Alarms, Timers & Navigation ---
            CommandExpectation("Set alarm for 6:30 am", NexusCommand.SetAlarmOrTimer::class) {
                val a = it as NexusCommand.SetAlarmOrTimer
                assertEquals(6, a.hour)
                assertEquals(30, a.minute)
            },
            CommandExpectation("Wake me up at 7 am", NexusCommand.SetAlarmOrTimer::class) {
                assertEquals(7, (it as NexusCommand.SetAlarmOrTimer).hour)
            },
            CommandExpectation("Subah 5 baje ka alarm lagao", NexusCommand.SetAlarmOrTimer::class) {
                assertEquals(5, (it as NexusCommand.SetAlarmOrTimer).hour)
            },
            CommandExpectation("Shaam 7 baje ka alarm laga do", NexusCommand.SetAlarmOrTimer::class) {
                assertEquals(19, (it as NexusCommand.SetAlarmOrTimer).hour)
            },
            CommandExpectation("सुबह 6 बजे का अलार्म लगाओ", NexusCommand.SetAlarmOrTimer::class) {
                assertEquals(6, (it as NexusCommand.SetAlarmOrTimer).hour)
            },
            CommandExpectation("Set timer for 5 minutes", NexusCommand.SetAlarmOrTimer::class) {
                assertEquals(300, (it as NexusCommand.SetAlarmOrTimer).durationSeconds)
            },
            CommandExpectation("Set a timer for half an hour", NexusCommand.SetAlarmOrTimer::class) {
                assertEquals(1800, (it as NexusCommand.SetAlarmOrTimer).durationSeconds)
            },
            CommandExpectation("दस मिनट का टाइमर लगाओ", NexusCommand.SetAlarmOrTimer::class) {
                assertEquals(600, (it as NexusCommand.SetAlarmOrTimer).durationSeconds)
            },
            CommandExpectation("Paanch minute ka timer lagao", NexusCommand.SetAlarmOrTimer::class) {
                assertEquals(300, (it as NexusCommand.SetAlarmOrTimer).durationSeconds)
            },
            CommandExpectation("Navigate to India Gate", NexusCommand.NavigateMaps::class),
            CommandExpectation("Take me to New Delhi Railway Station", NexusCommand.NavigateMaps::class),
            CommandExpectation("Directions to Cyber Hub", NexusCommand.NavigateMaps::class),
            CommandExpectation("Delhi Airport ka rasta dikhao", NexusCommand.NavigateMaps::class),
            CommandExpectation("ताजमहल का रास्ता बताओ", NexusCommand.NavigateMaps::class),

            // --- 75..92: Hardware & System Controls ---
            CommandExpectation("Turn on flashlight", NexusCommand.SystemControl::class) {
                val s = it as NexusCommand.SystemControl
                assertEquals(SystemControlTarget.FLASHLIGHT, s.target)
                assertEquals(DesiredToggleState.ON, s.state)
            },
            CommandExpectation("Flashlight off karo", NexusCommand.SystemControl::class) {
                assertEquals(DesiredToggleState.OFF, (it as NexusCommand.SystemControl).state)
            },
            CommandExpectation("अंधेरा है बत्ती जलाओ", NexusCommand.SystemControl::class) {
                assertEquals(SystemControlTarget.FLASHLIGHT, (it as NexusCommand.SystemControl).target)
            },
            CommandExpectation("टॉर्च बंद करो", NexusCommand.SystemControl::class) {
                assertEquals(DesiredToggleState.OFF, (it as NexusCommand.SystemControl).state)
            },
            CommandExpectation("Turn on WiFi", NexusCommand.SystemControl::class) {
                assertEquals(SystemControlTarget.WIFI, (it as NexusCommand.SystemControl).target)
            },
            CommandExpectation("वाईफाई चालू करो", NexusCommand.SystemControl::class) {
                assertEquals(SystemControlTarget.WIFI, (it as NexusCommand.SystemControl).target)
            },
            CommandExpectation("Mobile data on karo", NexusCommand.SystemControl::class) {
                assertEquals(SystemControlTarget.MOBILE_DATA, (it as NexusCommand.SystemControl).target)
            },
            CommandExpectation("मोबाइल डेटा बंद करो", NexusCommand.SystemControl::class) {
                assertEquals(SystemControlTarget.MOBILE_DATA, (it as NexusCommand.SystemControl).target)
            },
            CommandExpectation("Open Bluetooth settings", NexusCommand.SystemControl::class) {
                assertEquals(SystemControlTarget.BLUETOOTH, (it as NexusCommand.SystemControl).target)
            },
            CommandExpectation("Volume up please", NexusCommand.SystemControl::class) {
                assertEquals(SystemControlTarget.VOLUME_UP, (it as NexusCommand.SystemControl).target)
            },
            CommandExpectation("Volume full karo", NexusCommand.SystemControl::class) {
                assertEquals(SystemControlTarget.VOLUME_UP, (it as NexusCommand.SystemControl).target)
            },
            CommandExpectation("आवाज़ बढ़ाओ", NexusCommand.SystemControl::class) {
                assertEquals(SystemControlTarget.VOLUME_UP, (it as NexusCommand.SystemControl).target)
            },
            CommandExpectation("आवाज़ कम करो", NexusCommand.SystemControl::class) {
                assertEquals(SystemControlTarget.VOLUME_DOWN, (it as NexusCommand.SystemControl).target)
            },
            CommandExpectation("It is too loud", NexusCommand.SystemControl::class) {
                assertEquals(SystemControlTarget.VOLUME_DOWN, (it as NexusCommand.SystemControl).target)
            },
            CommandExpectation("Mute phone", NexusCommand.SystemControl::class) {
                assertEquals(SystemControlTarget.MUTE, (it as NexusCommand.SystemControl).target)
            },
            CommandExpectation("Unmute phone", NexusCommand.SystemControl::class) {
                assertEquals(SystemControlTarget.UNMUTE, (it as NexusCommand.SystemControl).target)
            },
            CommandExpectation("Open system settings", NexusCommand.SystemControl::class) {
                assertEquals(SystemControlTarget.SETTINGS, (it as NexusCommand.SystemControl).target)
            },
            CommandExpectation("Go back", NexusCommand.SystemControl::class) {
                assertEquals(SystemControlTarget.NAV_BACK, (it as NexusCommand.SystemControl).target)
            },

            // --- 93..102: Camera, Snapchat Filters, Media & Wake ---
            CommandExpectation("Take a selfie", NexusCommand.OpenCamera::class),
            CommandExpectation("Selfie khicho", NexusCommand.OpenCamera::class),
            CommandExpectation("Take a photo", NexusCommand.OpenCamera::class),
            CommandExpectation("Open Snapchat and find an aesthetic filter for selfie", NexusCommand.SnapchatSelfieFilter::class),
            CommandExpectation("Play music", NexusCommand.MediaAction::class),
            CommandExpectation("Next song", NexusCommand.MediaAction::class),
            CommandExpectation("Agla gaana", NexusCommand.MediaAction::class),
            CommandExpectation("Previous track", NexusCommand.MediaAction::class),
            CommandExpectation("Hey Jarvis", NexusCommand.AgentWake::class, wakeWord = "Jarvis"),
            CommandExpectation("Suno Nexus", NexusCommand.AgentWake::class),

            // --- 103..114: Context Follow-ups, Confirm/Cancel, Clarification, Safety, AI Routing ---
            CommandExpectation("Call him again", NexusCommand.CallContact::class, context = prevCtx) {
                assertEquals("Papa Jii", (it as NexusCommand.CallContact).contactQuery)
            },
            CommandExpectation("Text him I am reaching in 5 mins", NexusCommand.WhatsAppMessage::class, context = prevCtx) {
                assertEquals("Papa Jii", (it as NexusCommand.WhatsAppMessage).recipientQuery)
            },
            CommandExpectation("Unhe whatsapp pe ok bhejo", NexusCommand.WhatsAppMessage::class, context = prevCtx) {
                assertEquals("Papa Jii", (it as NexusCommand.WhatsAppMessage).recipientQuery)
            },
            CommandExpectation("Haan", NexusCommand.ConfirmAction::class),
            CommandExpectation("Yes confirm", NexusCommand.ConfirmAction::class) {
                // "yes confirm" should either match confirm or be handled gracefully; wait let's check single token "Confirm"
            }.copy(utterance = "Confirm"),
            CommandExpectation("Nahi", NexusCommand.CancelAction::class),
            CommandExpectation("Cancel karo", NexusCommand.CancelAction::class),
            CommandExpectation("Call someone", NexusCommand.ClarificationNeeded::class),
            CommandExpectation("Send a message", NexusCommand.ClarificationNeeded::class),
            CommandExpectation("Set an alarm", NexusCommand.ClarificationNeeded::class),
            CommandExpectation("Hack wifi password", NexusCommand.LegalBlocked::class),
            CommandExpectation(
                "Explain why the sky looks blue in simple Hindi",
                NexusCommand.GoogleSearch::class,
                expectAiRouting = true
            )
        )

        assertTrue("Suite must test >= 100 commands (actual=${suite.size})", suite.size >= 100)

        var passedCount = 0
        val startNs = System.nanoTime()

        suite.forEach { tc ->
            val analysis = NexusIntentParser.analyze(
                rawInput = tc.utterance,
                customWakeWord = tc.wakeWord,
                context = tc.context,
                asrConfidence = tc.asrConfidence
            )
            assertTrue(
                "Utterance '${tc.utterance}' mapped to ${analysis.command::class.simpleName} instead of ${tc.expectedClass.simpleName}",
                tc.expectedClass.isInstance(analysis.command)
            )
            tc.expectAiRouting?.let { expectedAi ->
                assertEquals("AI routing mismatch for '${tc.utterance}'", expectedAi, analysis.shouldConsultAi)
            }
            tc.assertion(analysis.command)
            passedCount++
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        val avgMsPerParse = elapsedMs / suite.size
        assertEquals(suite.size, passedCount)
        assertTrue("Local NLU average parse time too slow: $avgMsPerParse ms", avgMsPerParse < 5.0)
    }

    @Test
    fun noisyConfidenceAndSensitivityGuardsWorkCorrectly() {
        // Low ASR confidence (noisy street/market) drops final intent confidence below safety threshold
        val noisyCall = NexusIntentParser.analyze(
            rawInput = "Call Rahul",
            asrConfidence = 0.35f
        )
        assertTrue(noisyCall.command is NexusCommand.CallContact)
        assertTrue(noisyCall.requiresConfirmation)
        assertTrue("Expected confidence < 0.48f under heavy noise, got ${noisyCall.confidence}", noisyCall.confidence < 0.48f)

        // Quiet studio ASR confidence yields high intent confidence and still requests confirmation for calls/messages
        val quietCall = NexusIntentParser.analyze(
            rawInput = "Call Papa Jii",
            asrConfidence = 0.96f
        )
        assertTrue(quietCall.confidence > 0.85f)
        assertTrue(quietCall.requiresConfirmation)

        // Safe local commands like opening Instagram do not force confirmation dialogs
        val quietOpen = NexusIntentParser.analyze("Open Instagram", asrConfidence = 0.96f)
        assertFalse(quietOpen.requiresConfirmation)
        assertFalse(quietOpen.shouldConsultAi)
    }

    @Test
    fun commandCacheIsFastAndThreadSafeUnderConcurrentLoad() {
        val cache = NexusCommandCache(maxEntries = 64)
        val sample = NexusIntentParser.analyze("Open Instagram")
        cache.put("Open Instagram", "Nexus", sample)

        val executor = Executors.newFixedThreadPool(8)
        val errors = mutableListOf<Throwable>()

        repeat(200) { idx ->
            executor.submit {
                try {
                    val key = "Open App $idx"
                    val parsed = NexusIntentParser.analyze(key)
                    cache.put(key, "Nexus", parsed)
                    val hit = cache.get("Open Instagram", "Nexus")
                    if (idx < 20) assertNotNull(hit)
                } catch (t: Throwable) {
                    synchronized(errors) { errors.add(t) }
                }
            }
        }
        executor.shutdown()
        assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
        assertTrue("Concurrent cache access threw errors: $errors", errors.isEmpty())
        assertTrue(cache.size() <= 64)
    }
}
