package com.example.service

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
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
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import com.example.R
import kotlin.math.abs

/**
 * Quick-access floating microphone overlay rendered via WindowManager.
 * - Compact 46dp bubble that stays on screen across home & other apps.
 * - Tap to launch Nexus voice listening immediately.
 * - Drag anywhere along the screen; snaps smoothly to the nearest edge on release.
 * - Hide to a sleek slim edge-handle tab (by dragging past the edge or long-pressing)
 *   so it stays tucked on screen out of the way, and tap or pull the handle to restore it.
 */
class FloatingMicOverlay(
    private val context: Context,
    private val onMicTap: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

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

    @SuppressLint("ClickableViewAccessibility")
    fun show() {
        if (!Settings.canDrawOverlays(context)) return
        if (containerView != null) return

        val metrics = context.resources.displayMetrics
        val expandedSize = dp(46)
        val edgeMargin = dp(8)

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
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (metrics.widthPixels - expandedSize - edgeMargin).coerceAtLeast(0)
            y = (metrics.heightPixels / 2 - expandedSize / 2).coerceAtLeast(dp(80))
        }

        val iconPad = dp(10)
        val micIcon = ImageView(context).apply {
            setImageResource(R.drawable.ic_floating_mic)
            contentDescription = "Tap Nexus quick-access mic to speak command"
            setPadding(iconPad, iconPad, iconPad, iconPad)
        }

        // Subtle gold grip bar shown when tucked/hidden against the screen edge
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
                FrameLayout.LayoutParams(dp(3), dp(22), Gravity.CENTER)
            )
        }

        containerView = container
        micIconView = micIcon
        edgeHandleStripe = handleStripe
        layoutParams = params

        applyExpandedAppearance()

        val touchSlop = dp(8)
        var initialX = 0
        var initialY = 0
        var downRawX = 0f
        var downRawY = 0f
        var downTime = 0L
        var longPressTriggered = false
        var hasMoved = false

        val longPressRunnable = Runnable {
            if (!isHiddenDocked && !hasMoved) {
                longPressTriggered = true
                val liveMetrics = context.resources.displayMetrics
                val onLeft = (params.x + expandedSize / 2) < liveMetrics.widthPixels / 2
                container.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                dockHiddenAtEdge(onLeft = onLeft)
            }
        }

        container.setOnTouchListener { view, event ->
            val liveMetrics = context.resources.displayMetrics
            val screenW = liveMetrics.widthPixels
            val screenH = liveMetrics.heightPixels

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    snapAnimator?.cancel()
                    initialX = params.x
                    initialY = params.y
                    downRawX = event.rawX
                    downRawY = event.rawY
                    downTime = System.currentTimeMillis()
                    longPressTriggered = false
                    hasMoved = false
                    if (!isHiddenDocked) {
                        mainHandler.postDelayed(longPressRunnable, 460L)
                    }
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - downRawX).toInt()
                    val dy = (event.rawY - downRawY).toInt()
                    if (abs(dx) > touchSlop || abs(dy) > touchSlop) {
                        hasMoved = true
                        mainHandler.removeCallbacks(longPressRunnable)
                    }

                    if (isHiddenDocked) {
                        // Allow sliding the hidden tab vertically along its edge, or pulling inward to unhide
                        val pullInward = if (dockedOnLeft) dx > dp(20) else dx < -dp(20)
                        if (pullInward) {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            expandFromEdge(initialTouchX = event.rawX.toInt())
                            initialX = params.x
                            initialY = params.y
                            downRawX = event.rawX
                            downRawY = event.rawY
                            return@setOnTouchListener true
                        }
                        val tabH = dp(44)
                        params.y = (initialY + dy).coerceIn(dp(32), (screenH - tabH - dp(32)).coerceAtLeast(dp(32)))
                        runCatching { windowManager.updateViewLayout(view, params) }
                    } else if (!longPressTriggered) {
                        val size = dp(46)
                        params.x = (initialX + dx).coerceIn(0, (screenW - size).coerceAtLeast(0))
                        params.y = (initialY + dy).coerceIn(dp(28), (screenH - size - dp(28)).coerceAtLeast(dp(28)))
                        val nearHideEdge = event.rawX <= dp(26) || event.rawX >= (screenW - dp(26))
                        view.alpha = if (nearHideEdge) 0.55f else 1f
                        runCatching { windowManager.updateViewLayout(view, params) }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    view.alpha = if (isHiddenDocked) 0.72f else 1f

                    if (longPressTriggered) {
                        return@setOnTouchListener true
                    }

                    val totalDx = abs(event.rawX - downRawX)
                    val totalDy = abs(event.rawY - downRawY)
                    val elapsed = System.currentTimeMillis() - downTime
                    val isTap = totalDx <= touchSlop && totalDy <= touchSlop && elapsed < 380L

                    if (isHiddenDocked) {
                        if (isTap) {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            expandFromEdge()
                        }
                    } else {
                        if (isTap) {
                            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            onMicTap()
                        } else {
                            // Tuck & hide to edge tab if dragged into the left/right hide bezel zone
                            val hideTriggerMargin = dp(26)
                            if (event.rawX <= hideTriggerMargin) {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                dockHiddenAtEdge(onLeft = true)
                            } else if (event.rawX >= screenW - hideTriggerMargin) {
                                view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                dockHiddenAtEdge(onLeft = false)
                            } else {
                                val size = dp(46)
                                val targetX = if ((params.x + size / 2) < screenW / 2) {
                                    edgeMargin
                                } else {
                                    (screenW - size - edgeMargin).coerceAtLeast(0)
                                }
                                animateXTo(targetX)
                            }
                        }
                    }
                    true
                }

                else -> false
            }
        }

        if (runCatching { windowManager.addView(container, params) }.isSuccess) {
            // Added cleanly
        } else {
            containerView = null
            micIconView = null
            edgeHandleStripe = null
            layoutParams = null
        }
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

    private fun dockHiddenAtEdge(onLeft: Boolean) {
        val container = containerView ?: return
        val params = layoutParams ?: return
        val metrics = context.resources.displayMetrics

        snapAnimator?.cancel()
        isHiddenDocked = true
        dockedOnLeft = onLeft

        val tabWidth = dp(18)
        val tabHeight = dp(44)
        val radius = dpF(11)
        val radii = if (onLeft) {
            floatArrayOf(0f, 0f, radius, radius, radius, radius, 0f, 0f)
        } else {
            floatArrayOf(radius, radius, 0f, 0f, 0f, 0f, radius, radius)
        }

        container.alpha = 0.72f
        container.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = radii
            setColor(Color.parseColor("#CC0B101B"))
            setStroke(dp(1), Color.parseColor("#B3D4AF37"))
        }
        micIconView?.visibility = View.GONE
        edgeHandleStripe?.visibility = View.VISIBLE

        params.width = tabWidth
        params.height = tabHeight
        params.x = if (onLeft) 0 else (metrics.widthPixels - tabWidth).coerceAtLeast(0)
        params.y = params.y.coerceIn(dp(32), (metrics.heightPixels - tabHeight - dp(32)).coerceAtLeast(dp(32)))

        runCatching { windowManager.updateViewLayout(container, params) }
    }

    private fun expandFromEdge(initialTouchX: Int? = null) {
        val container = containerView ?: return
        val params = layoutParams ?: return
        val metrics = context.resources.displayMetrics

        snapAnimator?.cancel()
        isHiddenDocked = false

        val expandedSize = dp(46)
        val edgeMargin = dp(8)
        applyExpandedAppearance()

        params.width = expandedSize
        params.height = expandedSize
        params.x = if (initialTouchX != null) {
            (initialTouchX - expandedSize / 2).coerceIn(0, (metrics.widthPixels - expandedSize).coerceAtLeast(0))
        } else if (dockedOnLeft) {
            edgeMargin
        } else {
            (metrics.widthPixels - expandedSize - edgeMargin).coerceAtLeast(0)
        }
        params.y = params.y.coerceIn(dp(28), (metrics.heightPixels - expandedSize - dp(28)).coerceAtLeast(dp(28)))

        runCatching { windowManager.updateViewLayout(container, params) }
    }

    private fun animateXTo(targetX: Int) {
        val container = containerView ?: return
        val params = layoutParams ?: return
        snapAnimator?.cancel()
        snapAnimator = ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 170L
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
        mainHandler.removeCallbacksAndMessages(null)
        val view = containerView ?: return
        containerView = null
        micIconView = null
        edgeHandleStripe = null
        layoutParams = null
        isHiddenDocked = false
        runCatching { windowManager.removeViewImmediate(view) }
    }
}
