package com.example.instagram

/**
 * Semantic Instagram actions supported across Reels, Posts, Search/Navigation,
 * Direct Messages, Saved Collections, Archive, and Follow/Unfollow management.
 */
enum class InstagramAction(val label: String, val isSensitive: Boolean = false) {
    // 1. Reels Control
    NEXT_REEL("Next Reel"),
    PREVIOUS_REEL("Previous Reel"),
    LIKE_REEL("Like Reel"),
    UNLIKE_REEL("Unlike Reel"),
    PAUSE_REEL("Pause Reel"),
    RESUME_REEL("Resume Reel"),
    MUTE_AUDIO("Mute Reel Audio"),
    UNMUTE_AUDIO("Unmute Reel Audio"),
    OPEN_CREATOR_PROFILE("Open Creator Profile"),
    OPEN_COMMENTS("Open Comments"),
    OPEN_SHARE_MENU("Open Share Menu"),
    SAVE_REEL("Save Reel"),
    UNSAVE_REEL("Unsave Reel"),
    READ_REEL_INFO("Read Reel Info"),

    // 2. Posts Control
    NEXT_POST("Next Post"),
    PREVIOUS_POST("Previous Post"),
    LIKE_POST("Like Post"),
    UNLIKE_POST("Unlike Post"),
    SAVE_POST("Save Post"),
    UNSAVE_POST("Unsave Post"),
    BACK_TO_FEED("Back to Feed"),

    // 3. Search & Navigation
    OPEN_HOME("Open Instagram Home"),
    OPEN_REELS("Open Reels"),
    OPEN_EXPLORE("Open Explore"),
    OPEN_SEARCH("Open Search"),
    SEARCH_QUERY("Search Instagram"),
    OPEN_SEARCH_RESULT("Open Search Result"),
    OPEN_PROFILE_BY_USERNAME("Open Profile"),
    OPEN_OWN_PROFILE("Open My Profile"),
    OPEN_MESSAGES("Open Direct Messages"),
    NAVIGATE_BACK("Instagram Back"),

    // 4. Instagram Chat / DM Control
    OPEN_DM_CHAT("Open Instagram Chat"),
    SEARCH_DM_CONVERSATIONS("Search DM Conversations"),
    READ_VISIBLE_DM("Read Visible Messages", isSensitive = true),
    OPEN_CHAT_MEDIA("Open Chat Media"),

    // 5. Saved Reels & Posts
    OPEN_SAVED_COLLECTION("Open Saved"),
    OPEN_SAVED_REELS("Open Saved Reels"),
    OPEN_SAVED_POSTS("Open Saved Posts"),
    SEARCH_SAVED_COLLECTION("Search Saved Collection"),

    // 6. Archive
    OPEN_ARCHIVE("Open Archive", isSensitive = true),
    OPEN_ARCHIVED_STORIES("Open Archived Stories", isSensitive = true),
    OPEN_ARCHIVED_POSTS("Open Archived Posts", isSensitive = true),
    RESTORE_ARCHIVED_POST("Restore Archived Post", isSensitive = true),

    // 7. Follow / Unfollow
    FOLLOW_ACCOUNT("Follow Account"),
    UNFOLLOW_ACCOUNT("Unfollow Account", isSensitive = true),
    CHECK_FOLLOW_STATUS("Check Follow Status")
}

enum class InstagramContextType {
    UNKNOWN,
    REEL,
    POST,
    PROFILE,
    CHAT,
    SEARCH,
    SAVED,
    ARCHIVE
}

enum class InstagramCapabilityTier(val label: String) {
    OFFICIAL_DEEP_LINK("Official Instagram Deep-Link"),
    ACCESSIBILITY_UI_AUTOMATED("Accessibility UI Automation"),
    GUIDED_MANUAL("Guided Manual Screen")
}

data class InstagramDispatchOutcome(
    val success: Boolean,
    val title: String,
    val detail: String,
    val capabilityTier: InstagramCapabilityTier,
    val requiresAccessibilitySetup: Boolean = false,
    val blockedPackageName: String? = null,
    val blockedAppLabel: String? = null,
    val ambiguousCandidates: List<Pair<String, String>> = emptyList(),
    val resolvedTargetLabel: String? = null,
    val updatedContext: InstagramContextType? = null
)

data class InstagramScreenFeedback(
    val handled: Boolean,
    val success: Boolean,
    val title: String,
    val detail: String,
    val spokenSummary: String? = null,
    val detectedMultipleAccounts: List<String> = emptyList()
)
