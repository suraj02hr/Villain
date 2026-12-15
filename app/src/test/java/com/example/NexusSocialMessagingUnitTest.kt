package com.example

import com.example.messaging.LocalMessageStyleConverter
import com.example.messaging.MessageFollowUpAction
import com.example.messaging.MessageOutputStyle
import com.example.messaging.SocialPlatform
import com.example.voice.NexusCommand
import com.example.voice.NexusIntentParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusSocialMessagingUnitTest {

    @Test
    fun missingBodyVoiceCommands_produceMessageDraftNeededAcrossPlatforms() {
        val whatsappDraft = NexusIntentParser.parse("WhatsApp par Papa ko message bhejo.")
        assertTrue(whatsappDraft is NexusCommand.MessageDraftNeeded)
        whatsappDraft as NexusCommand.MessageDraftNeeded
        assertEquals("whatsapp", whatsappDraft.platform)
        assertTrue(whatsappDraft.recipientQuery.equals("papa", ignoreCase = true))

        val instaDraft = NexusIntentParser.parse("Instagram par Rahul ko DM karo.")
        assertTrue(instaDraft is NexusCommand.MessageDraftNeeded)
        instaDraft as NexusCommand.MessageDraftNeeded
        assertEquals("instagram", instaDraft.platform)
        assertTrue(instaDraft.recipientQuery.equals("rahul", ignoreCase = true))

        val snapDraft = NexusIntentParser.parse("Send a Snapchat message to Amit.")
        assertTrue(snapDraft is NexusCommand.MessageDraftNeeded)
        snapDraft as NexusCommand.MessageDraftNeeded
        assertEquals("snapchat", snapDraft.platform)
        assertTrue(snapDraft.recipientQuery.equals("amit", ignoreCase = true))

        val tgDraft = NexusIntentParser.parse("Telegram par Mom ko message bhejo.")
        assertTrue(tgDraft is NexusCommand.MessageDraftNeeded)
        tgDraft as NexusCommand.MessageDraftNeeded
        assertEquals("telegram", tgDraft.platform)
        assertTrue(tgDraft.recipientQuery.equals("mom", ignoreCase = true))

        val fbDraft = NexusIntentParser.parse("Messenger par Priya ko message bhejo.")
        assertTrue(fbDraft is NexusCommand.MessageDraftNeeded)
        fbDraft as NexusCommand.MessageDraftNeeded
        assertEquals("messenger", fbDraft.platform)
        assertTrue(fbDraft.recipientQuery.equals("priya", ignoreCase = true))
    }

    @Test
    fun fullVoiceCommands_extractPlatformRecipientMessageAndStyle() {
        val cmd1 = NexusIntentParser.parse(
            "Send a message to Home on WhatsApp saying I will be late."
        )
        assertTrue(cmd1 is NexusCommand.WhatsAppMessage)
        cmd1 as NexusCommand.WhatsAppMessage
        assertEquals("whatsapp", cmd1.platform)
        assertTrue(cmd1.recipientQuery.equals("home", ignoreCase = true))
        assertTrue(cmd1.messageBody.contains("I will be late", ignoreCase = true))

        val cmd2 = NexusIntentParser.parse(
            "Instagram par Neha ko English mein message bhejo: kal main nahi aa paunga."
        )
        assertTrue(cmd2 is NexusCommand.WhatsAppMessage)
        cmd2 as NexusCommand.WhatsAppMessage
        assertEquals("instagram", cmd2.platform)
        assertTrue(cmd2.recipientQuery.equals("neha", ignoreCase = true))
        assertEquals(MessageOutputStyle.ENGLISH, cmd2.targetStyle)
        assertTrue(cmd2.explicitStyleRequested)
        assertTrue(cmd2.messageBody.contains("kal main nahi aa paunga", ignoreCase = true))

        val cmd3 = NexusIntentParser.parse(
            "Home ko English mein WhatsApp message bhejo: kal raat ko m bahar jayunga."
        )
        assertTrue(cmd3 is NexusCommand.WhatsAppMessage)
        cmd3 as NexusCommand.WhatsAppMessage
        assertEquals("whatsapp", cmd3.platform)
        assertTrue(cmd3.recipientQuery.equals("home", ignoreCase = true))
        assertEquals(MessageOutputStyle.ENGLISH, cmd3.targetStyle)
        assertTrue(cmd3.messageBody.contains("kal raat ko m bahar jayunga", ignoreCase = true))

        val cmd4 = NexusIntentParser.parse(
            "Hey Nexus, WhatsApp par Papa ko Hinglish mein message bhejo ki main ghar aa raha hoon."
        )
        assertTrue(cmd4 is NexusCommand.WhatsAppMessage)
        cmd4 as NexusCommand.WhatsAppMessage
        assertEquals("whatsapp", cmd4.platform)
        assertTrue(cmd4.recipientQuery.equals("papa", ignoreCase = true))
        assertEquals(MessageOutputStyle.HINGLISH, cmd4.targetStyle)
        assertTrue(cmd4.messageBody.contains("main ghar aa raha hoon", ignoreCase = true))

        val cmd5 = NexusIntentParser.parse(
            "Rahul ko normal Hinglish mein Instagram DM bhejo: Where are you?"
        )
        assertTrue(cmd5 is NexusCommand.WhatsAppMessage)
        cmd5 as NexusCommand.WhatsAppMessage
        assertEquals("instagram", cmd5.platform)
        assertTrue(cmd5.recipientQuery.equals("rahul", ignoreCase = true))
        assertEquals(MessageOutputStyle.HINGLISH, cmd5.targetStyle)
        assertTrue(cmd5.messageBody.contains("Where are you", ignoreCase = true))

        val cmd6 = NexusIntentParser.parse(
            "Papa ko Hindi mein Telegram message bhejo: I am coming home."
        )
        assertTrue(cmd6 is NexusCommand.WhatsAppMessage)
        cmd6 as NexusCommand.WhatsAppMessage
        assertEquals("telegram", cmd6.platform)
        assertEquals(MessageOutputStyle.HINDI, cmd6.targetStyle)
    }

    @Test
    fun localMessageStyleConverter_preservesMeaningAndNumbersAcrossStyles() {
        assertEquals(
            "I will go out tomorrow night.",
            LocalMessageStyleConverter.convertOffline("kal raat ko m bahar jayunga.", MessageOutputStyle.ENGLISH)
        )
        assertEquals(
            "Main ghar aa raha hoon.",
            LocalMessageStyleConverter.convertOffline("I am coming home.", MessageOutputStyle.HINGLISH)
        )
        assertEquals(
            "I will reach in 10 minutes.",
            LocalMessageStyleConverter.convertOffline("main 10 minute mein pahunchunga.", MessageOutputStyle.ENGLISH)
        )
        assertEquals(
            "Tu kahan hai?",
            LocalMessageStyleConverter.convertOffline("Where are you?", MessageOutputStyle.HINGLISH)
        )
        assertEquals(
            "I won't be able to come tomorrow.",
            LocalMessageStyleConverter.convertOffline("kal main nahi aa paunga.", MessageOutputStyle.ENGLISH)
        )
        assertEquals(
            "मैं घर आ रहा हूँ।",
            LocalMessageStyleConverter.convertOffline("I am coming home.", MessageOutputStyle.HINDI)
        )

        val shortened = LocalMessageStyleConverter.shortenLocally("Please actually call me in 10 minutes")
        assertFalse(shortened.contains("please", ignoreCase = true))
        assertTrue(shortened.contains("10 minutes"))
    }

    @Test
    fun voiceFollowUpCommands_parseAccurately() {
        val change = NexusIntentParser.parse("Change the message.")
        assertEquals(MessageFollowUpAction.CHANGE_MESSAGE, (change as NexusCommand.MessageFollowUp).action)

        val makeEng = NexusIntentParser.parse("Make it English.")
        assertEquals(MessageFollowUpAction.MAKE_ENGLISH, (makeEng as NexusCommand.MessageFollowUp).action)

        val makeHinglish = NexusIntentParser.parse("Make it Hinglish.")
        assertEquals(MessageFollowUpAction.MAKE_HINGLISH, (makeHinglish as NexusCommand.MessageFollowUp).action)

        val makeHindi = NexusIntentParser.parse("Make it Hindi.")
        assertEquals(MessageFollowUpAction.MAKE_HINDI, (makeHindi as NexusCommand.MessageFollowUp).action)

        val makeShort = NexusIntentParser.parse("Make it shorter.")
        assertEquals(MessageFollowUpAction.MAKE_SHORTER, (makeShort as NexusCommand.MessageFollowUp).action)

        val sendIt = NexusIntentParser.parse("Send it.")
        assertEquals(MessageFollowUpAction.SEND_IT, (sendIt as NexusCommand.MessageFollowUp).action)

        val cancel = NexusIntentParser.parse("Cancel.")
        assertTrue(cancel is NexusCommand.CancelAction)
    }

    @Test
    fun appLaunchAndSelfieCommands_doNotCollideWithSocialMessaging() {
        val openIg = NexusIntentParser.parse("Open Instagram")
        assertTrue(openIg is NexusCommand.OpenApp)

        val openSnap = NexusIntentParser.parse("Open Snapchat")
        assertTrue(openSnap is NexusCommand.OpenApp)

        val snapSelfie = NexusIntentParser.parse("Snapchat aesthetic selfie filter")
        assertTrue(snapSelfie is NexusCommand.SnapchatSelfieFilter)
    }

    @Test
    fun platformRegistry_mapsAllSupportedAppsWithoutFakeAutoSendClaims() {
        assertEquals(SocialPlatform.WHATSAPP, SocialPlatform.fromId("whatsapp"))
        assertEquals(SocialPlatform.INSTAGRAM, SocialPlatform.fromId("insta"))
        assertEquals(SocialPlatform.SNAPCHAT, SocialPlatform.fromId("snap"))
        assertEquals(SocialPlatform.TELEGRAM, SocialPlatform.fromId("tg"))
        assertEquals(SocialPlatform.MESSENGER, SocialPlatform.fromId("messenger"))
        assertEquals(SocialPlatform.SMS, SocialPlatform.fromId("sms"))

        SocialPlatform.entries.forEach { platform ->
            assertFalse(platform.capabilitySummary.contains("delivered", ignoreCase = true))
            assertFalse(platform.capabilitySummary.contains("automatically sent", ignoreCase = true))
        }
    }

    @Test
    fun unrequestedConversion_preservesExactDictatedCasingDigitsAndDevanagari() {
        val mixedCaseAndNumbers = NexusIntentParser.parse(
            "WhatsApp par Papa ko message bhejo: Meeting at 5:30 PM, Room #4!"
        )
        assertTrue(mixedCaseAndNumbers is NexusCommand.WhatsAppMessage)
        mixedCaseAndNumbers as NexusCommand.WhatsAppMessage
        assertFalse(mixedCaseAndNumbers.explicitStyleRequested)
        assertEquals("Meeting at 5:30 PM, Room #4!", mixedCaseAndNumbers.messageBody)

        val devanagariMsg = NexusIntentParser.parse(
            "WhatsApp par Home ko message bhejo: कल सुबह 9 बजे मिलना है"
        )
        assertTrue(devanagariMsg is NexusCommand.WhatsAppMessage)
        devanagariMsg as NexusCommand.WhatsAppMessage
        assertFalse(devanagariMsg.explicitStyleRequested)
        assertEquals("कल सुबह 9 बजे मिलना है", devanagariMsg.messageBody)

        val hinglishKiMsg = NexusIntentParser.parse(
            "Telegram par Mom ko message bhejo ki Main 10 minute mein ghar aaunga"
        )
        assertTrue(hinglishKiMsg is NexusCommand.WhatsAppMessage)
        hinglishKiMsg as NexusCommand.WhatsAppMessage
        assertFalse(hinglishKiMsg.explicitStyleRequested)
        assertEquals("Main 10 minute mein ghar aaunga", hinglishKiMsg.messageBody)

        val explicitHindi = NexusIntentParser.parse(
            "Instagram par Neha ko Hindi mein message bhejo: I am coming home."
        )
        assertTrue(explicitHindi is NexusCommand.WhatsAppMessage)
        explicitHindi as NexusCommand.WhatsAppMessage
        assertTrue(explicitHindi.explicitStyleRequested)
        assertEquals(MessageOutputStyle.HINDI, explicitHindi.targetStyle)
    }
}
