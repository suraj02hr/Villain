package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.context.ContextualActionType
import com.example.context.ScreenContextSnapshot
import com.example.instagram.InstagramAction
import com.example.instagram.InstagramScreenFeedback
import com.example.voice.DesiredToggleState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/**
 * Privacy-first Accessibility Service activated ONLY when the user explicitly grants permission.
 * Provides sanitized structural screen context (app name, section/tab, available UI affordances)
 * and executes VoiceLock-authorized UI gestures/clicks across permitted apps without retaining
 * passwords or private messages.
 */
class NexusAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        runCatching {
            val pkg = event?.packageName?.toString()
            if (!pkg.isNullOrBlank() && pkg != packageName) {
                currentForegroundPackage = pkg
                val now = System.currentTimeMillis()
                if (now - lastContextSampleMs >= CONTEXT_DEBOUNCE_MS) {
                    lastContextSampleMs = now
                    extractSanitizedScreenSnapshot(pkg)?.let { snap ->
                        _screenContext.value = snap
                    }
                }
            }
        }
    }

    override fun onInterrupt() {
        // No persistent state held
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
        currentForegroundPackage = null
        _screenContext.value = ScreenContextSnapshot()
        super.onDestroy()
    }

    suspend fun executeInstagramAction(
        action: InstagramAction,
        query: String? = null,
        allowSensitiveRead: Boolean = false
    ): InstagramScreenFeedback {
        val now = System.currentTimeMillis()
        val opKey = "${action.name}|${query.orEmpty().lowercase()}"
        if (opKey == lastActionKey && (now - lastActionTimestampMs) < ACTION_COOLDOWN_MS) {
            return InstagramScreenFeedback(
                handled = true,
                success = false,
                title = "Duplicate action prevented",
                detail = "Skipped repeated ${action.label} within cooldown window."
            )
        }
        lastActionKey = opKey
        lastActionTimestampMs = now

        val root = rootInActiveWindow
        if (root == null || root.packageName?.toString() != INSTAGRAM_PACKAGE) {
            return InstagramScreenFeedback(
                handled = false,
                success = false,
                title = "Instagram window not active",
                detail = "Bring Instagram onto the screen first so Nexus can complete ${action.label}."
            )
        }

        val nodes = collectNodes(root)
        return when (action) {
            InstagramAction.NEXT_REEL -> performScrollGesture(forward = true, label = "Next Reel")
            InstagramAction.PREVIOUS_REEL -> performScrollGesture(forward = false, label = "Previous Reel")
            InstagramAction.NEXT_POST -> performScrollGesture(forward = true, label = "Next Post", fractionDelta = 0.45f)
            InstagramAction.PREVIOUS_POST -> performScrollGesture(forward = false, label = "Previous Post", fractionDelta = 0.45f)

            InstagramAction.LIKE_REEL, InstagramAction.LIKE_POST ->
                handleToggleButton(
                    nodes = nodes,
                    targetKeywords = listOf("like"),
                    alreadyActiveKeywords = listOf("liked", "unlike"),
                    wantActive = true,
                    activeLabel = "Liked",
                    inactiveLabel = "Like button",
                    actionNoun = if (action == InstagramAction.LIKE_REEL) "Reel" else "Post"
                )

            InstagramAction.UNLIKE_REEL, InstagramAction.UNLIKE_POST ->
                handleToggleButton(
                    nodes = nodes,
                    targetKeywords = listOf("liked", "unlike", "like"),
                    alreadyActiveKeywords = listOf("liked", "unlike"),
                    wantActive = false,
                    activeLabel = "Liked",
                    inactiveLabel = "Unliked",
                    actionNoun = if (action == InstagramAction.UNLIKE_REEL) "Reel" else "Post"
                )

            InstagramAction.SAVE_REEL, InstagramAction.SAVE_POST ->
                handleToggleButton(
                    nodes = nodes,
                    targetKeywords = listOf("add to saved", "save"),
                    alreadyActiveKeywords = listOf("remove from saved", "saved", "unsave"),
                    wantActive = true,
                    activeLabel = "Saved",
                    inactiveLabel = "Save button",
                    actionNoun = if (action == InstagramAction.SAVE_REEL) "Reel" else "Post"
                )

            InstagramAction.UNSAVE_REEL, InstagramAction.UNSAVE_POST ->
                handleToggleButton(
                    nodes = nodes,
                    targetKeywords = listOf("remove from saved", "saved", "unsave", "save"),
                    alreadyActiveKeywords = listOf("remove from saved", "saved", "unsave"),
                    wantActive = false,
                    activeLabel = "Saved",
                    inactiveLabel = "Unsaved",
                    actionNoun = if (action == InstagramAction.UNSAVE_REEL) "Reel" else "Post"
                )

            InstagramAction.PAUSE_REEL, InstagramAction.RESUME_REEL -> handlePauseOrResume(nodes, action)
            InstagramAction.MUTE_AUDIO, InstagramAction.UNMUTE_AUDIO -> handleMuteOrUnmute(nodes, action)

            InstagramAction.OPEN_CREATOR_PROFILE -> clickFirstMatching(
                nodes = nodes,
                descriptions = listOf("view profile", "profile picture", "go to profile"),
                idHints = listOf("username", "profile_name", "row_feed_photo_profile_name", "clips_author_username"),
                successTitle = "Opened creator profile",
                failDetail = "Creator profile button wasn't visible on the current Instagram screen."
            )

            InstagramAction.OPEN_COMMENTS -> clickFirstMatching(
                nodes = nodes,
                descriptions = listOf("comment", "comments", "view all comments"),
                idHints = listOf("row_feed_button_comment", "comment_button", "clips_comment"),
                successTitle = "Opened comments",
                failDetail = "Comments icon wasn't visible on the current Instagram screen."
            )

            InstagramAction.OPEN_SHARE_MENU -> clickFirstMatching(
                nodes = nodes,
                descriptions = listOf("share", "send post", "share reel", "send"),
                idHints = listOf("row_feed_button_share", "direct_share", "share_button"),
                successTitle = "Opened share menu",
                failDetail = "Share icon wasn't visible on the current screen."
            )

            InstagramAction.READ_REEL_INFO -> readVisibleReelInfo(nodes)

            InstagramAction.NAVIGATE_BACK, InstagramAction.BACK_TO_FEED -> {
                val ok = performGlobalAction(GLOBAL_ACTION_BACK)
                InstagramScreenFeedback(
                    handled = true,
                    success = ok,
                    title = if (ok) "Navigated back in Instagram" else "Back action unavailable",
                    detail = if (ok) "Returned to the previous Instagram screen." else "Press Back manually in Instagram."
                )
            }

            InstagramAction.OPEN_HOME -> clickFirstMatching(
                nodes, listOf("home"), listOf("feed_tab"), "Opened Instagram Home", "Home tab wasn't visible."
            )
            InstagramAction.OPEN_REELS -> clickFirstMatching(
                nodes, listOf("reels"), listOf("clips_tab"), "Opened Instagram Reels", "Reels tab wasn't visible."
            )
            InstagramAction.OPEN_EXPLORE, InstagramAction.OPEN_SEARCH -> clickFirstMatching(
                nodes, listOf("search and explore", "explore", "search"), listOf("search_tab", "action_bar_search_edit_text"),
                "Opened Instagram Search & Explore", "Search tab wasn't visible."
            )
            InstagramAction.OPEN_OWN_PROFILE -> clickFirstMatching(
                nodes, listOf("profile"), listOf("profile_tab"), "Opened your Profile", "Profile tab wasn't visible."
            )
            InstagramAction.OPEN_MESSAGES -> clickFirstMatching(
                nodes, listOf("messages", "direct", "unread", "send message"), listOf("action_bar_inbox_button"),
                "Opened Instagram Messages", "Direct Messages icon wasn't visible."
            )

            InstagramAction.SEARCH_QUERY -> handleSearchQuery(nodes, query.orEmpty())
            InstagramAction.OPEN_SEARCH_RESULT -> handleOpenSearchResult(nodes, query.orEmpty())

            InstagramAction.OPEN_DM_CHAT, InstagramAction.SEARCH_DM_CONVERSATIONS ->
                handleDmSearchOrOpen(nodes, query.orEmpty(), openFirstUnique = action == InstagramAction.OPEN_DM_CHAT)

            InstagramAction.READ_VISIBLE_DM -> {
                if (!allowSensitiveRead) {
                    InstagramScreenFeedback(
                        handled = true,
                        success = false,
                        title = "Authorization required",
                        detail = "VoiceLock + Device Verification required before reading visible messages."
                    )
                } else {
                    readVisibleDmMessages(nodes)
                }
            }

            InstagramAction.OPEN_CHAT_MEDIA -> clickFirstMatching(
                nodes,
                descriptions = listOf("shared media", "media", "photo", "video"),
                idHints = listOf("media_thumbnail", "message_media", "image_view"),
                successTitle = "Opened shared chat media",
                failDetail = "No shared photo or video thumbnail is currently visible in this chat."
            )

            InstagramAction.OPEN_SAVED_COLLECTION,
            InstagramAction.OPEN_SAVED_REELS,
            InstagramAction.OPEN_SAVED_POSTS,
            InstagramAction.SEARCH_SAVED_COLLECTION -> handleSavedNavigation(nodes, action)

            InstagramAction.OPEN_ARCHIVE,
            InstagramAction.OPEN_ARCHIVED_STORIES,
            InstagramAction.OPEN_ARCHIVED_POSTS,
            InstagramAction.RESTORE_ARCHIVED_POST -> handleArchiveNavigation(nodes, action)

            InstagramAction.FOLLOW_ACCOUNT,
            InstagramAction.UNFOLLOW_ACCOUNT,
            InstagramAction.CHECK_FOLLOW_STATUS -> handleFollowAction(nodes, action, query)

            else -> InstagramScreenFeedback(
                handled = false,
                success = false,
                title = "Opened Instagram",
                detail = "Complete ${action.label} manually inside Instagram."
            )
        }
    }

    private suspend fun performScrollGesture(
        forward: Boolean,
        label: String,
        fractionDelta: Float = 0.56f
    ): InstagramScreenFeedback {
        val dm = resources.displayMetrics
        val x = dm.widthPixels * 0.5f
        val startY = dm.heightPixels * if (forward) (0.5f + fractionDelta * 0.5f) else (0.5f - fractionDelta * 0.5f)
        val endY = dm.heightPixels * if (forward) (0.5f - fractionDelta * 0.5f) else (0.5f + fractionDelta * 0.5f)
        val path = Path().apply {
            moveTo(x, startY.coerceIn(80f, dm.heightPixels - 80f))
            lineTo(x, endY.coerceIn(80f, dm.heightPixels - 80f))
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 210L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = runCatching {
            suspendCancellableCoroutine<Boolean> { cont ->
                val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                }, null)
                if (!dispatched && cont.isActive) cont.resume(false)
            }
        }.getOrDefault(false)
        return InstagramScreenFeedback(
            handled = true,
            success = ok,
            title = if (ok) label else "$label gesture blocked",
            detail = if (ok) "Scrolled cleanly inside Instagram." else "System gesture was interrupted; swipe manually."
        )
    }

    private fun handleToggleButton(
        nodes: List<AccessibilityNodeInfo>,
        targetKeywords: List<String>,
        alreadyActiveKeywords: List<String>,
        wantActive: Boolean,
        activeLabel: String,
        inactiveLabel: String,
        actionNoun: String
    ): InstagramScreenFeedback {
        val candidate = nodes.firstOrNull { node ->
            val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
            val text = node.text?.toString()?.lowercase().orEmpty()
            val id = node.viewIdResourceName?.lowercase().orEmpty()
            val matchesDesc = targetKeywords.any { kw -> desc == kw || desc.startsWith("$kw ") || text == kw }
            val matchesAlready = alreadyActiveKeywords.any { kw -> desc.contains(kw) || text.contains(kw) }
            val matchesId = (targetKeywords.contains("like") && id.contains("like")) ||
                (targetKeywords.contains("save") && id.contains("save"))
            (matchesDesc || matchesAlready || matchesId) && findClickableAncestor(node) != null
        } ?: return InstagramScreenFeedback(
            handled = false,
            success = false,
            title = "$actionNoun $inactiveLabel not found",
            detail = "No visible $inactiveLabel found on the active Instagram screen."
        )

        val desc = candidate.contentDescription?.toString()?.lowercase().orEmpty()
        val isCurrentlyActive = candidate.isSelected ||
            alreadyActiveKeywords.any { kw -> desc.contains(kw) && !(kw == "save" && desc.contains("add to saved")) }

        if (wantActive && isCurrentlyActive) {
            return InstagramScreenFeedback(
                handled = true,
                success = true,
                title = "$actionNoun already $activeLabel",
                detail = "Avoided duplicate tap — this $actionNoun is already ${activeLabel.lowercase()}."
            )
        }
        if (!wantActive && !isCurrentlyActive) {
            return InstagramScreenFeedback(
                handled = true,
                success = true,
                title = "$actionNoun already not ${activeLabel.lowercase()}",
                detail = "No change needed."
            )
        }

        val tapped = performClick(candidate)
        return InstagramScreenFeedback(
            handled = true,
            success = tapped,
            title = if (tapped) {
                if (wantActive) "$actionNoun $activeLabel" else "$actionNoun $inactiveLabel"
            } else "Tap failed",
            detail = if (tapped) "Updated $actionNoun status in Instagram." else "Could not tap the button; tap manually."
        )
    }

    private suspend fun handlePauseOrResume(
        nodes: List<AccessibilityNodeInfo>,
        action: InstagramAction
    ): InstagramScreenFeedback {
        val explicitKeywords = if (action == InstagramAction.PAUSE_REEL) listOf("pause", "pause video") else listOf("play", "resume", "play video")
        val explicitNode = nodes.firstOrNull { n ->
            val d = n.contentDescription?.toString()?.lowercase().orEmpty()
            explicitKeywords.any { d.contains(it) } && findClickableAncestor(n) != null
        }
        if (explicitNode != null && performClick(explicitNode)) {
            return InstagramScreenFeedback(true, true, action.label, "Triggered playback toggle button.")
        }
        // Reels toggles pause/play on center tap when player container is visible
        val playerNode = nodes.firstOrNull { n ->
            val id = n.viewIdResourceName?.lowercase().orEmpty()
            id.contains("clips_video") || id.contains("video_player") || id.contains("reel_viewer")
        }
        if (playerNode != null) {
            val rect = Rect()
            playerNode.getBoundsInScreen(rect)
            val cx = rect.exactCenterX()
            val cy = rect.exactCenterY()
            val path = Path().apply { moveTo(cx, cy) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
            val ok = suspendCancellableCoroutine<Boolean> { cont ->
                val dispatched = dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }
                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                }, null)
                if (!dispatched && cont.isActive) cont.resume(false)
            }
            return InstagramScreenFeedback(
                handled = true,
                success = ok,
                title = if (ok) action.label else "Playback tap interrupted",
                detail = if (ok) "Tapped Reel video player." else "Tap the video center in Instagram to pause or resume."
            )
        }
        return InstagramScreenFeedback(
            handled = false,
            success = false,
            title = "Reel player not visible",
            detail = "Open a Reel first, or tap the center of the Reel to pause/resume."
        )
    }

    private fun handleMuteOrUnmute(
        nodes: List<AccessibilityNodeInfo>,
        action: InstagramAction
    ): InstagramScreenFeedback {
        val wantMute = action == InstagramAction.MUTE_AUDIO
        val audioBtn = nodes.firstOrNull { n ->
            val d = n.contentDescription?.toString()?.lowercase().orEmpty()
            val id = n.viewIdResourceName?.lowercase().orEmpty()
            (d.contains("audio") || d.contains("sound") || d.contains("mute") || d.contains("unmute") || id.contains("audio_icon") || id.contains("volume")) &&
                findClickableAncestor(n) != null
        } ?: return InstagramScreenFeedback(
            handled = false,
            success = false,
            title = "Audio button not visible",
            detail = "No mute/unmute icon found on this screen. Use device volume buttons or tap the video."
        )
        val desc = audioBtn.contentDescription?.toString()?.lowercase().orEmpty()
        val currentlyMuted = desc.contains("audio is off") || desc.contains("sound is off") || desc.contains("muted") || desc == "unmute"
        if (wantMute && currentlyMuted) {
            return InstagramScreenFeedback(true, true, "Reel audio already muted", "No tap needed.")
        }
        if (!wantMute && !currentlyMuted && (desc.contains("on") || desc == "mute")) {
            return InstagramScreenFeedback(true, true, "Reel audio already unmuted", "No tap needed.")
        }
        val ok = performClick(audioBtn)
        return InstagramScreenFeedback(
            handled = true,
            success = ok,
            title = if (ok) action.label else "Audio toggle failed",
            detail = if (ok) "Toggled Reel audio." else "Tap the Reel audio icon manually."
        )
    }

    private fun readVisibleReelInfo(nodes: List<AccessibilityNodeInfo>): InstagramScreenFeedback {
        val creator = nodes.firstOrNull {
            val id = it.viewIdResourceName?.lowercase().orEmpty()
            (id.contains("username") || id.contains("author")) && !it.text.isNullOrBlank()
        }?.text?.toString()?.trim()
        val caption = nodes.firstOrNull {
            val id = it.viewIdResourceName?.lowercase().orEmpty()
            (id.contains("caption") || id.contains("description")) && !it.text.isNullOrBlank()
        }?.text?.toString()?.trim()?.take(140)
        val audio = nodes.firstOrNull {
            val id = it.viewIdResourceName?.lowercase().orEmpty()
            (id.contains("music") || id.contains("audio")) && !it.text.isNullOrBlank()
        }?.text?.toString()?.trim()

        val parts = buildList {
            if (!creator.isNullOrBlank()) add("Creator: $creator")
            if (!caption.isNullOrBlank()) add("Caption: $caption")
            if (!audio.isNullOrBlank()) add("Audio: $audio")
        }
        return if (parts.isEmpty()) {
            InstagramScreenFeedback(
                handled = true,
                success = false,
                title = "No Reel metadata visible",
                detail = "Could not read creator or caption text from the current Instagram screen."
            )
        } else {
            val summary = parts.joinToString(". ")
            InstagramScreenFeedback(
                handled = true,
                success = true,
                title = "Reel Details",
                detail = summary,
                spokenSummary = summary
            )
        }
    }

    private fun handleSearchQuery(nodes: List<AccessibilityNodeInfo>, query: String): InstagramScreenFeedback {
        if (query.isBlank()) {
            return clickFirstMatching(
                nodes, listOf("search and explore", "search"), listOf("search_tab", "action_bar_search_edit_text"),
                "Opened Instagram Search", "Tap the Search bar inside Instagram."
            )
        }
        val searchBox = nodes.firstOrNull { n ->
            n.className?.toString()?.contains("EditText") == true ||
                n.viewIdResourceName?.lowercase()?.contains("search_edit_text") == true
        }
        if (searchBox != null) {
            searchBox.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
            }
            val setOk = searchBox.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (setOk) {
                return InstagramScreenFeedback(
                    handled = true,
                    success = true,
                    title = "Searched Instagram for \"$query\"",
                    detail = "Typed \"$query\" into Instagram search. Tap a result or say \"Open result\"."
                )
            }
        }
        clickFirstMatching(
            nodes, listOf("search and explore", "search"), listOf("search_tab"),
            "Opened Search for \"$query\"", "Tap the Search field and search for \"$query\"."
        )
        return InstagramScreenFeedback(
            handled = true,
            success = false,
            title = "Search screen opened for \"$query\"",
            detail = "Tap the Instagram search bar to type \"$query\" if keyboard input wasn't focused yet."
        )
    }

    private fun handleOpenSearchResult(nodes: List<AccessibilityNodeInfo>, query: String): InstagramScreenFeedback {
        val clean = query.trim().removePrefix("@").lowercase()
        val matches = nodes.filter { n ->
            val id = n.viewIdResourceName?.lowercase().orEmpty()
            val t = n.text?.toString()?.trim().orEmpty()
            t.isNotBlank() &&
                (id.contains("search_user") || id.contains("row_search") || id.contains("username")) &&
                (clean.isBlank() || t.lowercase().contains(clean))
        }
        val distinctLabels = matches.mapNotNull { it.text?.toString()?.trim() }.distinct()
        if (distinctLabels.size > 1 && clean.isNotBlank()) {
            return InstagramScreenFeedback(
                handled = true,
                success = false,
                title = "Multiple Instagram results match \"$query\"",
                detail = "Ambiguous match (${distinctLabels.take(4).joinToString(", ")}). Tap the exact account on screen.",
                detectedMultipleAccounts = distinctLabels.take(4)
            )
        }
        val target = matches.firstOrNull()
        if (target != null && performClick(target)) {
            return InstagramScreenFeedback(
                handled = true,
                success = true,
                title = "Opened ${target.text}",
                detail = "Selected matching search result in Instagram."
            )
        }
        return InstagramScreenFeedback(
            handled = false,
            success = false,
            title = "Search result not visible",
            detail = "No visible search result matched \"$query\" on the current screen."
        )
    }

    private fun handleDmSearchOrOpen(
        nodes: List<AccessibilityNodeInfo>,
        query: String,
        openFirstUnique: Boolean
    ): InstagramScreenFeedback {
        val clean = query.trim().removePrefix("@").lowercase()
        if (clean.isNotBlank()) {
            val threadMatches = nodes.filter { n ->
                val text = n.text?.toString()?.trim().orEmpty()
                val id = n.viewIdResourceName?.lowercase().orEmpty()
                text.isNotBlank() &&
                    (id.contains("row_inbox") || id.contains("thread_title") || id.contains("username")) &&
                    text.lowercase().contains(clean) &&
                    findClickableAncestor(n) != null
            }
            val distinctNames = threadMatches.mapNotNull { it.text?.toString()?.trim() }.distinct()
            if (distinctNames.size > 1) {
                return InstagramScreenFeedback(
                    handled = true,
                    success = false,
                    title = "Multiple chats match \"$query\"",
                    detail = "Found ${distinctNames.take(4).joinToString(", ")}. Choose which Instagram chat to open.",
                    detectedMultipleAccounts = distinctNames.take(4)
                )
            }
            if (openFirstUnique && threadMatches.size == 1 && performClick(threadMatches.first())) {
                return InstagramScreenFeedback(
                    handled = true,
                    success = true,
                    title = "Opened Instagram chat with ${distinctNames.first()}",
                    detail = "Opened visible Direct conversation."
                )
            }
            val dmSearchBox = nodes.firstOrNull { n ->
                n.className?.toString()?.contains("EditText") == true ||
                    n.viewIdResourceName?.lowercase()?.contains("search") == true
            }
            if (dmSearchBox != null) {
                dmSearchBox.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
                }
                if (dmSearchBox.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                    return InstagramScreenFeedback(
                        handled = true,
                        success = true,
                        title = "Searching DM for \"$query\"",
                        detail = "Filtered Direct Messages for \"$query\"."
                    )
                }
            }
        }
        return clickFirstMatching(
            nodes,
            descriptions = listOf("messages", "direct", "unread", "send message"),
            idHints = listOf("action_bar_inbox_button"),
            successTitle = "Opened Instagram Direct Messages",
            failDetail = if (query.isBlank()) "Opened Direct Messages inbox." else "Open Messages in Instagram and pick $query."
        )
    }

    private fun readVisibleDmMessages(nodes: List<AccessibilityNodeInfo>): InstagramScreenFeedback {
        val msgTexts = nodes.filter { n ->
            val id = n.viewIdResourceName?.lowercase().orEmpty()
            val text = n.text?.toString()?.trim().orEmpty()
            text.isNotBlank() &&
                (id.contains("message_text") || id.contains("direct_text") || id.contains("message_content"))
        }.mapNotNull { it.text?.toString()?.trim() }
            .distinct()
            .takeLast(4)

        return if (msgTexts.isEmpty()) {
            InstagramScreenFeedback(
                handled = true,
                success = false,
                title = "No visible DM messages to read",
                detail = "Open an Instagram Direct chat first so visible messages appear on screen."
            )
        } else {
            val joined = msgTexts.joinToString(" | ")
            InstagramScreenFeedback(
                handled = true,
                success = true,
                title = "Visible Instagram Messages (${msgTexts.size})",
                detail = joined,
                spokenSummary = msgTexts.joinToString(". ")
            )
        }
    }

    private fun handleSavedNavigation(
        nodes: List<AccessibilityNodeInfo>,
        action: InstagramAction
    ): InstagramScreenFeedback {
        val targetKeywords = when (action) {
            InstagramAction.OPEN_SAVED_REELS -> listOf("reels", "saved reels")
            InstagramAction.OPEN_SAVED_POSTS -> listOf("all posts", "posts")
            else -> listOf("saved")
        }
        return clickFirstMatching(
            nodes = nodes,
            descriptions = targetKeywords,
            idHints = listOf("saved", "menu_button", "options"),
            successTitle = action.label,
            failDetail = "On Instagram Profile, open Menu (≡) → Saved to view ${action.label}."
        )
    }

    private fun handleArchiveNavigation(
        nodes: List<AccessibilityNodeInfo>,
        action: InstagramAction
    ): InstagramScreenFeedback {
        val keywords = when (action) {
            InstagramAction.OPEN_ARCHIVED_STORIES -> listOf("stories archive", "stories")
            InstagramAction.OPEN_ARCHIVED_POSTS -> listOf("posts archive", "posts")
            InstagramAction.RESTORE_ARCHIVED_POST -> listOf("show on profile", "restore")
            else -> listOf("archive")
        }
        return clickFirstMatching(
            nodes = nodes,
            descriptions = keywords,
            idHints = listOf("archive", "show_on_profile"),
            successTitle = action.label,
            failDetail = if (action == InstagramAction.RESTORE_ARCHIVED_POST) {
                "Open the archived post menu (⋮) and tap 'Show on profile' manually."
            } else {
                "On Instagram Profile, open Menu (≡) → Archive to view ${action.label}."
            }
        )
    }

    private fun handleFollowAction(
        nodes: List<AccessibilityNodeInfo>,
        action: InstagramAction,
        targetQuery: String?
    ): InstagramScreenFeedback {
        val followBtn = nodes.firstOrNull { n ->
            val t = n.text?.toString()?.trim()?.lowercase().orEmpty()
            val d = n.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            val id = n.viewIdResourceName?.lowercase().orEmpty()
            (t in setOf("follow", "follow back", "following", "requested") ||
                d.contains("follow") ||
                id.contains("profile_header_follow_button")) &&
                findClickableAncestor(n) != null
        } ?: return InstagramScreenFeedback(
            handled = false,
            success = false,
            title = "Follow button not visible",
            detail = "Open ${targetQuery ?: "the account"}'s profile in Instagram first."
        )

        val currentLabel = (followBtn.text?.toString() ?: followBtn.contentDescription?.toString()).orEmpty().trim()
        val lower = currentLabel.lowercase()
        val isFollowing = lower.startsWith("following")
        val isRequested = lower.startsWith("requested")

        return when (action) {
            InstagramAction.CHECK_FOLLOW_STATUS -> InstagramScreenFeedback(
                handled = true,
                success = true,
                title = "Follow Status: ${currentLabel.ifBlank { "Unknown" }}",
                detail = when {
                    isFollowing -> "You are already following this account."
                    isRequested -> "Follow request is currently pending (private account)."
                    else -> "You are not following this account yet ($currentLabel)."
                }
            )
            InstagramAction.FOLLOW_ACCOUNT -> when {
                isFollowing -> InstagramScreenFeedback(true, true, "Already following", "No duplicate tap made.")
                isRequested -> InstagramScreenFeedback(true, true, "Follow request already sent", "Account is private; request is pending.")
                else -> {
                    val tapped = performClick(followBtn)
                    InstagramScreenFeedback(
                        handled = true,
                        success = tapped,
                        title = if (tapped) "Followed account" else "Could not tap Follow",
                        detail = if (tapped) "Tapped $currentLabel on Instagram profile." else "Tap Follow manually."
                    )
                }
            }
            InstagramAction.UNFOLLOW_ACCOUNT -> when {
                !isFollowing && !isRequested -> InstagramScreenFeedback(
                    true, true, "Not currently following", "Account button shows \"$currentLabel\"."
                )
                else -> {
                    val tapped = performClick(followBtn)
                    InstagramScreenFeedback(
                        handled = true,
                        success = tapped,
                        title = if (tapped) "Opened Unfollow confirmation" else "Could not tap Following",
                        detail = if (tapped) "Confirm 'Unfollow' inside Instagram if prompted." else "Tap Following manually to unfollow."
                    )
                }
            }
            else -> InstagramScreenFeedback(false, false, action.label, "Open profile manually.")
        }
    }

    private fun clickFirstMatching(
        nodes: List<AccessibilityNodeInfo>,
        descriptions: List<String>,
        idHints: List<String>,
        successTitle: String,
        failDetail: String
    ): InstagramScreenFeedback {
        val target = nodes.firstOrNull { n ->
            val desc = n.contentDescription?.toString()?.lowercase().orEmpty()
            val text = n.text?.toString()?.lowercase().orEmpty()
            val id = n.viewIdResourceName?.lowercase().orEmpty()
            val textMatch = descriptions.any { kw -> desc == kw || text == kw || desc.contains(kw) || text.contains(kw) }
            val idMatch = idHints.any { hint -> id.contains(hint) }
            (textMatch || idMatch) && findClickableAncestor(n) != null
        } ?: return InstagramScreenFeedback(
            handled = false,
            success = false,
            title = "Screen element not visible",
            detail = failDetail
        )

        val ok = performClick(target)
        return InstagramScreenFeedback(
            handled = true,
            success = ok,
            title = if (ok) successTitle else "Could not tap element",
            detail = if (ok) "$successTitle in Instagram." else failDetail
        )
    }

    fun capturePermittedScreenContext(permittedPackages: Set<String>): ScreenContextSnapshot? {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        val pkg = root.packageName?.toString()?.takeIf { it.isNotBlank() } ?: currentForegroundPackage ?: return null
        if (!isPackageContextPermitted(pkg, permittedPackages)) return null
        return extractSanitizedScreenSnapshot(pkg, root)
    }

    fun performGlobalBack(): Boolean = runCatching { performGlobalAction(GLOBAL_ACTION_BACK) }.getOrDefault(false)

    suspend fun executeContextualUiAction(
        action: ContextualActionType,
        targetQuery: String? = null,
        desiredState: DesiredToggleState? = null,
        permittedPackages: Set<String> = emptySet()
    ): InstagramScreenFeedback {
        val now = System.currentTimeMillis()
        val opKey = "CTX_${action.name}|${targetQuery.orEmpty().lowercase()}|${desiredState?.name.orEmpty()}"
        if (opKey == lastActionKey && (now - lastActionTimestampMs) < ACTION_COOLDOWN_MS) {
            return InstagramScreenFeedback(
                handled = true,
                success = false,
                title = "Duplicate action prevented",
                detail = "Skipped repeated ${action.label} within cooldown window."
            )
        }
        lastActionKey = opKey
        lastActionTimestampMs = now

        if (action == ContextualActionType.NAVIGATE_BACK) {
            val ok = performGlobalBack()
            return InstagramScreenFeedback(
                handled = true,
                success = ok,
                title = if (ok) "Navigated back" else "Back navigation unavailable",
                detail = if (ok) "Returned to the previous screen." else "Use the system Back button."
            )
        }

        val root = runCatching { rootInActiveWindow }.getOrNull()
        val pkg = root?.packageName?.toString().orEmpty()
        if (root == null || !isPackageContextPermitted(pkg, permittedPackages)) {
            return InstagramScreenFeedback(
                handled = false,
                success = false,
                title = "Permitted app not in foreground",
                detail = "Open the permitted app on screen first so Nexus can complete ${action.label}."
            )
        }

        val nodes = collectNodes(root)
        return when (action) {
            ContextualActionType.SCROLL_NEXT -> performScrollGesture(forward = true, label = "Scrolled down")
            ContextualActionType.SCROLL_PREVIOUS -> performScrollGesture(forward = false, label = "Scrolled up")

            ContextualActionType.LIKE_CURRENT -> handleToggleButton(
                nodes = nodes,
                targetKeywords = listOf("like"),
                alreadyActiveKeywords = listOf("liked", "unlike"),
                wantActive = true,
                activeLabel = "Liked",
                inactiveLabel = "Like button",
                actionNoun = "Item"
            )

            ContextualActionType.OPEN_COMMENTS -> clickFirstMatching(
                nodes = nodes,
                descriptions = listOf("comment", "comments", "view all comments", "open comments", "replies"),
                idHints = listOf("comment_button", "row_feed_button_comment", "clips_comment", "reel_comment_button", "engagement_panel_comments"),
                successTitle = "Opened comments",
                failDetail = "Comments button wasn't visible on the active screen."
            )

            ContextualActionType.OPEN_PROFILE -> clickFirstMatching(
                nodes = nodes,
                descriptions = listOf("view profile", "profile picture", "go to profile", "channel", "creator", "profile"),
                idHints = listOf("username", "profile_name", "clips_author_username", "channel_name", "avatar", "reel_channel_bar"),
                successTitle = "Opened profile",
                failDetail = "Profile or channel button wasn't visible on the active screen."
            )

            ContextualActionType.OPEN_SHARE -> clickFirstMatching(
                nodes = nodes,
                descriptions = listOf("share", "send post", "share reel", "share video", "send"),
                idHints = listOf("row_feed_button_share", "direct_share", "share_button", "reel_share_button"),
                successTitle = "Opened share menu",
                failDetail = "Share button wasn't visible on the active screen."
            )

            ContextualActionType.SAVE_CURRENT -> handleToggleButton(
                nodes = nodes,
                targetKeywords = listOf("add to saved", "save", "bookmark"),
                alreadyActiveKeywords = listOf("remove from saved", "saved", "unsave", "bookmarked"),
                wantActive = true,
                activeLabel = "Saved",
                inactiveLabel = "Save button",
                actionNoun = "Item"
            )

            ContextualActionType.PAUSE_MEDIA -> handlePauseOrResume(nodes, InstagramAction.PAUSE_REEL)
            ContextualActionType.RESUME_MEDIA -> handlePauseOrResume(nodes, InstagramAction.RESUME_REEL)

            ContextualActionType.OPEN_FIRST_RESULT -> handleBrowserOrListResult(nodes, indexWanted = 0)

            ContextualActionType.FIND_ANOTHER_RESULT -> {
                val secondOpened = handleBrowserOrListResult(nodes, indexWanted = 1)
                if (secondOpened.success) secondOpened
                else performScrollGesture(forward = true, label = "Scrolled to more results", fractionDelta = 0.48f)
            }

            ContextualActionType.OPEN_LATEST_POST -> {
                val postNode = nodes.firstOrNull { n ->
                    val desc = n.contentDescription?.toString()?.lowercase().orEmpty()
                    val id = n.viewIdResourceName?.lowercase().orEmpty()
                    (id.contains("media_set_row") ||
                        id.contains("image_button") ||
                        desc.contains("photo") ||
                        desc.contains("reel") ||
                        desc.contains("video")) &&
                        !desc.contains("profile picture") &&
                        findClickableAncestor(n) != null
                }
                if (postNode != null && performClick(postNode)) {
                    InstagramScreenFeedback(
                        handled = true,
                        success = true,
                        title = "Opened latest post",
                        detail = "Opened the first visible post on this profile."
                    )
                } else {
                    InstagramScreenFeedback(
                        handled = false,
                        success = false,
                        title = "Latest post not visible",
                        detail = "Open the creator's profile posts grid so Nexus can select the latest post."
                    )
                }
            }

            ContextualActionType.CLICK_BY_LABEL -> clickElementByLabel(
                nodes = nodes,
                rawLabel = targetQuery.orEmpty()
            )

            ContextualActionType.READ_AND_SUMMARIZE_SCREEN -> {
                val lines = readSanitizedScreenSummaryLines(nodes)
                if (lines.isEmpty()) {
                    InstagramScreenFeedback(
                        handled = true,
                        success = false,
                        title = "No readable text visible",
                        detail = "Open a page or chat with visible text and try again."
                    )
                } else {
                    val joined = lines.take(12).joinToString(" • ")
                    InstagramScreenFeedback(
                        handled = true,
                        success = true,
                        title = friendlyAppName(pkg),
                        detail = joined,
                        spokenSummary = lines.take(6).joinToString(". ")
                    )
                }
            }

            ContextualActionType.TOGGLE_CURRENT_SETTING -> handleVisibleSettingSwitch(
                nodes = nodes,
                desiredState = desiredState ?: DesiredToggleState.TOGGLE
            )

            else -> InstagramScreenFeedback(
                handled = false,
                success = false,
                title = action.label,
                detail = "Complete ${action.label} on the active screen."
            )
        }
    }

    /**
     * Captures sanitized visible non-password text lines from the currently active permitted screen
     * for offline or Gemini summarization. Strips OTP/PIN/card-like digit sequences.
     */
    fun captureSanitizedScreenTextForSummary(permittedPackages: Set<String>): Pair<String, List<String>>? {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return null
        val pkg = root.packageName?.toString().orEmpty()
        if (pkg == packageName || !isPackageContextPermitted(pkg, permittedPackages)) return null
        val lines = readSanitizedScreenSummaryLines(collectNodes(root))
        return friendlyAppName(pkg) to lines
    }

    private fun readSanitizedScreenSummaryLines(nodes: List<AccessibilityNodeInfo>): List<String> {
        val otpLike = Regex("\\b\\d{4,8}\\b")
        val cardLike = Regex("(?:\\d[ -]?){13,19}")
        val chromeNoise = setOf(
            "home", "back", "navigate up", "more options", "search", "menu", "tab", "tabs",
            "send", "attach", "emoji", "camera", "voice message", "type a message", "message"
        )
        return nodes.asSequence()
            .filter { !it.isPassword && it.className?.toString()?.contains("EditText") != true }
            .mapNotNull { n ->
                val txt = n.text?.toString()?.trim().orEmpty()
                if (txt.length !in 3..260) return@mapNotNull null
                if (txt.lowercase() in chromeNoise) return@mapNotNull null
                if (cardLike.containsMatchIn(txt)) return@mapNotNull null
                val sanitized = txt.replace(otpLike, "[redacted]").replace(Regex("\\s+"), " ").trim()
                sanitized.takeIf { it.length >= 3 }
            }
            .distinct()
            .take(24)
            .toList()
    }

    private fun clickElementByLabel(
        nodes: List<AccessibilityNodeInfo>,
        rawLabel: String
    ): InstagramScreenFeedback {
        val target = rawLabel.trim().lowercase()
        if (target.isBlank()) {
            return InstagramScreenFeedback(
                handled = true,
                success = false,
                title = "Button label needed",
                detail = "Say which visible button or tab to click."
            )
        }
        val candidates = nodes.filter { n ->
            !n.isPassword && findClickableAncestor(n) != null
        }
        val exact = candidates.firstOrNull { n ->
            val t = n.text?.toString()?.trim()?.lowercase().orEmpty()
            val d = n.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            t == target || d == target
        }
        val starts = exact ?: candidates.firstOrNull { n ->
            val t = n.text?.toString()?.trim()?.lowercase().orEmpty()
            val d = n.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            t.startsWith(target) || d.startsWith(target)
        }
        val contains = starts ?: candidates.firstOrNull { n ->
            val t = n.text?.toString()?.trim()?.lowercase().orEmpty()
            val d = n.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
            t.contains(target) || d.contains(target)
        }
        if (contains != null && performClick(contains)) {
            val matchedLabel = (contains.text?.toString() ?: contains.contentDescription?.toString())
                ?.trim()?.take(40).orEmpty().ifBlank { rawLabel }
            return InstagramScreenFeedback(
                handled = true,
                success = true,
                title = "Clicked \"$matchedLabel\"",
                detail = "Tapped the matching visible control."
            )
        }
        return InstagramScreenFeedback(
            handled = false,
            success = false,
            title = "\"$rawLabel\" not visible",
            detail = "Could not find a clickable \"$rawLabel\" button on this screen."
        )
    }

    /**
     * Polls briefly after launching a YouTube search intent and taps the first visible video or Short.
     */
    suspend fun autoClickFirstYouTubeResult(maxWaitMs: Long = 3_400L): Boolean {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            val root = runCatching { rootInActiveWindow }.getOrNull()
            if (root != null && root.packageName?.toString() == YOUTUBE_PACKAGE) {
                val nodes = collectNodes(root)
                val videoNode = nodes.firstOrNull { n ->
                    if (n.isPassword) return@firstOrNull false
                    val cls = n.className?.toString().orEmpty()
                    if (cls.contains("EditText")) return@firstOrNull false
                    val desc = n.contentDescription?.toString()?.trim().orEmpty()
                    val text = n.text?.toString()?.trim().orEmpty()
                    val combined = desc.ifBlank { text }.lowercase()
                    val id = n.viewIdResourceName?.lowercase().orEmpty()
                    val isNoise = id.contains("search") ||
                        id.contains("toolbar") ||
                        id.contains("tab") ||
                        id.contains("pivot_bar") ||
                        id.contains("menu") ||
                        combined.startsWith("sponsored") ||
                        combined.startsWith("ad ") ||
                        combined in setOf("home", "shorts", "subscriptions", "you", "library", "filters", "all", "search", "cast", "notifications")
                    val looksLikeVideo = id.contains("video") ||
                        id.contains("reel") ||
                        id.contains("shorts") ||
                        id.contains("title") ||
                        combined.contains("views") ||
                        combined.contains("minutes") ||
                        combined.contains("seconds") ||
                        combined.contains("ago") ||
                        combined.length >= 22
                    !isNoise && looksLikeVideo && findClickableAncestor(n) != null
                }
                if (videoNode != null && performClick(videoNode)) {
                    return true
                }
            }
            delay(320L)
        }
        return false
    }

    /**
     * Safely polls briefly after launching a prefilled WhatsApp chat and taps the visible Send button
     * only when the foreground app is WhatsApp/WA Business and the chat target matches cleanly.
     */
    suspend fun autoClickWhatsAppSendButton(
        expectedRecipient: String,
        expectedPhoneDigits: String? = null,
        maxWaitMs: Long = 3_600L
    ): Boolean {
        val now = System.currentTimeMillis()
        val dedupKey = "WA_SEND|${expectedRecipient.lowercase()}|${expectedPhoneDigits.orEmpty()}"
        if (dedupKey == lastActionKey && (now - lastActionTimestampMs) < ACTION_COOLDOWN_MS) {
            return false
        }
        val recipientNorm = expectedRecipient.trim().lowercase()
        val phoneTail = expectedPhoneDigits.orEmpty().replace(Regex("[^0-9]"), "").takeLast(7)
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            val root = runCatching { rootInActiveWindow }.getOrNull()
            val pkg = root?.packageName?.toString().orEmpty()
            if (root != null && (pkg == "com.whatsapp" || pkg == "com.whatsapp.w4b")) {
                val nodes = collectNodes(root)
                val headerMatched = nodes.any { n ->
                    if (n.isPassword) return@any false
                    val id = n.viewIdResourceName?.lowercase().orEmpty()
                    val t = n.text?.toString()?.trim()?.lowercase().orEmpty()
                    val digitsInTitle = t.replace(Regex("[^0-9]"), "")
                    val isHeader = id.contains("conversation_contact_name") ||
                        id.contains("toolbar") ||
                        id.contains("contact_name") ||
                        id.contains("title")
                    isHeader && (
                        (recipientNorm.length >= 2 && (t.contains(recipientNorm) || recipientNorm.contains(t) && t.length >= 2)) ||
                            (phoneTail.length >= 7 && digitsInTitle.endsWith(phoneTail))
                        )
                }
                val hasDraftText = nodes.any { n ->
                    val id = n.viewIdResourceName?.lowercase().orEmpty()
                    val cls = n.className?.toString().orEmpty()
                    (id.contains("entry") || cls.contains("EditText")) &&
                        !n.text.isNullOrBlank()
                }
                if (headerMatched && hasDraftText) {
                    val sendBtn = nodes.firstOrNull { n ->
                        val desc = n.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
                        val id = n.viewIdResourceName?.lowercase().orEmpty()
                        (desc == "send" || id.endsWith(":id/send") || id.contains("send_container")) &&
                            findClickableAncestor(n) != null
                    }
                    if (sendBtn != null && performClick(sendBtn)) {
                        lastActionKey = dedupKey
                        lastActionTimestampMs = System.currentTimeMillis()
                        return true
                    }
                }
            }
            delay(320L)
        }
        return false
    }

    /**
     * Polls briefly after launching Spotify search and taps the first Play button or track row.
     */
    suspend fun autoPlayFirstSpotifyResult(maxWaitMs: Long = 3_400L): Boolean {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            val root = runCatching { rootInActiveWindow }.getOrNull()
            if (root != null && root.packageName?.toString() == SPOTIFY_PACKAGE) {
                val nodes = collectNodes(root)
                val playBtn = nodes.firstOrNull { n ->
                    val desc = n.contentDescription?.toString()?.trim()?.lowercase().orEmpty()
                    val id = n.viewIdResourceName?.lowercase().orEmpty()
                    (desc == "play" || desc.startsWith("play ") || id.contains("play_button")) &&
                        findClickableAncestor(n) != null
                } ?: nodes.firstOrNull { n ->
                    val id = n.viewIdResourceName?.lowercase().orEmpty()
                    val t = n.text?.toString()?.trim().orEmpty()
                    (id.contains("track") || id.contains("result") || id.contains("title")) &&
                        t.length in 3..64 &&
                        findClickableAncestor(n) != null
                }
                if (playBtn != null && performClick(playBtn)) {
                    return true
                }
            }
            delay(340L)
        }
        return false
    }

    private fun handleBrowserOrListResult(
        nodes: List<AccessibilityNodeInfo>,
        indexWanted: Int
    ): InstagramScreenFeedback {
        val candidates = nodes.filter { n ->
            val cls = n.className?.toString().orEmpty()
            val text = n.text?.toString()?.trim().orEmpty()
            val desc = n.contentDescription?.toString()?.trim().orEmpty()
            val combined = (text.ifBlank { desc }).lowercase()
            val id = n.viewIdResourceName?.lowercase().orEmpty()
            val isSearchBarOrChromeUi = id.contains("url_bar") ||
                id.contains("search_box") ||
                id.contains("toolbar") ||
                id.contains("tab_switcher") ||
                id.contains("menu_button") ||
                combined in setOf("all", "images", "videos", "news", "shopping", "maps", "more", "tools", "sign in", "skip", "ad", "sponsored")
            !n.isPassword &&
                !isSearchBarOrChromeUi &&
                (combined.length >= 12) &&
                !cls.contains("EditText") &&
                findClickableAncestor(n) != null
        }.distinctBy { (it.text?.toString() ?: it.contentDescription?.toString()).orEmpty().trim() }

        val target = candidates.getOrNull(indexWanted)
            ?: return InstagramScreenFeedback(
                handled = false,
                success = false,
                title = if (indexWanted == 0) "No clickable result visible" else "No additional result visible",
                detail = "Open search results in your browser so Nexus can select a result."
            )

        val label = (target.text?.toString() ?: target.contentDescription?.toString()).orEmpty().trim().take(60)
        val clicked = performClick(target)
        return InstagramScreenFeedback(
            handled = true,
            success = clicked,
            title = if (clicked) "Opened \"$label\"" else "Could not open result",
            detail = if (clicked) "Selected result #${indexWanted + 1} on screen." else "Tap the result link manually."
        )
    }

    private fun handleVisibleSettingSwitch(
        nodes: List<AccessibilityNodeInfo>,
        desiredState: DesiredToggleState
    ): InstagramScreenFeedback {
        val switchNode = nodes.firstOrNull { n ->
            !n.isPassword &&
                (n.isCheckable || n.className?.toString()?.contains("Switch", ignoreCase = true) == true)
        } ?: return InstagramScreenFeedback(
            handled = false,
            success = false,
            title = "Setting toggle not visible",
            detail = "No toggle switch is visible on this settings page."
        )

        val currentlyChecked = switchNode.isChecked
        if (desiredState == DesiredToggleState.ON && currentlyChecked) {
            return InstagramScreenFeedback(true, true, "Already turned ON", "No change needed.")
        }
        if (desiredState == DesiredToggleState.OFF && !currentlyChecked) {
            return InstagramScreenFeedback(true, true, "Already turned OFF", "No change needed.")
        }
        val clickable = findClickableAncestor(switchNode) ?: switchNode
        val toggled = clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val resultingState = when (desiredState) {
            DesiredToggleState.ON -> "ON"
            DesiredToggleState.OFF -> "OFF"
            DesiredToggleState.TOGGLE -> if (!currentlyChecked) "ON" else "OFF"
        }
        return InstagramScreenFeedback(
            handled = true,
            success = toggled,
            title = if (toggled) "Turned $resultingState" else "Could not toggle setting",
            detail = if (toggled) "Updated visible system toggle switch." else "Tap the switch manually on screen."
        )
    }

    private fun extractSanitizedScreenSnapshot(
        pkg: String,
        preloadedRoot: AccessibilityNodeInfo? = null
    ): ScreenContextSnapshot? {
        if (pkg == packageName) return null
        val root = preloadedRoot ?: runCatching { rootInActiveWindow }.getOrNull() ?: return ScreenContextSnapshot(
            foregroundPackage = pkg,
            appName = friendlyAppName(pkg),
            fromAccessibility = true,
            capturedAtMs = System.currentTimeMillis()
        )
        val nodes = collectNodes(root)
        val appLabel = friendlyAppName(pkg)

        // Never inspect passwords or sensitive input values; inspect only structural cues & affordances
        val labels = nodes.asSequence()
            .filter { !it.isPassword }
            .mapNotNull { n ->
                val d = n.contentDescription?.toString()?.trim().orEmpty()
                val t = n.text?.toString()?.trim().orEmpty()
                val id = n.viewIdResourceName?.lowercase().orEmpty()
                Triple(d.lowercase(), t.lowercase(), id)
            }
            .take(120)
            .toList()

        val section = when (pkg) {
            INSTAGRAM_PACKAGE -> when {
                labels.any { it.third.contains("clips") || it.first.contains("reel") } -> "Reels"
                labels.any { it.third.contains("direct") || it.third.contains("inbox") } -> "Direct Messages"
                labels.any { it.third.contains("profile_header") || it.first.contains("edit profile") } -> "Profile"
                labels.any { it.third.contains("search_edit_text") || it.first.contains("search and explore") } -> "Search & Explore"
                else -> "Feed"
            }
            "com.whatsapp", "com.whatsapp.w4b" -> when {
                labels.any { it.first.contains("status") || it.second == "updates" } -> "Status / Updates"
                labels.any { it.third.contains("entry") || it.third.contains("conversation") } -> "Active Chat"
                else -> "Chats"
            }
            "com.android.settings" -> {
                val heading = nodes.firstOrNull { n ->
                    !n.isPassword &&
                        (n.viewIdResourceName?.lowercase()?.contains("title") == true ||
                            n.className?.toString()?.contains("TextView") == true) &&
                        !n.text.isNullOrBlank() &&
                        n.text.toString().length in 3..28
                }?.text?.toString()?.trim()
                heading ?: "System Settings"
            }
            YOUTUBE_PACKAGE -> when {
                labels.any { it.third.contains("reel_") || it.first.contains("short") } -> "Shorts"
                labels.any { it.first.contains("comment") || it.third.contains("engagement_panel") } -> "Comments"
                labels.any { it.third.contains("player") || it.first.contains("pause") || it.first.contains("play video") } -> "Video Player"
                labels.any { it.third.contains("search_edit_text") } -> "Search"
                else -> "Home"
            }
            in BROWSER_PACKAGES -> "Search / Browser"
            else -> "Active Screen"
        }

        val actions = buildSet {
            if (nodes.any { it.isScrollable }) add("SCROLL")
            if (labels.any { it.first == "like" || it.first.startsWith("like ") }) add("LIKE")
            if (labels.any { it.first.contains("comment") || it.third.contains("comment") }) add("COMMENTS")
            if (labels.any { it.first.contains("pause") || it.first.contains("play video") || it.third.contains("video_player") || it.third.contains("clips_video") }) add("PAUSE_PLAY")
            if (nodes.any { it.isCheckable }) add("TOGGLE_SWITCH")
            if (pkg in BROWSER_PACKAGES) add("OPEN_RESULT")
            add("BACK")
        }

        val selectedEntity = when (pkg) {
            INSTAGRAM_PACKAGE -> nodes.firstOrNull {
                val id = it.viewIdResourceName?.lowercase().orEmpty()
                (id.contains("clips_author_username") || id.contains("profile_title") || id.contains("username")) &&
                    !it.isPassword && !it.text.isNullOrBlank()
            }?.text?.toString()?.trim()?.take(40)
            "com.android.settings" -> section.takeIf { it != "System Settings" }
            else -> null
        }

        return ScreenContextSnapshot(
            foregroundPackage = pkg,
            appName = appLabel,
            screenSection = section,
            selectedElementOrEntity = selectedEntity,
            availableUiActions = actions,
            fromAccessibility = true,
            capturedAtMs = System.currentTimeMillis()
        )
    }

    private fun isPackageContextPermitted(pkg: String, permittedPackages: Set<String>): Boolean {
        if (pkg.isBlank()) return false
        if (pkg in SYSTEM_UTILITY_PACKAGES) return true
        return pkg in permittedPackages
    }

    private fun friendlyAppName(pkg: String): String = when (pkg) {
        INSTAGRAM_PACKAGE -> "Instagram"
        "com.whatsapp", "com.whatsapp.w4b" -> "WhatsApp"
        "com.android.chrome" -> "Chrome"
        "com.google.android.googlequicksearchbox" -> "Google"
        "com.android.settings" -> "Settings"
        "com.google.android.youtube" -> "YouTube"
        SPOTIFY_PACKAGE -> "Spotify"
        "org.telegram.messenger" -> "Telegram"
        "com.snapchat.android" -> "Snapchat"
        else -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        var cur = node
        var hops = 0
        while (cur != null && hops < 6) {
            val clickable = runCatching { cur.isClickable }.getOrDefault(false)
            if (clickable) return cur
            cur = runCatching { cur.parent }.getOrNull()
            hops++
        }
        return null
    }

    private fun performClick(node: AccessibilityNodeInfo): Boolean {
        val clickable = findClickableAncestor(node) ?: return false
        return runCatching {
            clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }.getOrDefault(false)
    }

    private fun collectNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val result = ArrayList<AccessibilityNodeInfo>(96)
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        queue.add(root to 0)
        while (queue.isNotEmpty() && result.size < MAX_NODES) {
            val (node, depth) = queue.removeFirst()
            result.add(node)
            if (depth < MAX_DEPTH) {
                val count = runCatching { node.childCount }.getOrDefault(0)
                for (i in 0 until count) {
                    runCatching { node.getChild(i) }.getOrNull()?.let { queue.add(it to depth + 1) }
                }
            }
        }
        return result
    }

    companion object {
        const val INSTAGRAM_PACKAGE = "com.instagram.android"
        const val YOUTUBE_PACKAGE = "com.google.android.youtube"
        const val SPOTIFY_PACKAGE = "com.spotify.music"
        private const val ACTION_COOLDOWN_MS = 900L
        private const val CONTEXT_DEBOUNCE_MS = 180L
        private const val MAX_NODES = 280
        private const val MAX_DEPTH = 18

        private val BROWSER_PACKAGES = setOf(
            "com.android.chrome",
            "com.google.android.googlequicksearchbox",
            "org.mozilla.firefox",
            "com.microsoft.emmx",
            "com.sec.android.app.sbrowser"
        )

        private val SYSTEM_UTILITY_PACKAGES = setOf(
            "com.android.settings",
            "com.android.systemui",
            YOUTUBE_PACKAGE
        ) + BROWSER_PACKAGES

        @Volatile
        private var instance: NexusAccessibilityService? = null

        @Volatile
        private var currentForegroundPackage: String? = null

        @Volatile
        private var lastContextSampleMs: Long = 0L

        private val _isConnected = MutableStateFlow(false)
        val isConnectedFlow: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _screenContext = MutableStateFlow(ScreenContextSnapshot())
        val screenContextFlow: StateFlow<ScreenContextSnapshot> = _screenContext.asStateFlow()

        private var lastActionKey: String? = null
        private var lastActionTimestampMs: Long = 0L

        fun isConnected(): Boolean = instance != null && _isConnected.value

        fun getActiveInstance(): NexusAccessibilityService? = instance

        fun isInstagramWindowActive(): Boolean {
            val svc = instance ?: return false
            val rootPkg = runCatching { svc.rootInActiveWindow?.packageName?.toString() }.getOrNull()
            return rootPkg == INSTAGRAM_PACKAGE || currentForegroundPackage == INSTAGRAM_PACKAGE
        }
    }
}
