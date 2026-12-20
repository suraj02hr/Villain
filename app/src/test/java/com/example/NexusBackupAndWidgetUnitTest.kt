package com.example

import com.example.routines.NexusRoutine
import com.example.security.NexusBackupCrypto
import com.example.security.NexusBackupPayload
import com.example.service.NexusAppWidgetProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusBackupAndWidgetUnitTest {

    @Test
    fun backupCrypto_roundTripsAndRejectsWrongPasswordOrShortPassword() {
        val secretText = "VERSION=1\nWAKE=Jarvis\nFAV=Scroll down"

        val shortFail = NexusBackupCrypto.encrypt(secretText, "123")
        assertTrue(shortFail.isFailure)

        val encrypted = NexusBackupCrypto.encrypt(secretText, "StrongPass!99").getOrThrow()
        assertNotEquals(secretText, encrypted)
        assertTrue(encrypted.startsWith("NXBKP1:"))

        val decrypted = NexusBackupCrypto.decrypt(encrypted, "StrongPass!99").getOrThrow()
        assertEquals(secretText, decrypted)

        val wrongPass = NexusBackupCrypto.decrypt(encrypted, "WrongPass!99")
        assertTrue(wrongPass.isFailure)

        val tampered = encrypted.dropLast(2) + "AA"
        assertTrue(NexusBackupCrypto.decrypt(tampered, "StrongPass!99").isFailure)
    }

    @Test
    fun backupPayload_preservesSpecialCharactersRoutinesFavoritesAndAliases() {
        val customRoutine = NexusRoutine(
            id = "custom_gym",
            name = "Gym | Heavy",
            triggerPhrases = listOf("gym mode"),
            steps = listOf("Turn on Bluetooth", "Open Spotify"),
            isBuiltIn = false
        )
        val original = NexusBackupPayload(
            wakeWord = "Nexus",
            speechLanguageCode = "en-IN",
            strictOnDeviceOnly = true,
            autoSendMessagesEnabled = false,
            floatingMicSizeDp = 56,
            floatingMicIdleOpacity = 0.72f,
            floatingMicAutoEdgeSnap = false,
            pinnedFavorites = listOf("Open Instagram", "Summarize this"),
            customRoutinesRaw = NexusRoutine.serializeCustomList(listOf(customRoutine)),
            aliases = listOf(Triple("bro", "Rahul | Work", "+919876543210"))
        )

        val decoded = NexusBackupPayload.decode(original.encode()).getOrThrow()
        assertEquals("Nexus", decoded.wakeWord)
        assertEquals("en-IN", decoded.speechLanguageCode)
        assertTrue(decoded.strictOnDeviceOnly)
        assertEquals(56, decoded.floatingMicSizeDp)
        assertEquals(0.72f, decoded.floatingMicIdleOpacity, 0.001f)
        assertEquals(listOf("Open Instagram", "Summarize this"), decoded.pinnedFavorites)
        assertEquals(1, decoded.aliases.size)
        assertEquals("Rahul | Work", decoded.aliases[0].second)

        val restoredRoutines = NexusRoutine.deserializeCustomList(decoded.customRoutinesRaw)
        assertEquals(1, restoredRoutines.size)
        assertEquals("Gym | Heavy", restoredRoutines[0].name)
    }

    @Test
    fun widgetPrioritizeRoutines_putsCustomRoutinesAheadOfBuiltInPresets() {
        val custom = NexusRoutine("c1", "Gym Mode", listOf("gym"), listOf("Open Spotify"), isBuiltIn = false)
        val custom2 = NexusRoutine("c2", "Work Mode", listOf("work"), listOf("Turn on Wi-Fi"), isBuiltIn = false)
        val all = NexusRoutine.mergeWithBuiltIns(listOf(custom, custom2))

        val top3 = NexusAppWidgetProvider.prioritizeRoutines(all, limit = 3)
        assertEquals(3, top3.size)
        assertEquals("c1", top3[0].id)
        assertEquals("c2", top3[1].id)
        assertEquals("builtin_morning", top3[2].id)
    }
}
