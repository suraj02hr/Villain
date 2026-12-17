package com.example.context

import com.example.ai.ConversationContextSnapshot
import java.util.UUID

/**
 * Lightweight, privacy-first temporary conversation & screen context manager.
 *
 * Guarantees:
 * - Bounded in-memory ring buffer (max 6 recent sanitized turns; never persists to disk).
 * - Automatic TTL expiration (default 3 minutes idle) so stale references never misfire.
 * - Strict VoiceLock session isolation: locking or failing speaker authentication wipes active
 *   entities and history immediately so unauthorized speakers cannot hijack context.
 */
class NexusContextManager(
    private val ttlMillis: Long = DEFAULT_TTL_MILLIS,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private var sessionToken: String = newToken()
    private var lastActivityMs: Long = 0L

    private var lastContactName: String? = null
    private var lastAppName: String? = null
    private var lastInstagramContext: String? = null
    private var lastQuery: String? = null
    private var lastReply: String? = null
    private var currentScreenSection: String? = null
    private var selectedEntity: String? = null
    private var activeTask: String? = null
    private var lastIntent: String? = null
    private var lastCommandText: String? = null
    private var lastActionType: String? = null
    private var lastExecutionSuccess: Boolean? = null
    private var lastContextConfidence: Float = 1.0f

    private var screenSnapshot: ScreenContextSnapshot = ScreenContextSnapshot()
    private val recentTurns = ArrayDeque<ContextTurnRecord>(MAX_RECENT_TURNS + 1)

    @Synchronized
    fun snapshot(): ConversationContextSnapshot {
        expireIfStale()
        val effectiveApp = screenSnapshot.appName?.takeIf { isScreenFresh() } ?: lastAppName
        val effectiveSection = screenSnapshot.screenSection?.takeIf { isScreenFresh() } ?: currentScreenSection
        val effectiveEntity = screenSnapshot.selectedElementOrEntity?.takeIf { isScreenFresh() } ?: selectedEntity
        val effectiveActions = if (isScreenFresh()) screenSnapshot.availableUiActions else emptySet()

        return ConversationContextSnapshot(
            lastContactName = lastContactName,
            lastAppName = effectiveApp,
            lastInstagramContext = lastInstagramContext,
            lastQuery = lastQuery,
            lastReply = lastReply,
            currentScreenSection = effectiveSection,
            selectedEntity = effectiveEntity,
            activeTask = activeTask,
            lastIntent = lastIntent,
            lastCommandText = lastCommandText,
            lastActionType = lastActionType,
            availableUiActions = effectiveActions,
            lastUpdatedTimestampMs = lastActivityMs,
            voiceLockSessionId = sessionToken
        )
    }

    @Synchronized
    fun currentScreenSnapshot(): ScreenContextSnapshot {
        expireIfStale()
        return if (isScreenFresh()) screenSnapshot else ScreenContextSnapshot(
            appName = lastAppName,
            screenSection = currentScreenSection,
            selectedElementOrEntity = selectedEntity
        )
    }

    @Synchronized
    fun updateFromAccessibility(snapshot: ScreenContextSnapshot) {
        if (snapshot.foregroundPackage.isNullOrBlank() && snapshot.appName.isNullOrBlank()) return
        val now = clock()
        screenSnapshot = snapshot.copy(capturedAtMs = now)
        if (!snapshot.appName.isNullOrBlank()) {
            lastAppName = snapshot.appName
        }
        if (!snapshot.screenSection.isNullOrBlank()) {
            currentScreenSection = snapshot.screenSection
            if (snapshot.appName.equals("Instagram", ignoreCase = true)) {
                lastInstagramContext = when {
                    snapshot.screenSection.contains("Reel", ignoreCase = true) -> "REEL"
                    snapshot.screenSection.contains("Post", ignoreCase = true) -> "POST"
                    snapshot.screenSection.contains("Profile", ignoreCase = true) -> "PROFILE"
                    snapshot.screenSection.contains("Search", ignoreCase = true) ||
                        snapshot.screenSection.contains("Explore", ignoreCase = true) -> "SEARCH"
                    snapshot.screenSection.contains("Chat", ignoreCase = true) ||
                        snapshot.screenSection.contains("Direct", ignoreCase = true) -> "CHAT"
                    snapshot.screenSection.contains("Saved", ignoreCase = true) -> "SAVED"
                    snapshot.screenSection.contains("Archive", ignoreCase = true) -> "ARCHIVE"
                    else -> lastInstagramContext
                }
            }
        }
        if (!snapshot.selectedElementOrEntity.isNullOrBlank()) {
            selectedEntity = snapshot.selectedElementOrEntity
        }
        lastActivityMs = now
    }

    @Synchronized
    fun recordExecution(
        sanitizedCommandText: String,
        intentName: String,
        targetApp: String?,
        targetEntity: String?,
        screenSection: String? = null,
        instagramContext: String? = null,
        searchQuery: String? = null,
        contactName: String? = null,
        activeTaskLabel: String? = null,
        resultTitle: String,
        success: Boolean,
        confidence: Float,
        actionType: String? = null
    ) {
        expireIfStale()
        val now = clock()
        lastActivityMs = now

        if (!targetApp.isNullOrBlank()) {
            lastAppName = targetApp
        }
        if (!contactName.isNullOrBlank()) {
            lastContactName = contactName
            selectedEntity = contactName
        } else if (!targetEntity.isNullOrBlank()) {
            selectedEntity = targetEntity
        }
        if (!screenSection.isNullOrBlank()) {
            currentScreenSection = screenSection
        }
        if (!instagramContext.isNullOrBlank()) {
            lastInstagramContext = instagramContext
        }
        if (!searchQuery.isNullOrBlank()) {
            lastQuery = searchQuery
            if (selectedEntity.isNullOrBlank()) {
                selectedEntity = searchQuery
            }
        }
        if (!activeTaskLabel.isNullOrBlank()) {
            activeTask = activeTaskLabel
        }
        lastIntent = intentName
        lastCommandText = sanitizedCommandText.take(120)
        lastActionType = actionType ?: intentName
        lastExecutionSuccess = success
        lastReply = resultTitle
        lastContextConfidence = confidence.coerceIn(0f, 1f)

        if (recentTurns.size >= MAX_RECENT_TURNS) {
            recentTurns.removeFirst()
        }
        recentTurns.addLast(
            ContextTurnRecord(
                commandText = sanitizedCommandText.take(120),
                intent = intentName,
                targetApp = targetApp ?: lastAppName,
                targetEntity = targetEntity ?: selectedEntity,
                success = success,
                resultTitle = resultTitle.take(120),
                timestampMs = now
            )
        )
    }

    @Synchronized
    fun updateContactFocus(contactName: String, appName: String? = null) {
        val now = clock()
        lastActivityMs = now
        lastContactName = contactName
        selectedEntity = contactName
        if (!appName.isNullOrBlank()) {
            lastAppName = appName
        }
    }

    @Synchronized
    fun getRecentTurns(): List<ContextTurnRecord> {
        expireIfStale()
        return recentTurns.toList()
    }

    @Synchronized
    fun getLastCommandText(): String? {
        expireIfStale()
        return lastCommandText
    }

    @Synchronized
    fun getSessionToken(): String = sessionToken

    /**
     * Immediately clears all temporary conversation & screen state when VoiceLock fails,
     * locks on screen-off, or deletes/changes the enrolled profile.
     */
    @Synchronized
    fun resetOnSecurityBoundary(reason: String) {
        clearInternal()
        sessionToken = newToken()
        lastReply = reason
    }

    @Synchronized
    fun clear() {
        clearInternal()
    }

    @Synchronized
    fun buildDashboardState(
        listeningStatus: String,
        voiceLockStatus: String,
        processingStatus: String,
        isInternetAvailable: Boolean,
        accessibilityActive: Boolean,
        currentCommandOverride: String? = null
    ): ContextDashboardUiState {
        expireIfStale()
        val freshScreen = if (isScreenFresh()) screenSnapshot else null
        val appDisplay = freshScreen?.appName?.takeIf { it.isNotBlank() }
            ?: lastAppName?.takeIf { it.isNotBlank() }
            ?: "None"
        val sectionDisplay = freshScreen?.screenSection?.takeIf { it.isNotBlank() }
            ?: currentScreenSection?.takeIf { it.isNotBlank() }
            ?: if (appDisplay == "None") "Standby" else "Active"

        return ContextDashboardUiState(
            currentApp = appDisplay,
            currentSection = sectionDisplay,
            selectedEntity = selectedEntity,
            currentTask = activeTask ?: "Idle",
            currentCommand = currentCommandOverride?.takeIf { it.isNotBlank() } ?: lastCommandText ?: "None",
            processingStatus = processingStatus,
            listeningStatus = listeningStatus,
            voiceLockStatus = voiceLockStatus,
            contextConfidencePercent = (lastContextConfidence * 100f).toInt().coerceIn(0, 100),
            isInternetAvailable = isInternetAvailable,
            accessibilityActive = accessibilityActive,
            turnCount = recentTurns.size
        )
    }

    private fun expireIfStale() {
        if (lastActivityMs > 0L && (clock() - lastActivityMs) > ttlMillis) {
            clearInternal()
        }
    }

    private fun isScreenFresh(): Boolean =
        screenSnapshot.capturedAtMs > 0L && (clock() - screenSnapshot.capturedAtMs) <= SCREEN_TTL_MILLIS

    private fun clearInternal() {
        lastActivityMs = 0L
        lastContactName = null
        lastAppName = null
        lastInstagramContext = null
        lastQuery = null
        lastReply = null
        currentScreenSection = null
        selectedEntity = null
        activeTask = null
        lastIntent = null
        lastCommandText = null
        lastActionType = null
        lastExecutionSuccess = null
        lastContextConfidence = 1.0f
        screenSnapshot = ScreenContextSnapshot()
        recentTurns.clear()
    }

    companion object {
        const val DEFAULT_TTL_MILLIS = 180_000L
        const val SCREEN_TTL_MILLIS = 90_000L
        const val MAX_RECENT_TURNS = 6

        private fun newToken(): String = UUID.randomUUID().toString().take(12)
    }
}
