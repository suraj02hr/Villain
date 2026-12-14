package com.example

import com.example.voice.DesiredToggleState
import com.example.voice.DetectedLanguage
import com.example.voice.NexusCommand
import com.example.voice.NexusIntentParser
import com.example.voice.SystemControlTarget
import com.example.voice.VoicePrintEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusEngineUnitTest {

    @Test
    fun parsesCustomWakeWordAndInstagramLaunch() {
        val cmd = NexusIntentParser.parse("hey anshika open the Instagram", customWakeWord = "Anshika")
        assertTrue(cmd is NexusCommand.OpenApp)
        val openApp = cmd as NexusCommand.OpenApp
        assertTrue(openApp.wakeWordMatched)
        assertEquals("instagram", openApp.appQuery)
    }

    @Test
    fun parsesStandaloneCustomAgentNameWake() {
        val cmd = NexusIntentParser.parse("Hey Jarvis", customWakeWord = "Jarvis")
        assertTrue(cmd is NexusCommand.AgentWake)
        assertEquals("Jarvis", (cmd as NexusCommand.AgentWake).agentName)
    }

    @Test
    fun parsesTelegramFacebookAndYouTubeLaunch() {
        val tg = NexusIntentParser.parse("open telegram") as NexusCommand.OpenApp
        assertEquals("telegram", tg.appQuery)

        val fb = NexusIntentParser.parse("facebook kholo") as NexusCommand.OpenApp
        assertEquals("facebook", fb.appQuery)

        val yt = NexusIntentParser.parse("open youtube") as NexusCommand.OpenApp
        assertEquals("youtube", yt.appQuery)
    }

    @Test
    fun parsesGoogleSearchInEnglishAndHinglish() {
        val en = NexusIntentParser.parse("search google for best electric bikes") as NexusCommand.GoogleSearch
        assertEquals("best electric bikes", en.query)

        val hi = NexusIntentParser.parse("google pe weather today search karo") as NexusCommand.GoogleSearch
        assertEquals("weather today", hi.query)
    }

    @Test
    fun parsesCallPapaInEnglishHinglishAndHindi() {
        val en = NexusIntentParser.parse("call papa") as NexusCommand.CallContact
        assertEquals("papa", en.contactQuery)
        assertEquals(DetectedLanguage.ENGLISH, en.language)

        val hinglish = NexusIntentParser.parse("papa ko call karo") as NexusCommand.CallContact
        assertEquals("papa", hinglish.contactQuery)
        assertEquals(DetectedLanguage.HINGLISH, hinglish.language)

        val hindi = NexusIntentParser.parse("पापा को कॉल करो") as NexusCommand.CallContact
        assertEquals("papa", hindi.contactQuery)
        assertEquals(DetectedLanguage.HINDI, hindi.language)
    }

    @Test
    fun parsesWhatsAppMessageInEnglishAndHinglish() {
        val en = NexusIntentParser.parse("open Whatsapp and text hi to John")
        assertTrue(en is NexusCommand.WhatsAppMessage)
        val wa = en as NexusCommand.WhatsAppMessage
        assertEquals("john", wa.recipientQuery)
        assertEquals("hi", wa.messageBody)

        val hinglish = NexusIntentParser.parse("john ko whatsapp pe hello bhejo")
        assertTrue(hinglish is NexusCommand.WhatsAppMessage)
        val waHi = hinglish as NexusCommand.WhatsAppMessage
        assertEquals("john", waHi.recipientQuery)
        assertEquals("hello", waHi.messageBody)
    }

    @Test
    fun parsesSnapchatSelfieFilter() {
        val cmd = NexusIntentParser.parse("open snapchat and find a aesthetic filter to take selfies")
        assertTrue(cmd is NexusCommand.SnapchatSelfieFilter)
        assertEquals("Aesthetic", (cmd as NexusCommand.SnapchatSelfieFilter).filterStyle)
    }

    @Test
    fun parsesSystemControlsWifiDataFlashlight() {
        val wifi = NexusIntentParser.parse("wifi on karo") as NexusCommand.SystemControl
        assertEquals(SystemControlTarget.WIFI, wifi.target)
        assertEquals(DesiredToggleState.ON, wifi.state)

        val data = NexusIntentParser.parse("मोबाइल डेटा बंद करो") as NexusCommand.SystemControl
        assertEquals(SystemControlTarget.MOBILE_DATA, data.target)
        assertEquals(DesiredToggleState.OFF, data.state)

        val torch = NexusIntentParser.parse("flashlight jalao") as NexusCommand.SystemControl
        assertEquals(SystemControlTarget.FLASHLIGHT, torch.target)
        assertEquals(DesiredToggleState.ON, torch.state)
    }

    @Test
    fun voicePrintCosineSimilarityAndAveraging() {
        val v1 = floatArrayOf(1f, 0f, 0f, 0f)
        val v2 = floatArrayOf(1f, 0f, 0f, 0f)
        val v3 = floatArrayOf(0f, 1f, 0f, 0f)
        assertEquals(1.0f, VoicePrintEngine.cosineSimilarity(v1, v2), 0.001f)
        assertEquals(0.0f, VoicePrintEngine.cosineSimilarity(v1, v3), 0.001f)
        val avg = VoicePrintEngine.averageVectors(listOf(v1, v3))
        assertTrue(VoicePrintEngine.cosineSimilarity(avg, v1) > 0.65f)
    }
}
