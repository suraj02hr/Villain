package com.example.instagram

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.accessibility.NexusAccessibilityService
import com.example.data.DecryptedContactAlias
import com.example.messaging.isPackageInstalled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Pure JVM-testable Instagram target/nickname resolver and command coordinator.
 * Integrates existing encrypted contact aliases, official Instagram deep-links,
 * Green-Tick app permission enforcement, and scoped NexusAccessibilityService UI control.
 */
object InstagramTargetResolver {

    private val usernameCharRegex = Regex("^[a-zA-Z0-9._]{1,30}$")

    fun sanitizeHandleOrNull(raw: String?): String? {
        val clean = raw.orEmpty().trim().removePrefix("@").trim()
        if (clean.isEmpty()) return null
        return clean.takeIf { usernameCharRegex.matches(it) }
    }

    /**
     * Resolves a spoken nickname, contact name, or `@username` against Nexus encrypted aliases
     * and optional contact pairs. Never guesses if multiple accounts match.
     */
    fun resolveAccountCandidates(
        query: String,
        encryptedAliases: List<DecryptedContactAlias>,
        phoneContacts: List<Pair<String, String>> = emptyList()
    ): List<Pair<String, String>> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val lower = trimmed.lowercase()
        val noAtLower = lower.removePrefix("@")

        // Explicit @username -> exact handle candidate unless multiple aliases map differently
        if (trimmed.startsWith("@")) {
            val handle = sanitizeHandleOrNull(trimmed) ?: return emptyList()
            val matchingAliases = encryptedAliases.filter {
                it.phoneNumber.trim().removePrefix("@").equals(handle, ignoreCase = true) ||
                    it.alias.equals(noAtLower, ignoreCase = true)
            }
            if (matchingAliases.size > 1) {
                return matchingAliases.map { it.targetName to normalizeInstagramHandleDisplay(it.phoneNumber) }.distinctBy { it.second.lowercase() }
            }
            val matched = matchingAliases.firstOrNull()
            return listOf((matched?.targetName ?: "@$handle") to "@$handle")
        }

        // 1. Exact alias or target name in Nexus encrypted contact aliases
        val exactAliases = encryptedAliases.filter {
            it.alias.lowercase() == lower ||
                it.targetName.lowercase() == lower ||
                it.phoneNumber.trim().removePrefix("@").lowercase() == noAtLower
        }
        if (exactAliases.isNotEmpty()) {
            return exactAliases.map { alias ->
                val targetHandle = if (alias.phoneNumber.trim().startsWith("@") ||
                    sanitizeHandleOrNull(alias.phoneNumber) != null && !alias.phoneNumber.all { it.isDigit() || it == '+' }
                ) {
                    normalizeInstagramHandleDisplay(alias.phoneNumber)
                } else {
                    alias.phoneNumber
                }
                alias.targetName to targetHandle
            }.distinctBy { "${it.first.lowercase()}|${it.second.lowercase()}" }
        }

        // 2. Partial alias matches
        val partialAliases = encryptedAliases.filter {
            it.alias.lowercase().contains(lower) || it.targetName.lowercase().contains(lower)
        }.map { it.targetName to it.phoneNumber }

        // 3. Phone contact matches (useful for finding display names when aliases aren't saved yet)
        val exactContacts = phoneContacts.filter { it.first.lowercase() == lower }
        if (exactContacts.isNotEmpty()) {
            return (partialAliases + exactContacts).distinctBy { "${it.first.lowercase()}|${it.second}" }
        }

        val partialContacts = phoneContacts.filter {
            val cLower = it.first.lowercase()
            cLower.contains(lower) || lower.contains(cLower)
        }
        return (partialAliases + partialContacts).distinctBy { "${it.first.lowercase()}|${it.second}" }
    }

    fun normalizeInstagramHandleDisplay(raw: String): String {
        val clean = raw.trim().removePrefix("@")
        return if (clean.isEmpty()) "" else "@$clean"
    }
}

class NexusInstagramManager(private val context: Context) {

    fun isInstagramInstalled(): Boolean =
        isPackageInstalled(context, INSTAGRAM_PACKAGE)

    fun checkInstagramPermission(permittedPackages: Set<String>): InstagramDispatchOutcome? {
        if (!isInstagramInstalled()) {
            return InstagramDispatchOutcome(
                success = false,
                title = "Instagram is not installed",
                detail = "Install Instagram to use Instagram voice controls.",
                capabilityTier = InstagramCapabilityTier.GUIDED_MANUAL
            )
        }
        if (INSTAGRAM_PACKAGE !in permittedPackages) {
            return InstagramDispatchOutcome(
                success = false,
                title = "Permission required for Instagram",
                detail = "Grant green-tick permission to Instagram in the Apps tab before Nexus can control it.",
                capabilityTier = InstagramCapabilityTier.GUIDED_MANUAL,
                blockedPackageName = INSTAGRAM_PACKAGE,
                blockedAppLabel = "Instagram"
            )
        }
        return null
    }

    suspend fun executeAction(
        action: InstagramAction,
        targetQuery: String?,
        permittedPackages: Set<String>,
        encryptedAliases: List<DecryptedContactAlias>,
        phoneContacts: List<Pair<String, String>>,
        allowSensitiveRead: Boolean
    ): InstagramDispatchOutcome {
        checkInstagramPermission(permittedPackages)?.let { return it }

        // Resolve nicknames/handles safely for account-targeted commands
        val needsAccountResolution = action in setOf(
            InstagramAction.OPEN_PROFILE_BY_USERNAME,
            InstagramAction.OPEN_DM_CHAT,
            InstagramAction.FOLLOW_ACCOUNT,
            InstagramAction.UNFOLLOW_ACCOUNT,
            InstagramAction.CHECK_FOLLOW_STATUS
        ) && !targetQuery.isNullOrBlank()

        var resolvedHandle: String? = null
        var resolvedLabel: String? = targetQuery?.trim()

        if (needsAccountResolution) {
            val query = targetQuery.trim()
            val candidates = InstagramTargetResolver.resolveAccountCandidates(query, encryptedAliases, phoneContacts)
            if (candidates.size > 1) {
                return InstagramDispatchOutcome(
                    success = false,
                    title = "Multiple accounts match \"$query\"",
                    detail = "Select the exact Instagram account or nickname before continuing.",
                    capabilityTier = InstagramCapabilityTier.GUIDED_MANUAL,
                    ambiguousCandidates = candidates.take(4)
                )
            }
            if (candidates.size == 1) {
                val chosen = candidates.first()
                resolvedLabel = chosen.first
                resolvedHandle = InstagramTargetResolver.sanitizeHandleOrNull(chosen.second)
                    ?: InstagramTargetResolver.sanitizeHandleOrNull(query)
            } else {
                // Single-token spoken handle without spaces can still open profile/search cleanly when user explicitly says @username or profile
                resolvedHandle = InstagramTargetResolver.sanitizeHandleOrNull(query)
                if (action == InstagramAction.UNFOLLOW_ACCOUNT && !query.startsWith("@")) {
                    return InstagramDispatchOutcome(
                        success = false,
                        title = "Verify exact account before unfollowing",
                        detail = "Save \"$query\"'s Instagram @username in Privacy → Contact Nicknames or specify @username before unfollowing.",
                        capabilityTier = InstagramCapabilityTier.GUIDED_MANUAL
                    )
                }
            }
        }

        // 1. Official Deep-Link Fast Path (Home, Explore, Reels, Profile by @username, Direct Inbox)
        when (action) {
            InstagramAction.OPEN_PROFILE_BY_USERNAME -> {
                if (!resolvedHandle.isNullOrBlank()) {
                    val opened = launchInstagramUri("https://www.instagram.com/$resolvedHandle/")
                    return InstagramDispatchOutcome(
                        success = opened,
                        title = if (opened) "Opened @$resolvedHandle on Instagram" else "Could not open @$resolvedHandle",
                        detail = if (opened) "Launched profile via Instagram deep-link." else "Instagram declined the profile link.",
                        capabilityTier = InstagramCapabilityTier.OFFICIAL_DEEP_LINK,
                        resolvedTargetLabel = resolvedLabel,
                        updatedContext = InstagramContextType.PROFILE
                    )
                }
            }

            InstagramAction.OPEN_EXPLORE -> {
                val opened = launchInstagramUri("https://www.instagram.com/explore/")
                if (opened) {
                    return InstagramDispatchOutcome(
                        success = true,
                        title = "Opened Instagram Explore",
                        detail = "Navigated to Instagram Explore page.",
                        capabilityTier = InstagramCapabilityTier.OFFICIAL_DEEP_LINK,
                        updatedContext = InstagramContextType.SEARCH
                    )
                }
            }

            InstagramAction.OPEN_REELS -> {
                val opened = launchInstagramUri("https://www.instagram.com/reels/")
                if (opened) {
                    return InstagramDispatchOutcome(
                        success = true,
                        title = "Opened Instagram Reels",
                        detail = "Launched Instagram Reels feed.",
                        capabilityTier = InstagramCapabilityTier.OFFICIAL_DEEP_LINK,
                        updatedContext = InstagramContextType.REEL
                    )
                }
            }

            InstagramAction.OPEN_MESSAGES -> {
                if (launchInstagramUri("https://www.instagram.com/direct/inbox/")) {
                    return InstagramDispatchOutcome(
                        success = true,
                        title = "Opened Instagram Messages",
                        detail = "Launched Instagram Direct inbox.",
                        capabilityTier = InstagramCapabilityTier.OFFICIAL_DEEP_LINK,
                        updatedContext = InstagramContextType.CHAT
                    )
                }
            }

            InstagramAction.FOLLOW_ACCOUNT,
            InstagramAction.UNFOLLOW_ACCOUNT,
            InstagramAction.CHECK_FOLLOW_STATUS -> {
                if (!resolvedHandle.isNullOrBlank()) {
                    launchInstagramUri("https://www.instagram.com/$resolvedHandle/")
                    delay(850L)
                } else {
                    bringInstagramToForeground()
                }
            }

            InstagramAction.OPEN_DM_CHAT -> {
                launchInstagramUri("https://www.instagram.com/direct/inbox/")
                delay(750L)
            }

            else -> {
                bringInstagramToForeground()
            }
        }

        // 2. Accessibility UI Automation Path (Reels, Posts, Likes, Comments, Search, Saved, Archive, DM read)
        val service = NexusAccessibilityService.getActiveInstance()
        if (service == null || !NexusAccessibilityService.isConnected()) {
            val openedMain = bringInstagramToForeground()
            val remainingGuide = buildManualGuidance(action, resolvedLabel ?: targetQuery)
            return InstagramDispatchOutcome(
                success = false,
                title = "${action.label} needs Accessibility Control",
                detail = if (openedMain) {
                    "Instagram was opened. Enable Nexus Instagram Voice Control in Android Accessibility Settings for hands-free ${action.label}, or $remainingGuide"
                } else {
                    "Enable Nexus Instagram Voice Control in Android Accessibility Settings to automate ${action.label}."
                },
                capabilityTier = InstagramCapabilityTier.GUIDED_MANUAL,
                requiresAccessibilitySetup = true,
                resolvedTargetLabel = resolvedLabel,
                updatedContext = inferContextForAction(action)
            )
        }

        // Wait asynchronously up to 1.3s for Instagram window to return to foreground after Nexus voice sheet
        val windowReady = waitForInstagramWindow()
        if (!windowReady) {
            return InstagramDispatchOutcome(
                success = false,
                title = "Waiting for Instagram screen",
                detail = "Bring Instagram onto the screen, then repeat \"${action.label}\".",
                capabilityTier = InstagramCapabilityTier.GUIDED_MANUAL
            )
        }

        val uiQuery = resolvedHandle ?: resolvedLabel ?: targetQuery
        val feedback = service.executeInstagramAction(
            action = action,
            query = uiQuery,
            allowSensitiveRead = allowSensitiveRead
        )

        if (feedback.detectedMultipleAccounts.size > 1) {
            return InstagramDispatchOutcome(
                success = false,
                title = feedback.title,
                detail = feedback.detail,
                capabilityTier = InstagramCapabilityTier.ACCESSIBILITY_UI_AUTOMATED,
                ambiguousCandidates = feedback.detectedMultipleAccounts.map { it to it }
            )
        }

        return InstagramDispatchOutcome(
            success = feedback.success,
            title = feedback.title,
            detail = feedback.detail,
            capabilityTier = if (feedback.handled) {
                InstagramCapabilityTier.ACCESSIBILITY_UI_AUTOMATED
            } else {
                InstagramCapabilityTier.GUIDED_MANUAL
            },
            resolvedTargetLabel = resolvedLabel,
            updatedContext = inferContextForAction(action)
        )
    }

    private suspend fun waitForInstagramWindow(): Boolean = withContext(Dispatchers.IO) {
        if (NexusAccessibilityService.isInstagramWindowActive()) return@withContext true
        repeat(10) {
            delay(130L)
            if (NexusAccessibilityService.isInstagramWindowActive()) return@withContext true
        }
        false
    }

    private fun launchInstagramUri(url: String): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            setPackage(INSTAGRAM_PACKAGE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    private fun bringInstagramToForeground(): Boolean {
        if (NexusAccessibilityService.isInstagramWindowActive()) return true
        val launch = context.packageManager.getLaunchIntentForPackage(INSTAGRAM_PACKAGE)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        } ?: return false
        return runCatching {
            context.startActivity(launch)
            true
        }.getOrDefault(false)
    }

    private fun buildManualGuidance(action: InstagramAction, target: String?): String {
        val t = target?.takeIf { it.isNotBlank() }
        return when (action) {
            InstagramAction.NEXT_REEL -> "swipe up on Reels manually."
            InstagramAction.PREVIOUS_REEL -> "swipe down on Reels manually."
            InstagramAction.LIKE_REEL, InstagramAction.LIKE_POST -> "tap the Heart button manually."
            InstagramAction.SAVE_REEL, InstagramAction.SAVE_POST -> "tap the Bookmark icon manually."
            InstagramAction.OPEN_ARCHIVE, InstagramAction.OPEN_ARCHIVED_STORIES, InstagramAction.OPEN_ARCHIVED_POSTS ->
                "open Profile → Menu (≡) → Archive manually."
            InstagramAction.OPEN_SAVED_COLLECTION, InstagramAction.OPEN_SAVED_REELS, InstagramAction.OPEN_SAVED_POSTS ->
                "open Profile → Menu (≡) → Saved manually."
            InstagramAction.FOLLOW_ACCOUNT, InstagramAction.UNFOLLOW_ACCOUNT ->
                "tap Follow / Following on ${t ?: "the profile"} manually."
            else -> "complete ${action.label} inside Instagram."
        }
    }

    private fun inferContextForAction(action: InstagramAction): InstagramContextType? = when (action) {
        InstagramAction.NEXT_REEL, InstagramAction.PREVIOUS_REEL, InstagramAction.LIKE_REEL,
        InstagramAction.UNLIKE_REEL, InstagramAction.PAUSE_REEL, InstagramAction.RESUME_REEL,
        InstagramAction.SAVE_REEL, InstagramAction.UNSAVE_REEL, InstagramAction.OPEN_REELS,
        InstagramAction.READ_REEL_INFO -> InstagramContextType.REEL

        InstagramAction.NEXT_POST, InstagramAction.PREVIOUS_POST, InstagramAction.LIKE_POST,
        InstagramAction.UNLIKE_POST, InstagramAction.SAVE_POST, InstagramAction.UNSAVE_POST,
        InstagramAction.BACK_TO_FEED, InstagramAction.OPEN_HOME -> InstagramContextType.POST

        InstagramAction.OPEN_CREATOR_PROFILE, InstagramAction.OPEN_PROFILE_BY_USERNAME,
        InstagramAction.OPEN_OWN_PROFILE, InstagramAction.FOLLOW_ACCOUNT,
        InstagramAction.UNFOLLOW_ACCOUNT, InstagramAction.CHECK_FOLLOW_STATUS -> InstagramContextType.PROFILE

        InstagramAction.OPEN_MESSAGES, InstagramAction.OPEN_DM_CHAT,
        InstagramAction.SEARCH_DM_CONVERSATIONS, InstagramAction.READ_VISIBLE_DM,
        InstagramAction.OPEN_CHAT_MEDIA -> InstagramContextType.CHAT

        InstagramAction.OPEN_EXPLORE, InstagramAction.OPEN_SEARCH,
        InstagramAction.SEARCH_QUERY, InstagramAction.OPEN_SEARCH_RESULT -> InstagramContextType.SEARCH

        InstagramAction.OPEN_SAVED_COLLECTION, InstagramAction.OPEN_SAVED_REELS,
        InstagramAction.OPEN_SAVED_POSTS, InstagramAction.SEARCH_SAVED_COLLECTION -> InstagramContextType.SAVED

        InstagramAction.OPEN_ARCHIVE, InstagramAction.OPEN_ARCHIVED_STORIES,
        InstagramAction.OPEN_ARCHIVED_POSTS, InstagramAction.RESTORE_ARCHIVED_POST -> InstagramContextType.ARCHIVE

        else -> null
    }

    companion object {
        const val INSTAGRAM_PACKAGE = "com.instagram.android"
    }
}
