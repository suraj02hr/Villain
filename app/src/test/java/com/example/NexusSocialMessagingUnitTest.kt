package com.example

import com.example.messaging.LocalMessageStyleConverter
import com.example.messaging.MessageFollowUpAction
import com.example.messaging.MessageOutputStyle
import com.example.messaging.SocialPlatform
import com.example.voice.NexusCommand
import com.example.voice.NexusIntentParser
import com.example.voice.OfflineConversionRule
import com.example.voice.OfflineVoiceCommandParser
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

    @Test
    fun offlineVoiceCommandParser_resolvesAppTargetsRecipientsAndConversionRules() {
        val enConverted = OfflineVoiceCommandParser.parse(
            "Hey Nexus, WhatsApp par Home ko English mein message bhejo: kal raat ko m bahar jayunga."
        )
        assertEquals(SocialPlatform.WHATSAPP, enConverted.appTarget)
        assertEquals("home", enConverted.recipient?.lowercase())
        assertEquals(OfflineConversionRule.CONVERT_TO_ENGLISH, enConverted.conversionRule)
        assertEquals("I will go out tomorrow night.", enConverted.resolvedMessageBody)

        val verbatimPreserve = OfflineVoiceCommandParser.parse(
            "WhatsApp par Papa ko message bhejo: Kal 7:30 AM milte hain!"
        )
        assertEquals(SocialPlatform.WHATSAPP, verbatimPreserve.appTarget)
        assertEquals("papa", verbatimPreserve.recipient?.lowercase())
        assertEquals(OfflineConversionRule.PRESERVE_VERBATIM, verbatimPreserve.conversionRule)
        assertEquals("Kal 7:30 AM milte hain!", verbatimPreserve.resolvedMessageBody)

        val hindiSpacedAsr = OfflineVoiceCommandParser.parse(
            "whats app par @rahul_dev ko Hindi mein message bhejo: I am coming home."
        )
        assertEquals(SocialPlatform.WHATSAPP, hindiSpacedAsr.appTarget)
        assertEquals("@rahul_dev", hindiSpacedAsr.recipient?.lowercase())
        assertEquals(OfflineConversionRule.CONVERT_TO_HINDI, hindiSpacedAsr.conversionRule)
        assertEquals("मैं घर आ रहा हूँ।", hindiSpacedAsr.resolvedMessageBody)

        val postPositionPlatform = OfflineVoiceCommandParser.parse(
            "Rahul ko WhatsApp par message bhejo"
        )
        assertEquals(SocialPlatform.WHATSAPP, postPositionPlatform.appTarget)
        assertEquals("rahul", postPositionPlatform.recipient?.lowercase())
        assertTrue(postPositionPlatform.needsBodyDictation)
    }

    @Test
    fun devanagariBoundariesAndVerbCompounds_doNotCorruptContactNamesOrCommands() {
        val ankitMsg = OfflineVoiceCommandParser.parse(
            "अंकित को व्हाट्सएप पर मैसेज कर दो: मैं रास्ते में हूँ"
        )
        assertEquals(SocialPlatform.WHATSAPP, ankitMsg.appTarget)
        assertEquals("अंकित", ankitMsg.recipient)
        assertEquals("मैं रास्ते में हूँ", ankitMsg.resolvedMessageBody)

        val vikasCall = OfflineVoiceCommandParser.parse("विकास को कॉल करो")
        assertTrue(vikasCall.command is NexusCommand.CallContact)
        assertEquals("विकास", vikasCall.recipient)

        val devanagariToEnglish = LocalMessageStyleConverter.convertOffline(
            "मैं 15 मिनट में पहुँचूँगा",
            MessageOutputStyle.ENGLISH
        )
        assertEquals("I will reach in 15 minutes.", devanagariToEnglish)

        val englishToHinglishEta = LocalMessageStyleConverter.convertOffline(
            "I will reach in 20 minutes",
            MessageOutputStyle.HINGLISH
        )
        assertEquals("Main 20 minute mein pahunchunga.", englishToHinglishEta)

        val hinglishToHindiEta = LocalMessageStyleConverter.convertOffline(
            "Main 12 minute mein pahunchunga",
            MessageOutputStyle.HINDI
        )
        assertEquals("मैं 12 मिनट में पहुँचूँगा।", hinglishToHindiEta)
    }

    @Test
    fun whatsappStatusCommands_parseHindiHinglishAndEnglish() {
        val openStatus = NexusIntentParser.parse("Nexus, WhatsApp status kholo.")
        assertTrue(openStatus is NexusCommand.WhatsAppStatusControl)
        openStatus as NexusCommand.WhatsAppStatusControl
        assertEquals(com.example.messaging.WhatsAppStatusAction.OPEN_UPDATES, openStatus.action)

        val papaStatus = NexusIntentParser.parse("Papa ka status kholo.")
        assertTrue(papaStatus is NexusCommand.WhatsAppStatusControl)
        papaStatus as NexusCommand.WhatsAppStatusControl
        assertEquals(com.example.messaging.WhatsAppStatusAction.OPEN_CONTACT_STATUS, papaStatus.action)
        assertEquals("papa", papaStatus.contactQuery?.lowercase())

        val likeRahul = NexusIntentParser.parse("Rahul ke status ko like karo.")
        assertTrue(likeRahul is NexusCommand.WhatsAppStatusControl)
        likeRahul as NexusCommand.WhatsAppStatusControl
        assertEquals(com.example.messaging.WhatsAppStatusAction.LIKE_STATUS, likeRahul.action)
        assertEquals("rahul", likeRahul.contactQuery?.lowercase())

        val reactFire = NexusIntentParser.parse("React to Rahul's status with 🔥")
        assertTrue(reactFire is NexusCommand.WhatsAppStatusControl)
        reactFire as NexusCommand.WhatsAppStatusControl
        assertEquals(com.example.messaging.WhatsAppStatusAction.REACT_STATUS, reactFire.action)
        assertEquals("rahul", reactFire.contactQuery?.lowercase())
        assertEquals("🔥", reactFire.emoji)

        val nextStatus = NexusIntentParser.parse("Agla status kholo.")
        assertTrue(nextStatus is NexusCommand.WhatsAppStatusControl)
        assertEquals(
            com.example.messaging.WhatsAppStatusAction.NEXT_STATUS,
            (nextStatus as NexusCommand.WhatsAppStatusControl).action
        )

        val prevStatus = NexusIntentParser.parse("Pichhla status dikhao.")
        assertTrue(prevStatus is NexusCommand.WhatsAppStatusControl)
        assertEquals(
            com.example.messaging.WhatsAppStatusAction.PREVIOUS_STATUS,
            (prevStatus as NexusCommand.WhatsAppStatusControl).action
        )

        val returnUpdates = NexusIntentParser.parse("Return to WhatsApp Updates screen.")
        assertTrue(returnUpdates is NexusCommand.WhatsAppStatusControl)
        assertEquals(
            com.example.messaging.WhatsAppStatusAction.OPEN_UPDATES,
            (returnUpdates as NexusCommand.WhatsAppStatusControl).action
        )

        val devanagariStatus = NexusIntentParser.parse("राहुल के स्टेटस को लाइक करो")
        assertTrue(devanagariStatus is NexusCommand.WhatsAppStatusControl)
        devanagariStatus as NexusCommand.WhatsAppStatusControl
        assertEquals(com.example.messaging.WhatsAppStatusAction.LIKE_STATUS, devanagariStatus.action)
        assertEquals("राहुल", devanagariStatus.contactQuery)
    }

    @Test
    fun whatsappPhotoAndVideoCommands_parseContactsDatesContextAndActions() {
        val papaPhoto = NexusIntentParser.parse("Papa ne jo latest photo bheji hai, use kholo.")
        assertTrue(papaPhoto is NexusCommand.WhatsAppMediaCommand)
        papaPhoto as NexusCommand.WhatsAppMediaCommand
        assertEquals(com.example.messaging.WhatsAppMediaAction.FIND_AND_OPEN, papaPhoto.action)
        assertEquals(com.example.messaging.WhatsAppMediaType.PHOTO, papaPhoto.mediaType)
        assertEquals("papa", papaPhoto.contactQuery?.lowercase())

        val rahulDownload = NexusIntentParser.parse("Rahul ki bheji hui photo download karo.")
        assertTrue(rahulDownload is NexusCommand.WhatsAppMediaCommand)
        rahulDownload as NexusCommand.WhatsAppMediaCommand
        assertEquals(com.example.messaging.WhatsAppMediaAction.DOWNLOAD_TO_GALLERY, rahulDownload.action)
        assertEquals(com.example.messaging.WhatsAppMediaType.PHOTO, rahulDownload.mediaType)
        assertEquals("rahul", rahulDownload.contactQuery?.lowercase())

        val momVideo = NexusIntentParser.parse("Mom ki last video kholo.")
        assertTrue(momVideo is NexusCommand.WhatsAppMediaCommand)
        momVideo as NexusCommand.WhatsAppMediaCommand
        assertEquals(com.example.messaging.WhatsAppMediaAction.FIND_AND_OPEN, momVideo.action)
        assertEquals(com.example.messaging.WhatsAppMediaType.VIDEO, momVideo.mediaType)
        assertEquals("mom", momVideo.contactQuery?.lowercase())

        val saveCurrent = NexusIntentParser.parse("Is photo ko gallery mein save karo.")
        assertTrue(saveCurrent is NexusCommand.WhatsAppMediaCommand)
        saveCurrent as NexusCommand.WhatsAppMediaCommand
        assertEquals(com.example.messaging.WhatsAppMediaAction.DOWNLOAD_TO_GALLERY, saveCurrent.action)
        assertTrue(saveCurrent.useCurrentContext)

        val openGallery = NexusIntentParser.parse("Gallery mein meri saved WhatsApp photo dikhao.")
        assertTrue(openGallery is NexusCommand.WhatsAppMediaCommand)
        openGallery as NexusCommand.WhatsAppMediaCommand
        assertEquals(com.example.messaging.WhatsAppMediaAction.OPEN_IN_GALLERY, openGallery.action)
        assertEquals(com.example.messaging.WhatsAppMediaType.PHOTO, openGallery.mediaType)

        val shareCurrent = NexusIntentParser.parse("Is photo ko WhatsApp par Papa ko share karo.")
        assertTrue(shareCurrent is NexusCommand.WhatsAppMediaCommand)
        shareCurrent as NexusCommand.WhatsAppMediaCommand
        assertEquals(com.example.messaging.WhatsAppMediaAction.SHARE_VIA_WHATSAPP, shareCurrent.action)
        assertTrue(shareCurrent.useCurrentContext)
        assertEquals("papa", shareCurrent.contactQuery?.lowercase())

        val datedPhoto = NexusIntentParser.parse("Kal ki WhatsApp photo dikhao.")
        assertTrue(datedPhoto is NexusCommand.WhatsAppMediaCommand)
        datedPhoto as NexusCommand.WhatsAppMediaCommand
        assertEquals("Yesterday", datedPhoto.dateHint)
        assertEquals(1, datedPhoto.relativeDateDays)

        val chatMedia = NexusIntentParser.parse("Papa ke WhatsApp chat media kholo.")
        assertTrue(chatMedia is NexusCommand.WhatsAppMediaCommand)
        chatMedia as NexusCommand.WhatsAppMediaCommand
        assertEquals(com.example.messaging.WhatsAppMediaAction.OPEN_CHAT_MEDIA, chatMedia.action)
        assertEquals("papa", chatMedia.contactQuery?.lowercase())

        val contextFollowUp = NexusIntentParser.analyze(
            rawInput = "Open his latest WhatsApp photo",
            context = com.example.ai.ConversationContextSnapshot(lastContactName = "Amit Sharma")
        ).command
        assertTrue(contextFollowUp is NexusCommand.WhatsAppMediaCommand)
        contextFollowUp as NexusCommand.WhatsAppMediaCommand
        assertEquals("Amit Sharma", contextFollowUp.contactQuery)
    }

    @Test
    fun offlineParserAndNonCollision_handleStatusMediaAndGeneralQueriesCleanly() {
        val offlineStatus = OfflineVoiceCommandParser.parse("Papa ka status kholo.")
        assertEquals(SocialPlatform.WHATSAPP, offlineStatus.appTarget)
        assertEquals("papa", offlineStatus.recipient?.lowercase())
        assertTrue(offlineStatus.command is NexusCommand.WhatsAppStatusControl)

        val offlineMedia = OfflineVoiceCommandParser.parse("Rahul ki bheji hui photo download karo.")
        assertEquals(SocialPlatform.WHATSAPP, offlineMedia.appTarget)
        assertEquals("rahul", offlineMedia.recipient?.lowercase())
        assertTrue(offlineMedia.command is NexusCommand.WhatsAppMediaCommand)

        val cameraCmd = NexusIntentParser.parse("Take a photo")
        assertTrue(cameraCmd is NexusCommand.OpenCamera)

        val trainCmd = NexusIntentParser.parse("Check train status")
        assertFalse(trainCmd is NexusCommand.WhatsAppStatusControl)
    }
}
