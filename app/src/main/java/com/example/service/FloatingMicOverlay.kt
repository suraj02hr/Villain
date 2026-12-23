package com.example.service

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.text.TextUtils
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.R
import kotlin.math.abs

enum class FloatingMicVisualState {
    INACTIVE_GRAYSCALE,
    ACTIVE_READY,
    LISTENING,
    PROCESSING
}

/**
 * Silky-smooth 60/120fps draggable quick-access floating microphone overlay.
 *
 * Interaction & visual model:
 * - Idle / inactive: faded grayscale so it stays unobtrusive over any app.
 * - Active / listening / processing: colorful glowing state with gentle pulse.
 * - Tap the compact 48dp mic bubble -> toggles the background voice agent directly
 *   without opening the Nexus dashboard or stealing keyboard focus.
 * - Drag anywhere smoothly across any screen; snaps to edge or tucks into a slim tab.
 */
class FloatingMicOverlay(
    private val context: Context,
    private val onMicTap: () -> Unit,
    private val onSummarizeScreen: () -> Unit = {},
    private val onReadNotifications: () -> Unit = {},
    private val onRunRoutineById: (String) -> Unit = {},
    private val onSleepSession: () -> Unit = {},
    private val onDoubleTap: () -> Unit = {},
    private val onTripleTap: () -> Unit = {}
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = context.getSharedPreferences("nexus_overlay_prefs", Context.MODE_PRIVATE)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var containerView: FrameLayout? = null
    private var micIconView: ImageView? = null
    private var edgeHandleStripe: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var captionView: TextView? = null
    private var captionParams: WindowManager.LayoutParams? = null
    private var captionText: String? = null
    private var quickMenuView: LinearLayout? = null
    private var quickMenuParams: WindowManager.LayoutParams? = null
    private var longPressRunnable: Runnable? = null
    private var longPressTriggered = false
    private val multiTapDetector = MultiTapDetector(multiTapWindowMs = MULTI_TAP_WINDOW_MS, maxTaps = 3)
    private var multiTapFlushRunnable: Runnable? = null
    private var snapAnimator: ValueAnimator? = null
    private var pulseAnimator: ValueAnimator? = null

    private var isHiddenDocked = false
    private var dockedOnLeft = false
    private var visualState: FloatingMicVisualState = FloatingMicVisualState.INACTIVE_GRAYSCALE
    private var micSizeDp: Int = 48
    private var idleOpacity: Float = 0.58f
    private var autoEdgeSnap: Boolean = true
    private var topRoutineItems: List<Pair<String, String>> = listOf(
        "Morning" to "builtin_morning",
        "Drive" to "builtin_driving",
        "Sleep" to "builtin_sleep"
    )

    private val grayscaleFilter by lazy {
        ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        context.resources.displayMetrics
    ).toInt()

    private fun dpF(value: Int): Float = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        context.resources.displayMetrics
    )

    private fun getScreenBounds(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.currentWindowMetrics.bounds
            bounds.width() to bounds.height()
        } else {
            val metrics = context.resources.displayMetrics
            metrics.widthPixels to metrics.heightPixels
        }
    }

    fun setVisualState(newState: FloatingMicVisualState) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { setVisualState(newState) }
            return
        }
        visualState = newState
        if (containerView == null) return
        if (isHiddenDocked) {
            updateDockedEdgeTint()
            hideCaptionView()
            return
        }
        applyVisualStateToExpanded()
        syncCaptionView()
    }

    fun setCaption(text: String?) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { setCaption(text) }
            return
        }
        captionText = text?.trim()?.takeIf { it.isNotEmpty() }
        if (containerView == null) return
        syncCaptionView()
    }

    fun updateTopRoutines(items: List<Pair<String, String>>) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { updateTopRoutines(items) }
            return
        }
        if (items.isNotEmpty()) {
            topRoutineItems = items.take(3)
        }
    }

    fun updateAppearance(sizeDp: Int, idleOpacity: Float, autoEdgeSnap: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { updateAppearance(sizeDp, idleOpacity, autoEdgeSnap) }
            return
        }
        val clampedSize = sizeDp.coerceIn(44, 72)
        val clampedOpacity = idleOpacity.coerceIn(0.25f, 1.0f)
        val changedSize = this.micSizeDp != clampedSize
        this.micSizeDp = clampedSize
        this.idleOpacity = clampedOpacity
        this.autoEdgeSnap = autoEdgeSnap

        val container = containerView ?: return
        val params = layoutParams ?: return
        val (liveW, liveH) = getScreenBounds()
        if (!isHiddenDocked) {
            if (changedSize) {
                val touchSize = dp(clampedSize.coerceAtLeast(48))
                val pad = dp((clampedSize * 0.23f).toInt().coerceIn(8, 16))
                micIconView?.setPadding(pad, pad, pad, pad)
                params.width = touchSize
                params.height = touchSize
                params.x = if (autoEdgeSnap) {
                    val edgeMargin = dp(8)
                    if (dockedOnLeft) edgeMargin else (liveW - touchSize - edgeMargin).coerceAtLeast(0)
                } else {
                    params.x.coerceIn(0, (liveW - touchSize).coerceAtLeast(0))
                }
                params.y = params.y.coerceIn(dp(36), (liveH - touchSize - dp(36)).coerceAtLeast(dp(36)))
                runCatching { windowManager.updateViewLayout(container, params) }
                if (captionView != null) {
                    positionCaptionView(updateWindow = true)
                }
            }
            applyVisualStateToExpanded()
        } else {
            updateDockedEdgeTint()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { show() }
            return
        }
        if (!Settings.canDrawOverlays(context)) return
        if (containerView != null) {
            if (!isHiddenDocked) applyVisualStateToExpanded() else updateDockedEdgeTint()
            return
        }

        val (screenW, screenH) = getScreenBounds()
        val expandedSize = dp(micSizeDp.coerceAtLeast(48))
        val edgeMargin = dp(8)

        isHiddenDocked = prefs.getBoolean(KEY_DOCKED_HIDDEN, false)
        dockedOnLeft = prefs.getBoolean(KEY_DOCKED_LEFT, false)
        val savedYFraction = prefs.getFloat(KEY_Y_FRACTION, 0.45f).coerceIn(0.08f, 0.88f)
        val startY = (screenH * savedYFraction).toInt()
            .coerceIn(dp(40), (screenH - expandedSize - dp(40)).coerceAtLeast(dp(40)))

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            expandedSize,
            expandedSize,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (dockedOnLeft) edgeMargin else (screenW - expandedSize - edgeMargin).coerceAtLeast(0)
            y = startY
        }

        val iconPad = dp((micSizeDp * 0.23f).toInt().coerceIn(8, 16))
        val micIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_floating_mic)
            contentDescription = "Tap Nexus floating mic to activate background voice agent"
            setPadding(iconPad, iconPad, iconPad, iconPad)
        }

        val handleStripe = View(context).apply {
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(4)
                setColor(Color.parseColor("#8E95A5"))
            }
        }

        val container = FrameLayout(context).apply {
            elevation = dpF(6)
            addView(
                micIcon,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )
            addView(
                handleStripe,
                FrameLayout.LayoutParams(dp(4), dp(24), Gravity.CENTER)
            )
        }

        containerView = container
        micIconView = micIcon
        edgeHandleStripe = handleStripe
        layoutParams = params

        if (isHiddenDocked) {
            dockHiddenAtEdge(onLeft = dockedOnLeft, updateWindow = false)
        } else {
            applyExpandedAppearance()
        }

        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.coerceAtLeast(dp(8))
        var initialX = 0
        var initialY = 0
        var downRawX = 0f
        var downRawY = 0f
        var downTime = 0L
        var isDragging = false
        var wasPreviewingHide = false
        var lastUpdateMs = 0L

        container.setOnTouchListener { view, event ->
            val (liveW, liveH) = getScreenBounds()
            val now = android.os.SystemClock.uptimeMillis()

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    initialX = params.x
                    initialY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    downTime = now
                    isDragging = false
                    wasPreviewingHide = false
                    longPressTriggered = false
                    lastUpdateMs = 0L
                    cancelPendingLongPress()
                    if (!isHiddenDocked) {
                        val lpRunnable = Runnable {
                            if (!isDragging && !isHiddenDocked && containerView != null) {
                                longPressTriggered = true
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                toggleQuickMenu()
                            }
                        }
                        longPressRunnable = lpRunnable
                        mainHandler.postDelayed(lpRunnable, LONG_PRESS_MENU_MS)
                    }
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isDragging = true
                        cancelPendingLongPress()
                        cancelPendingMultiTap()
                        hideQuickMenu()
                    }
                    if (!isDragging) return@setOnTouchListener true

                    if (isHiddenDocked) {
                        val pullInward = if (dockedOnLeft) dx > dp(22) else dx < -dp(22)
                        if (pullInward) {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            expandFromEdge(initialTouchX = event.rawX.toInt())
                            initialX = params.x
                            initialY = params.y
                            downRawX = event.rawX
                            downRawY = event.rawY
                            return@setOnTouchListener true
                        }
                        val tabH = dp(48)
                        params.y = (initialY + dy).coerceIn(dp(40), (liveH - tabH - dp(40)).coerceAtLeast(dp(40)))
                    } else {
                        val size = dp(micSizeDp.coerceAtLeast(48))
                        params.x = (initialX + dx).coerceIn(0, (liveW - size).coerceAtLeast(0))
                        params.y = (initialY + dy).coerceIn(dp(36), (liveH - size - dp(36)).coerceAtLeast(dp(36)))

                        val hideTriggerZone = dp(24)
                        val nearHideEdge = event.rawX <= hideTriggerZone || event.rawX >= (liveW - hideTriggerZone)
                        if (nearHideEdge != wasPreviewingHide) {
                            wasPreviewingHide = nearHideEdge
                            view.alpha = if (nearHideEdge) 0.45f else restAlphaForState()
                            if (nearHideEdge) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        }
                    }

                    if (now - lastUpdateMs >= 8L) {
                        lastUpdateMs = now
                        runCatching { windowManager.updateViewLayout(view, params) }
                        if (!isHiddenDocked && captionView != null) {
                            positionCaptionView(updateWindow = true)
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    cancelPendingLongPress()
                    if (wasPreviewingHide) {
                        wasPreviewingHide = false
                    }

                    if (longPressTriggered) {
                        longPressTriggered = false
                        view.alpha = restAlphaForState()
                        return@setOnTouchListener true
                    }

                    val totalDx = abs(event.rawX - downRawX)
                    val totalDy = abs(event.rawY - downRawY)
                    val elapsed = now - downTime
                    val isTap = !isDragging && totalDx <= touchSlop && totalDy <= touchSlop && elapsed < 400L

                    if (isHiddenDocked) {
                        view.alpha = if (visualState == FloatingMicVisualState.INACTIVE_GRAYSCALE) 0.56f else 0.92f
                        if (isTap) {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            expandFromEdge()
                        } else {
                            savePosition(liveH)
                            runCatching { windowManager.updateViewLayout(view, params) }
                        }
                    } else {
                        view.alpha = restAlphaForState()
                        if (isTap) {
                            if (quickMenuView != null) {
                                cancelPendingMultiTap()
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                hideQuickMenu()
                            } else {
                                handleOverlayTap(now)
                            }
                        } else {
                            val hideTriggerZone = dp(24)
                            if (event.rawX <= hideTriggerZone) {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                dockHiddenAtEdge(onLeft = true, updateWindow = true)
                            } else if (event.rawX >= liveW - hideTriggerZone) {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                dockHiddenAtEdge(onLeft = false, updateWindow = true)
                            } else {
                                val size = dp(micSizeDp.coerceAtLeast(48))
                                val onLeftHalf = (params.x + size / 2) < liveW / 2
                                dockedOnLeft = onLeftHalf
                                savePosition(liveH)
                                if (autoEdgeSnap) {
                                    val targetX = if (onLeftHalf) edgeMargin else (liveW - size - edgeMargin).coerceAtLeast(0)
                                    animateXTo(targetX)
                                } else {
                                    runCatching { windowManager.updateViewLayout(view, params) }
                                    if (captionView != null) {
                                        positionCaptionView(updateWindow = true)
                                    }
                                }
                            }
                        }
                    }
                    true
                }

                else -> false
            }
        }

        if (runCatching { windowManager.addView(container, params) }.isFailure) {
            containerView = null
            micIconView = null
            edgeHandleStripe = null
            layoutParams = null
        } else {
            syncCaptionView()
        }
    }

    private fun restAlphaForState(): Float = when (visualState) {
        FloatingMicVisualState.INACTIVE_GRAYSCALE -> idleOpacity.coerceIn(0.25f, 1.0f)
        FloatingMicVisualState.ACTIVE_READY,
        FloatingMicVisualState.LISTENING,
        FloatingMicVisualState.PROCESSING -> 1.0f
    }

    private fun savePosition(screenH: Int) {
        val params = layoutParams ?: return
        val yFraction = (params.y.toFloat() / screenH.coerceAtLeast(1)).coerceIn(0.08f, 0.88f)
        prefs.edit()
            .putBoolean(KEY_DOCKED_HIDDEN, isHiddenDocked)
            .putBoolean(KEY_DOCKED_LEFT, dockedOnLeft)
            .putFloat(KEY_Y_FRACTION, yFraction)
            .apply()
    }

    private fun applyExpandedAppearance() {
        micIconView?.visibility = View.VISIBLE
        edgeHandleStripe?.visibility = View.GONE
        applyVisualStateToExpanded()
    }

    private fun applyVisualStateToExpanded() {
        val container = containerView ?: return
        val micIcon = micIconView ?: return
        val strokePx = when (visualState) {
            FloatingMicVisualState.INACTIVE_GRAYSCALE -> dp(1).coerceAtLeast(2)
            FloatingMicVisualState.LISTENING -> dp(2).coerceAtLeast(4)
            FloatingMicVisualState.ACTIVE_READY,
            FloatingMicVisualState.PROCESSING -> (dpF(1) * 1.6f).toInt().coerceAtLeast(3)
        }

        val (fillColor, strokeColor) = when (visualState) {
            FloatingMicVisualState.INACTIVE_GRAYSCALE ->
                Color.parseColor("#B80B101B") to Color.parseColor("#8E95A5")
            FloatingMicVisualState.ACTIVE_READY ->
                Color.parseColor("#EE0B101B") to Color.parseColor("#D4AF37")
            FloatingMicVisualState.LISTENING ->
                Color.parseColor("#F50F1E33") to Color.parseColor("#38BDF8")
            FloatingMicVisualState.PROCESSING ->
                Color.parseColor("#F2141B29") to Color.parseColor("#FBBF24")
        }

        container.alpha = restAlphaForState()
        container.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(fillColor)
            setStroke(strokePx, strokeColor)
        }

        if (visualState == FloatingMicVisualState.INACTIVE_GRAYSCALE) {
            micIcon.colorFilter = grayscaleFilter
            micIcon.alpha = 0.72f
            micIcon.contentDescription = "Nexus floating mic inactive — tap to activate voice agent"
            stopPulse()
        } else {
            micIcon.clearColorFilter()
            micIcon.alpha = 1.0f
            micIcon.contentDescription = when (visualState) {
                FloatingMicVisualState.LISTENING -> "Nexus listening — tap to pause agent"
                FloatingMicVisualState.PROCESSING -> "Nexus processing command"
                else -> "Nexus voice agent active — tap to sleep"
            }
            if (visualState == FloatingMicVisualState.LISTENING) {
                startPulse()
            } else {
                stopPulse()
            }
        }
    }

    private fun startPulse() {
        val container = containerView ?: return
        if (pulseAnimator?.isRunning == true) return
        pulseAnimator = ValueAnimator.ofFloat(1.0f, 1.09f).apply {
            duration = 680L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { anim ->
                val s = anim.animatedValue as Float
                container.scaleX = s
                container.scaleY = s
            }
            start()
        }
    }

    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        containerView?.apply {
            scaleX = 1f
            scaleY = 1f
        }
    }

    private fun updateDockedEdgeTint() {
        val container = containerView ?: return
        val stripe = edgeHandleStripe ?: return
        val radius = dpF(12)
        val radii = if (dockedOnLeft) {
            floatArrayOf(0f, 0f, radius, radius, radius, radius, 0f, 0f)
        } else {
            floatArrayOf(radius, radius, 0f, 0f, 0f, 0f, radius, radius)
        }
        val active = visualState != FloatingMicVisualState.INACTIVE_GRAYSCALE
        val strokeColor = if (visualState == FloatingMicVisualState.LISTENING) {
            "#38BDF8"
        } else if (active) {
            "#D4AF37"
        } else {
            "#8E95A5"
        }
        container.alpha = if (active) 0.94f else idleOpacity.coerceIn(0.25f, 1.0f)
        container.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = radii
            setColor(Color.parseColor(if (active) "#EC0B101B" else "#B80B101B"))
            setStroke(dp(1), Color.parseColor(strokeColor))
        }
        stripe.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(4)
            setColor(Color.parseColor(strokeColor))
        }
    }

    private fun dockHiddenAtEdge(onLeft: Boolean, updateWindow: Boolean) {
        val container = containerView ?: return
        val params = layoutParams ?: return
        val (liveW, liveH) = getScreenBounds()

        snapAnimator?.cancel()
        stopPulse()
        isHiddenDocked = true
        dockedOnLeft = onLeft

        val tabWidth = dp(20)
        val tabHeight = dp(48)

        micIconView?.visibility = View.GONE
        edgeHandleStripe?.visibility = View.VISIBLE
        updateDockedEdgeTint()

        params.width = tabWidth
        params.height = tabHeight
        params.x = if (onLeft) 0 else (liveW - tabWidth).coerceAtLeast(0)
        params.y = params.y.coerceIn(dp(40), (liveH - tabHeight - dp(40)).coerceAtLeast(dp(40)))

        savePosition(liveH)
        hideCaptionView()
        if (updateWindow) {
            runCatching { windowManager.updateViewLayout(container, params) }
        }
    }

    private fun expandFromEdge(initialTouchX: Int? = null) {
        val container = containerView ?: return
        val params = layoutParams ?: return
        val (liveW, liveH) = getScreenBounds()

        snapAnimator?.cancel()
        isHiddenDocked = false

        val expandedSize = dp(micSizeDp.coerceAtLeast(48))
        val edgeMargin = dp(8)
        applyExpandedAppearance()

        params.width = expandedSize
        params.height = expandedSize
        params.x = if (initialTouchX != null) {
            (initialTouchX - expandedSize / 2).coerceIn(0, (liveW - expandedSize).coerceAtLeast(0))
        } else if (dockedOnLeft) {
            edgeMargin
        } else {
            (liveW - expandedSize - edgeMargin).coerceAtLeast(0)
        }
        params.y = params.y.coerceIn(dp(36), (liveH - expandedSize - dp(36)).coerceAtLeast(dp(36)))

        savePosition(liveH)
        runCatching { windowManager.updateViewLayout(container, params) }
        syncCaptionView()
    }

    private fun animateXTo(targetX: Int) {
        val container = containerView ?: return
        val params = layoutParams ?: return
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 160L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                params.x = anim.animatedValue as Int
                runCatching { windowManager.updateViewLayout(container, params) }
                if (!isHiddenDocked && captionView != null) {
                    positionCaptionView(updateWindow = true)
                }
            }
            start()
        }
    }

    private fun syncCaptionView() {
        val text = captionText
        val shouldShow = !isHiddenDocked &&
            !text.isNullOrBlank() &&
            Settings.canDrawOverlays(context) &&
            containerView != null &&
            layoutParams != null
        if (!shouldShow) {
            hideCaptionView()
            return
        }

        val strokeHex = when (visualState) {
            FloatingMicVisualState.LISTENING -> "#38BDF8"
            FloatingMicVisualState.PROCESSING -> "#FBBF24"
            FloatingMicVisualState.ACTIVE_READY -> "#D4AF37"
            FloatingMicVisualState.INACTIVE_GRAYSCALE -> "#64748B"
        }

        val pillBackground = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(16)
            setColor(Color.parseColor("#EE0B101B"))
            setStroke((dpF(1) * 1.2f).toInt().coerceAtLeast(2), Color.parseColor(strokeHex))
        }

        val existing = captionView
        if (existing != null) {
            existing.text = text
            existing.background = pillBackground
            existing.contentDescription = "Nexus status: $text"
            positionCaptionView(updateWindow = true)
            return
        }

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val tv = TextView(context).apply {
            this.text = text
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(236)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            background = pillBackground
            elevation = dpF(6)
            contentDescription = "Nexus status: $text"
            isClickable = false
            isFocusable = false
        }

        val cParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        captionView = tv
        captionParams = cParams
        positionCaptionView(updateWindow = false)
        if (runCatching { windowManager.addView(tv, cParams) }.isFailure) {
            captionView = null
            captionParams = null
        }
    }

    private fun positionCaptionView(updateWindow: Boolean) {
        val micParams = layoutParams ?: return
        val tv = captionView ?: return
        val cParams = captionParams ?: return
        val (liveW, liveH) = getScreenBounds()
        val bubbleSize = dp(micSizeDp.coerceAtLeast(48))
        val gap = dp(8)
        val margin = dp(8)

        val maxPillW = (liveW - bubbleSize - gap - margin * 2).coerceIn(dp(120), dp(240))
        tv.maxWidth = maxPillW
        val specW = View.MeasureSpec.makeMeasureSpec(maxPillW, View.MeasureSpec.AT_MOST)
        val specH = View.MeasureSpec.makeMeasureSpec(dp(80), View.MeasureSpec.AT_MOST)
        tv.measure(specW, specH)
        val pillW = tv.measuredWidth.coerceIn(dp(48), maxPillW)
        val pillH = tv.measuredHeight.coerceIn(dp(30), dp(72))

        val placeOnRight = (micParams.x + bubbleSize / 2) < liveW / 2
        val targetX = if (placeOnRight) {
            (micParams.x + bubbleSize + gap).coerceAtMost((liveW - pillW - margin).coerceAtLeast(margin))
        } else {
            (micParams.x - gap - pillW).coerceAtLeast(margin)
        }
        val targetY = (micParams.y + (bubbleSize - pillH) / 2)
            .coerceIn(dp(36), (liveH - pillH - dp(36)).coerceAtLeast(dp(36)))

        cParams.x = targetX
        cParams.y = targetY
        if (updateWindow) {
            runCatching { windowManager.updateViewLayout(tv, cParams) }
        }
    }

    private fun handleOverlayTap(nowMs: Long) {
        val immediate = multiTapDetector.recordTap(nowMs)
        if (immediate != null) {
            cancelPendingMultiTap(resetDetector = false)
            dispatchTapCount(immediate)
            return
        }
        multiTapFlushRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            multiTapFlushRunnable = null
            multiTapDetector.flush()?.let { resolved ->
                dispatchTapCount(resolved)
            }
        }
        multiTapFlushRunnable = r
        mainHandler.postDelayed(r, MULTI_TAP_WINDOW_MS)
    }

    private fun dispatchTapCount(tapCount: Int) {
        when (tapCount) {
            1 -> {
                NexusHapticHelper.pulseSoft(context)
                onMicTap()
            }
            2 -> {
                NexusHapticHelper.pulseConfirm(context)
                onDoubleTap()
            }
            else -> {
                NexusHapticHelper.pulseSleep(context)
                onTripleTap()
            }
        }
    }

    private fun cancelPendingMultiTap(resetDetector: Boolean = true) {
        multiTapFlushRunnable?.let { mainHandler.removeCallbacks(it) }
        multiTapFlushRunnable = null
        if (resetDetector) multiTapDetector.reset()
    }

    private fun cancelPendingLongPress() {
        longPressRunnable?.let { mainHandler.removeCallbacks(it) }
        longPressRunnable = null
    }

    private fun toggleQuickMenu() {
        if (quickMenuView != null) {
            hideQuickMenu()
        } else {
            showQuickMenu()
        }
    }

    private fun showQuickMenu() {
        val micParams = layoutParams ?: return
        if (!Settings.canDrawOverlays(context) || isHiddenDocked) return
        hideQuickMenu()

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val menu = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            elevation = dpF(10)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(16)
                setColor(Color.parseColor("#F20B101B"))
                setStroke(dp(1).coerceAtLeast(2), Color.parseColor("#D4AF37"))
            }
        }

        fun makeActionChip(label: String, textHex: String = "#F8FAFC", onClick: () -> Unit): TextView {
            return TextView(context).apply {
                text = label
                setTextColor(Color.parseColor(textHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(44)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                contentDescription = label
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpF(10)
                    setColor(Color.parseColor("#1AFFFFFF"))
                }
                setOnClickListener {
                    hideQuickMenu()
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onClick()
                }
            }
        }

        val lpRow = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(6) }

        menu.addView(makeActionChip("Summarize Screen") { onSummarizeScreen() }, lpRow)
        menu.addView(makeActionChip("Read Messages") { onReadNotifications() }, lpRow)

        val routinesRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val routineSpecs = topRoutineItems.take(3).ifEmpty {
            listOf(
                "Morning" to "builtin_morning",
                "Drive" to "builtin_driving",
                "Sleep" to "builtin_sleep"
            )
        }
        routineSpecs.forEachIndexed { idx, (label, id) ->
            val shortLabel = label.replace(" Mode", "", ignoreCase = true).trim().ifEmpty { label }.take(9)
            val btn = makeActionChip(shortLabel, "#FDE68A") { onRunRoutineById(id) }.apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(6), dp(8), dp(6), dp(8))
                contentDescription = "Run $label"
            }
            val rlp = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            ).apply {
                if (idx < routineSpecs.lastIndex) marginEnd = dp(4)
            }
            routinesRow.addView(btn, rlp)
        }
        menu.addView(routinesRow)

        menu.addView(
            makeActionChip("Sleep Mic", "#FCA5A5") { onSleepSession() },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val menuW = dp(204)
        menu.measure(
            View.MeasureSpec.makeMeasureSpec(menuW, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(dp(320), View.MeasureSpec.AT_MOST)
        )
        val menuH = menu.measuredHeight.coerceIn(dp(140), dp(280))
        val (liveW, liveH) = getScreenBounds()
        val bubbleSize = dp(micSizeDp.coerceAtLeast(48))
        val gap = dp(8)
        val margin = dp(8)
        val placeRight = (micParams.x + bubbleSize / 2) < liveW / 2
        val targetX = if (placeRight) {
            (micParams.x + bubbleSize + gap).coerceAtMost((liveW - menuW - margin).coerceAtLeast(margin))
        } else {
            (micParams.x - gap - menuW).coerceAtLeast(margin)
        }
        val targetY = (micParams.y + (bubbleSize - menuH) / 2)
            .coerceIn(dp(36), (liveH - menuH - dp(36)).coerceAtLeast(dp(36)))

        val mParams = WindowManager.LayoutParams(
            menuW,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = targetX
            y = targetY
        }

        quickMenuView = menu
        quickMenuParams = mParams
        if (runCatching { windowManager.addView(menu, mParams) }.isFailure) {
            quickMenuView = null
            quickMenuParams = null
        }
    }

    private fun hideQuickMenu() {
        val v = quickMenuView ?: return
        quickMenuView = null
        quickMenuParams = null
        runCatching { windowManager.removeViewImmediate(v) }
    }

    private fun hideCaptionView() {
        val tv = captionView ?: return
        captionView = null
        captionParams = null
        runCatching { windowManager.removeViewImmediate(tv) }
    }

    fun hide() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { hide() }
            return
        }
        cancelPendingLongPress()
        cancelPendingMultiTap()
        hideQuickMenu()
        snapAnimator?.cancel()
        snapAnimator = null
        stopPulse()
        hideCaptionView()
        val view = containerView ?: return
        containerView = null
        micIconView = null
        edgeHandleStripe = null
        layoutParams = null
        runCatching { windowManager.removeViewImmediate(view) }
    }

    companion object {
        private const val KEY_DOCKED_HIDDEN = "mic_docked_hidden"
        private const val KEY_DOCKED_LEFT = "mic_docked_left"
        private const val KEY_Y_FRACTION = "mic_y_fraction"
        private const val LONG_PRESS_MENU_MS = 420L
        private const val MULTI_TAP_WINDOW_MS = 260L
    }
}
