package app.guide.assistant.accessibility

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator

/**
 * Lightweight, touch-transparent edge glow for an active Guide phone task.
 * The window uses the system-granted accessibility overlay type, not SYSTEM_ALERT_WINDOW.
 */
internal class GuideEdgeGlowOverlay(
    private val service: AccessibilityService
) {
    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var view: GlowView? = null
    private var animator: ValueAnimator? = null
    private var attached = false

    fun show() {
        val existing = view
        if (existing != null) {
            existing.visibility = View.VISIBLE
            return
        }

        val glow = GlowView(service)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            title = "Guide task edge glow"
        }

        try {
            windowManager.addView(glow, params)
            view = glow
            attached = true
            animator = ValueAnimator.ofFloat(0.58f, 1f).apply {
                duration = 1_500L
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener {
                    glow.intensity = it.animatedValue as Float
                    glow.invalidate()
                }
                start()
            }
        } catch (_: Exception) {
            view = null
            attached = false
        }
    }

    fun setHidden(hidden: Boolean) {
        view?.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
    }

    fun hide() {
        animator?.cancel()
        animator = null
        view?.let { current ->
            if (attached) runCatching { windowManager.removeView(current) }
        }
        view = null
        attached = false
    }

    fun relayout() {
        val current = view ?: return
        runCatching {
            windowManager.updateViewLayout(
                current,
                (current.layoutParams as WindowManager.LayoutParams).apply {
                    width = WindowManager.LayoutParams.MATCH_PARENT
                    height = WindowManager.LayoutParams.MATCH_PARENT
                }
            )
        }
    }

    private class GlowView(service: AccessibilityService) : View(service) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val density = resources.displayMetrics.density
        var intensity: Float = 0.8f

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val edge = 22f * density
            val horizontalEdge = 28f * density
            val alpha = (76f * intensity).toInt().coerceIn(0, 100)
            val glowColor = Color.argb(alpha, 176, 194, 220)
            val clear = Color.TRANSPARENT

            paint.shader = LinearGradient(0f, 0f, 0f, edge, glowColor, clear, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, width.toFloat(), edge, paint)

            paint.shader = LinearGradient(0f, height.toFloat(), 0f, height - edge, glowColor, clear, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, height - edge, width.toFloat(), height.toFloat(), paint)

            paint.shader = LinearGradient(0f, 0f, horizontalEdge, 0f, glowColor, clear, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, horizontalEdge, height.toFloat(), paint)

            paint.shader = LinearGradient(width.toFloat(), 0f, width - horizontalEdge, 0f, glowColor, clear, Shader.TileMode.CLAMP)
            canvas.drawRect(width - horizontalEdge, 0f, width.toFloat(), height.toFloat(), paint)
            paint.shader = null
        }
    }
}
