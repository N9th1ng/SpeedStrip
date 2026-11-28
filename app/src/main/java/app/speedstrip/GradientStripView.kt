package app.speedstrip

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View

/** Full-width strip: [color] at the top edge fading to fully transparent at the bottom edge. */
class GradientStripView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null, // needed when the view is inflated from XML (color swatches)
) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var color = Color.TRANSPARENT
    private var targetColor = Color.TRANSPARENT
    private var animator: ValueAnimator? = null

    fun setStripColor(newColor: Int, animate: Boolean = true) {
        if (newColor == targetColor) return
        targetColor = newColor
        animator?.cancel()
        if (!animate) {
            applyColor(newColor)
            return
        }
        animator = ValueAnimator.ofObject(ArgbEvaluator(), color, newColor).apply {
            duration = FADE_MS
            addUpdateListener { applyColor(it.animatedValue as Int) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (animator === animation) animator = null
                }
            })
            start()
        }
    }

    private fun applyColor(c: Int) {
        color = c
        rebuildShader()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = rebuildShader()

    private fun rebuildShader() {
        val h = height.coerceAtLeast(1).toFloat()
        // Same RGB with alpha 0 at the bottom, so the fade does not pass through grey.
        paint.shader = LinearGradient(0f, 0f, 0f, h, color, color and 0x00FFFFFF, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        if (Color.alpha(color) == 0) return
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        super.onDetachedFromWindow()
    }

    companion object {
        private const val FADE_MS = 250L
    }
}
