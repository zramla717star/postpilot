package com.zramla717star.postpilot.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import kotlin.math.sin

/**
 * 3D-style animated paper-plane hero (3dviz Pro Max direction, one
 * signature moment — master-build rule: spend the boldness here,
 * keep everything else disciplined).
 *
 * Drawn on android.graphics.Canvas with real depth cues: a top-left
 * light (two-tone faces: bright top fold, darker side fold), a soft
 * ground shadow that shrinks as the plane rises, and three fading
 * motion-trail dots. The plane bobs and drifts on a slow loop.
 */
class PlaneHeroView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var bob = 0f   // 0..1 vertical bob phase
    private var drift = 0f // 0..1 horizontal drift phase
    private var animator: ValueAnimator? = null

    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val skyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFBFE0F2.toInt() }
    private val midPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF4DA3D8.toInt() }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(90, 11, 37, 69)
        strokeWidth = 3f
        style = Paint.Style.STROKE
    }
    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(56, 255, 255, 255)
    }

    init {
        setBackgroundResource(com.zramla717star.postpilot.R.drawable.hero_bg)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 5200
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                bob = (sin(t * Math.PI).toFloat() + 1f) / 2f
                drift = t
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w == 0f || h == 0f) return
        // v1.2.0 prototype: faint dot grid over the gradient, headline
        // text sits left (layout overlay), plane flies bottom-right.
        val step = 22f * resources.displayMetrics.density
        var dy = step / 2f
        while (dy < h) {
            var dx = step / 2f
            while (dx < w) {
                canvas.drawCircle(dx, dy, 1.6f * resources.displayMetrics.density, dotPaint)
                dx += step
            }
            dy += step
        }
        val cx = w * (0.74f + 0.03f * drift)
        val cy = h * (0.60f - 0.08f * bob)
        val s = minOf(w, h) * 0.26f
        val tilt = (-6f + 5f * sin(bob * Math.PI).toFloat())

        // Motion trail: three fading dots behind the plane.
        for (i in 0..2) {
            trailPaint.color = Color.argb(((0.28f - i * 0.09f) * 255).toInt(), 255, 255, 255)
            canvas.drawCircle(
                cx - s * (0.9f + i * 0.45f),
                cy + s * (0.35f + i * 0.12f),
                5f - i * 1.2f,
                trailPaint
            )
        }

        // Soft ground shadow — shrinks and fades as the plane rises.
        val shadowScale = 1f - 0.25f * bob
        shadowPaint.color = Color.argb(((0.25f - 0.10f * bob) * 255).toInt(), 0, 0, 0)
        canvas.drawOval(
            cx - s * 0.55f * shadowScale, h * 0.82f,
            cx + s * 0.55f * shadowScale, h * 0.82f + 14f,
            shadowPaint
        )

        canvas.save()
        canvas.rotate(tilt, cx, cy)
        // Top fold — bright, catches the top-left light.
        val topFace = Path().apply {
            moveTo(cx - s, cy - s * 0.15f)
            lineTo(cx + s, cy - s * 0.55f)
            lineTo(cx - s * 0.15f, cy + s * 0.25f)
            close()
        }
        canvas.drawPath(topFace, whitePaint)
        // Side fold — darker, the shaded face.
        val sideFace = Path().apply {
            moveTo(cx - s, cy - s * 0.15f)
            lineTo(cx - s * 0.15f, cy + s * 0.25f)
            lineTo(cx - s * 0.05f, cy + s * 0.75f)
            close()
        }
        canvas.drawPath(sideFace, skyPaint)
        // Bottom fold — mid blue.
        val bottomFace = Path().apply {
            moveTo(cx - s * 0.15f, cy + s * 0.25f)
            lineTo(cx + s, cy - s * 0.55f)
            lineTo(cx - s * 0.05f, cy + s * 0.75f)
            close()
        }
        canvas.drawPath(bottomFace, midPaint)
        // Fold edge line.
        canvas.drawLine(cx - s, cy - s * 0.15f, cx - s * 0.05f, cy + s * 0.75f, edgePaint)
        canvas.restore()
    }
}
