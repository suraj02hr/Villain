package com.example

import com.example.data.DecryptedAuditEntry
import com.example.routines.NexusRoutine
import com.example.routines.RoutineTriggerMatcher
import com.example.service.MultiTapDetector
import com.example.ui.components.CommandHistoryHelper
import com.example.ui.components.HistoryStatusFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NexusSmartTriggersAndHistoryUnitTest {

    @Test
    fun routineSerializationPreservesSmartTriggersAndLegacyRecords() {
        val custom = NexusRoutine(
            id = "custom_drive",
            name = "Highway Drive",
            triggerPhrases = listOf("highway mode", "long drive"),
            steps = listOf("Turn on Bluetooth", "Open Google Maps"),
            isBuiltIn = false,
            scheduleEnabled = true,
            scheduleHour = 8,
            scheduleMinute = 30,
            triggerOnBluetooth = true,
            bluetoothDeviceFilter = "Car Audio"
        )
        val encoded = NexusRoutine.serializeCustomList(listOf(custom))
        val decoded = NexusRoutine.deserializeCustomList(encoded)
        assertEquals(1, decoded.size)
        val item = decoded.first()
        assertEquals("Highway Drive", item.name)
        assertTrue(item.scheduleEnabled)
        assertEquals(8, item.scheduleHour)
        assertEquals(30, item.scheduleMinute)
        assertTrue(item.triggerOnBluetooth)
        assertEquals("Car Audio", item.bluetoothDeviceFilter)
        assertEquals("08:30 daily • BT: Car Audio", item.triggerBadgeSummary())

        // Legacy 4-field format must still deserialize cleanly without triggers
        val legacyRaw = "legacy_1\t<<<F>>>\tDesk\t<<<F>>>\tdesk mode\t<<<F>>>\tOpen Spotify"
        val legacy = NexusRoutine.deserializeCustomList(legacyRaw)
        assertEquals(1, legacy.size)
        assertFalse(legacy.first().hasSmartTrigger())
        assertNull(legacy.first().triggerBadgeSummary())
    }

    @Test
    fun routineTriggerMatcherHandlesScheduleDedupeAndBluetoothSpecificity() {
        val morning = NexusRoutine(
            id = "m1",
            name = "Morning",
            triggerPhrases = listOf("morning"),
            steps = listOf("Turn on Wi-Fi"),
            scheduleEnabled = true,
            scheduleHour = 7,
            scheduleMinute = 15
        )
        assertTrue(RoutineTriggerMatcher.matchesSchedule(morning, 7, 15, dayKey = 2026353, lastTriggeredDayKey = 2026352))
        assertFalse(RoutineTriggerMatcher.matchesSchedule(morning, 7, 15, dayKey = 2026353, lastTriggeredDayKey = 2026353))
        assertFalse(RoutineTriggerMatcher.matchesSchedule(morning, 7, 16, dayKey = 2026353, lastTriggeredDayKey = null))

        assertEquals(9 to 5, RoutineTriggerMatcher.parseTimeText("9:05"))
        assertNull(RoutineTriggerMatcher.parseTimeText("25:00"))
        assertNull(RoutineTriggerMatcher.parseTimeText("abc"))

        val anyBt = NexusRoutine(
            id = "bt_any",
            name = "Headphones",
            triggerPhrases = listOf("headphones"),
            steps = listOf("Open Spotify"),
            triggerOnBluetooth = true,
            bluetoothDeviceFilter = null
        )
        val carBt = NexusRoutine(
            id = "bt_car",
            name = "Car Mode",
            triggerPhrases = listOf("car"),
            steps = listOf("Open Google Maps"),
            triggerOnBluetooth = true,
            bluetoothDeviceFilter = "Sony XAV"
        )
        val matchedCar = RoutineTriggerMatcher.findBluetoothMatch(listOf(anyBt, carBt), "sony xav-ax5000")
        assertNotNull(matchedCar)
        assertEquals("bt_car", matchedCar?.id)

        val matchedFallback = RoutineTriggerMatcher.findBluetoothMatch(listOf(anyBt, carBt), "AirPods Pro")
        assertEquals("bt_any", matchedFallback?.id)

        val matchedNoName = RoutineTriggerMatcher.findBluetoothMatch(listOf(anyBt, carBt), null)
        assertEquals("bt_any", matchedNoName?.id)
    }

    @Test
    fun multiTapDetectorSeparatesSingleDoubleAndTripleTaps() {
        val detector = MultiTapDetector(multiTapWindowMs = 260L, maxTaps = 3)

        // Single tap flushes to 1
        assertNull(detector.recordTap(1000L))
        assertEquals(1, detector.flush())

        // Double tap flushes to 2
        assertNull(detector.recordTap(2000L))
        assertNull(detector.recordTap(2180L))
        assertEquals(2, detector.flush())

        // Triple tap resolves immediately to 3 without waiting
        assertNull(detector.recordTap(3000L))
        assertNull(detector.recordTap(3120L))
        assertEquals(3, detector.recordTap(3250L))
        assertNull(detector.flush())

        // Slow gap resets counter cleanly
        assertNull(detector.recordTap(4000L))
        assertNull(detector.recordTap(4500L))
        assertEquals(1, detector.flush())
    }

    @Test
    fun commandHistoryFiltersSearchStatusAndRetentionCutoff() {
        val now = 1_700_000_000_000L
        val entries = listOf(
            DecryptedAuditEntry(1, "Open WhatsApp", "Open app", "Opened WhatsApp", true, now - 1_000L),
            DecryptedAuditEntry(2, "Call Unknown", "Call", "Command unsuccessful", true, now - 2_000L),
            DecryptedAuditEntry(3, "Old command", "Open app", "Opened Chrome", true, now - (30L * 3_600_000L)),
            DecryptedAuditEntry(4, "Ancient command", "Open app", "Opened Maps", true, now - (200L * 3_600_000L))
        )

        val onlyFailed = CommandHistoryHelper.filterEntries(entries, "", HistoryStatusFilter.FAILED)
        assertEquals(listOf(2L), onlyFailed.map { it.id })

        val searchWhatsapp = CommandHistoryHelper.filterEntries(entries, "whatsapp", HistoryStatusFilter.SUCCESS)
        assertEquals(listOf(1L), searchWhatsapp.map { it.id })

        val keep24h = CommandHistoryHelper.pruneExpired(entries, CommandHistoryHelper.RETENTION_24_HOURS, now)
        assertEquals(listOf(1L, 2L), keep24h.map { it.id })

        val keep7d = CommandHistoryHelper.pruneExpired(entries, CommandHistoryHelper.RETENTION_7_DAYS, now)
        assertEquals(listOf(1L, 2L, 3L), keep7d.map { it.id })

        val keepAll = CommandHistoryHelper.pruneExpired(entries, CommandHistoryHelper.RETENTION_MANUAL_ONLY, now)
        assertEquals(4, keepAll.size)
    }
}
