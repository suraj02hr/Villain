package com.example.context

/**
 * Risk tier attached to every parsed command so Layer 4/5 validation can apply
 * stricter confirmation & device-lock thresholds on high-risk actions.
 */
enum class CommandRiskLevel(val label: String) {
    LOW("Low Risk"),
    MEDIUM("Medium Risk"),
    HIGH("High Risk")
}

/**
 * Disambiguation & context sufficiency status evaluated before execution.
 */
enum class AmbiguityStatus(val label: String) {
    CLEAR("Clear"),
    AMBIGUOUS_TARGET("Ambiguous Target"),
    MISSING_REFERENCE("Missing Context"),
    INCOMPLETE_SPEECH("Incomplete Speech"),
    LOW_ASR_CONFIDENCE("Low Speech Confidence")
}

/**
 * Context-aware follow-up actions across Instagram, WhatsApp, Browser, Settings, and general UI.
 */
enum class ContextualActionType(val label: String) {
    OPEN_CHAT("Open Chat"),
    OPEN_FIRST_RESULT("Open First Result"),
    FIND_ANOTHER_RESULT("Find Another Result"),
    OPEN_LATEST_POST("Find Latest Post"),
    LIKE_CURRENT("Like Current Item"),
    OPEN_COMMENTS("Open Comments"),
    OPEN_PROFILE("Open Creator Profile"),
    OPEN_SHARE("Open Share Menu"),
    SAVE_CURRENT("Save Current Item"),
    PAUSE_MEDIA("Pause Video"),
    RESUME_MEDIA("Resume Video"),
    SCROLL_NEXT("Next Item"),
    SCROLL_PREVIOUS("Previous Item"),
    CLICK_BY_LABEL("Click Button"),
    READ_AND_SUMMARIZE_SCREEN("Read / Summarize Screen"),
    PLAY_MUSIC_SEARCH("Play Music"),
    TOGGLE_CURRENT_SETTING("Toggle Current Setting"),
    NAVIGATE_BACK("Go Back"),
    REPEAT_LAST_TASK("Repeat Last Task"),
    CONTINUE_TASK("Continue Task")
}

/**
 * Lightweight, privacy-respecting snapshot of permitted visible screen context.
 * Never retains passwords, OTPs, keystrokes, or private message transcripts.
 */
data class ScreenContextSnapshot(
    val foregroundPackage: String? = null,
    val appName: String? = null,
    val screenSection: String? = null,
    val selectedElementOrEntity: String? = null,
    val availableUiActions: Set<String> = emptySet(),
    val fromAccessibility: Boolean = false,
    val capturedAtMs: Long = 0L
) {
    fun toSummary(): String {
        val parts = buildList {
            appName?.takeIf { it.isNotBlank() }?.let { add("App=$it") }
            screenSection?.takeIf { it.isNotBlank() }?.let { add("Section=$it") }
            selectedElementOrEntity?.takeIf { it.isNotBlank() }?.let { add("Selected=$it") }
            if (availableUiActions.isNotEmpty()) {
                add("Actions=${availableUiActions.take(4).joinToString(",")}")
            }
        }
        return if (parts.isEmpty()) "None" else parts.joinToString(" | ")
    }
}

/**
 * Unified structured command metadata shared across Offline NLU, ContextResolver,
 * Gemini AI fallback, Security Validation, and Execution Engine.
 */
data class StructuredCommandMetadata(
    val intent: String,
    val targetApp: String? = null,
    val action: String,
    val targetEntity: String? = null,
    val inputText: String? = null,
    val screenContext: String? = null,
    val previousTaskRef: String? = null,
    val requiredPermissions: List<String> = emptyList(),
    val confidenceScore: Float = 1.0f,
    val ambiguityStatus: AmbiguityStatus = AmbiguityStatus.CLEAR,
    val riskLevel: CommandRiskLevel = CommandRiskLevel.LOW,
    val executionParams: Map<String, String> = emptyMap(),
    val resolvedFromContext: Boolean = false
)

/**
 * Bounded, sanitized record of a single turn in the temporary conversation memory.
 */
data class ContextTurnRecord(
    val commandText: String,
    val intent: String,
    val targetApp: String?,
    val targetEntity: String?,
    val success: Boolean,
    val resultTitle: String,
    val timestampMs: Long
)

/**
 * Privacy-safe UI telemetry displayed on the Nexus dashboard.
 */
data class ContextDashboardUiState(
    val currentApp: String = "None",
    val currentSection: String = "Standby",
    val selectedEntity: String? = null,
    val currentTask: String = "Idle",
    val currentCommand: String = "None",
    val processingStatus: String = "Ready",
    val listeningStatus: String = "Idle",
    val voiceLockStatus: String = "Standard",
    val contextConfidencePercent: Int = 100,
    val isInternetAvailable: Boolean = true,
    val accessibilityActive: Boolean = false,
    val turnCount: Int = 0
)
