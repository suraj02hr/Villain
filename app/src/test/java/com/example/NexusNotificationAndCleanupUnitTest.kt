package com.example

import com.example.service.CapturedMessageNotification
import com.example.service.NotificationVoiceHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusNotificationAndCleanupUnitTest {

    @Test
    fun sensitiveAndOtpFilter_blocksCodesPinsAndBankAlerts() {
        assertTrue(NotificationVoiceHelper.isSensitiveOrOtp("HDFC Bank", "Your OTP is 492811 for transaction"))
        assertTrue(NotificationVoiceHelper.isSensitiveOrOtp("Google", "G-123456 is your verification code"))
        assertTrue(NotificationVoiceHelper.isSensitiveOrOtp("UPI Alert", "Rs 500 debited from a/c 1234"))
        assertFalse(NotificationVoiceHelper.isSensitiveOrOtp("Papa", "Reached home safely, call me later"))
        assertFalse(NotificationVoiceHelper.isSensitiveOrOtp("Rahul", "Let's meet at 6 pm for chai"))
    }

    @Test
    fun readAndClearCommands_matchEnglishAndHinglish() {
        assertTrue(NotificationVoiceHelper.isReadNotificationsCommand("Hey Nexus, read my notifications", "Nexus"))
        assertTrue(NotificationVoiceHelper.isReadNotificationsCommand("mere messages padho", "Nexus"))
        assertTrue(NotificationVoiceHelper.isReadNotificationsCommand("kya message aaya", "Nexus"))
        assertFalse(NotificationVoiceHelper.isReadNotificationsCommand("open whatsapp", "Nexus"))

        assertTrue(NotificationVoiceHelper.isClearNotificationsCommand("Nexus clear notifications", "Nexus"))
        assertTrue(NotificationVoiceHelper.isClearNotificationsCommand("notifications saaf karo", "Nexus"))
    }

    @Test
    fun quickReplyParser_handlesSenderAndDirectAndHinglish() {
        val r1 = NotificationVoiceHelper.parseQuickReplyCommand("Hey Nexus, reply to Papa: I am coming home", "Nexus")
        assertNotNull(r1)
        assertEquals("Papa", r1?.first)
        assertEquals("I am coming home", r1?.second)

        val r2 = NotificationVoiceHelper.parseQuickReplyCommand("Rahul ko reply karo main 10 minute mein aaunga", "Nexus")
        assertNotNull(r2)
        assertEquals("Rahul", r2?.first)
        assertEquals("main 10 minute mein aaunga", r2?.second)

        val r3 = NotificationVoiceHelper.parseQuickReplyCommand("reply okay sure", "Nexus")
        assertNotNull(r3)
        assertNull(r3?.first)
        assertEquals("okay sure", r3?.second)
    }

    @Test
    fun formatForSpeech_readsUpToThreeAndSummarizesRemainder() {
        val sample = listOf(
            CapturedMessageNotification("1", "com.whatsapp", "WhatsApp", "Papa", "Reached?", 1L, true),
            CapturedMessageNotification("2", "com.whatsapp", "WhatsApp", "Mom", "Dinner ready", 2L, true),
            CapturedMessageNotification("3", "org.telegram.messenger", "Telegram", "Alex", "Check repo", 3L, true),
            CapturedMessageNotification("4", "com.google.android.apps.messaging", "Messages", "Sam", "Hi", 4L, false)
        )
        val spoken = NotificationVoiceHelper.formatForSpeech(sample, maxItems = 3)
        assertTrue(spoken.contains("Papa on WhatsApp: Reached?"))
        assertTrue(spoken.contains("And 1 more."))
        assertEquals("No new messages.", NotificationVoiceHelper.formatForSpeech(emptyList()))
    }

    @Test
    fun normalizeCommandKey_autoCleansFailedCommandsDespiteWakeWordOrPunctuation() {
        val k1 = NotificationVoiceHelper.normalizeCommandKey("Hey Nexus, open Instagram!", "Nexus")
        val k2 = NotificationVoiceHelper.normalizeCommandKey("open   instagram", "Nexus")
        val k3 = NotificationVoiceHelper.normalizeCommandKey("Nexus: Open Instagram.", "Nexus")
        assertEquals(k1, k2)
        assertEquals(k2, k3)
    }
}
