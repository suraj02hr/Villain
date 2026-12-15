package com.example.service

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import com.example.R
import kotlin.math.abs

/**
 * Silky-smooth 60/120fps draggable quick-access floating microphone overlay.
 *
 * Interaction model:
 * - Tap the compact 46dp mic bubble -> immediately opens Nexus voice listening.
 * - Drag anywhere smoothly across any screen -> uses real WindowMetrics bounds,
 *   delta-based tracking, and zero IPC lockups; snaps smoothly to the nearest edge on release.
 * - Drag into the left/right screen edge hide zone -> tucks into a slim 20dp quick-access
 *   edge tab that always stays on screen without blocking apps.
 * - Tap or pull the edge tab inward -> pops the mic bubble right back out.
 */
class FloatingMicOverlay(
    private val context: Context,
    private val onMicTap: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = context.getSharedPreferences("nexus_overlay_prefs", Context.MODE_PRIVATE)

    private var containerView: FrameLayout? = null
    private var micIconView: ImageView? = null
    private var edgeHandleStripe: View? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var snapAnimator: ValueAnimator? = null

    private var isHiddenDocked = false
    private var dockedOnLeft = false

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

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (!Settings.canDrawOverlays(context)) return
        if (containerView != null) return

        val (screenW, screenH) = getScreenBounds()
        val expandedSize = dp(46)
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
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (dockedOnLeft) edgeMargin else (screenW - expandedSize - edgeMargin).coerceAtLeast(0)
            y = startY
        }

        val iconPad = dp(10)
        val micIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_floating_mic)
            contentDescription = "Tap Nexus quick-access mic to speak command"
            setPadding(iconPad, iconPad, iconPad, iconPad)
        }

        val handleStripe = View(context).apply {
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dpF(4)
                setColor(Color.parseColor("#D4AF37"))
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
                    lastUpdateMs = 0L
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isDragging = true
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
                        val size = dp(46)
                        params.x = (initialX + dx).coerceIn(0, (liveW - size).coerceAtLeast(0))
                        params.y = (initialY + dy).coerceIn(dp(36), (liveH - size - dp(36)).coerceAtLeast(dp(36)))

                        val hideTriggerZone = dp(24)
                        val nearHideEdge = event.rawX <= hideTriggerZone || event.rawX >= (liveW - hideTriggerZone)
                        if (nearHideEdge != wasPreviewingHide) {
                            wasPreviewingHide = nearHideEdge
                            view.alpha = if (nearHideEdge) 0.55f else 1f
                            if (nearHideEdge) {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            }
                        }
                    }

                    // Frame-pace IPC calls (~120Hz cap) for zero SurfaceFlinger lag
                    if (now - lastUpdateMs >= 8L) {
                        lastUpdateMs = now
                        runCatching { windowManager.updateViewLayout(view, params) }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (wasPreviewingHide) {
                        wasPreviewingHide = false
                    }

                    val totalDx = abs(event.rawX - downRawX)
                    val totalDy = abs(event.rawY - downRawY)
                    val elapsed = now - downTime
                    val isTap = !isDragging && totalDx <= touchSlop && totalDy <= touchSlop && elapsed < 400L

                    if (isHiddenDocked) {
                        view.alpha = 0.78f
                        if (isTap) {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            expandFromEdge()
                        } else {
                            savePosition(liveH)
                            runCatching { windowManager.updateViewLayout(view, params) }
                        }
                    } else {
                        view.alpha = 1f
                        if (isTap) {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            onMicTap()
                        } else {
                            val hideTriggerZone = dp(24)
                            if (event.rawX <= hideTriggerZone) {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                dockHiddenAtEdge(onLeft = true, updateWindow = true)
                            } else if (event.rawX >= liveW - hideTriggerZone) {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                dockHiddenAtEdge(onLeft = false, updateWindow = true)
                            } else {
                                val size = dp(46)
                                val onLeftHalf = (params.x + size / 2) < liveW / 2
                                dockedOnLeft = onLeftHalf
                                val targetX = if (onLeftHalf) edgeMargin else (liveW - size - edgeMargin).coerceAtLeast(0)
                                savePosition(liveH)
                                animateXTo(targetX)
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
        }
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
        val container = containerView ?: return
        val strokePx = (dpF(1) * 1.5f).toInt().coerceAtLeast(2)
        container.alpha = 1f
        container.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor("#E60B101B"))
            setStroke(strokePx, Color.parseColor("#D4AF37"))
        }
        micIconView?.visibility = View.VISIBLE
        edgeHandleStripe?.visibility = View.GONE
    }

    private fun dockHiddenAtEdge(onLeft: Boolean, updateWindow: Boolean) {
        val container = containerView ?: return
        val params = layoutParams ?: return
        val (liveW, liveH) = getScreenBounds()

        snapAnimator?.cancel()
        isHiddenDocked = true
        dockedOnLeft = onLeft

        val tabWidth = dp(20)
        val tabHeight = dp(48)
        val radius = dpF(12)
        val radii = if (onLeft) {
            floatArrayOf(0f, 0f, radius, radius, radius, radius, 0f, 0f)
        } else {
            floatArrayOf(radius, radius, 0f, 0f, 0f, 0f, radius, radius)
        }

        container.alpha = 0.78f
        container.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = radii
            setColor(Color.parseColor("#D90B101B"))
            setStroke(dp(1), Color.parseColor("#BFD4AF37"))
        }
        micIconView?.visibility = View.GONE
        edgeHandleStripe?.visibility = View.VISIBLE

        params.width = tabWidth
        params.height = tabHeight
        params.x = if (onLeft) 0 else (liveW - tabWidth).coerceAtLeast(0)
        params.y = params.y.coerceIn(dp(40), (liveH - tabHeight - dp(40)).coerceAtLeast(dp(40)))

        savePosition(liveH)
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

        val expandedSize = dp(46)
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
            }
            start()
        }
    }

    fun hide() {
        snapAnimator?.cancel()
        snapAnimator = null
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
    }
}
